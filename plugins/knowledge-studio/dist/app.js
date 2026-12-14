(function () {
  var esc = window.ShuaMarkdown.escHtml;
  var I = window.ShuaIcons;
  var topbarEl = null;
  var mainEl = null;
  var modalRoot = null;
  var toastRoot = null;

  var KB_STYLE_PRESETS = [
    { key: 'EXAM_CRAM', label: '考点速记', desc: '突出高频考点、易混点对比与口诀' },
    { key: 'CONCISE_OUTLINE', label: '极简大纲', desc: '高度凝练层级，只留关键短语与公式' },
    { key: 'COMPARE_TABLE', label: '对比表格', desc: '多用表格横向对比易混概念与指标' },
    { key: 'DEEP_TEXTBOOK', label: '教材精讲', desc: '概念严谨、推导完整、条理分明' },
    { key: 'CASE_CLINICAL', label: '实务案例', desc: '结合典型情境、判定流程与常见陷阱' }
  ];

  var STYLE_LABELS = {
    EXAM_CRAM: '考点速记',
    CONCISE_OUTLINE: '极简大纲',
    CONCISE_MINDMAP: '极简大纲',
    COMPARE_TABLE: '对比表格',
    DEEP_TEXTBOOK: '教材精讲',
    CASE_CLINICAL: '实务案例'
  };

  var PRACTICE_DIFFICULTIES = [
    { key: 'EASY', label: '基础巩固', desc: '侧重核心定义、基础概念与直接记忆题' },
    { key: 'MEDIUM', label: '中等进阶', desc: '结合理解辨析、常见考点与适度干扰项' },
    { key: 'HARD', label: '高难拔高', desc: '强调跨章节综合推理、易错陷阱与深层机制' },
    { key: 'MIXED', label: '混合梯度', desc: '基础/中等/拔高按比例梯度搭配' }
  ];

  var PRACTICE_QUESTION_TYPES = [
    { key: 'SINGLE', label: '单选' },
    { key: 'MULTIPLE', label: '多选' },
    { key: 'JUDGE', label: '判断' },
    { key: 'FILL', label: '填空' },
    { key: 'SHORT_ANSWER', label: '简答' },
    { key: 'TERM', label: '名词解释' }
  ];

  var PRACTICE_STYLE_TEMPLATES = [
    {
      label: '临床病例风',
      prompt: '每道题尽量构造真实临床/实务病例情境，给出关键体征或检查数据，考察鉴别诊断与机制判断。'
    },
    {
      label: '陷阱对比风',
      prompt: '重点针对易混淆概念、相似机制与边界条件设置高迷惑度干扰项，并在解析中横向对比异同。'
    },
    {
      label: '计算推导风',
      prompt: '侧重定量计算、公式推导与因果链条推理，解析给出清晰步骤与关键中间结论。'
    }
  ];

  var state = {
    routePath: '/',
    query: {},
    historyStack: [],
    navDir: 'none',
    bases: [],
    runningJobs: [],
    seenRunningIds: new Set(),
    lastSeenResultCount: Object.create(null),
    jobPollTimer: null,
    currentKb: null,
    currentNodes: [],
    currentLinks: [],
    kbTab: 'outline',
    collapsedIds: new Set(),
    initializedCollapseForKb: null,
    searchOpen: false,
    searchQuery: '',
    graphFocusNodeId: null,
    menuOpen: false,
    graphCtrl: null,
    modalCleanup: null,
    hasModal: false,
    hasHostBack: false,
    detailLoadSeq: 0
  };

  function styleDisplayLabel(styleKey, customPrompt) {
    if (customPrompt && customPrompt.trim()) return '自定义风格';
    var parts = String(styleKey || 'EXAM_CRAM').split(',').map(function (s) {
      var k = s.trim();
      return STYLE_LABELS[k] || k;
    }).filter(Boolean);
    return parts.length ? parts.join(' + ') : '考点速记';
  }

  function parseRouteParam() {
    var qs = new URLSearchParams(window.location.search);
    state.hasHostBack = qs.get('hasBack') === 'true';
    var rawRoute = qs.get('route') || '/';
    navigate(rawRoute, { replace: true, dir: 'none' });
  }

  function splitRoute(raw) {
    var s = String(raw || '/').trim() || '/';
    if (s[0] !== '/') s = '/' + s;
    var qIdx = s.indexOf('?');
    var path = qIdx === -1 ? s : s.slice(0, qIdx);
    var query = {};
    if (qIdx !== -1) {
      var sp = new URLSearchParams(s.slice(qIdx + 1));
      sp.forEach(function (v, k) { query[k] = v; });
    }
    return { path: path, query: query, full: s };
  }

  function buildQueryStr(q) {
    var keys = Object.keys(q || {}).filter(function (k) { return q[k] !== undefined && q[k] !== null && q[k] !== ''; });
    if (!keys.length) return '';
    return '?' + keys.map(function (k) { return encodeURIComponent(k) + '=' + encodeURIComponent(q[k]); }).join('&');
  }

  function syncBackState() {
    window.ShuaBridge.setCanGoBack(state.hasModal || state.menuOpen || state.historyStack.length > 0);
    window.ShuaBridge.setBottomBarVisible(state.routePath === '/');
  }

  function closeModal() {
    if (state.modalCleanup) {
      try { state.modalCleanup(); } catch (_) {}
      state.modalCleanup = null;
    }
    if (modalRoot) modalRoot.innerHTML = '';
    state.hasModal = false;
    syncBackState();
  }

  function showModal(html, opts) {
    closeModal();
    opts = opts || {};
    var bdCls = 'sheet-backdrop js-backdrop' + (opts.dialog ? ' center' : '');
    var pnCls = 'sheet-panel' + (opts.fullscreen ? ' fullscreen' : '') + (opts.dialog ? ' dialog' : '');
    modalRoot.innerHTML = '<div class="' + bdCls + '"><div class="' + pnCls + '">' + html + '</div></div>';
    state.hasModal = true;
    syncBackState();
    modalRoot.querySelector('.js-backdrop').addEventListener('click', function (ev) {
      if (ev.target.classList.contains('js-backdrop')) closeModal();
    });
    var closeBtn = modalRoot.querySelector('.js-close-modal');
    if (closeBtn) closeBtn.addEventListener('click', closeModal);
    return modalRoot.querySelector('.sheet-panel');
  }

  function showToast(msg) {
    if (!msg) return;
    toastRoot.innerHTML = '<div class="toast-pill">' + esc(msg) + '</div>';
    clearTimeout(showToast._t);
    showToast._t = setTimeout(function () { toastRoot.innerHTML = ''; }, 2400);
  }

  function destroyGraph() {
    if (state.graphCtrl) {
      state.graphCtrl.destroy();
      state.graphCtrl = null;
    }
  }

  function closeAllCustomMenus() {
    document.querySelectorAll('.custom-select-menu').forEach(function (m) { m.remove(); });
  }

  function navigate(rawRoute, opts) {
    opts = opts || {};
    closeModal();
    closeDropdownMenu();
    closeAllCustomMenus();
    destroyGraph();
    state.menuOpen = false;
    var parsed = splitRoute(rawRoute);
    if (!opts.replace && state.routePath) {
      var prevFull = state.routePath + buildQueryStr(state.query);
      if (prevFull !== parsed.full) state.historyStack.push(prevFull);
    }
    state.routePath = parsed.path;
    state.query = parsed.query;
    state.navDir = opts.dir || (opts.replace ? 'none' : 'push');
    syncBackState();
    render();
  }

  function goBack() {
    if (state.hasModal) { closeModal(); return true; }
    if (state.menuOpen) { state.menuOpen = false; closeDropdownMenu(); syncBackState(); return true; }
    if (state.historyStack.length > 0) {
      var prev = state.historyStack.pop();
      navigate(prev, { replace: true, dir: 'pop' });
      return true;
    }
    if (state.hasHostBack) {
      window.ShuaBridge.call('host.close', {});
      return true;
    }
    return false;
  }

  window.__shuaHandleBack = function () {
    if (state.hasModal) { closeModal(); return true; }
    if (state.menuOpen) { state.menuOpen = false; closeDropdownMenu(); syncBackState(); return true; }
    if (state.historyStack.length > 0) {
      var prev = state.historyStack.pop();
      navigate(prev, { replace: true, dir: 'pop' });
      return true;
    }
    return false;
  };

  function closeDropdownMenu() {
    var m = document.querySelector('.dropdown-menu');
    if (m) m.remove();
  }

  /* ---------- Numeral, Colon Bolding & Tree Helpers ---------- */
  function toChineseNumeral(n) {
    var digits = ['零', '一', '二', '三', '四', '五', '六', '七', '八', '九'];
    if (n <= 0) return String(n);
    if (n < 10) return digits[n];
    if (n === 10) return '十';
    if (n < 20) return '十' + digits[n % 10];
    if (n < 100) return digits[Math.floor(n / 10)] + '十' + (n % 10 ? digits[n % 10] : '');
    if (n < 1000) {
      var h = Math.floor(n / 100), r = n % 100;
      if (r === 0) return digits[h] + '百';
      if (r < 10) return digits[h] + '百零' + digits[r];
      return digits[h] + '百' + (r < 20 ? '一十' + (r % 10 ? digits[r % 10] : '') : toChineseNumeral(r));
    }
    return String(n);
  }

  function computeOutlinePrefix(depth, indexOneBased, title) {
    var t = String(title || '').trim();
    if (depth === 0) {
      if (/^[一二三四五六七八九十百千]+[、.]/.test(t) || /^第[一二三四五六七八九十百千0-9]+[章节模块部分]/.test(t)) return '';
      return toChineseNumeral(indexOneBased) + '、';
    }
    if (depth === 1) {
      if (/^\d+[.)、]/.test(t)) return '';
      return indexOneBased + '. ';
    }
    return '';
  }

  function renderOutlineTitleHtml(prefix, rawTitle, depth) {
    var clean = String(rawTitle || '').trim();
    var colonIdx = -1;
    for (var i = 0; i < clean.length; i++) {
      if (clean[i] === '：' || clean[i] === ':') { colonIdx = i; break; }
    }
    var titleHtml;
    var mathInline = window.ShuaMarkdown.renderInlineMath;
    if (colonIdx >= 1 && colonIdx <= 10 && colonIdx < clean.length - 1) {
      titleHtml = '<strong>' + mathInline(clean.slice(0, colonIdx + 1)) + '</strong>' + mathInline(clean.slice(colonIdx + 1));
    } else {
      titleHtml = mathInline(clean);
    }
    if (!prefix) return titleHtml;
    var pCls = depth === 0 ? 'doc-prefix-0' : 'doc-prefix-1';
    return '<span class="' + pCls + '">' + esc(prefix) + '</span>' + titleHtml;
  }

  function computeDefaultCollapsedIds(nodes, maxExpandedDepth) {
    var byParent = Object.create(null);
    nodes.forEach(function (n) {
      var k = n.parentId == null ? 'root' : String(n.parentId);
      if (!byParent[k]) byParent[k] = [];
      byParent[k].push(n);
    });
    var set = new Set();
    function walk(parentKey, depth) {
      var list = byParent[parentKey] || [];
      for (var i = 0; i < list.length; i++) {
        var n = list[i];
        var kids = byParent[String(n.id)] || [];
        if (kids.length > 0 && depth >= maxExpandedDepth) {
          set.add(n.id);
        }
        walk(String(n.id), depth + 1);
      }
    }
    walk('root', 0);
    return set;
  }

  function flattenOutlineTree(nodes, collapsedIds) {
    var byParent = Object.create(null);
    var nodeMap = Object.create(null);
    nodes.forEach(function (n) {
      nodeMap[n.id] = n;
      var k = n.parentId == null ? 'root' : String(n.parentId);
      if (!byParent[k]) byParent[k] = [];
      byParent[k].push(n);
    });
    Object.keys(byParent).forEach(function (k) {
      byParent[k].sort(function (a, b) { return ((a.orderIndex || 0) - (b.orderIndex || 0)) || (a.id - b.id); });
    });

    var masteryCache = Object.create(null);
    function getSubtreeMastery(id) {
      if (masteryCache[id]) return masteryCache[id];
      var node = nodeMap[id];
      var c = node ? (node.masteryCorrect || 0) : 0;
      var t = node ? (node.masteryTotal || 0) : 0;
      var kids = byParent[String(id)] || [];
      for (var i = 0; i < kids.length; i++) {
        var m = getSubtreeMastery(kids[i].id);
        c += m.c;
        t += m.t;
      }
      masteryCache[id] = { c: c, t: t, rate: t > 0 ? c / t : null };
      return masteryCache[id];
    }

    var rows = [];
    function walk(parentKey, depth, guides) {
      var list = byParent[parentKey] || [];
      for (var i = 0; i < list.length; i++) {
        var n = list[i];
        var kids = byParent[String(n.id)] || [];
        var isLast = i === list.length - 1;
        rows.push({
          node: n,
          depth: depth,
          prefix: computeOutlinePrefix(depth, i + 1, n.title),
          hasChildren: kids.length > 0,
          childCount: kids.length,
          isLastSibling: isLast,
          ancestorGuides: guides.slice(),
          subtreeRate: getSubtreeMastery(n.id).rate
        });
        if (!collapsedIds.has(n.id) && kids.length > 0) {
          var nextGuides = guides.slice();
          nextGuides.push(!isLast);
          walk(String(n.id), depth + 1, nextGuides);
        }
      }
    }
    walk('root', 0, []);
    return rows;
  }

  function collectSubtreeIds(nodes, rootId) {
    var byParent = Object.create(null);
    nodes.forEach(function (n) {
      var k = n.parentId == null ? 'root' : String(n.parentId);
      if (!byParent[k]) byParent[k] = [];
      byParent[k].push(n.id);
    });
    var out = [rootId];
    var q = [rootId];
    while (q.length) {
      var cur = q.shift();
      var kids = byParent[String(cur)] || [];
      for (var i = 0; i < kids.length; i++) {
        out.push(kids[i]);
        q.push(kids[i]);
      }
    }
    return out;
  }

  function exportKnowledgeMarkdown(kb, nodes) {
    var rows = flattenOutlineTree(nodes, new Set());
    var lines = ['# ' + kb.name, ''];
    rows.forEach(function (r) {
      var h = Math.min(6, r.depth + 2);
      lines.push('#'.repeat(h) + ' ' + r.prefix + r.node.title);
      if (r.node.summary) lines.push('> ' + r.node.summary);
      if (r.node.contentMarkdown) lines.push(r.node.contentMarkdown);
      lines.push('');
    });
    return lines.join('\n');
  }

  /* ---------- Custom Styled Dropdown Helper (No Native <select>) ---------- */
  function attachCustomDropdown(wrapEl, opts) {
    // opts: { getLabelHtml, getItems: () => [{value, label, desc?, active, multi?}], onSelect(value, closeMenu) }
    var btn = wrapEl.querySelector('.custom-select-btn');
    var menuEl = null;

    function refreshBtn() {
      btn.innerHTML =
        '<div style="flex:1;min-width:0;overflow:hidden;text-overflow:ellipsis;white-space:nowrap">' + opts.getLabelHtml() + '</div>' +
        '<span style="color:var(--shua-text-secondary);display:inline-flex">' + (menuEl ? I.expandLess(18) : I.expandMore(18)) + '</span>';
    }

    function close() {
      if (menuEl) {
        menuEl.remove();
        menuEl = null;
      }
      refreshBtn();
      document.removeEventListener('click', onDocClick);
    }

    function onDocClick(ev) {
      if (!wrapEl.contains(ev.target)) close();
    }

    function renderMenu() {
      if (!menuEl) return;
      var items = opts.getItems();
      menuEl.innerHTML = items.map(function (it, idx) {
        var lead = it.multi
          ? '<span style="color:' + (it.active ? 'var(--shua-primary)' : 'var(--shua-text-secondary)') + ';display:inline-flex">' + (it.active ? I.checkBox(17) : I.checkBoxBlank(17)) + '</span>'
          : '';
        var trail = (!it.multi && it.active)
          ? '<span style="color:var(--shua-primary);display:inline-flex;margin-left:auto">' + I.check(16) + '</span>'
          : '';
        return (
          '<button type="button" class="custom-select-item ' + (it.active ? 'active' : '') + '" data-idx="' + idx + '">' +
            lead +
            '<div style="flex:1;min-width:0">' +
              '<div style="overflow:hidden;text-overflow:ellipsis;white-space:nowrap">' + esc(it.label) + '</div>' +
              (it.desc ? '<div style="font-size:11.5px;color:var(--shua-text-secondary);font-weight:400;margin-top:2px;line-height:1.35">' + esc(it.desc) + '</div>' : '') +
            '</div>' +
            trail +
          '</button>'
        );
      }).join('');

      menuEl.querySelectorAll('.custom-select-item').forEach(function (el) {
        el.addEventListener('click', function (ev) {
          ev.stopPropagation();
          window.ShuaBridge.haptic('tick');
          var item = items[Number(el.dataset.idx)];
          opts.onSelect(item.value, close, function () {
            refreshBtn();
            renderMenu();
          });
        });
      });
    }

    btn.addEventListener('click', function (ev) {
      ev.stopPropagation();
      window.ShuaBridge.haptic('tick');
      if (menuEl) {
        close();
        return;
      }
      closeAllCustomMenus();
      menuEl = document.createElement('div');
      menuEl.className = 'custom-select-menu';
      wrapEl.appendChild(menuEl);
      refreshBtn();
      renderMenu();
      setTimeout(function () { document.addEventListener('click', onDocClick); }, 0);
    });

    refreshBtn();
    return { refresh: refreshBtn, close: close };
  }

  /* ---------- Fast Scroller Helper (shared by Outline & Practice Tree) ---------- */
  function bindFastScroller(listEl, railEl, thumbEl, bubbleEl, rows) {
    if (!listEl || !railEl || !thumbEl || !bubbleEl) return;

    function syncThumb() {
      var maxScroll = Math.max(1, listEl.scrollHeight - listEl.clientHeight);
      var ratio = listEl.scrollTop / maxScroll;
      var trackH = Math.max(1, railEl.clientHeight - 40);
      thumbEl.style.top = Math.round(ratio * trackH) + 'px';
    }
    listEl.addEventListener('scroll', syncThumb, { passive: true });
    syncThumb();

    function jumpTo(clientY) {
      var rect = railEl.getBoundingClientRect();
      var ratio = Math.max(0, Math.min(1, (clientY - rect.top) / Math.max(1, rect.height)));
      listEl.scrollTop = ratio * Math.max(0, listEl.scrollHeight - listEl.clientHeight);
      var rowIdx = Math.min(rows.length - 1, Math.floor(ratio * rows.length));
      var secTitle = '';
      for (var k = rowIdx; k >= 0; k--) {
        if (rows[k].depth === 0) { secTitle = rows[k].prefix + rows[k].node.title; break; }
      }
      if (secTitle) {
        bubbleEl.textContent = secTitle;
        bubbleEl.style.display = 'block';
        bubbleEl.style.top = Math.max(18, Math.min(rect.height - 18, clientY - rect.top)) + 'px';
      }
    }

    var dragging = false;
    railEl.addEventListener('pointerdown', function (ev) {
      ev.stopPropagation();
      dragging = true;
      railEl.setPointerCapture(ev.pointerId);
      jumpTo(ev.clientY);
    });
    railEl.addEventListener('pointermove', function (ev) { if (dragging) jumpTo(ev.clientY); });
    function end() { dragging = false; bubbleEl.style.display = 'none'; }
    railEl.addEventListener('pointerup', end);
    railEl.addEventListener('pointercancel', end);
  }

  /* ---------- Background Batch Job Poller (WorkManager Source of Truth) ---------- */
  function buildWorkflowCardHtml(st) {
    var pct = st.total > 0 ? Math.round((st.done / st.total) * 100) : 0;
    var logs = Array.isArray(st.stageLogs) ? st.stageLogs.slice(-5) : [];
    var preview = (st.streamPreview || '').trim();
    return (
      '<div class="workflow-card" data-job-id="' + esc(st.jobId) + '">' +
        '<div class="workflow-head">' +
          '<div style="flex:1;min-width:0">' +
            '<div style="font-weight:700;font-size:14px;overflow:hidden;text-overflow:ellipsis;white-space:nowrap">' + esc(st.title || '后台 AI 工作流') + '</div>' +
          '</div>' +
          '<span class="chip chip-brand mono">' + (st.done || 0) + '/' + (st.total || 0) + ' · ' + pct + '%</span>' +
          '<button type="button" class="btn btn-danger btn-sm js-cancel-job" data-job-id="' + esc(st.jobId) + '" style="padding:4px 10px">停止</button>' +
        '</div>' +
        '<div class="progress-bar" style="margin-top:8px"><div class="progress-fill" style="width:' + pct + '%"></div></div>' +
        '<div class="workflow-msg">' + esc(st.message || ('正在处理 ' + st.done + '/' + st.total + '…')) + '</div>' +
        (logs.length
          ? '<div class="workflow-logs">' +
              logs.map(function (line, i) {
                return '<div class="workflow-log-item ' + (i === logs.length - 1 ? 'latest' : '') + '">' + esc(line) + '</div>';
              }).join('') +
            '</div>'
          : '') +
        (preview
          ? '<div class="workflow-stream-box">' + esc(preview) + '</div>'
          : '') +
      '</div>'
    );
  }

  function bindWorkflowCardActions(container) {
    if (!container) return;
    container.querySelectorAll('.js-cancel-job').forEach(function (btn) {
      btn.addEventListener('click', function (ev) {
        ev.stopPropagation();
        var jid = btn.dataset.jobId;
        if (!jid) return;
        window.ShuaBridge.call('ai.cancelBatchJob', { jobId: jid }).then(function () {
          showToast('已停止后台任务');
          refreshActiveJob();
        });
      });
    });
    container.querySelectorAll('.workflow-stream-box').forEach(function (box) {
      box.scrollTop = box.scrollHeight;
    });
  }

  async function refreshActiveJob(forceListRefresh) {
    try {
      var jobs = await window.ShuaBridge.call('ai.listBatchJobs', {});
      jobs = Array.isArray(jobs) ? jobs : [];
      var running = jobs.filter(function (j) { return j.status === 'RUNNING'; });
      state.runningJobs = running;

      var completedNow = [];
      var needsKbRefresh = Boolean(forceListRefresh);
      var needsDetailNodeRefresh = false;

      running.forEach(function (j) {
        state.seenRunningIds.add(j.jobId);
        var prevCnt = state.lastSeenResultCount[j.jobId] || 0;
        var curCnt = j.resultCount || 0;
        if (curCnt > prevCnt) {
          state.lastSeenResultCount[j.jobId] = curCnt;
          needsKbRefresh = true;
          if (state.currentKb && j.kbId && Number(j.kbId) === Number(state.currentKb.id)) {
            needsDetailNodeRefresh = true;
          }
        } else if (state.routePath.indexOf('/kb/') === 0 && state.currentKb && j.kbId && Number(j.kbId) === Number(state.currentKb.id) && curCnt !== state.currentNodes.length) {
          needsDetailNodeRefresh = true;
        }
      });

      jobs.forEach(function (j) {
        if (j.status !== 'RUNNING') {
          var wasSeen = state.seenRunningIds.has(j.jobId);
          if (wasSeen) {
            state.seenRunningIds.delete(j.jobId);
            completedNow.push(j);
            needsKbRefresh = true;
          }
          if (state.routePath.indexOf('/kb/') === 0 && state.currentKb && j.kbId && Number(j.kbId) === Number(state.currentKb.id)) {
            if (wasSeen || state.currentKb.status === 'BUILDING' || (j.resultCount || 0) !== state.currentNodes.length) {
              needsDetailNodeRefresh = true;
            }
          }
        }
      });

      renderJobBannerIfVisible();

      if (completedNow.length > 0) {
        var last = completedNow[0];
        if (last.status === 'COMPLETED' || last.status === 'DONE') {
          if (last.sinkType === 'KB_BUILD') {
            showToast('知识库已生成（共 ' + (last.resultCount || 0) + ' 个知识点）');
          } else if (last.sinkType === 'AI_PRACTICE') {
            showToast('已生成 ' + (last.resultCount || 0) + ' 道 AI 练习题');
          } else {
            showToast(last.message || '后台任务已完成');
          }
        } else if (last.status === 'FAILED') {
          showToast('任务失败：' + (last.message || '请检查模型配置'));
        }
      }

      if (needsKbRefresh && state.routePath === '/') {
        await refreshHomeBasesOnly();
      } else if (needsDetailNodeRefresh && state.routePath.indexOf('/kb/') === 0 && state.currentKb) {
        await refreshCurrentKbNodesInPlace(state.currentKb.id);
      }

      if (running.length > 0) {
        scheduleJobPoll();
      } else {
        stopJobPolling();
      }
    } catch (_) {
      stopJobPolling();
    }
  }

  function scheduleJobPoll() {
    if (state.jobPollTimer) return;
    state.jobPollTimer = setTimeout(function () {
      state.jobPollTimer = null;
      refreshActiveJob(false);
    }, 900);
  }

  function stopJobPolling() {
    if (state.jobPollTimer) { clearTimeout(state.jobPollTimer); state.jobPollTimer = null; }
  }

  function renderJobBannerIfVisible() {
    var homeSlot = document.getElementById('job-banner-slot');
    if (homeSlot) {
      if (!state.runningJobs.length) {
        homeSlot.innerHTML = '';
      } else {
        homeSlot.innerHTML = state.runningJobs.map(buildWorkflowCardHtml).join('');
        bindWorkflowCardActions(homeSlot);
      }
    }
    var detailSlot = document.getElementById('detail-job-slot');
    if (detailSlot && state.currentKb) {
      var matching = state.runningJobs.filter(function (j) {
        return j.kbId && Number(j.kbId) === Number(state.currentKb.id);
      });
      if (!matching.length) {
        detailSlot.innerHTML = '';
      } else {
        detailSlot.innerHTML = '<div style="padding:4px 16px 0">' + matching.map(buildWorkflowCardHtml).join('') + '</div>';
        bindWorkflowCardActions(detailSlot);
      }
    }
  }

  async function refreshCurrentKbNodesInPlace(kbId) {
    try {
      var res = await Promise.all([
        window.ShuaBridge.call('knowledge.listBases', {}),
        window.ShuaBridge.call('knowledge.getNodes', { kbId: kbId }),
        window.ShuaBridge.call('knowledge.getLinks', { kbId: kbId })
      ]);
      state.bases = res[0] || [];
      var kb = state.bases.find(function (x) { return Number(x.id) === Number(kbId); });
      if (kb) state.currentKb = kb;
      state.currentNodes = res[1] || [];
      state.currentLinks = res[2] || [];
      if (state.routePath === '/kb/' + kbId) {
        var highlightIds = (state.query.highlight || '').split(',').map(Number).filter(Boolean);
        renderDetailChromeAndBody(highlightIds);
      }
    } catch (_) {}
  }

  window.__shuaOnResume = function () {
    window.ShuaBridge.syncTheme();
    refreshActiveJob(true);
    if (state.routePath.indexOf('/kb/') === 0 && state.currentKb) {
      refreshCurrentKbNodesInPlace(state.currentKb.id);
    }
  };

  /* ---------- Router & TopBar ---------- */
  function setTopBar(title, actionsHtml, showBack) {
    topbarEl.classList.toggle('has-back', Boolean(showBack));
    topbarEl.innerHTML =
      (showBack ? '<button class="glass-icon-btn js-back" aria-label="返回">' + I.arrowBack(19) + '</button>' : '') +
      '<div class="topbar-title serif-title">' + esc(title) + '</div>' +
      '<div class="topbar-actions">' + (actionsHtml || '') + '</div>';
    var backBtn = topbarEl.querySelector('.js-back');
    if (backBtn) backBtn.addEventListener('click', function () { window.ShuaBridge.haptic('tick'); goBack(); });
  }

  function applyPageAnim(el) {
    el.classList.remove('anim-push', 'anim-pop');
    if (state.navDir === 'push') {
      void el.offsetWidth;
      el.classList.add('anim-push');
    } else if (state.navDir === 'pop') {
      void el.offsetWidth;
      el.classList.add('anim-pop');
    }
    state.navDir = 'none';
  }

  async function render() {
    try {
      window.ShuaBridge.syncTheme();
      var path = state.routePath;
      if (path.indexOf('/kb/') === 0) {
        await renderKbDetail(Number(path.slice(4)));
        return;
      }
      if (path === '/create') { await renderCreateKb(); return; }
      if (path === '/practice') { await renderPracticeSetup(); return; }
      if (path === '/report') { await renderReport(); return; }
      await renderHome();
    } catch (err) {
      console.error('[knowledge-studio] render error:', err);
      if (topbarEl && !topbarEl.innerHTML) setTopBar('知识库', '', state.hasHostBack || state.historyStack.length > 0);
      if (mainEl) {
        mainEl.className = 'main-scroll';
        mainEl.innerHTML =
          '<div class="paper-card">' +
            '<div style="font-weight:700;color:var(--shua-danger);margin-bottom:6px">页面渲染异常</div>' +
            '<div style="font-size:12.5px;color:var(--shua-text-secondary);margin-bottom:12px">' + esc((err && err.message) || String(err || '未知错误')) + '</div>' +
            '<button class="btn btn-primary btn-sm" id="js-retry-render">重试</button>' +
          '</div>';
        mainEl.querySelector('#js-retry-render').addEventListener('click', function () { render(); });
      }
    }
  }

  /* ---------- 1. Home: 1:1 KnowledgeListScreen ---------- */
  async function renderHome() {
    mainEl.className = 'main-scroll';
    setTopBar(
      '知识库',
      '<button class="glass-icon-btn js-import-kbk" title="导入知识库 (.kbk)">' + I.fileOpen(18) + '</button>' +
      '<button class="pill-btn pill-btn-soft js-go-practice">' + I.autoAwesome(15) + '<span>AI出题</span></button>' +
      '<button class="pill-btn pill-btn-primary js-go-create">' + I.add(16) + '<span>建库</span></button>',
      state.hasHostBack || state.historyStack.length > 0
    );

    topbarEl.querySelector('.js-go-create').addEventListener('click', function () { window.ShuaBridge.haptic('tick'); navigate('/create'); });
    topbarEl.querySelector('.js-go-practice').addEventListener('click', function () { window.ShuaBridge.haptic('tick'); navigate('/practice'); });
    topbarEl.querySelector('.js-import-kbk').addEventListener('click', async function () {
      window.ShuaBridge.haptic('tick');
      try {
        var picked = await window.ShuaBridge.call('host.pickFileBase64', {});
        if (!picked) return;
        var res = await window.ShuaBridge.call('knowledge.importKbkBase64', {
          dataBase64: picked.dataBase64,
          fileName: picked.fileName
        });
        showToast('已导入知识库');
        navigate('/kb/' + res.kbId);
      } catch (e) {
        showToast('导入失败：' + (e.message || '格式无效'));
      }
    });

    mainEl.innerHTML = '<div id="job-banner-slot"></div><div id="kb-list-body"></div>';
    applyPageAnim(mainEl);
    renderJobBannerIfVisible();
    await refreshHomeBasesOnly();
    refreshActiveJob(false);
  }

  async function refreshHomeBasesOnly() {
    var bases = await window.ShuaBridge.call('knowledge.listBases', {});
    state.bases = bases || [];
    var listEl = document.getElementById('kb-list-body');
    if (!listEl) return;

    if (!bases || bases.length === 0) {
      listEl.innerHTML =
        '<div class="paper-card" style="margin-top:42px;text-align:center;padding:26px 18px">' +
          '<div style="color:var(--shua-primary);margin-bottom:10px;display:flex;justify-content:center">' + I.hub(40) + '</div>' +
          '<div class="serif-title" style="font-size:19px;font-weight:600;margin-bottom:8px">还没有知识库</div>' +
          '<div style="font-size:13px;color:var(--shua-text-secondary);line-height:1.55;margin-bottom:16px">可从已有题库一键提炼，或上传 docx / PDF / 笔记文档，按你的风格生成树状大纲与神经图谱。</div>' +
          '<div class="row-gap" style="justify-content:center">' +
            '<button class="btn btn-outline btn-sm js-empty-import">导入 .kbk</button>' +
            '<button class="btn btn-outline btn-sm js-empty-prac">文档出题</button>' +
            '<button class="btn btn-primary btn-sm js-empty-create">建库</button>' +
          '</div>' +
        '</div>';
      listEl.querySelector('.js-empty-import').addEventListener('click', function () { topbarEl.querySelector('.js-import-kbk').click(); });
      listEl.querySelector('.js-empty-prac').addEventListener('click', function () { navigate('/practice'); });
      listEl.querySelector('.js-empty-create').addEventListener('click', function () { navigate('/create'); });
      return;
    }

    listEl.innerHTML = bases.map(function (kb) {
      var srcLabel = kb.sourceBankId != null ? '题库提炼' : '文档建库';
      var styleTxt = styleDisplayLabel(kb.styleKey, kb.customStylePrompt);
      var building = kb.status === 'BUILDING';
      var interrupted = kb.status === 'FAILED' || kb.status === 'CANCELED';
      var bPct = (kb.buildTotal && kb.buildTotal > 0) ? Math.min(100, Math.round(((kb.buildProgress || 0) * 100) / kb.buildTotal)) : 18;
      var runJob = building ? state.runningJobs.find(function (j) { return j.kbId && Number(j.kbId) === Number(kb.id); }) : null;
      var activeBuilding = building && Boolean(runJob);
      var staleBuilding = building && !runJob;
      return (
        '<div class="paper-card clickable js-kb-card" data-id="' + kb.id + '">' +
          '<div class="kb-card-head">' +
            '<div style="flex:1;min-width:0">' +
              '<div class="kb-card-title serif-title">' + esc(kb.name) + '</div>' +
              '<div class="kb-card-sub">' + esc(srcLabel + ' · ' + styleTxt) + '</div>' +
            '</div>' +
            '<div class="kb-node-count mono">' + (kb.nodeCount || 0) + ' 节点</div>' +
          '</div>' +
          (activeBuilding
            ? '<div style="margin-top:10px">' +
                '<div class="progress-bar"><div class="progress-fill" style="width:' + bPct + '%"></div></div>' +
                '<div class="row-gap" style="justify-content:space-between;margin-top:4px">' +
                  '<div style="font-size:11.5px;color:var(--shua-primary-deep);flex:1;min-width:0;overflow:hidden;text-overflow:ellipsis;white-space:nowrap">' + esc(kb.buildMessage || '并发提炼中…') + '</div>' +
                  '<button type="button" class="btn btn-ghost btn-sm js-kb-stop" data-job-id="' + esc(runJob.jobId) + '" style="color:var(--shua-danger);padding:2px 8px">停止</button>' +
                '</div>' +
              '</div>'
            : ((interrupted || staleBuilding) ? '<div style="font-size:11.5px;color:' + (kb.status === 'FAILED' ? 'var(--shua-danger)' : 'var(--shua-amber)') + ';margin-top:6px">' + esc(staleBuilding ? '上次提炼已中断（无活跃后台任务）' : (kb.buildMessage || '上次提炼未完全结束，已保留现有节点')) + '</div>' : '') +
              '<div class="kb-card-foot">' +
                '<button class="btn btn-ghost btn-sm js-kb-del" data-id="' + kb.id + '">' + I.delete(15) + '<span>删除</span></button>' +
                '<div style="flex:1"></div>' +
                '<button class="btn btn-outline btn-sm js-kb-prac" data-id="' + kb.id + '" style="border-radius:10px;padding:6px 12px">' + I.autoAwesome(15) + '<span>AI出题</span></button>' +
              '</div>') +
        '</div>'
      );
    }).join('');

    listEl.querySelectorAll('.js-kb-card').forEach(function (card) {
      card.addEventListener('click', function () {
        window.ShuaBridge.haptic('tick');
        navigate('/kb/' + card.dataset.id);
      });
    });
    listEl.querySelectorAll('.js-kb-stop').forEach(function (btn) {
      btn.addEventListener('click', function (ev) {
        ev.stopPropagation();
        window.ShuaBridge.call('ai.cancelBatchJob', { jobId: btn.dataset.jobId }).then(function () {
          showToast('已停止提炼');
          refreshActiveJob(true);
        });
      });
    });
    listEl.querySelectorAll('.js-kb-prac').forEach(function (btn) {
      btn.addEventListener('click', function (ev) {
        ev.stopPropagation();
        window.ShuaBridge.haptic('tick');
        navigate('/practice?kbId=' + btn.dataset.id);
      });
    });
    listEl.querySelectorAll('.js-kb-del').forEach(function (btn) {
      btn.addEventListener('click', function (ev) {
        ev.stopPropagation();
        var kb = state.bases.find(function (x) { return String(x.id) === btn.dataset.id; });
        if (kb) openDeleteKbConfirm(kb);
      });
    });
  }

  function openDeleteKbConfirm(kb) {
    var panel = showModal(
      '<div class="sheet-head"><div class="sheet-title serif-title">删除知识库</div><button class="glass-icon-btn js-close-modal" style="width:28px;height:28px">' + I.close(16) + '</button></div>' +
      '<div class="sheet-body">' +
        '<div style="font-size:14px;color:var(--shua-text-secondary);margin-bottom:16px">确定删除「' + esc(kb.name) + '」及其全部知识点与图谱关联吗？原题库不会受影响。</div>' +
        '<div class="row-gap" style="justify-content:flex-end">' +
          '<button class="btn btn-ghost btn-sm js-close-modal">取消</button>' +
          '<button class="btn btn-danger btn-sm" id="confirm-del-kb">确认删除</button>' +
        '</div>' +
      '</div>',
      { dialog: true }
    );
    panel.querySelector('#confirm-del-kb').addEventListener('click', async function () {
      await window.ShuaBridge.call('knowledge.deleteBase', { kbId: kb.id });
      closeModal();
      showToast('已删除知识库');
      renderHome();
    });
  }

  /* ---------- 2. Detail: 1:1 KnowledgeDetailScreen (Non-Blocking Enter Anim) ---------- */
  async function renderKbDetail(kbId) {
    var seq = ++state.detailLoadSeq;
    mainEl.className = 'main-scroll no-pad';

    var cachedKb = (state.bases || []).find(function (x) { return Number(x.id) === kbId; }) || null;
    if (state.query.graph === 'true') state.kbTab = 'graph';
    else if (state.query.graph === 'false') state.kbTab = 'outline';
    if (state.initializedCollapseForKb !== kbId) {
      state.searchOpen = false;
      state.searchQuery = '';
      state.graphFocusNodeId = null;
    }

    var highlightIds = (state.query.highlight || '').split(',').map(Number).filter(Boolean);

    // Frame 1: mount lightweight shell immediately so GPU slide-in animation runs at 60fps
    setTopBar(
      cachedKb ? cachedKb.name : '知识库',
      '<button class="glass-icon-btn js-search-btn ' + (state.searchOpen ? 'active' : '') + '" title="搜索知识点">' + I.search(18) + '</button>' +
      '<button class="glass-icon-btn js-add-node" title="新增知识点">' + I.add(19) + '</button>' +
      '<div class="menu-anchor"><button class="glass-icon-btn js-more-menu" title="更多操作">' + I.moreVert(18) + '</button></div>',
      true
    );
    mainEl.innerHTML =
      '<div id="detail-root" style="flex:1;min-height:0;display:flex;flex-direction:column">' +
        '<div class="detail-subbar">' +
          '<div class="segmented">' +
            '<button class="seg-item ' + (state.kbTab === 'outline' ? 'active' : '') + '" disabled>文档大纲</button>' +
            '<button class="seg-item ' + (state.kbTab === 'graph' ? 'active' : '') + '" disabled>神经图谱</button>' +
          '</div>' +
        '</div>' +
        '<div class="empty-box" style="font-size:13px">正在加载知识点…</div>' +
      '</div>';
    applyPageAnim(mainEl);

    // Let slide animation start smoothly before heavy IPC + 600-row DOM build
    var animYield = new Promise(function (resolve) {
      requestAnimationFrame(function () { setTimeout(resolve, 48); });
    });

    var kbPromise = cachedKb
      ? Promise.resolve(cachedKb)
      : window.ShuaBridge.call('knowledge.listBases', {}).then(function (list) {
          state.bases = list || [];
          return state.bases.find(function (x) { return Number(x.id) === kbId; }) || null;
        });

    var fetched = await Promise.all([
      kbPromise,
      window.ShuaBridge.call('knowledge.getNodes', { kbId: kbId }),
      window.ShuaBridge.call('knowledge.getLinks', { kbId: kbId }),
      animYield
    ]);

    if (seq !== state.detailLoadSeq) return;

    var kb = fetched[0];
    if (!kb) {
      setTopBar('知识库不存在', '', true);
      mainEl.innerHTML = '<div class="empty-box">未找到该知识库</div>';
      return;
    }

    state.currentKb = kb;
    state.currentNodes = fetched[1] || [];
    state.currentLinks = fetched[2] || [];

    if (state.initializedCollapseForKb !== kbId) {
      state.initializedCollapseForKb = kbId;
      state.collapsedIds = state.currentNodes.length > 30
        ? computeDefaultCollapsedIds(state.currentNodes, 1)
        : new Set();
    }

    var titleEl = topbarEl.querySelector('.topbar-title');
    if (titleEl) titleEl.textContent = kb.name;

    topbarEl.querySelector('.js-search-btn').addEventListener('click', function () {
      window.ShuaBridge.haptic('tick');
      state.searchOpen = !state.searchOpen;
      if (!state.searchOpen) state.searchQuery = '';
      renderDetailChromeAndBody(highlightIds);
      topbarEl.querySelector('.js-search-btn').classList.toggle('active', state.searchOpen);
    });
    topbarEl.querySelector('.js-add-node').addEventListener('click', function () {
      window.ShuaBridge.haptic('tick');
      openEditNodeSheet(null, null);
    });
    topbarEl.querySelector('.js-more-menu').addEventListener('click', function (ev) {
      ev.stopPropagation();
      toggleMoreMenu(ev.currentTarget.parentElement, kb);
    });

    renderDetailChromeAndBody(highlightIds);
    refreshActiveJob(false);
  }

  function toggleMoreMenu(anchor, kb) {
    closeDropdownMenu();
    if (state.menuOpen) {
      state.menuOpen = false;
      syncBackState();
      return;
    }
    state.menuOpen = true;
    syncBackState();
    var menu = document.createElement('div');
    menu.className = 'dropdown-menu';
    menu.innerHTML =
      '<button class="dropdown-item" data-act="practice">' + I.autoAwesome(16) + '<span>AI 定制出题</span></button>' +
      '<button class="dropdown-item" data-act="md">' + I.description(16) + '<span>导出为 Markdown (.md)</span></button>' +
      '<button class="dropdown-item" data-act="kbk">' + I.exportBox(16) + '<span>导出知识库 (.kbk)</span></button>';
    anchor.appendChild(menu);

    function dismissOnce() {
      state.menuOpen = false;
      closeDropdownMenu();
      syncBackState();
      document.removeEventListener('click', dismissOnce);
    }
    setTimeout(function () { document.addEventListener('click', dismissOnce); }, 0);

    menu.querySelectorAll('.dropdown-item').forEach(function (item) {
      item.addEventListener('click', async function (ev) {
        ev.stopPropagation();
        var act = item.dataset.act;
        dismissOnce();
        if (act === 'practice') {
          navigate('/practice?kbId=' + kb.id);
        } else if (act === 'md') {
          var md = exportKnowledgeMarkdown(kb, state.currentNodes);
          var okMd = await window.ShuaBridge.call('host.exportBinaryFile', {
            fileName: kb.name + '.md',
            mimeType: 'text/markdown',
            textUtf8: md
          });
          if (okMd) showToast('已导出 Markdown');
        } else if (act === 'kbk') {
          var b64 = await window.ShuaBridge.call('knowledge.exportKbkBase64', { kbId: kb.id });
          var okKbk = await window.ShuaBridge.call('host.exportBinaryFile', {
            fileName: kb.name + '.kbk',
            mimeType: 'application/octet-stream',
            dataBase64: b64
          });
          if (okKbk) showToast('已导出 .kbk 知识库包');
        }
      });
    });
  }

  function renderDetailChromeAndBody(highlightIds) {
    destroyGraph();
    var root = document.getElementById('detail-root');
    if (!root) return;

    var totalC = 0, totalT = 0;
    state.currentNodes.forEach(function (n) { totalC += (n.masteryCorrect || 0); totalT += (n.masteryTotal || 0); });
    var masteryHtml = '';
    if (totalT > 0) {
      var pct = Math.round((totalC * 100) / totalT);
      var cls = pct >= 75 ? 'chip-ok' : (pct >= 50 ? 'chip-amber' : 'chip-danger');
      masteryHtml = '<span class="chip ' + cls + '">掌握 ' + pct + '%</span>';
    } else {
      masteryHtml = '<span class="mono" style="font-size:12px;color:var(--shua-text-secondary)">' + state.currentNodes.length + ' 节点</span>';
    }

    var anyCollapsed = state.collapsedIds.size > 0;
    root.innerHTML =
      (state.searchOpen
        ? '<div class="search-bar-wrap"><input class="input" id="detail-search-inp" placeholder="搜索知识点标题、关键词或内容…" value="' + esc(state.searchQuery) + '" /></div>'
        : '') +
      (!state.searchQuery.trim()
        ? '<div class="detail-subbar">' +
            '<div class="segmented">' +
              '<button class="seg-item ' + (state.kbTab === 'outline' ? 'active' : '') + '" data-tab="outline">文档大纲</button>' +
              '<button class="seg-item ' + (state.kbTab === 'graph' ? 'active' : '') + '" data-tab="graph">神经图谱</button>' +
            '</div>' +
            '<div style="flex:1"></div>' +
            (state.kbTab === 'outline' && state.currentNodes.length > 0
              ? '<button class="unfold-btn js-toggle-all">' + (anyCollapsed ? I.unfoldMore(15) + '<span>展开</span>' : I.unfoldLess(15) + '<span>收起</span>') + '</button>'
              : '') +
            masteryHtml +
          '</div>'
        : '') +
      '<div id="detail-job-slot"></div>' +
      '<div id="detail-stage" style="flex:1;min-height:0;display:flex;flex-direction:column;position:relative"></div>';

    var searchInp = root.querySelector('#detail-search-inp');
    if (searchInp) {
      searchInp.addEventListener('input', function () {
        state.searchQuery = searchInp.value;
        renderDetailStage(highlightIds);
      });
    }

    root.querySelectorAll('.seg-item').forEach(function (btn) {
      btn.addEventListener('click', function () {
        window.ShuaBridge.haptic('tick');
        state.kbTab = btn.dataset.tab;
        renderDetailChromeAndBody(highlightIds);
      });
    });

    var toggleAll = root.querySelector('.js-toggle-all');
    if (toggleAll) {
      toggleAll.addEventListener('click', function () {
        window.ShuaBridge.haptic('tick');
        if (state.collapsedIds.size > 0) state.collapsedIds = new Set();
        else state.collapsedIds = computeDefaultCollapsedIds(state.currentNodes, 1);
        renderDetailChromeAndBody(highlightIds);
      });
    }

    renderDetailStage(highlightIds);
    renderJobBannerIfVisible();
  }

  function renderDetailStage(highlightIds) {
    destroyGraph();
    var stage = document.getElementById('detail-stage');
    if (!stage) return;

    // Search results mode
    var q = state.searchQuery.trim().toLowerCase();
    if (q) {
      var hits = state.currentNodes.filter(function (n) {
        return (n.title || '').toLowerCase().indexOf(q) !== -1 ||
          (n.summary || '').toLowerCase().indexOf(q) !== -1 ||
          (n.contentMarkdown || '').toLowerCase().indexOf(q) !== -1;
      });
      if (hits.length === 0) {
        stage.innerHTML = '<div class="empty-box">未找到与「' + esc(state.searchQuery) + '」相关的知识点</div>';
        return;
      }
      stage.innerHTML =
        '<div class="main-scroll" style="padding-top:6px">' +
          '<div style="font-size:12px;color:var(--shua-text-secondary);margin-bottom:8px">找到 ' + hits.length + ' 个匹配节点</div>' +
          hits.slice(0, 60).map(function (n) {
            return (
              '<div class="paper-card clickable js-sr-row" data-id="' + n.id + '" style="padding:12px">' +
                '<div class="row-gap" style="justify-content:space-between;flex-wrap:nowrap">' +
                  '<strong style="flex:1;min-width:0;overflow:hidden;text-overflow:ellipsis;white-space:nowrap">' + esc(n.title) + '</strong>' +
                  '<button class="btn btn-soft btn-sm js-sr-locate" data-id="' + n.id + '">图谱定位</button>' +
                '</div>' +
                (n.summary ? '<div class="doc-summary" style="margin-top:4px">' + esc(n.summary) + '</div>' : '') +
              '</div>'
            );
          }).join('') +
        '</div>';
      stage.querySelectorAll('.js-sr-row').forEach(function (el) {
        el.addEventListener('click', function () {
          var nd = state.currentNodes.find(function (x) { return String(x.id) === el.dataset.id; });
          if (nd) openNodeViewerSheet(nd);
        });
      });
      stage.querySelectorAll('.js-sr-locate').forEach(function (btn) {
        btn.addEventListener('click', function (ev) {
          ev.stopPropagation();
          state.graphFocusNodeId = Number(btn.dataset.id);
          state.searchOpen = false;
          state.searchQuery = '';
          state.kbTab = 'graph';
          renderDetailChromeAndBody(highlightIds);
        });
      });
      return;
    }

    // Neural Graph mode
    if (state.kbTab === 'graph') {
      window.ShuaBridge.call('knowledge.getGraphSettings', {}).catch(function () { return null; }).then(function (gs) {
        var curStage = document.getElementById('detail-stage');
        if (!curStage || state.kbTab !== 'graph') return;
        state.graphCtrl = window.ShuaGraph.create(curStage, {
          nodes: state.currentNodes,
          links: state.currentLinks,
          highlightIds: highlightIds,
          focusNodeId: state.graphFocusNodeId,
          settings: gs || window.ShuaGraph.DEFAULT_SETTINGS,
          onOpenNode: function (node) { openNodeViewerSheet(node); },
          onPracticeNode: function (node) {
            var ids = collectSubtreeIds(state.currentNodes, node.id);
            navigate('/practice?kbId=' + state.currentKb.id + '&nodeIds=' + ids.join(','));
          }
        });
      });
      return;
    }

    // Document Flow Outline mode
    var rows = flattenOutlineTree(state.currentNodes, state.collapsedIds);
    if (rows.length === 0) {
      var isBuilding = state.currentKb && state.currentKb.status === 'BUILDING';
      stage.innerHTML =
        '<div class="empty-box">' +
          '<div class="serif-title" style="font-size:17px;font-weight:600;margin-bottom:6px;color:var(--shua-text)">' +
            (isBuilding ? '正在后台并发提炼中…' : '暂无知识点内容') +
          '</div>' +
          '<div style="font-size:13px">' +
            (isBuilding ? '首批章节提炼完成后将自动刷新展示，请稍候。' : '点击右上角添加按钮可手动新建多级节点。') +
          '</div>' +
        '</div>';
      return;
    }

    var linkCountByNode = Object.create(null);
    state.currentLinks.forEach(function (l) {
      linkCountByNode[l.fromNodeId] = (linkCountByNode[l.fromNodeId] || 0) + 1;
      linkCountByNode[l.toNodeId] = (linkCountByNode[l.toNodeId] || 0) + 1;
    });

    var hlSet = new Set(highlightIds || []);
    stage.innerHTML =
      '<div class="outline-stage anim-tab">' +
        '<div class="outline-sheet" id="outline-list">' +
          rows.map(function (r, idx) {
            var n = r.node;
            var d = Math.min(r.depth, 5);
            var isCollapsed = state.collapsedIds.has(n.id);
            var step = 20;
            var padLeft = d === 0 ? 10 : (18 + d * step);
            var guidesHtml = '';
            if (d > 0) {
              var gParts = [];
              for (var lv = 0; lv < d - 1; lv++) {
                if (r.ancestorGuides[lv + 1]) {
                  gParts.push('<span class="doc-guide-col" style="left:' + (lv * step + 9) + 'px"></span>');
                }
              }
              var curX = (d - 1) * step + 9;
              var vHeight = r.isLastSibling ? '19px' : '100%';
              gParts.push('<span class="doc-branch-v" style="left:' + curX + 'px;height:' + vHeight + '"></span>');
              gParts.push('<span class="doc-branch-h" style="left:' + curX + 'px"></span>');
              guidesHtml = '<div class="doc-guides">' + gParts.join('') + '</div>';
            }

            var rate = r.subtreeRate;
            var masteryColor = rate == null ? 'rgba(144,136,123,0.5)' : (rate >= 0.75 ? 'var(--shua-ok)' : (rate >= 0.5 ? 'var(--shua-amber)' : 'var(--shua-danger)'));

            var metaParts = [];
            if (r.hasChildren) metaParts.push(isCollapsed ? ('展开 ' + r.childCount + ' 项') : (r.childCount + ' 子项'));
            if (linkCountByNode[n.id]) metaParts.push(linkCountByNode[n.id] + ' 关联');
            if (Array.isArray(n.keywords) && n.keywords.length) metaParts.push(n.keywords.slice(0, 3).map(function (k) { return '#' + k; }).join(' '));

            var titleCls = d === 0 ? 'd0' : (d === 1 ? 'd1' : (d === 2 ? 'd2' : 'd3'));
            return (
              (d === 0 && idx > 0 ? '<div class="outline-chapter-divider"></div>' : '') +
              '<div class="doc-row ' + (d === 0 ? 'depth-0 ' : '') + (hlSet.has(n.id) ? 'highlight' : '') + '" data-id="' + n.id + '" style="padding-left:' + padLeft + 'px">' +
                guidesHtml +
                (d === 0 ? '<span class="doc-chapter-bar"></span>' : '') +
                (r.hasChildren
                  ? '<button class="doc-chevron js-toggle" data-id="' + n.id + '">' + (isCollapsed ? I.expandMore(17) : I.expandLess(17)) + '</button>'
                  : (d > 0 ? '<span class="doc-leaf-dot" style="background:' + masteryColor + '"></span>' : '')) +
                '<div class="doc-content">' +
                  '<div class="doc-title ' + titleCls + '">' + renderOutlineTitleHtml(r.prefix, n.title, r.depth) + '</div>' +
                  (n.summary ? '<div class="doc-summary">' + window.ShuaMarkdown.renderInlineMath(n.summary) + '</div>' : '') +
                  (metaParts.length ? '<div class="doc-meta">' + esc(metaParts.join('  ·  ')) + '</div>' : '') +
                '</div>' +
                (rate != null ? '<span class="doc-mastery mono" style="color:' + masteryColor + '">' + Math.round(rate * 100) + '%</span>' : '') +
              '</div>'
            );
          }).join('') +
        '</div>' +
        (rows.length >= 12
          ? '<div class="fast-scroller-rail" id="fast-rail">' +
              '<div class="fast-scroller-track"><div class="fast-scroller-thumb" id="fast-thumb"></div></div>' +
              '<div class="fast-scroller-bubble" id="fast-bubble" style="display:none"></div>' +
            '</div>'
          : '') +
        '<div class="outline-fab-bar">' +
          '<button class="outline-fab-btn js-fab-prac">' + I.autoAwesome(16) + '<span>基于此知识库 AI 定制出题</span></button>' +
        '</div>' +
      '</div>';

    stage.querySelectorAll('.js-toggle').forEach(function (btn) {
      btn.addEventListener('click', function (ev) {
        ev.stopPropagation();
        window.ShuaBridge.haptic('tick');
        var id = Number(btn.dataset.id);
        if (state.collapsedIds.has(id)) state.collapsedIds.delete(id);
        else state.collapsedIds.add(id);
        renderDetailChromeAndBody(highlightIds);
      });
    });

    stage.querySelectorAll('.doc-row').forEach(function (el) {
      el.addEventListener('click', function () {
        window.ShuaBridge.haptic('tick');
        var id = Number(el.dataset.id);
        var nd = state.currentNodes.find(function (x) { return x.id === id; });
        if (nd) openNodeViewerSheet(nd);
      });
    });

    stage.querySelector('.js-fab-prac').addEventListener('click', function () {
      window.ShuaBridge.haptic('tick');
      navigate('/practice?kbId=' + state.currentKb.id);
    });

    if (rows.length >= 12) {
      bindFastScroller(
        document.getElementById('outline-list'),
        document.getElementById('fast-rail'),
        document.getElementById('fast-thumb'),
        document.getElementById('fast-bubble'),
        rows
      );
    }
  }

  /* ---------- Node Detail Sheet + AI SVG/HTML Diagram ---------- */
  function openNodeViewerSheet(node) {
    var mdHtml = window.ShuaMarkdown.render(node.contentMarkdown || (node.summary || '_暂无正文笔记_'));
    var panel = showModal(
      '<div class="sheet-head">' +
        '<div class="sheet-title serif-title">' + esc(node.title) + '</div>' +
        '<button class="pill-btn pill-btn-soft js-ai-diagram">' + I.autoAwesome(14) + '<span>原理图</span></button>' +
        '<button class="btn btn-soft btn-sm js-edit-node">' + I.edit(14) + '<span>编辑</span></button>' +
        '<button class="glass-icon-btn js-close-modal" style="width:30px;height:30px">' + I.close(16) + '</button>' +
      '</div>' +
      '<div class="sheet-body">' +
        (node.summary ? '<div class="paper-card" style="padding:10px 12px;font-size:13px;color:var(--shua-text-secondary)">' + window.ShuaMarkdown.renderInlineMath(node.summary) + '</div>' : '') +
        '<div id="node-md-body">' + mdHtml + '</div>' +
        '<div class="row-gap" style="margin-top:18px">' +
          '<button class="btn btn-soft btn-sm js-add-child">' + I.add(15) + '<span>子节点</span></button>' +
          '<button class="btn btn-primary btn-sm js-prac-node">' + I.autoAwesome(15) + '<span>以此节点出题</span></button>' +
          '<button class="btn btn-danger btn-sm js-del-node">' + I.delete(15) + '<span>删除</span></button>' +
        '</div>' +
      '</div>'
    );

    window.ShuaMarkdown.hydrateAssets(panel.querySelector('#node-md-body'));
    panel.querySelector('.js-ai-diagram').addEventListener('click', function () { openDiagramGeneratorSheet(node); });
    panel.querySelector('.js-edit-node').addEventListener('click', function () { openEditNodeSheet(node, node.parentId); });
    panel.querySelector('.js-add-child').addEventListener('click', function () { openEditNodeSheet(null, node.id); });
    panel.querySelector('.js-prac-node').addEventListener('click', function () {
      var ids = collectSubtreeIds(state.currentNodes, node.id);
      navigate('/practice?kbId=' + node.kbId + '&nodeIds=' + ids.join(','));
    });
    panel.querySelector('.js-del-node').addEventListener('click', async function () {
      await window.ShuaBridge.call('knowledge.deleteNode', { kbId: node.kbId, nodeId: node.id });
      closeModal();
      showToast('已删除节点');
      renderKbDetail(node.kbId);
    });
  }

  function openDiagramGeneratorSheet(node) {
    var generated = null;
    var panel = showModal(
      '<div class="sheet-head"><div class="sheet-title serif-title">AI 生成原理图</div><button class="glass-icon-btn js-close-modal" style="width:30px;height:30px">' + I.close(16) + '</button></div>' +
      '<div class="sheet-body">' +
        '<div class="section-label">原理图格式</div>' +
        '<div class="segmented" style="margin-bottom:10px">' +
          '<button class="seg-item active" data-fmt="svg">SVG 矢量原理图</button>' +
          '<button class="seg-item" data-fmt="html">交互式 HTML</button>' +
        '</div>' +
        '<div class="section-label">补充说明（可选）</div>' +
        '<textarea class="textarea" id="diag-prompt" placeholder="例如：画出结构/通路关系图，标注关键节点与流向"></textarea>' +
        '<div class="row-gap" style="margin-top:10px">' +
          '<button class="btn btn-primary btn-sm" id="diag-gen-btn">' + I.autoAwesome(15) + '<span>开始生成</span></button>' +
          '<button class="btn btn-soft btn-sm" id="diag-save-btn" disabled>保存到节点笔记</button>' +
        '</div>' +
        '<div id="diag-preview" style="margin-top:12px"></div>' +
      '</div>'
    );

    var fmt = 'svg';
    panel.querySelectorAll('.seg-item').forEach(function (b) {
      b.addEventListener('click', function () {
        fmt = b.dataset.fmt;
        panel.querySelectorAll('.seg-item').forEach(function (x) { x.classList.toggle('active', x === b); });
      });
    });

    var genBtn = panel.querySelector('#diag-gen-btn');
    var saveBtn = panel.querySelector('#diag-save-btn');
    var preview = panel.querySelector('#diag-preview');

    genBtn.addEventListener('click', async function () {
      genBtn.disabled = true;
      genBtn.textContent = '生成中…';
      preview.innerHTML = '<div class="paper-card">AI 正在绘制原理图，请稍候…</div>';
      try {
        generated = await window.ShuaAiWorkflows.generateNodeDiagram(node, fmt, panel.querySelector('#diag-prompt').value);
        if (generated.format === 'svg') {
          preview.innerHTML = '<div class="diagram-card"><div class="diagram-header"><span>SVG 预览</span></div><div class="diagram-svg-box">' + generated.code + '</div></div>';
        } else {
          preview.innerHTML = '<div class="diagram-card"><div class="diagram-header"><span>HTML 交互预览</span></div><iframe class="diagram-iframe" sandbox="allow-scripts"></iframe></div>';
          preview.querySelector('iframe').srcdoc = generated.code;
        }
        saveBtn.disabled = false;
      } catch (e) {
        preview.innerHTML = '<div class="paper-card" style="color:var(--shua-danger)">' + esc(e.message || '生成失败') + '</div>';
      } finally {
        genBtn.disabled = false;
        genBtn.innerHTML = I.autoAwesome(15) + '<span>重新生成</span>';
      }
    });

    saveBtn.addEventListener('click', async function () {
      if (!generated) return;
      saveBtn.disabled = true;
      try {
        await window.ShuaAiWorkflows.saveDiagramToNode(node, generated, node.title + ' · 原理图');
        showToast('已保存原理图到节点');
        closeModal();
        await renderKbDetail(node.kbId);
      } catch (e) {
        saveBtn.disabled = false;
        showToast('保存失败：' + (e.message || '未知错误'));
      }
    });
  }

  function openEditNodeSheet(node, parentId) {
    var isNew = !node;
    var panel = showModal(
      '<div class="sheet-head"><div class="sheet-title serif-title">' + (isNew ? '新增知识点' : '编辑知识点') + '</div><button class="glass-icon-btn js-close-modal" style="width:30px;height:30px">' + I.close(16) + '</button></div>' +
      '<div class="sheet-body">' +
        '<div class="section-label">标题</div>' +
        '<input class="input" id="nd-title" value="' + esc(node ? node.title : '') + '" placeholder="知识点名称" />' +
        '<div class="section-label">核心摘要</div>' +
        '<input class="input" id="nd-summary" value="' + esc(node && node.summary || '') + '" placeholder="一句话总结" />' +
        '<div class="section-label">详细笔记（支持 Markdown / 公式 / shua://asset 原理图）</div>' +
        '<textarea class="textarea" id="nd-md" style="min-height:170px">' + esc(node ? node.contentMarkdown : '') + '</textarea>' +
        '<button class="btn btn-primary" style="width:100%;margin-top:12px" id="nd-save">保存</button>' +
      '</div>'
    );
    panel.querySelector('#nd-save').addEventListener('click', async function () {
      var title = panel.querySelector('#nd-title').value.trim();
      if (!title) { showToast('标题不能为空'); return; }
      var summary = panel.querySelector('#nd-summary').value.trim();
      var md = panel.querySelector('#nd-md').value;
      if (isNew) {
        await window.ShuaBridge.call('knowledge.addNode', {
          kbId: state.currentKb.id,
          parentId: parentId || null,
          title: title,
          summary: summary || null,
          contentMarkdown: md,
          keywords: []
        });
      } else {
        await window.ShuaBridge.call('knowledge.updateNode', {
          nodeId: node.id,
          title: title,
          summary: summary || null,
          contentMarkdown: md
        });
      }
      closeModal();
      showToast('已保存');
      renderKbDetail(state.currentKb.id);
    });
  }

  /* ---------- 3. Create Knowledge Base: 1:1 CreateKnowledgeDialog ---------- */
  async function renderCreateKb() {
    mainEl.className = 'main-scroll';
    setTopBar('新建知识库', '', true);
    var res = await Promise.all([
      window.ShuaBridge.call('bank.list', {}),
      window.ShuaBridge.call('knowledge.listStylePresets', {}).catch(function () { return []; })
    ]);
    var banks = res[0] || [];
    var presets = res[1] || [];

    var preBankId = state.query.bankId ? Number(state.query.bankId) : (banks[0] ? banks[0].id : null);
    var form = {
      sourceMode: preBankId ? 'BANK' : (banks.length ? 'BANK' : 'DOC'),
      bankId: preBankId,
      pickedFileName: null,
      sourceText: '',
      name: '',
      selectedStyles: new Set(['EXAM_CRAM']),
      customPrompt: ''
    };

    if (form.bankId) {
      var initB = banks.find(function (b) { return b.id === form.bankId; });
      if (initB) form.name = initB.name + ' · 知识库';
    }

    mainEl.innerHTML =
      '<div class="paper-card">' +
        '<div class="section-label" style="margin-top:0">1. 内容来源</div>' +
        '<div class="grid-row-2" id="ck-src-grid">' +
          '<button type="button" class="grid-opt ' + (form.sourceMode === 'BANK' ? 'selected' : '') + '" data-src="BANK">从已有题库提炼</button>' +
          '<button type="button" class="grid-opt ' + (form.sourceMode === 'DOC' ? 'selected' : '') + '" data-src="DOC">上传文档建库</button>' +
        '</div>' +

        '<div id="ck-bank-block" style="' + (form.sourceMode === 'BANK' ? '' : 'display:none') + '">' +
          '<div class="section-label">选择题库</div>' +
          '<div class="custom-select-wrap" id="ck-bank-dd"><button type="button" class="custom-select-btn"></button></div>' +
        '</div>' +

        '<div id="ck-doc-block" style="' + (form.sourceMode === 'DOC' ? '' : 'display:none') + '">' +
          '<div class="section-label">导入文档或粘贴文本（PDF / Word / TXT / MD）</div>' +
          '<div class="row-gap" style="margin-bottom:8px">' +
            '<button type="button" class="btn btn-soft btn-sm" id="ck-pick-file">' + I.fileOpen(16) + '<span>选择本地文档</span></button>' +
            '<span id="ck-file-name" style="font-size:12px;color:var(--shua-text-secondary)"></span>' +
          '</div>' +
          '<textarea class="textarea" id="ck-text" placeholder="也可直接粘贴讲义、教材章节或大纲内容…"></textarea>' +
        '</div>' +

        '<div class="section-label">2. 知识库名称</div>' +
        '<input class="input" id="ck-name" value="' + esc(form.name) + '" placeholder="例如：医学微生物学核心考点" />' +

        '<div class="section-label">3. 提炼风格（可多选）</div>' +
        '<div class="custom-select-wrap" id="ck-style-dd"><button type="button" class="custom-select-btn"></button></div>' +

        '<div class="section-label">4. 自定义风格指令（选填 · 最高优先级）</div>' +
        '<textarea class="textarea" id="ck-custom-style" style="min-height:76px" placeholder="例如：重点对比机制异同，多用表格与公式（填写后将覆盖上方预设风格）"></textarea>' +
        (presets.length
          ? '<div class="row-gap" style="margin-top:8px" id="ck-presets">' +
              presets.map(function (p, i) {
                return '<button type="button" class="chip chip-brand" style="border:none;cursor:pointer;padding:4px 10px" data-idx="' + i + '">' + esc(p.name) + '</button>';
              }).join('') +
            '</div>'
          : '') +
        '<div class="row-gap" style="margin-top:8px">' +
          '<button type="button" class="btn btn-soft btn-sm" id="ck-save-preset">存为常用预设</button>' +
        '</div>' +

        '<button type="button" class="btn btn-primary" style="width:100%;margin-top:16px" id="ck-submit">' + I.autoAwesome(17) + '<span>开始并发 AI 提炼</span></button>' +
      '</div>';
    applyPageAnim(mainEl);

    mainEl.querySelectorAll('#ck-src-grid .grid-opt').forEach(function (btn) {
      btn.addEventListener('click', function () {
        window.ShuaBridge.haptic('tick');
        form.sourceMode = btn.dataset.src;
        mainEl.querySelectorAll('#ck-src-grid .grid-opt').forEach(function (b) { b.classList.toggle('selected', b === btn); });
        mainEl.querySelector('#ck-bank-block').style.display = form.sourceMode === 'BANK' ? '' : 'none';
        mainEl.querySelector('#ck-doc-block').style.display = form.sourceMode === 'DOC' ? '' : 'none';
      });
    });

    attachCustomDropdown(mainEl.querySelector('#ck-bank-dd'), {
      getLabelHtml: function () {
        var b = banks.find(function (x) { return x.id === form.bankId; });
        return b ? (esc(b.name) + ' <span style="color:var(--shua-text-secondary);font-size:12px">(' + b.questionCount + ' 题)</span>') : '<span style="color:var(--shua-text-secondary)">暂无可用题库</span>';
      },
      getItems: function () {
        return banks.map(function (b) {
          return { value: b.id, label: b.name, desc: b.questionCount + ' 题', active: b.id === form.bankId };
        });
      },
      onSelect: function (val, close) {
        form.bankId = val;
        var b = banks.find(function (x) { return x.id === val; });
        var nameInp = mainEl.querySelector('#ck-name');
        if (b && (!nameInp.value.trim() || nameInp.value.indexOf(' · 知识库') !== -1)) {
          nameInp.value = b.name + ' · 知识库';
        }
        close();
      }
    });

    attachCustomDropdown(mainEl.querySelector('#ck-style-dd'), {
      getLabelHtml: function () {
        var labels = KB_STYLE_PRESETS.filter(function (p) { return form.selectedStyles.has(p.key); }).map(function (p) { return p.label; });
        return esc(labels.length ? labels.join(' + ') : '请选择提炼风格');
      },
      getItems: function () {
        return KB_STYLE_PRESETS.map(function (p) {
          return { value: p.key, label: p.label, desc: p.desc, active: form.selectedStyles.has(p.key), multi: true };
        });
      },
      onSelect: function (val, close, refresh) {
        if (form.selectedStyles.has(val)) {
          if (form.selectedStyles.size > 1) form.selectedStyles.delete(val);
        } else {
          form.selectedStyles.add(val);
        }
        refresh();
      }
    });

    mainEl.querySelectorAll('#ck-presets [data-idx]').forEach(function (el) {
      el.addEventListener('click', function () {
        var p = presets[Number(el.dataset.idx)];
        if (p) mainEl.querySelector('#ck-custom-style').value = p.prompt;
      });
    });

    mainEl.querySelector('#ck-save-preset').addEventListener('click', async function () {
      var prompt = mainEl.querySelector('#ck-custom-style').value.trim();
      if (!prompt) { showToast('请先输入自定义风格指令'); return; }
      await window.ShuaBridge.call('knowledge.saveStylePreset', { name: prompt.slice(0, 12), prompt: prompt });
      showToast('已保存风格预设');
    });

    mainEl.querySelector('#ck-pick-file').addEventListener('click', async function () {
      var picked = await window.ShuaBridge.call('host.pickFileText', {});
      if (!picked) return;
      form.pickedFileName = picked.fileName;
      mainEl.querySelector('#ck-file-name').textContent = picked.fileName;
      mainEl.querySelector('#ck-text').value = picked.text || '';
      if (!mainEl.querySelector('#ck-name').value.trim() && picked.fileName) {
        mainEl.querySelector('#ck-name').value = picked.fileName.replace(/\.[^.]+$/, '');
      }
    });

    mainEl.querySelector('#ck-submit').addEventListener('click', async function () {
      var btn = mainEl.querySelector('#ck-submit');
      btn.disabled = true;
      try {
        var meta = await window.ShuaAiWorkflows.startKnowledgeBuildJob({
          name: mainEl.querySelector('#ck-name').value.trim() || '未命名知识库',
          bankId: form.sourceMode === 'BANK' ? form.bankId : null,
          sourceFileName: form.sourceMode === 'DOC' ? form.pickedFileName : null,
          sourceText: form.sourceMode === 'DOC' ? mainEl.querySelector('#ck-text').value : '',
          styleKey: Array.from(form.selectedStyles).join(','),
          customStylePrompt: mainEl.querySelector('#ck-custom-style').value.trim()
        });
        showToast('已启动后台并发提炼，退出页面也会自动完成');
        navigate('/kb/' + meta.kbId, { replace: true, dir: 'push' });
        refreshActiveJob(false);
      } catch (e) {
        btn.disabled = false;
        showToast(e.message || '启动失败');
      }
    });
  }

  /* ---------- 4. AI Practice Setup: 1:1 AiPracticeSetupScreen ---------- */
  async function renderPracticeSetup() {
    mainEl.className = 'main-scroll';
    setTopBar('AI 定制出题', '', true);

    var fetched = await Promise.all([
      window.ShuaBridge.call('knowledge.listBases', {}),
      window.ShuaBridge.call('knowledge.listStylePresets', {}).catch(function () { return []; })
    ]);
    var bases = fetched[0] || [];
    var presets = fetched[1] || [];

    var initKbId = Number(state.query.kbId) || (bases[0] && bases[0].id) || 0;
    var preNodeIds = new Set((state.query.nodeIds || '').split(',').map(Number).filter(Boolean));
    var nodes = initKbId ? await window.ShuaBridge.call('knowledge.getNodes', { kbId: initKbId }) : [];

    var pr = {
      sourceMode: bases.length ? 'KB' : 'DOC',
      kbId: initKbId,
      nodes: nodes || [],
      selectedNodeIds: new Set(),
      pickedFileName: null,
      sourceText: '',
      count: 10,
      selectedTypes: new Set(['SINGLE']),
      difficulty: 'MIXED',
      customStylePrompt: ''
    };

    function initSelectedNodes(nodeList, explicitIds) {
      pr.selectedNodeIds = new Set();
      if (explicitIds && explicitIds.size > 0) {
        explicitIds.forEach(function (id) { pr.selectedNodeIds.add(id); });
      }
      // Empty set means "全库" (just like native AiPracticeSetupScreen: empty = full KB)
    }
    initSelectedNodes(pr.nodes, preNodeIds);

    mainEl.innerHTML =
      '<div class="paper-card">' +
        '<div class="section-label" style="margin-top:0">1. 知识来源</div>' +
        '<div class="grid-row-2" id="pr-src-grid">' +
          '<button type="button" class="grid-opt ' + (pr.sourceMode === 'KB' ? 'selected' : '') + '" data-src="KB">已有知识库</button>' +
          '<button type="button" class="grid-opt ' + (pr.sourceMode === 'DOC' ? 'selected' : '') + '" data-src="DOC">上传知识文档</button>' +
        '</div>' +

        '<div id="pr-kb-section" style="' + (pr.sourceMode === 'KB' ? '' : 'display:none') + '">' +
          '<div class="section-label">选择知识库</div>' +
          '<div class="custom-select-wrap" id="pr-kb-dd"><button type="button" class="custom-select-btn"></button></div>' +

          '<div class="section-label" style="margin-top:12px">' +
            '<span id="pr-scope-label">知识范围：全库</span>' +
            '<div class="row-gap" style="gap:6px">' +
              '<button type="button" class="btn btn-soft btn-sm" id="pr-pick-weak" style="display:none;padding:4px 9px;font-size:11.5px">仅选薄弱</button>' +
              '<button type="button" class="btn btn-soft btn-sm" id="pr-toggle-all" style="padding:4px 9px;font-size:11.5px">全选</button>' +
            '</div>' +
          '</div>' +
          '<div class="practice-tree-wrap" id="pr-tree-wrap">' +
            '<div class="practice-tree-scroll" id="pr-tree-scroll"></div>' +
            '<div class="practice-tree-rail" id="pr-tree-rail" style="display:none">' +
              '<div class="fast-scroller-track"><div class="fast-scroller-thumb" id="pr-tree-thumb"></div></div>' +
              '<div class="fast-scroller-bubble" id="pr-tree-bubble" style="display:none"></div>' +
            '</div>' +
          '</div>' +
        '</div>' +

        '<div id="pr-doc-section" style="' + (pr.sourceMode === 'DOC' ? '' : 'display:none') + '">' +
          '<div class="section-label">上传或粘贴知识文档</div>' +
          '<div class="row-gap" style="margin-bottom:8px">' +
            '<button type="button" class="btn btn-soft btn-sm" id="pr-pick-file">' + I.fileOpen(16) + '<span>选择本地文档</span></button>' +
            '<span id="pr-file-name" style="font-size:12px;color:var(--shua-text-secondary)"></span>' +
          '</div>' +
          '<textarea class="textarea" id="pr-doc-text" placeholder="可选择 PDF / Word / TXT / MD，或直接粘贴章节笔记…"></textarea>' +
        '</div>' +
      '</div>' +

      '<div class="paper-card">' +
        '<div class="section-label" style="margin-top:0">' +
          '<span>2. 题目数量</span>' +
          '<span class="mono" id="pr-count-badge" style="color:var(--shua-primary-deep);font-size:13px;font-weight:700">10 题</span>' +
        '</div>' +
        '<input class="input" id="pr-count-inp" type="number" min="1" max="200" value="10" placeholder="输入 1–200 之间的题数" />' +
        '<div class="support-text" id="pr-count-hint">支持 1–200 题，大题量将自动分批并发生成</div>' +
        '<div class="grid-row-4" id="pr-count-grid" style="margin-top:10px">' +
          [10, 20, 50, 100].map(function (n) {
            return '<button type="button" class="grid-opt ' + (n === 10 ? 'selected' : '') + '" data-count="' + n + '">' + n + ' 题</button>';
          }).join('') +
        '</div>' +

        '<div class="section-label" style="margin-top:16px">3. 题型选择（可多选）</div>' +
        '<div class="grid-row-3" id="pr-type-grid">' +
          PRACTICE_QUESTION_TYPES.map(function (t) {
            return '<button type="button" class="grid-opt ' + (pr.selectedTypes.has(t.key) ? 'selected' : '') + '" data-type="' + t.key + '">' + esc(t.label) + '</button>';
          }).join('') +
        '</div>' +

        '<div class="section-label" style="margin-top:16px">4. 难度梯度</div>' +
        '<div class="custom-select-wrap" id="pr-diff-dd"><button type="button" class="custom-select-btn"></button></div>' +

        '<div class="section-label" style="margin-top:16px">' +
          '<span>5. 自定义出题风格（选填 · 最高优先级）</span>' +
          '<button type="button" class="btn btn-ghost btn-sm" id="pr-clear-custom" style="padding:2px 6px;font-size:11.5px">' + I.close(14) + '<span>清空</span></button>' +
        '</div>' +
        '<textarea class="textarea" id="pr-custom" style="min-height:80px" placeholder="例如：结合临床病例设问、侧重易混概念辨析、全部给出详细对比表…"></textarea>' +
        '<div class="grid-row-3" id="pr-tpl-grid" style="margin-top:8px">' +
          PRACTICE_STYLE_TEMPLATES.map(function (tpl, idx) {
            return '<button type="button" class="grid-opt" data-tpl="' + idx + '" style="font-size:12px">' + esc(tpl.label) + '</button>';
          }).join('') +
        '</div>' +
        (presets.length
          ? '<div class="row-gap" style="margin-top:8px" id="pr-saved-presets">' +
              presets.map(function (p, i) {
                return '<button type="button" class="chip chip-brand" style="border:none;cursor:pointer;padding:4px 10px" data-idx="' + i + '">' + esc(p.name) + '</button>';
              }).join('') +
            '</div>'
          : '') +
        '<div class="row-gap" style="margin-top:8px">' +
          '<button type="button" class="btn btn-soft btn-sm" id="pr-save-preset">存为常用预设</button>' +
        '</div>' +
      '</div>' +

      '<button type="button" class="btn btn-primary" style="width:100%;margin-top:4px;margin-bottom:24px;height:46px" id="pr-start">' +
        I.autoAwesome(17) + '<span>开始生成 AI 练习题</span>' +
      '</button>';
    applyPageAnim(mainEl);

    // Practice Node Tree renderer (all expanded by default, with left guide lines & fast scroller)
    function renderPracticeNodeTree() {
      var scrollEl = mainEl.querySelector('#pr-tree-scroll');
      var railEl = mainEl.querySelector('#pr-tree-rail');
      var thumbEl = mainEl.querySelector('#pr-tree-thumb');
      var bubbleEl = mainEl.querySelector('#pr-tree-bubble');
      var scopeEl = mainEl.querySelector('#pr-scope-label');
      var weakBtn = mainEl.querySelector('#pr-pick-weak');
      var allBtn = mainEl.querySelector('#pr-toggle-all');

      var rows = flattenOutlineTree(pr.nodes, new Set());
      var weakNodes = pr.nodes.filter(function (n) {
        return n.masteryTotal > 0 && (n.masteryCorrect / n.masteryTotal) < 0.75;
      });

      if (weakNodes.length > 0) {
        weakBtn.style.display = '';
        weakBtn.textContent = '仅选薄弱(' + weakNodes.length + ')';
      } else {
        weakBtn.style.display = 'none';
      }

      function updateScopeHeader() {
        var total = pr.nodes.length;
        var sel = pr.selectedNodeIds.size;
        if (sel === 0) {
          scopeEl.textContent = '知识范围：全库（' + total + ' 节点）';
          allBtn.textContent = '全选';
        } else {
          scopeEl.textContent = '知识范围：已选 ' + sel + ' / ' + total + ' 节点';
          allBtn.textContent = sel >= total ? '全不选' : '全选';
        }
      }
      updateScopeHeader();

      if (rows.length === 0) {
        scrollEl.innerHTML = '<div class="empty-box" style="padding:28px 12px;font-size:13px">该知识库暂无知识点</div>';
        railEl.style.display = 'none';
        return;
      }

      var step = 18;
      scrollEl.innerHTML = rows.map(function (r) {
        var n = r.node;
        var d = Math.min(r.depth, 5);
        var checked = pr.selectedNodeIds.has(n.id);
        var padLeft = d === 0 ? 6 : (10 + d * step);
        var guidesHtml = '';
        if (d > 0) {
          var gParts = [];
          for (var lv = 0; lv < d - 1; lv++) {
            if (r.ancestorGuides[lv + 1]) {
              gParts.push('<span class="doc-guide-col" style="left:' + (lv * step + 9) + 'px"></span>');
            }
          }
          var curX = (d - 1) * step + 9;
          var vHeight = r.isLastSibling ? '17px' : '100%';
          gParts.push('<span class="doc-branch-v" style="left:' + curX + 'px;height:' + vHeight + '"></span>');
          gParts.push('<span class="doc-branch-h" style="left:' + curX + 'px;top:17px;width:9px"></span>');
          guidesHtml = '<div class="doc-guides">' + gParts.join('') + '</div>';
        }
        var rate = r.subtreeRate;
        var rateHtml = '';
        if (rate != null) {
          var pct = Math.round(rate * 100);
          var rc = pct >= 75 ? 'var(--shua-ok)' : (pct >= 50 ? 'var(--shua-amber)' : 'var(--shua-danger)');
          rateHtml = '<span class="mono" style="font-size:11px;font-weight:600;color:' + rc + ';flex-shrink:0">' + pct + '%</span>';
        }
        return (
          '<div class="practice-node-row" data-id="' + n.id + '" style="padding-left:' + padLeft + 'px">' +
            guidesHtml +
            '<span class="pr-cb-ico" style="color:' + (checked ? 'var(--shua-primary)' : 'var(--shua-text-secondary)') + ';display:inline-flex;flex-shrink:0">' +
              (checked ? I.checkBox(18) : I.checkBoxBlank(18)) +
            '</span>' +
            '<div style="flex:1;min-width:0;font-size:' + (d === 0 ? '13.5px;font-weight:700' : (d === 1 ? '13px;font-weight:600' : '12.5px')) + ';overflow:hidden;text-overflow:ellipsis;white-space:nowrap">' +
              (r.prefix ? '<span style="color:var(--shua-primary-deep);margin-right:2px">' + esc(r.prefix) + '</span>' : '') +
              esc(n.title) +
            '</div>' +
            rateHtml +
          '</div>'
        );
      }).join('');

      function refreshCheckboxesInPlace() {
        scrollEl.querySelectorAll('.practice-node-row').forEach(function (rowEl) {
          var id = Number(rowEl.dataset.id);
          var on = pr.selectedNodeIds.has(id);
          var ico = rowEl.querySelector('.pr-cb-ico');
          if (ico) {
            ico.style.color = on ? 'var(--shua-primary)' : 'var(--shua-text-secondary)';
            ico.innerHTML = on ? I.checkBox(18) : I.checkBoxBlank(18);
          }
        });
        updateScopeHeader();
      }

      scrollEl.querySelectorAll('.practice-node-row').forEach(function (rowEl) {
        rowEl.addEventListener('click', function () {
          window.ShuaBridge.haptic('tick');
          var id = Number(rowEl.dataset.id);
          var subIds = collectSubtreeIds(pr.nodes, id);
          var turningOn = !pr.selectedNodeIds.has(id);
          subIds.forEach(function (sid) {
            if (turningOn) pr.selectedNodeIds.add(sid);
            else pr.selectedNodeIds.delete(sid);
          });
          refreshCheckboxesInPlace();
        });
      });

      weakBtn.onclick = function () {
        window.ShuaBridge.haptic('tick');
        pr.selectedNodeIds = new Set(weakNodes.map(function (n) { return n.id; }));
        refreshCheckboxesInPlace();
      };

      allBtn.onclick = function () {
        window.ShuaBridge.haptic('tick');
        if (pr.selectedNodeIds.size >= pr.nodes.length) {
          pr.selectedNodeIds = new Set();
        } else {
          pr.selectedNodeIds = new Set(pr.nodes.map(function (n) { return n.id; }));
        }
        refreshCheckboxesInPlace();
      };

      if (rows.length >= 10) {
        railEl.style.display = 'flex';
        bindFastScroller(scrollEl, railEl, thumbEl, bubbleEl, rows);
      } else {
        railEl.style.display = 'none';
      }
    }

    // 1. Source toggle
    mainEl.querySelectorAll('#pr-src-grid .grid-opt').forEach(function (btn) {
      btn.addEventListener('click', function () {
        window.ShuaBridge.haptic('tick');
        pr.sourceMode = btn.dataset.src;
        mainEl.querySelectorAll('#pr-src-grid .grid-opt').forEach(function (b) { b.classList.toggle('selected', b === btn); });
        mainEl.querySelector('#pr-kb-section').style.display = pr.sourceMode === 'KB' ? '' : 'none';
        mainEl.querySelector('#pr-doc-section').style.display = pr.sourceMode === 'DOC' ? '' : 'none';
      });
    });

    // Custom KB dropdown
    attachCustomDropdown(mainEl.querySelector('#pr-kb-dd'), {
      getLabelHtml: function () {
        var b = bases.find(function (x) { return x.id === pr.kbId; });
        return b ? (esc(b.name) + ' <span style="color:var(--shua-text-secondary);font-size:12px">(' + (b.nodeCount || 0) + ' 节点)</span>') : '<span style="color:var(--shua-text-secondary)">暂无知识库</span>';
      },
      getItems: function () {
        return bases.map(function (b) {
          return { value: b.id, label: b.name, desc: (b.nodeCount || 0) + ' 个知识点', active: b.id === pr.kbId };
        });
      },
      onSelect: async function (val, close) {
        pr.kbId = val;
        close();
        pr.nodes = await window.ShuaBridge.call('knowledge.getNodes', { kbId: val });
        initSelectedNodes(pr.nodes, null);
        renderPracticeNodeTree();
      }
    });

    renderPracticeNodeTree();

    // Doc picker
    mainEl.querySelector('#pr-pick-file').addEventListener('click', async function () {
      var picked = await window.ShuaBridge.call('host.pickFileText', {});
      if (!picked) return;
      pr.pickedFileName = picked.fileName;
      mainEl.querySelector('#pr-file-name').textContent = picked.fileName;
      mainEl.querySelector('#pr-doc-text').value = picked.text || '';
    });

    // 2. Question count
    var countInp = mainEl.querySelector('#pr-count-inp');
    var countBadge = mainEl.querySelector('#pr-count-badge');
    var countHint = mainEl.querySelector('#pr-count-hint');
    var countBtns = Array.from(mainEl.querySelectorAll('#pr-count-grid .grid-opt'));

    function syncCountUi(val) {
      var n = parseInt(val, 10);
      var valid = !isNaN(n) && n >= 1 && n <= 200;
      if (valid) {
        pr.count = n;
        countBadge.textContent = n + ' 题';
        countHint.textContent = '支持 1–200 题，大题量将自动分批并发生成';
        countHint.classList.remove('err');
      } else {
        countHint.textContent = '请输入 1 到 200 之间的整数';
        countHint.classList.add('err');
      }
      countBtns.forEach(function (b) { b.classList.toggle('selected', valid && Number(b.dataset.count) === n); });
    }

    countInp.addEventListener('input', function () { syncCountUi(countInp.value); });
    countBtns.forEach(function (b) {
      b.addEventListener('click', function () {
        window.ShuaBridge.haptic('tick');
        var v = Number(b.dataset.count);
        countInp.value = String(v);
        syncCountUi(v);
      });
    });

    // 3. Question types (2x3 multi-select)
    mainEl.querySelectorAll('#pr-type-grid .grid-opt').forEach(function (btn) {
      btn.addEventListener('click', function () {
        window.ShuaBridge.haptic('tick');
        var t = btn.dataset.type;
        if (pr.selectedTypes.has(t)) {
          if (pr.selectedTypes.size <= 1) return;
          pr.selectedTypes.delete(t);
        } else {
          pr.selectedTypes.add(t);
        }
        btn.classList.toggle('selected', pr.selectedTypes.has(t));
      });
    });

    // 4. Custom difficulty dropdown
    attachCustomDropdown(mainEl.querySelector('#pr-diff-dd'), {
      getLabelHtml: function () {
        var d = PRACTICE_DIFFICULTIES.find(function (x) { return x.key === pr.difficulty; }) || PRACTICE_DIFFICULTIES[3];
        return esc(d.label) + ' <span style="color:var(--shua-text-secondary);font-size:12px">· ' + esc(d.desc) + '</span>';
      },
      getItems: function () {
        return PRACTICE_DIFFICULTIES.map(function (d) {
          return { value: d.key, label: d.label, desc: d.desc, active: d.key === pr.difficulty };
        });
      },
      onSelect: function (val, close) {
        pr.difficulty = val;
        close();
      }
    });

    // 5. Custom style templates & presets
    var customTa = mainEl.querySelector('#pr-custom');
    mainEl.querySelector('#pr-clear-custom').addEventListener('click', function () {
      customTa.value = '';
    });
    mainEl.querySelectorAll('#pr-tpl-grid .grid-opt').forEach(function (btn) {
      btn.addEventListener('click', function () {
        window.ShuaBridge.haptic('tick');
        var tpl = PRACTICE_STYLE_TEMPLATES[Number(btn.dataset.tpl)];
        if (tpl) customTa.value = tpl.prompt;
      });
    });
    mainEl.querySelectorAll('#pr-saved-presets [data-idx]').forEach(function (el) {
      el.addEventListener('click', function () {
        var p = presets[Number(el.dataset.idx)];
        if (p) customTa.value = p.prompt;
      });
    });
    mainEl.querySelector('#pr-save-preset').addEventListener('click', async function () {
      var prompt = customTa.value.trim();
      if (!prompt) { showToast('请先输入自定义风格指令'); return; }
      await window.ShuaBridge.call('knowledge.saveStylePreset', { name: prompt.slice(0, 12), prompt: prompt });
      showToast('已保存风格预设');
    });

    // Submit
    mainEl.querySelector('#pr-start').addEventListener('click', async function () {
      var n = parseInt(countInp.value, 10);
      if (isNaN(n) || n < 1 || n > 200) {
        showToast('题目数量需在 1–200 之间');
        return;
      }
      var btn = mainEl.querySelector('#pr-start');
      btn.disabled = true;
      try {
        var kb = bases.find(function (b) { return b.id === pr.kbId; }) || null;
        var selNodes = pr.selectedNodeIds.size > 0
          ? pr.nodes.filter(function (nd) { return pr.selectedNodeIds.has(nd.id); })
          : pr.nodes;
        await window.ShuaAiWorkflows.startPracticeJob({
          sourceMode: pr.sourceMode,
          kb: kb,
          nodes: selNodes,
          sourceFileName: pr.pickedFileName,
          sourceText: mainEl.querySelector('#pr-doc-text').value,
          count: n,
          types: Array.from(pr.selectedTypes),
          difficulty: pr.difficulty,
          customStylePrompt: customTa.value.trim()
        });
        showToast('已开始后台出题，完成后自动保存题库');
        navigate('/', { replace: true, dir: 'pop' });
        refreshActiveJob();
      } catch (e) {
        btn.disabled = false;
        showToast(e.message || '出题失败');
      }
    });
  }

  /* ---------- 5. Report ---------- */
  async function renderReport() {
    mainEl.className = 'main-scroll';
    setTopBar('AI 出题诊断报告', '', true);
    var bankId = Number(state.query.bankId) || null;
    var aiBanks = await window.ShuaBridge.call('bank.listAiBanks', bankId ? { bankId: bankId } : {});
    var bank = (aiBanks || [])[0];
    if (!bank) {
      mainEl.innerHTML = '<div class="empty-box">暂无匹配的 AI 练习记录</div>';
      return;
    }

    var acc = bank.answeredCount > 0 ? Math.round((bank.correctCount * 100) / bank.answeredCount) : 0;
    var nodes = bank.aiKbId ? await window.ShuaBridge.call('knowledge.getNodes', { kbId: bank.aiKbId }) : [];
    var weakNodes = (nodes || [])
      .filter(function (n) { return n.masteryTotal > 0; })
      .map(function (n) { return Object.assign({}, n, { acc: Math.round((n.masteryCorrect * 100) / n.masteryTotal) }); })
      .sort(function (a, b) { return a.acc - b.acc; })
      .slice(0, 8);

    mainEl.innerHTML =
      '<div class="paper-card">' +
        '<div class="serif-title" style="font-size:17px;font-weight:600">' + esc(bank.name) + '</div>' +
        '<div class="row-gap" style="margin-top:8px">' +
          '<span class="chip chip-brand">已作答 ' + bank.answeredCount + ' / ' + bank.questionCount + '</span>' +
          '<span class="chip ' + (acc >= 75 ? 'chip-ok' : 'chip-danger') + '">正确率 ' + acc + '%</span>' +
        '</div>' +
      '</div>' +
      '<div class="section-label">薄弱知识点诊断</div>' +
      (weakNodes.length === 0
        ? '<div class="paper-card">做题后系统会自动回写各知识节点掌握度，届时可在此定位薄弱点。</div>'
        : weakNodes.map(function (n) {
            return '<div class="paper-card" style="padding:12px 14px"><div class="row-gap" style="justify-content:space-between"><strong>' + esc(n.title) + '</strong><span class="chip ' + (n.acc >= 75 ? 'chip-ok' : 'chip-danger') + '">' + n.masteryCorrect + '/' + n.masteryTotal + ' (' + n.acc + '%)</span></div></div>';
          }).join('')) +
      (bank.aiKbId
        ? '<div class="row-gap" style="margin-top:12px">' +
            '<button class="btn btn-primary" style="flex:1" id="rp-prac">回练薄弱点</button>' +
            '<button class="btn btn-outline" style="flex:1" id="rp-graph">图谱高亮薄弱点</button>' +
          '</div>'
        : '');
    applyPageAnim(mainEl);

    var weakIds = weakNodes.filter(function (n) { return n.acc < 75; }).map(function (n) { return n.id; });
    var pracBtn = mainEl.querySelector('#rp-prac');
    if (pracBtn) pracBtn.addEventListener('click', function () {
      navigate('/practice?kbId=' + bank.aiKbId + (weakIds.length ? ('&nodeIds=' + weakIds.join(',')) : ''));
    });
    var graphBtn = mainEl.querySelector('#rp-graph');
    if (graphBtn) graphBtn.addEventListener('click', function () {
      navigate('/kb/' + bank.aiKbId + '?graph=true' + (weakIds.length ? ('&highlight=' + weakIds.join(',')) : ''));
    });
  }

  window.ShuaStudioApp = {
    openDiagramFullscreen: function (caption, kind, payload) {
      var panel = showModal(
        '<div class="sheet-head"><div class="sheet-title serif-title">' + esc(caption) + '</div><button class="glass-icon-btn js-close-modal" style="width:30px;height:30px">' + I.close(16) + '</button></div>' +
        '<div class="sheet-body" style="padding:8px"></div>',
        { fullscreen: true }
      );
      var body = panel.querySelector('.sheet-body');
      if (kind === 'svg') {
        body.innerHTML = '<div class="diagram-svg-box" style="min-height:100%">' + payload + '</div>';
      } else {
        body.innerHTML = '<iframe class="diagram-iframe" style="height:100%;min-height:76vh" sandbox="allow-scripts"></iframe>';
        body.querySelector('iframe').srcdoc = payload;
      }
    }
  };

  window.addEventListener('contextmenu', function (ev) {
    var tag = ev.target && ev.target.tagName;
    if (tag === 'INPUT' || tag === 'TEXTAREA') return;
    ev.preventDefault();
  });
  window.addEventListener('error', function (ev) {
    console.error('[knowledge-studio] window error:', ev && ev.message, ev && ev.filename, ev && ev.lineno);
  });
  window.addEventListener('unhandledrejection', function (ev) {
    console.error('[knowledge-studio] unhandledrejection:', ev && ev.reason);
  });

  function boot() {
    topbarEl = document.getElementById('topbar');
    mainEl = document.getElementById('main');
    modalRoot = document.getElementById('modal-root');
    toastRoot = document.getElementById('toast-root');
    parseRouteParam();
    refreshActiveJob();
  }

  if (document.readyState === 'loading') {
    document.addEventListener('DOMContentLoaded', boot);
  } else {
    boot();
  }
})();
