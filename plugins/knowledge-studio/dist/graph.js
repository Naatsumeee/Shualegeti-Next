(function () {
  var esc = window.ShuaMarkdown.escHtml;
  var I = window.ShuaIcons;

  // 默认节点大小 1.0，其余与原生 GraphSettings 一致
  var DEFAULT_SETTINGS = {
    showArrows: false,
    textAlpha: 1.0,
    nodeScale: 1.0,
    linkThickness: 1.55,
    centerForce: 0.52,
    repelForce: 10.0,
    linkForce: 1.0,
    linkDistance: 250.0
  };

  var CLUSTER_PALETTE = [
    '#d97757', '#3f6b4a', '#c4842d', '#4f7396', '#8d5ea2', '#3d8a96', '#b85d3b', '#6d7f46'
  ];

  function clamp(v, lo, hi) {
    return v < lo ? lo : (v > hi ? hi : v);
  }

  function clampSettings(raw) {
    var s = Object.assign({}, DEFAULT_SETTINGS, raw || {});
    return {
      showArrows: Boolean(s.showArrows),
      textAlpha: clamp(Number(s.textAlpha), 0, 1),
      nodeScale: clamp(Number(s.nodeScale), 0.5, 2.2),
      linkThickness: clamp(Number(s.linkThickness), 0.5, 3.0),
      centerForce: clamp(Number(s.centerForce), 0, 1.0),
      repelForce: clamp(Number(s.repelForce), 1.0, 20.0),
      linkForce: clamp(Number(s.linkForce), 0.1, 2.0),
      linkDistance: clamp(Number(s.linkDistance), 80.0, 500.0)
    };
  }

  function formatLabel(rawTitle, maxLen) {
    var clean = String(rawTitle || '').trim().replace(/\s+/g, ' ');
    var limit = Math.max(2, maxLen);
    var clipped = clean.length > limit ? (clean.slice(0, limit - 1) + '…') : clean;
    var colonIdx = -1;
    for (var i = 0; i < clipped.length; i++) {
      if (clipped[i] === '：' || clipped[i] === ':') { colonIdx = i; break; }
    }
    if (colonIdx >= 1 && colonIdx <= 8 && colonIdx < clipped.length - 1) {
      return { boldPrefix: clipped.slice(0, colonIdx + 1), body: clipped.slice(colonIdx + 1), fullText: clipped };
    }
    return { boldPrefix: null, body: clipped, fullText: clipped };
  }

  /**
   * 根据章节数与总节点数自适应复杂图谱布局与力度：
   * - 章节/节点越多，章间距、子星团展开半径、章间排斥力自动拉大，避免所有节点糊成一团；
   * - 节点与连线常驻全量显示（不再按缩放隐藏节点），只按密度动态筛选文字标签。
   */
  function createSimulation(specs, springEdges) {
    var n = Math.max(1, specs.length);
    var specById = Object.create(null);
    specs.forEach(function (s) { specById[s.id] = s; });

    var childrenByParent = Object.create(null);
    specs.forEach(function (s) {
      var pid = (s.parentId != null && s.parentId !== s.id && specById[s.parentId]) ? String(s.parentId) : 'root';
      if (!childrenByParent[pid]) childrenByParent[pid] = [];
      childrenByParent[pid].push(s);
    });

    var roots = childrenByParent.root || [];
    var rootCount = Math.max(1, roots.length);
    // 复杂度系数：节点越多、章节越多，展开尺度自动拉宽
    var complexity = clamp((n / 120) * 0.45 + (rootCount / 16) * 0.55, 0.85, 2.6);
    var idealDist = clamp((78 + Math.sqrt(n) * 7.5) * (0.82 + complexity * 0.22), 82, 230);
    var worldBound = Math.max(1200, idealDist * Math.sqrt(n) * 2.6);

    // 根章节点采用黄金螺旋多圈排布（章节很多时不再挤在一条细圆环上重叠！）
    var posX = Object.create(null);
    var posY = Object.create(null);
    var rootAngle = Object.create(null);
    var goldenAngle = Math.PI * (3 - Math.sqrt(5));

    if (rootCount <= 8) {
      var ringR = rootCount <= 1 ? 0 : idealDist * (1.8 + rootCount * 0.22);
      roots.forEach(function (r, i) {
        var theta = (2 * Math.PI * i) / rootCount;
        rootAngle[r.id] = theta;
        posX[r.id] = ringR * Math.cos(theta);
        posY[r.id] = ringR * Math.sin(theta);
      });
    } else {
      // 多章节（如 20~50 章）采用向日葵螺旋均匀铺开，章与章初始间距充足
      var clusterSpacing = idealDist * 2.55;
      roots.forEach(function (r, i) {
        var rr = clusterSpacing * Math.sqrt(i + 0.6);
        var theta = i * goldenAngle;
        rootAngle[r.id] = theta;
        posX[r.id] = rr * Math.cos(theta);
        posY[r.id] = rr * Math.sin(theta);
      });
    }

    // BFS 放置子节点：围绕各自父节点呈星团展开
    var queue = roots.map(function (r) { return [r.id, rootAngle[r.id] || 0, 0]; });
    while (queue.length > 0) {
      var item = queue.shift();
      var pid = item[0], baseAngle = item[1], depth = item[2];
      var px = posX[pid] || 0, py = posY[pid] || 0;
      var kids = childrenByParent[String(pid)] || [];
      var distFromParent = idealDist * (depth === 0 ? 0.92 : 0.72);
      for (var k = 0; k < kids.length; k++) {
        var child = kids[k];
        var a = depth === 0
          ? (baseAngle + (2 * Math.PI * k) / Math.max(1, kids.length))
          : (baseAngle + ((k - (kids.length - 1) / 2) * 0.58));
        posX[child.id] = px + distFromParent * Math.cos(a);
        posY[child.id] = py + distFromParent * Math.sin(a);
        queue.push([child.id, a, depth + 1]);
      }
    }

    var bodies = specs.map(function (s, i) {
      var fallbackR = idealDist * Math.sqrt(i + 1) * 0.7;
      var x = posX[s.id] !== undefined ? posX[s.id] : (fallbackR * Math.cos(i * goldenAngle));
      var y = posY[s.id] !== undefined ? posY[s.id] : (fallbackR * Math.sin(i * goldenAngle));
      return {
        id: s.id,
        depth: s.depth,
        degree: s.degree,
        radius: s.radius,
        clusterId: s.clusterId,
        x: x,
        y: y,
        vx: 0,
        vy: 0,
        pinned: false
      };
    });

    var indexById = Object.create(null);
    bodies.forEach(function (b, idx) { indexById[b.id] = idx; });

    var edges = [];
    springEdges.forEach(function (e) {
      var a = indexById[e.u];
      var b = indexById[e.v];
      if (a === undefined || b === undefined || a === b) return;
      var sameCluster = bodies[a].clusterId === bodies[b].clusterId;
      edges.push({
        a: a,
        b: b,
        restLen: e.isHierarchy ? (idealDist * 0.85) : (sameCluster ? idealDist * 1.35 : idealDist * 2.4),
        strength: e.isHierarchy ? 0.16 : (sameCluster ? 0.05 : 0.025) * clamp(e.weight || 1, 0.4, 1.5)
      });
    });

    var sim = {
      bodies: bodies,
      indexById: indexById,
      edges: edges,
      idealDist: idealDist,
      worldBound: worldBound,
      complexity: complexity,
      alpha: 1.0,
      alphaMin: 0.008,
      alphaDecay: 0.965,
      velocityDecay: 0.78,
      centerForce: DEFAULT_SETTINGS.centerForce,
      repelForce: DEFAULT_SETTINGS.repelForce,
      linkForce: DEFAULT_SETTINGS.linkForce,
      linkDistance: DEFAULT_SETTINGS.linkDistance
    };

    function bodyOf(id) {
      var idx = indexById[id];
      return idx !== undefined ? bodies[idx] : null;
    }

    function applyRepulsion(bi, bj, repulsionStrength, collisionPad) {
      var dx = bi.x - bj.x;
      var dy = bi.y - bj.y;
      var distSq = dx * dx + dy * dy;
      if (distSq < 1) {
        var ang = (((bi.id * 31 + bj.id * 17) % 360) * Math.PI) / 180;
        dx = Math.cos(ang);
        dy = Math.sin(ang);
        distSq = 1;
      }
      var dist = Math.sqrt(distSq);
      var crossCluster = bi.clusterId !== bj.clusterId;
      // 章与章之间施加更强排斥力与更宽分离间距，确保每个章节簇独立成团不糊在一起
      var clusterMul = crossCluster ? 2.65 : 1.0;
      var pad = crossCluster ? (collisionPad * 2.35) : collisionPad;
      var minDist = bi.radius + bj.radius + pad;
      var force = ((repulsionStrength * clusterMul) / (distSq + 64)) * sim.alpha;
      if (dist < minDist) force += (minDist - dist) * (crossCluster ? 0.55 : 0.40);
      var fx = (dx / dist) * force;
      var fy = (dy / dist) * force;
      if (!bi.pinned) { bi.vx += fx; bi.vy += fy; }
      if (!bj.pinned) { bj.vx -= fx; bj.vy -= fy; }
    }

    sim.bodyOf = bodyOf;

    sim.reheat = function (targetAlpha) {
      var t = clamp(targetAlpha || 0.48, 0.05, 1.0);
      if (sim.alpha < t) sim.alpha = t;
    };

    sim.updateForces = function (s, reheatAlpha) {
      var changed = s.centerForce !== sim.centerForce ||
        s.repelForce !== sim.repelForce ||
        s.linkForce !== sim.linkForce ||
        s.linkDistance !== sim.linkDistance;
      sim.centerForce = s.centerForce;
      sim.repelForce = s.repelForce;
      sim.linkForce = s.linkForce;
      sim.linkDistance = s.linkDistance;
      if (changed) sim.reheat(reheatAlpha || 0.35);
    };

    sim.pinNode = function (id, wx, wy) {
      var b = bodyOf(id);
      if (!b) return;
      b.pinned = true;
      b.x = clamp(wx, -worldBound, worldBound);
      b.y = clamp(wy, -worldBound, worldBound);
      b.vx = 0;
      b.vy = 0;
      sim.reheat(0.42);
    };

    sim.unpinNode = function (id, rvx, rvy) {
      var b = bodyOf(id);
      if (!b) return;
      b.pinned = false;
      b.vx = clamp(rvx || 0, -45, 45);
      b.vy = clamp(rvy || 0, -45, 45);
      sim.reheat(0.32);
    };

    sim.applyPanImpulse = function (worldDx, worldDy) {
      if (Math.hypot(worldDx, worldDy) < 0.05) return;
      for (var i = 0; i < bodies.length; i++) {
        var b = bodies[i];
        if (b.pinned) continue;
        var dw = b.depth === 0 ? 0.55 : (b.depth === 1 ? 0.85 : 1.15);
        var f = 0.042 * dw;
        b.vx += clamp(-worldDx * f, -12, 12);
        b.vy += clamp(-worldDy * f, -12, 12);
      }
      sim.reheat(0.16);
    };

    sim.applyZoomImpulse = function (wcx, wcy, ratio) {
      var delta = clamp(ratio - 1, -0.25, 0.25);
      if (Math.abs(delta) < 0.002) return;
      var k = delta * 0.032;
      for (var i = 0; i < bodies.length; i++) {
        var b = bodies[i];
        if (b.pinned) continue;
        b.vx += clamp((b.x - wcx) * k, -10, 10);
        b.vy += clamp((b.y - wcy) * k, -10, 10);
      }
      sim.reheat(0.15);
    };

    sim.resetForGrowthAnimation = function (parentById) {
      for (var i = 0; i < bodies.length; i++) {
        var b = bodies[i];
        b.vx = 0;
        b.vy = 0;
        if (b.pinned) continue;
        var pid = parentById[b.id];
        if (pid == null) continue;
        var parent = bodyOf(pid);
        if (!parent) continue;
        var angle = (((b.id * 37) % 360) * Math.PI) / 180;
        b.x = clamp(parent.x + 14 * Math.cos(angle), -worldBound, worldBound);
        b.y = clamp(parent.y + 14 * Math.sin(angle), -worldBound, worldBound);
      }
      sim.alpha = 0.95;
    };

    sim.step = function () {
      var count = bodies.length;
      if (count <= 1 || sim.alpha < sim.alphaMin) return false;

      var repelScale = clamp(sim.repelForce / 10.0, 0.1, 2.5);
      var linkScale = clamp(sim.linkForce, 0.1, 2.5);
      var distScale = clamp(sim.linkDistance / 250.0, 0.32, 2.2);
      var centerScale = clamp(sim.centerForce / 0.52, 0.0, 2.2);

      var repulsionStrength = idealDist * idealDist * 0.95 * repelScale;
      var collisionPad = 24.0;

      // 1. Repulsion (spatial hash grid for > 100 nodes)
      if (count <= 100) {
        for (var i = 0; i < count; i++) {
          for (var j = i + 1; j < count; j++) {
            applyRepulsion(bodies[i], bodies[j], repulsionStrength, collisionPad);
          }
        }
      } else {
        var cellSize = idealDist * 2.8;
        var grid = new Map();
        for (var g = 0; g < count; g++) {
          var cx = Math.floor(bodies[g].x / cellSize);
          var cy = Math.floor(bodies[g].y / cellSize);
          var key = cx + ',' + cy;
          var bucket = grid.get(key);
          if (!bucket) { bucket = []; grid.set(key, bucket); }
          bucket.push(g);
        }
        for (var m = 0; m < count; m++) {
          var bm = bodies[m];
          var mcx = Math.floor(bm.x / cellSize);
          var mcy = Math.floor(bm.y / cellSize);
          for (var dxC = -1; dxC <= 1; dxC++) {
            for (var dyC = -1; dyC <= 1; dyC++) {
              var bkt = grid.get((mcx + dxC) + ',' + (mcy + dyC));
              if (!bkt) continue;
              for (var q = 0; q < bkt.length; q++) {
                var j2 = bkt[q];
                if (j2 > m) applyRepulsion(bm, bodies[j2], repulsionStrength, collisionPad);
              }
            }
          }
        }
      }

      // 2. Spring edges
      for (var eIdx = 0; eIdx < edges.length; eIdx++) {
        var e = edges[eIdx];
        var a = bodies[e.a];
        var b2 = bodies[e.b];
        var dx = b2.x - a.x;
        var dy = b2.y - a.y;
        var dist = Math.hypot(dx, dy);
        if (dist < 0.5) { dx = 0.5; dy = 0.25; dist = 0.56; }
        var targetRest = e.restLen * distScale;
        var force = (dist - targetRest) * e.strength * linkScale * sim.alpha;
        var fx = (dx / dist) * force;
        var fy = (dy / dist) * force;
        if (!a.pinned) { a.vx += fx; a.vy += fy; }
        if (!b2.pinned) { b2.vx -= fx; b2.vy -= fy; }
      }

      // 3. Center gravity (gently weaker on huge graphs so clusters stay airy)
      var gravity = (0.016 / Math.sqrt(sim.complexity)) * centerScale * sim.alpha;
      for (var u = 0; u < count; u++) {
        var bu = bodies[u];
        if (bu.pinned) { bu.vx = 0; bu.vy = 0; continue; }
        bu.vx -= bu.x * gravity;
        bu.vy -= bu.y * gravity;
        bu.vx *= sim.velocityDecay;
        bu.vy *= sim.velocityDecay;
        var spd = Math.hypot(bu.vx, bu.vy);
        if (spd > 64) {
          bu.vx = (bu.vx / spd) * 64;
          bu.vy = (bu.vy / spd) * 64;
        }
        bu.x = clamp(bu.x + bu.vx, -worldBound, worldBound);
        bu.y = clamp(bu.y + bu.vy, -worldBound, worldBound);
      }

      sim.alpha *= sim.alphaDecay;
      return sim.alpha >= sim.alphaMin;
    };

    sim.warmUp = function (steps) {
      sim.alpha = 1.0;
      for (var s = 0; s < steps; s++) {
        if (!sim.step()) break;
      }
    };

    return sim;
  }

  function createGraphView(container, opts) {
    var nodes = opts.nodes || [];
    var links = opts.links || [];
    var nodeById = Object.create(null);
    nodes.forEach(function (n) { nodeById[n.id] = n; });

    var depthMap = Object.create(null);
    var rootClusterMap = Object.create(null);
    var parentById = Object.create(null);
    nodes.forEach(function (n) {
      parentById[n.id] = n.parentId;
      var cur = n, d = 0, seen = new Set([cur.id]);
      while (cur.parentId != null && nodeById[cur.parentId]) {
        var p = nodeById[cur.parentId];
        if (seen.has(p.id)) break;
        seen.add(p.id);
        cur = p;
        d++;
      }
      depthMap[n.id] = d;
      rootClusterMap[n.id] = cur.id;
    });

    var allEdges = [];
    var dedup = new Set();
    links.forEach(function (l) {
      if (nodeById[l.fromNodeId] && nodeById[l.toNodeId] && l.fromNodeId !== l.toNodeId) {
        var k = l.fromNodeId < l.toNodeId ? (l.fromNodeId + ':' + l.toNodeId) : (l.toNodeId + ':' + l.fromNodeId);
        if (!dedup.has(k)) {
          dedup.add(k);
          allEdges.push({ u: l.fromNodeId, v: l.toNodeId, label: l.relationLabel || '', isHierarchy: false, weight: l.weight || 1 });
        }
      }
    });
    nodes.forEach(function (n) {
      if (n.parentId != null && nodeById[n.parentId] && n.parentId !== n.id) {
        var k = n.parentId < n.id ? (n.parentId + ':' + n.id) : (n.id + ':' + n.parentId);
        if (!dedup.has(k)) {
          dedup.add(k);
          allEdges.push({ u: n.parentId, v: n.id, label: '', isHierarchy: true, weight: 1.2 });
        }
      }
    });

    var degreeMap = Object.create(null);
    allEdges.forEach(function (e) {
      degreeMap[e.u] = (degreeMap[e.u] || 0) + 1;
      degreeMap[e.v] = (degreeMap[e.v] || 0) + 1;
    });

    var baseRadiusMap = Object.create(null);
    nodes.forEach(function (n) {
      var d = depthMap[n.id] || 0;
      var deg = degreeMap[n.id] || 0;
      baseRadiusMap[n.id] = d === 0 ? (11.5 + Math.min(deg, 8) * 0.85)
        : (d === 1 ? (7.5 + Math.min(deg, 6) * 0.65) : (5.2 + Math.min(deg, 5) * 0.45));
    });

    var growthOrderMap = Object.create(null);
    nodes.slice().sort(function (a, b) {
      return ((depthMap[a.id] || 0) - (depthMap[b.id] || 0)) ||
        ((rootClusterMap[a.id] || a.id) - (rootClusterMap[b.id] || b.id)) ||
        ((a.orderIndex || 0) - (b.orderIndex || 0)) || (a.id - b.id);
    }).forEach(function (n, idx) { growthOrderMap[n.id] = idx; });

    // 复杂大知识库默认参数自适配（未显式改动时自动更舒展）
    var rawSettings = opts.settings || {};
    var isLargeComplex = nodes.length > 150;
    var effectiveDefaults = Object.assign({}, DEFAULT_SETTINGS, isLargeComplex ? {
      repelForce: 14.0,
      linkDistance: 320.0,
      centerForce: 0.36
    } : {});
    var settings = clampSettings(Object.assign({}, effectiveDefaults, rawSettings, {
      // 如果宿主保存的是旧版 1.35 默认值，保持平滑兼容；若未传则默认 1.0
      nodeScale: rawSettings.nodeScale != null ? rawSettings.nodeScale : 1.0
    }));

    var colorMode = 'CHAPTER';
    var highlightSet = new Set(opts.highlightIds || []);
    var selectedId = opts.focusNodeId || null;
    var settingsOpen = false;
    var growthProgress = 1.0;

    var specs = nodes.map(function (n) {
      return {
        id: n.id,
        parentId: n.parentId,
        depth: depthMap[n.id] || 0,
        degree: degreeMap[n.id] || 0,
        radius: baseRadiusMap[n.id] || 6,
        clusterId: rootClusterMap[n.id] || n.id
      };
    });

    var sim = createSimulation(specs, allEdges);
    sim.updateForces(settings, 1.0);
    sim.warmUp(nodes.length > 150 ? 70 : 95);
    sim.reheat(0.14);

    container.innerHTML =
      '<div class="graph-wrap anim-tab">' +
        '<canvas class="graph-canvas"></canvas>' +
        '<div class="graph-top-controls">' +
          '<div class="graph-mode-group">' +
            '<button class="graph-mode-pill active" data-mode="CHAPTER">按章节簇</button>' +
            '<button class="graph-mode-pill" data-mode="MASTERY">按掌握度</button>' +
          '</div>' +
          '<div class="row-gap" style="gap:6px">' +
            '<button class="glass-icon-btn js-reset" title="居中复位">' + I.centerFocus(18) + '</button>' +
            '<button class="glass-icon-btn js-tune" title="图谱调节">' + I.tune(18) + '</button>' +
          '</div>' +
        '</div>' +
        '<div id="graph-settings-slot"></div>' +
        '<div id="graph-legend-slot"></div>' +
        '<div id="graph-preview-slot"></div>' +
      '</div>';

    var wrap = container.querySelector('.graph-wrap');
    var canvas = container.querySelector('.graph-canvas');
    var ctx = canvas.getContext('2d');
    var settingsSlot = wrap.querySelector('#graph-settings-slot');
    var legendSlot = wrap.querySelector('#graph-legend-slot');
    var previewSlot = wrap.querySelector('#graph-preview-slot');
    var tuneBtn = wrap.querySelector('.js-tune');

    var destroyed = false;
    var rafId = 0;
    var lastTime = performance.now();

    function computeFitScale() {
      var w = wrap.clientWidth || 360;
      var h = wrap.clientHeight || 500;
      var maxAbsX = 120;
      var maxAbsY = 120;
      for (var i = 0; i < sim.bodies.length; i++) {
        var b = sim.bodies[i];
        var ax = Math.abs(b.x);
        var ay = Math.abs(b.y);
        if (ax > maxAbsX) maxAbsX = ax;
        if (ay > maxAbsY) maxAbsY = ay;
      }
      var sx = (w * 0.43) / maxAbsX;
      var sy = (h * 0.40) / maxAbsY;
      return clamp(Math.min(sx, sy), 0.06, 0.95);
    }

    function resize() {
      var dpr = window.devicePixelRatio || 1;
      var w = wrap.clientWidth || 360;
      var h = wrap.clientHeight || 500;
      canvas.width = Math.round(w * dpr);
      canvas.height = Math.round(h * dpr);
      canvas.style.width = w + 'px';
      canvas.style.height = h + 'px';
      ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
    }

    resize();
    var scale = computeFitScale();
    var panX = 0;
    var panY = 0;
    var panVelX = 0;
    var panVelY = 0;

    if (opts.focusNodeId) {
      var fb = sim.bodyOf(opts.focusNodeId);
      if (fb) {
        scale = 1.1;
        panX = -fb.x * scale;
        panY = -fb.y * scale;
      }
    }
    window.addEventListener('resize', resize);

    function getNeighborSet() {
      if (selectedId == null) return null;
      var set = new Set([selectedId]);
      for (var i = 0; i < allEdges.length; i++) {
        var e = allEdges[i];
        if (e.u === selectedId) set.add(e.v);
        if (e.v === selectedId) set.add(e.u);
      }
      return set;
    }

    // 稳定密度标签布局（所有节点常驻，仅标签随缩放与密度筛选，12% 缩放滞回）
    var stableVisibleLabels = Object.create(null);
    var lastKnownFormatted = Object.create(null);
    var labelAlphas = Object.create(null);
    var lastLabelEvalScale = -1;
    var lastLabelEvalSig = '';
    var labelLayoutVersion = 0;

    function evaluateStableLabels(neighbors) {
      var sig = String(selectedId) + '|' + settings.nodeScale.toFixed(2) + '|' + labelLayoutVersion;
      var scaleChanged = lastLabelEvalScale <= 0 || Math.abs(scale - lastLabelEvalScale) / lastLabelEvalScale >= 0.12;
      if (!scaleChanged && sig === lastLabelEvalSig) return;

      lastLabelEvalScale = scale;
      lastLabelEvalSig = sig;

      var specsList = [];
      for (var i = 0; i < sim.bodies.length; i++) {
        var b = sim.bodies[i];
        var nd = nodeById[b.id];
        if (!nd) continue;
        var isPinnedVis = b.id === selectedId || highlightSet.has(b.id) || (neighbors && neighbors.has(b.id));
        // 缩小鸟瞰时仅评估根节点与焦点邻接的标签，放大后逐步纳入子节点标签（节点本身始终常驻显示）
        if (!isPinnedVis && b.depth >= 1 && scale < 0.42) continue;
        if (!isPinnedVis && b.depth >= 2 && scale < 0.78) continue;

        var priority = (b.id === selectedId ? 1000 : 0) +
          (highlightSet.has(b.id) ? 700 : 0) +
          (neighbors && neighbors.has(b.id) ? 500 : 0) +
          (b.depth === 0 ? 350 : (b.depth === 1 ? 180 : 60)) +
          b.degree * 8;
        specsList.push({
          id: b.id,
          rawTitle: nd.title,
          worldX: b.x,
          worldY: b.y,
          worldRadius: baseRadiusMap[b.id] || b.radius,
          depth: b.depth,
          degree: b.degree,
          priority: priority,
          isPinnedVisible: Boolean(isPinnedVis)
        });
      }

      specsList.sort(function (a, b) {
        return (b.priority - a.priority) || (a.depth - b.depth) || (b.degree - a.degree) || (a.id - b.id);
      });

      var cellW = 160;
      var cellH = 110;
      var maxNonFocus = scale < 0.55 ? 2 : (scale < 0.95 ? 3 : (scale < 1.35 ? 5 : 8));
      var crowdBoost = (specsList.length > 80 && scale < 0.85) ? 1.35 : 1.0;
      var padX = 8 * crowdBoost;
      var padY = 6 * crowdBoost;
      var labelH = 16;

      var nextVisible = Object.create(null);
      var kept = [];
      var cellCounts = Object.create(null);

      for (var k = 0; k < specsList.length; k++) {
        var sp = specsList[k];
        var sx = sp.worldX * scale;
        var sy = sp.worldY * scale;
        var screenR = Math.max(3.5, sp.worldRadius * settings.nodeScale * Math.max(scale, 0.35));
        var top = sy + screenR + 5;
        var bottom = top + labelH;
        var cellKey = Math.floor(sx / cellW) + ',' + Math.floor(sy / cellH);
        var isFocus = sp.isPinnedVisible || sp.depth === 0;
        var prefLen = sp.isPinnedVisible ? 18 : (scale >= 1.25 ? 16 : (scale >= 0.8 ? 11 : 8));
        var lengths = [prefLen];
        var shorter = Math.max(5, Math.floor(prefLen * 0.65));
        if (shorter !== prefLen) lengths.push(shorter);

        var firstFmt = null;
        var accepted = false;
        for (var li = 0; li < lengths.length; li++) {
          var fmt = formatLabel(sp.rawTitle, lengths[li]);
          if (!firstFmt) firstFmt = fmt;
          ctx.font = (isFocus ? '600 12px' : '400 11px') + ' -apple-system, sans-serif';
          var w = ctx.measureText(fmt.fullText).width + 10;
          var left = sx - w * 0.5;
          var right = sx + w * 0.5;
          var overlaps = false;
          for (var r = 0; r < kept.length; r++) {
            var kr = kept[r];
            if (left < kr[2] + padX && right + padX > kr[0] && top < kr[3] + padY && bottom + padY > kr[1]) {
              overlaps = true;
              break;
            }
          }
          var budgetOk = isFocus || ((cellCounts[cellKey] || 0) < maxNonFocus);
          if (!overlaps && budgetOk) {
            kept.push([left, top, right, bottom]);
            nextVisible[sp.id] = fmt;
            lastKnownFormatted[sp.id] = fmt;
            if (!isFocus) cellCounts[cellKey] = (cellCounts[cellKey] || 0) + 1;
            accepted = true;
            break;
          }
        }
        if (!accepted && sp.isPinnedVisible && firstFmt) {
          nextVisible[sp.id] = firstFmt;
          lastKnownFormatted[sp.id] = firstFmt;
        }
      }
      stableVisibleLabels = nextVisible;
    }

    function renderLegendAndPreview() {
      if (colorMode === 'MASTERY' && selectedId == null) {
        legendSlot.innerHTML =
          '<div class="graph-legend">' +
            '<span class="legend-item"><span class="legend-dot" style="background:var(--shua-ok)"></span>已掌握</span>' +
            '<span class="legend-item"><span class="legend-dot" style="background:var(--shua-amber)"></span>巩固中</span>' +
            '<span class="legend-item"><span class="legend-dot" style="background:var(--shua-danger)"></span>薄弱</span>' +
            '<span class="legend-item"><span class="legend-dot" style="background:var(--shua-outline)"></span>未测</span>' +
          '</div>';
      } else {
        legendSlot.innerHTML = '';
      }

      var sel = selectedId != null ? nodeById[selectedId] : null;
      if (!sel) {
        previewSlot.innerHTML = '';
        return;
      }
      var masteryHtml = '';
      if (sel.masteryTotal > 0) {
        var pct = Math.round((sel.masteryCorrect * 100) / sel.masteryTotal);
        var cls = pct >= 75 ? 'chip-ok' : (pct >= 50 ? 'chip-amber' : 'chip-danger');
        masteryHtml = '<span class="chip ' + cls + '">掌握 ' + pct + '%</span>';
      }
      var excerpt = (sel.summary && sel.summary.trim()) ? sel.summary : (sel.contentMarkdown || '').slice(0, 100);
      previewSlot.innerHTML =
        '<div class="graph-preview-card">' +
          '<div class="row-gap" style="justify-content:space-between;flex-wrap:nowrap">' +
            '<div style="font-weight:600;font-size:15.5px;flex:1;min-width:0;white-space:nowrap;overflow:hidden;text-overflow:ellipsis">' + esc(sel.title) + '</div>' +
            masteryHtml +
            '<button class="glass-icon-btn js-close-preview" style="width:28px;height:28px">' + I.close(16) + '</button>' +
          '</div>' +
          (excerpt ? '<div style="font-size:12.5px;color:var(--shua-text-secondary);margin:6px 0 10px;display:-webkit-box;-webkit-line-clamp:2;-webkit-box-orient:vertical;overflow:hidden">' + esc(excerpt) + '</div>' : '<div style="height:8px"></div>') +
          '<div class="row-gap">' +
            '<button class="btn btn-outline btn-sm js-prev-prac" style="flex:1">以此出题</button>' +
            '<button class="btn btn-primary btn-sm js-prev-open" style="flex:1">查看节点</button>' +
          '</div>' +
        '</div>';

      previewSlot.querySelector('.js-close-preview').addEventListener('click', function () {
        selectedId = null;
        renderLegendAndPreview();
      });
      previewSlot.querySelector('.js-prev-open').addEventListener('click', function () {
        if (typeof opts.onOpenNode === 'function') opts.onOpenNode(sel);
      });
      previewSlot.querySelector('.js-prev-prac').addEventListener('click', function () {
        if (typeof opts.onPracticeNode === 'function') opts.onPracticeNode(sel);
      });
    }

    function renderSettingsPanel() {
      tuneBtn.classList.toggle('active', settingsOpen);
      if (!settingsOpen) {
        settingsSlot.innerHTML = '';
        return;
      }
      function sliderHtml(key, label, min, max, step, digits) {
        var v = settings[key];
        var txt = digits === 0 ? String(Math.round(v)) : v.toFixed(digits);
        return (
          '<div class="gs-slider-row">' +
            '<div class="gs-slider-head"><span>' + label + '</span><span class="mono gs-slider-val" id="gsv-' + key + '">' + txt + '</span></div>' +
            '<input type="range" data-key="' + key + '" data-digits="' + digits + '" min="' + min + '" max="' + max + '" step="' + step + '" value="' + v + '" />' +
          '</div>'
        );
      }
      settingsSlot.innerHTML =
        '<div class="graph-settings-panel">' +
          '<div class="gs-head">' +
            '<span class="serif-title" style="font-size:14px;font-weight:600;flex:1">图谱调节</span>' +
            '<button class="btn btn-ghost btn-sm js-gs-reset" style="color:var(--shua-primary);padding:2px 6px">重置默认</button>' +
            '<button class="glass-icon-btn js-gs-close" style="width:26px;height:26px">' + I.close(15) + '</button>' +
          '</div>' +
          '<div class="gs-sec-head">' + I.expandMore(15) + '<span>外观</span></div>' +
          '<div class="row-gap" style="justify-content:space-between;margin-bottom:6px;font-size:12px">' +
            '<span style="color:var(--shua-text-secondary)">箭头</span>' +
            '<input type="checkbox" id="gs-arrows" ' + (settings.showArrows ? 'checked' : '') + ' style="accent-color:var(--shua-primary);width:17px;height:17px" />' +
          '</div>' +
          sliderHtml('textAlpha', '文本透明度', 0, 1, 0.05, 2) +
          sliderHtml('nodeScale', '节点大小', 0.5, 2.2, 0.05, 2) +
          sliderHtml('linkThickness', '连线粗细', 0.5, 3.0, 0.05, 2) +
          '<button class="btn btn-outline btn-sm js-gs-play" style="width:100%;margin:4px 0 8px">' + I.play(15) + '<span>播放动画</span></button>' +
          '<div style="height:1px;background:var(--shua-border);margin:4px 0"></div>' +
          '<div class="gs-sec-head">' + I.expandMore(15) + '<span>力度</span></div>' +
          sliderHtml('centerForce', '图谱向心力', 0, 1.0, 0.02, 2) +
          sliderHtml('repelForce', '节点间的排斥力', 1, 20, 0.5, 1) +
          sliderHtml('linkForce', '相连节点间的吸引力', 0.1, 2.0, 0.05, 2) +
          sliderHtml('linkDistance', '连线长度', 80, 500, 10, 0) +
        '</div>';

      settingsSlot.querySelector('.js-gs-close').addEventListener('click', function () {
        settingsOpen = false;
        renderSettingsPanel();
      });
      settingsSlot.querySelector('.js-gs-reset').addEventListener('click', function () {
        window.ShuaBridge.haptic('tick');
        settings = clampSettings(effectiveDefaults);
        sim.updateForces(settings, 0.35);
        window.ShuaBridge.call('knowledge.setGraphSettings', settings).catch(function () {});
        renderSettingsPanel();
      });
      settingsSlot.querySelector('.js-gs-play').addEventListener('click', function () {
        window.ShuaBridge.haptic('tick');
        sim.resetForGrowthAnimation(parentById);
        growthProgress = 0;
      });
      settingsSlot.querySelector('#gs-arrows').addEventListener('change', function (ev) {
        window.ShuaBridge.haptic('tick');
        settings.showArrows = ev.target.checked;
        window.ShuaBridge.call('knowledge.setGraphSettings', settings).catch(function () {});
      });
      settingsSlot.querySelectorAll('input[type="range"]').forEach(function (inp) {
        inp.addEventListener('input', function () {
          var k = inp.dataset.key;
          var d = Number(inp.dataset.digits);
          settings[k] = Number(inp.value);
          var valEl = settingsSlot.querySelector('#gsv-' + k);
          if (valEl) valEl.textContent = d === 0 ? String(Math.round(settings[k])) : settings[k].toFixed(d);
          sim.updateForces(settings, 0.35);
        });
        inp.addEventListener('change', function () {
          window.ShuaBridge.call('knowledge.setGraphSettings', settings).catch(function () {});
        });
      });
    }

    wrap.querySelectorAll('.graph-mode-pill').forEach(function (btn) {
      btn.addEventListener('click', function () {
        window.ShuaBridge.haptic('tick');
        colorMode = btn.dataset.mode;
        wrap.querySelectorAll('.graph-mode-pill').forEach(function (x) {
          x.classList.toggle('active', x.dataset.mode === colorMode);
        });
        renderLegendAndPreview();
      });
    });

    wrap.querySelector('.js-reset').addEventListener('click', function () {
      window.ShuaBridge.haptic('tick');
      scale = computeFitScale();
      panX = 0;
      panY = 0;
      panVelX = 0;
      panVelY = 0;
      sim.reheat(0.18);
    });

    tuneBtn.addEventListener('click', function () {
      window.ShuaBridge.haptic('tick');
      settingsOpen = !settingsOpen;
      renderSettingsPanel();
    });

    renderLegendAndPreview();

    // 手势状态机：使用原生 Touch Events (ev.touches) + 桌面 Mouse/Wheel 兜底，避免 WebView PointerCapture 丢事件/卡死
    var hitNodeId = null;
    var lastScreen = null;
    var downWorld = null;
    var movedDist = 0;
    var isMultiTouch = false;
    var longPressActivated = false;
    var draggingNodeId = null;
    var longPressTimer = null;
    var lastPanDx = 0, lastPanDy = 0;
    var lastNodeWorldDx = 0, lastNodeWorldDy = 0;
    var prevPinchDist = 0;
    var prevCentroid = null;
    var lastTouchAt = 0;
    var mouseDown = false;

    function clearLongPress() {
      if (longPressTimer) { clearTimeout(longPressTimer); longPressTimer = null; }
    }

    function clientToCanvas(cx, cy) {
      var r = canvas.getBoundingClientRect();
      return { x: cx - r.left, y: cy - r.top };
    }

    function screenToWorld(sx, sy) {
      var w = wrap.clientWidth || 360;
      var h = wrap.clientHeight || 500;
      return { x: (sx - w * 0.5 - panX) / scale, y: (sy - h * 0.5 - panY) / scale };
    }

    function worldToScreen(wx, wy) {
      var w = wrap.clientWidth || 360;
      var h = wrap.clientHeight || 500;
      return { x: w * 0.5 + panX + wx * scale, y: h * 0.5 + panY + wy * scale };
    }

    function nodeScreenRadius(b) {
      var baseR = baseRadiusMap[b.id] || b.radius;
      return clamp(baseR * settings.nodeScale * clamp(scale, 0.38, 1.5), 3.5, 26);
    }

    function hitTestNode(sx, sy) {
      var bestId = null;
      var bestDist = Infinity;
      for (var i = 0; i < sim.bodies.length; i++) {
        var b = sim.bodies[i];
        var sp = worldToScreen(b.x, b.y);
        var r = nodeScreenRadius(b);
        var hitR = Math.max(18, r + 8);
        var d = Math.hypot(sx - sp.x, sy - sp.y);
        if (d <= hitR && d < bestDist) {
          bestDist = d;
          bestId = b.id;
        }
      }
      return bestId;
    }

    function applyZoomAt(sx, sy, zoomChange, panDx, panDy) {
      var oldS = scale;
      var newS = clamp(oldS * zoomChange, 0.05, 3.6);
      var factor = newS / oldS;
      var w = wrap.clientWidth || 360;
      var h = wrap.clientHeight || 500;
      var cx = sx - w * 0.5;
      var cy = sy - h * 0.5;
      panX = (panX + (panDx || 0)) * factor + cx * (1 - factor);
      panY = (panY + (panDy || 0)) * factor + cy * (1 - factor);
      scale = newS;
      var worldC = { x: (cx - panX) / oldS, y: (cy - panY) / oldS };
      sim.applyZoomImpulse(worldC.x, worldC.y, factor);
    }

    function startSingle(pt) {
      longPressActivated = false;
      draggingNodeId = null;
      movedDist = 0;
      lastPanDx = 0;
      lastPanDy = 0;
      lastScreen = pt;
      downWorld = screenToWorld(pt.x, pt.y);
      hitNodeId = hitTestNode(pt.x, pt.y);

      if (hitNodeId != null) {
        var targetHit = hitNodeId;
        longPressTimer = setTimeout(function () {
          if (!isMultiTouch && !longPressActivated && movedDist <= 10) {
            longPressActivated = true;
            draggingNodeId = targetHit;
            window.ShuaBridge.haptic('tick');
            sim.pinNode(targetHit, downWorld.x, downWorld.y);
            lastNodeWorldDx = 0;
            lastNodeWorldDy = 0;
          }
        }, 260);
      }
    }

    function moveSingle(pt) {
      if (!lastScreen) { lastScreen = pt; return; }
      var dx = pt.x - lastScreen.x;
      var dy = pt.y - lastScreen.y;
      movedDist += Math.hypot(dx, dy);
      lastScreen = pt;

      if (movedDist > 6) {
        if (draggingNodeId != null) {
          var wp = screenToWorld(pt.x, pt.y);
          sim.pinNode(draggingNodeId, wp.x, wp.y);
          lastNodeWorldDx = dx / scale;
          lastNodeWorldDy = dy / scale;
        } else {
          clearLongPress();
          panX += dx;
          panY += dy;
          lastPanDx = dx;
          lastPanDy = dy;
          var s = Math.max(0.15, scale);
          sim.applyPanImpulse(dx / s, dy / s);
        }
      }
    }

    function endSingle() {
      clearLongPress();
      if (!isMultiTouch && !longPressActivated && movedDist <= 10) {
        if (hitNodeId != null) {
          window.ShuaBridge.haptic('tick');
          selectedId = (selectedId === hitNodeId) ? null : hitNodeId;
          sim.reheat(0.12);
        } else {
          selectedId = null;
        }
        renderLegendAndPreview();
      } else if (draggingNodeId != null) {
        sim.unpinNode(draggingNodeId, lastNodeWorldDx * 0.45, lastNodeWorldDy * 0.45);
        window.ShuaBridge.haptic('tick');
        labelLayoutVersion++;
      } else if (!isMultiTouch && Math.hypot(lastPanDx, lastPanDy) > 2.5) {
        panVelX = lastPanDx * 0.85;
        panVelY = lastPanDy * 0.85;
      }
      draggingNodeId = null;
      hitNodeId = null;
      lastScreen = null;
    }

    canvas.addEventListener('touchstart', function (ev) {
      lastTouchAt = Date.now();
      ev.preventDefault();
      panVelX = 0;
      panVelY = 0;
      clearLongPress();

      if (ev.touches.length === 1) {
        isMultiTouch = false;
        startSingle(clientToCanvas(ev.touches[0].clientX, ev.touches[0].clientY));
      } else if (ev.touches.length >= 2) {
        if (draggingNodeId != null) {
          sim.unpinNode(draggingNodeId, 0, 0);
          draggingNodeId = null;
          labelLayoutVersion++;
        }
        isMultiTouch = true;
        longPressActivated = false;
        var p0 = clientToCanvas(ev.touches[0].clientX, ev.touches[0].clientY);
        var p1 = clientToCanvas(ev.touches[1].clientX, ev.touches[1].clientY);
        prevPinchDist = Math.hypot(p1.x - p0.x, p1.y - p0.y) || 1;
        prevCentroid = { x: (p0.x + p1.x) * 0.5, y: (p0.y + p1.y) * 0.5 };
      }
    }, { passive: false });

    canvas.addEventListener('touchmove', function (ev) {
      lastTouchAt = Date.now();
      ev.preventDefault();
      if (ev.touches.length >= 2) {
        isMultiTouch = true;
        clearLongPress();
        var p0 = clientToCanvas(ev.touches[0].clientX, ev.touches[0].clientY);
        var p1 = clientToCanvas(ev.touches[1].clientX, ev.touches[1].clientY);
        var dist = Math.hypot(p1.x - p0.x, p1.y - p0.y) || 1;
        var centroid = { x: (p0.x + p1.x) * 0.5, y: (p0.y + p1.y) * 0.5 };
        if (prevPinchDist > 0 && prevCentroid) {
          applyZoomAt(centroid.x, centroid.y, dist / Math.max(1, prevPinchDist), centroid.x - prevCentroid.x, centroid.y - prevCentroid.y);
        }
        prevPinchDist = dist;
        prevCentroid = centroid;
      } else if (ev.touches.length === 1 && !isMultiTouch) {
        moveSingle(clientToCanvas(ev.touches[0].clientX, ev.touches[0].clientY));
      }
    }, { passive: false });

    function onTouchFinish(ev) {
      lastTouchAt = Date.now();
      ev.preventDefault();
      if (ev.touches.length === 0) {
        endSingle();
        isMultiTouch = false;
        prevPinchDist = 0;
        prevCentroid = null;
      } else if (ev.touches.length === 1) {
        lastScreen = clientToCanvas(ev.touches[0].clientX, ev.touches[0].clientY);
        prevPinchDist = 0;
        prevCentroid = null;
      }
    }

    canvas.addEventListener('touchend', onTouchFinish, { passive: false });
    canvas.addEventListener('touchcancel', onTouchFinish, { passive: false });

    // Desktop mouse + wheel fallback
    canvas.addEventListener('mousedown', function (ev) {
      if (Date.now() - lastTouchAt < 600) return;
      mouseDown = true;
      isMultiTouch = false;
      panVelX = 0;
      panVelY = 0;
      startSingle(clientToCanvas(ev.clientX, ev.clientY));
    });
    window.addEventListener('mousemove', function (ev) {
      if (!mouseDown || Date.now() - lastTouchAt < 600) return;
      moveSingle(clientToCanvas(ev.clientX, ev.clientY));
    });
    window.addEventListener('mouseup', function () {
      if (!mouseDown) return;
      mouseDown = false;
      endSingle();
    });
    canvas.addEventListener('wheel', function (ev) {
      ev.preventDefault();
      var pt = clientToCanvas(ev.clientX, ev.clientY);
      var zoomChange = ev.deltaY < 0 ? 1.12 : 0.89;
      applyZoomAt(pt.x, pt.y, zoomChange, 0, 0);
    }, { passive: false });

    function drawArrowHead(tipX, tipY, ux, uy, len, halfW, color) {
      var backX = tipX - ux * len;
      var backY = tipY - uy * len;
      var px = -uy * halfW;
      var py = ux * halfW;
      ctx.beginPath();
      ctx.moveTo(tipX, tipY);
      ctx.lineTo(backX + px, backY + py);
      ctx.lineTo(backX - px, backY - py);
      ctx.closePath();
      ctx.fillStyle = color;
      ctx.fill();
    }

    function draw(now) {
      if (destroyed) return;
      var dtMs = clamp(now - lastTime, 8, 48);
      lastTime = now;

      if (growthProgress < 1) {
        growthProgress = Math.min(1, growthProgress + dtMs / 1600);
      }

      if (Math.hypot(panVelX, panVelY) > 0.25) {
        panX += panVelX;
        panY += panVelY;
        panVelX *= 0.88;
        panVelY *= 0.88;
      } else {
        panVelX = 0;
        panVelY = 0;
      }

      sim.step();

      var w = wrap.clientWidth || 360;
      var h = wrap.clientHeight || 500;
      ctx.clearRect(0, 0, w, h);

      var cs = getComputedStyle(document.documentElement);
      var primary = cs.getPropertyValue('--shua-primary').trim() || '#d97757';
      var primaryDeep = cs.getPropertyValue('--shua-primary-deep').trim() || '#b85838';
      var textCol = cs.getPropertyValue('--shua-text').trim() || '#1c1b19';
      var outlineCol = cs.getPropertyValue('--shua-outline').trim() || '#90887b';
      var surfaceCol = cs.getPropertyValue('--shua-surface').trim() || '#fffdf8';
      var okCol = cs.getPropertyValue('--shua-ok').trim() || '#3f6b4a';
      var amberCol = cs.getPropertyValue('--shua-amber').trim() || '#c4842d';
      var dangerCol = cs.getPropertyValue('--shua-danger').trim() || '#b53333';

      // Warm-paper dot grid background
      var dotSpacing = clamp(42 * scale, 22, 72);
      var startX = (((w * 0.5 + panX) % dotSpacing) + dotSpacing) % dotSpacing;
      var startY = (((h * 0.5 + panY) % dotSpacing) + dotSpacing) % dotSpacing;
      ctx.fillStyle = 'rgba(144, 136, 123, 0.20)';
      for (var gx = startX; gx < w; gx += dotSpacing) {
        for (var gy = startY; gy < h; gy += dotSpacing) {
          ctx.beginPath();
          ctx.arc(gx, gy, 1.2, 0, Math.PI * 2);
          ctx.fill();
        }
      }

      var neighbors = getNeighborSet();
      evaluateStableLabels(neighbors);

      // 所有节点与连线常驻显示（仅视口裁剪，绝不按缩放隐藏节点）
      var growthQuota = growthProgress * Math.max(1, nodes.length);
      var cullPad = 90;
      var screenPos = Object.create(null);
      var radiusMap = Object.create(null);
      var visibleBodies = [];

      for (var i = 0; i < sim.bodies.length; i++) {
        var b = sim.bodies[i];
        var order = growthOrderMap[b.id] || 0;
        if (growthProgress < 1 && order > growthQuota) continue;
        var popScale = growthProgress < 1 ? (clamp(growthQuota - order, 0, 1) * 0.65 + 0.35) : 1;
        var r = nodeScreenRadius(b) * popScale;
        var sp = worldToScreen(b.x, b.y);
        screenPos[b.id] = sp;
        radiusMap[b.id] = r;
        if (sp.x >= -cullPad && sp.x <= w + cullPad && sp.y >= -cullPad && sp.y <= h + cullPad) {
          visibleBodies.push(b);
        }
      }

      // 1. Draw all edges in viewport
      var edgeScaleMul = clamp(scale, 0.6, 1.35);
      var arrowLen = 6.0 * clamp(settings.linkThickness, 0.75, 1.5);
      var arrowHalfW = arrowLen * 0.46;
      var focusEdgeLabels = [];

      for (var eIdx = 0; eIdx < allEdges.length; eIdx++) {
        var e = allEdges[eIdx];
        var su = screenPos[e.u];
        var sv = screenPos[e.v];
        if (!su || !sv) continue;
        var uIn = su.x >= -cullPad && su.x <= w + cullPad && su.y >= -cullPad && su.y <= h + cullPad;
        var vIn = sv.x >= -cullPad && sv.x <= w + cullPad && sv.y >= -cullPad && sv.y <= h + cullPad;
        if (!uIn && !vIn) continue;

        var isFocus = selectedId != null && (e.u === selectedId || e.v === selectedId);
        var dimmed = selectedId != null && !isFocus;
        ctx.strokeStyle = isFocus ? primary
          : (dimmed ? 'rgba(144,136,123,0.08)' : (e.isHierarchy ? 'rgba(144,136,123,0.28)' : 'rgba(196,132,45,0.38)'));
        ctx.lineWidth = (isFocus ? 2.2 : (e.isHierarchy ? 1.15 : 1.35)) * edgeScaleMul * settings.linkThickness;
        var targetR = (radiusMap[e.v] || 4) + 2.5;

        if (e.isHierarchy) {
          ctx.beginPath();
          ctx.moveTo(su.x, su.y);
          ctx.lineTo(sv.x, sv.y);
          ctx.stroke();
          if (settings.showArrows) {
            var dx = sv.x - su.x, dy = sv.y - su.y, d = Math.hypot(dx, dy);
            if (d > targetR + arrowLen) {
              drawArrowHead(sv.x - (dx / d) * targetR, sv.y - (dy / d) * targetR, dx / d, dy / d, arrowLen, arrowHalfW, ctx.strokeStyle);
            }
          }
        } else {
          var mx = (su.x + sv.x) * 0.5, my = (su.y + sv.y) * 0.5;
          var dx2 = sv.x - su.x, dy2 = sv.y - su.y;
          var cx2 = mx - dy2 * 0.08, cy2 = my + dx2 * 0.08;
          ctx.beginPath();
          ctx.moveTo(su.x, su.y);
          ctx.quadraticCurveTo(cx2, cy2, sv.x, sv.y);
          ctx.stroke();
          if (settings.showArrows) {
            var tx = sv.x - cx2, ty = sv.y - cy2, td = Math.hypot(tx, ty);
            if (td > 1 && Math.hypot(dx2, dy2) > targetR + arrowLen) {
              drawArrowHead(sv.x - (tx / td) * targetR, sv.y - (ty / td) * targetR, tx / td, ty / td, arrowLen, arrowHalfW, ctx.strokeStyle);
            }
          }
          if (isFocus && e.label && scale >= 0.45) {
            focusEdgeLabels.push({ x: (mx + cx2) * 0.5, y: (my + cy2) * 0.5, text: e.label });
          }
        }
      }

      // 2. Draw all nodes in viewport
      for (var ni = 0; ni < visibleBodies.length; ni++) {
        var nb = visibleBodies[ni];
        var nd = nodeById[nb.id];
        var nsp = screenPos[nb.id];
        var nr = radiusMap[nb.id] || 4;
        var isSel = nb.id === selectedId;
        var inFocus = selectedId == null || (neighbors && neighbors.has(nb.id));
        var isHl = highlightSet.has(nb.id);

        var fill;
        if (colorMode === 'MASTERY') {
          if (!nd || nd.masteryTotal === 0) fill = nb.depth === 0 ? primary : outlineCol;
          else {
            var acc = nd.masteryCorrect / nd.masteryTotal;
            fill = acc >= 0.75 ? okCol : (acc >= 0.5 ? amberCol : dangerCol);
          }
        } else {
          var cid = rootClusterMap[nb.id] || nb.id;
          fill = CLUSTER_PALETTE[Math.abs(cid) % CLUSTER_PALETTE.length];
        }

        ctx.save();
        ctx.globalAlpha = inFocus ? 1.0 : 0.16;
        if (isSel || isHl) {
          ctx.beginPath();
          ctx.arc(nsp.x, nsp.y, nr + 7, 0, Math.PI * 2);
          ctx.fillStyle = primary;
          ctx.globalAlpha = 0.22;
          ctx.fill();
          ctx.globalAlpha = 1.0;
        } else if (nb.depth === 0 && inFocus) {
          ctx.beginPath();
          ctx.arc(nsp.x, nsp.y, nr + 3.5, 0, Math.PI * 2);
          ctx.fillStyle = fill;
          ctx.globalAlpha = 0.14;
          ctx.fill();
          ctx.globalAlpha = 1.0;
        }

        ctx.beginPath();
        ctx.arc(nsp.x, nsp.y, nr, 0, Math.PI * 2);
        ctx.fillStyle = fill;
        ctx.fill();

        if (isSel || nb.depth === 0) {
          ctx.lineWidth = isSel ? 2.2 : 1.1;
          ctx.strokeStyle = 'rgba(255,255,255,0.88)';
          ctx.stroke();
        }
        ctx.restore();
      }

      // 3. Draw fixed bottom-anchored labels with 180ms smoothstep fade
      var stepA = dtMs / 180;
      if (settings.textAlpha > 0.01) {
        ctx.textBaseline = 'top';
        for (var li = 0; li < visibleBodies.length; li++) {
          var lb = visibleBodies[li];
          var want = Boolean(stableVisibleLabels[lb.id]);
          var prevA = labelAlphas[lb.id] !== undefined ? labelAlphas[lb.id] : (want ? 1 : 0);
          var curA = clamp(prevA + (want ? stepA : -stepA), 0, 1);
          labelAlphas[lb.id] = curA;
          if (curA <= 0.02) continue;
          var smoothA = curA * curA * (3 - 2 * curA);
          var fmt = stableVisibleLabels[lb.id] || lastKnownFormatted[lb.id];
          if (!fmt) continue;

          var lsp = screenPos[lb.id];
          var lr = radiusMap[lb.id] || 4;
          var isSelL = lb.id === selectedId;
          var isRootL = lb.depth === 0;
          var fontSize = (isRootL || isSelL) ? 11.5 : 10.5;
          var alphaMul = smoothA * settings.textAlpha;

          ctx.save();
          ctx.globalAlpha = alphaMul;
          ctx.font = '600 ' + fontSize + 'px -apple-system, sans-serif';
          var pw = fmt.boldPrefix ? ctx.measureText(fmt.boldPrefix).width : 0;
          ctx.font = ((isRootL || isSelL) ? '600 ' : '400 ') + fontSize + 'px -apple-system, sans-serif';
          var bw = ctx.measureText(fmt.body).width;
          var tw = pw + bw;

          var top = lsp.y + lr + 4;
          var boxL = lsp.x - tw * 0.5 - 4;
          var boxW = tw + 8;
          var boxH = fontSize * 1.42;

          ctx.fillStyle = surfaceCol;
          ctx.globalAlpha = 0.86 * alphaMul;
          ctx.beginPath();
          if (ctx.roundRect) ctx.roundRect(boxL, top, boxW, boxH, 6);
          else ctx.rect(boxL, top, boxW, boxH);
          ctx.fill();

          ctx.globalAlpha = alphaMul;
          ctx.fillStyle = isSelL ? primaryDeep : textCol;
          ctx.textAlign = 'left';
          var startX = lsp.x - tw * 0.5;
          var textY = top + 2;
          if (fmt.boldPrefix) {
            ctx.font = '600 ' + fontSize + 'px -apple-system, sans-serif';
            ctx.fillText(fmt.boldPrefix, startX, textY);
            ctx.font = '400 ' + fontSize + 'px -apple-system, sans-serif';
            ctx.fillText(fmt.body, startX + pw, textY);
          } else {
            ctx.font = ((isRootL || isSelL) ? '600 ' : '400 ') + fontSize + 'px -apple-system, sans-serif';
            ctx.fillText(fmt.body, startX, textY);
          }
          ctx.restore();
        }
      }

      if (focusEdgeLabels.length > 0) {
        ctx.font = '600 10.5px -apple-system, sans-serif';
        ctx.textAlign = 'center';
        ctx.textBaseline = 'middle';
        for (var fi = 0; fi < focusEdgeLabels.length; fi++) {
          var fl = focusEdgeLabels[fi];
          var fw = ctx.measureText(fl.text).width + 12;
          ctx.fillStyle = surfaceCol;
          ctx.fillRect(fl.x - fw * 0.5, fl.y - 9, fw, 18);
          ctx.fillStyle = primaryDeep;
          ctx.fillText(fl.text, fl.x, fl.y);
        }
      }

      rafId = requestAnimationFrame(draw);
    }

    rafId = requestAnimationFrame(draw);

    return {
      updateHighlight: function (ids) {
        highlightSet = new Set(ids || []);
        labelLayoutVersion++;
      },
      destroy: function () {
        destroyed = true;
        clearLongPress();
        cancelAnimationFrame(rafId);
        window.removeEventListener('resize', resize);
      }
    };
  }

  window.ShuaGraph = {
    DEFAULT_SETTINGS: DEFAULT_SETTINGS,
    clampSettings: clampSettings,
    create: createGraphView
  };
})();
