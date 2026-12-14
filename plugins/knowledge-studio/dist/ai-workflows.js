(function () {
  var BUILTIN_STYLES = {
    EXAM_CRAM: '考点速记风：突出高频考点、易混点对比、口诀与结论。',
    CONCISE_OUTLINE: '极简大纲风：高度凝练、层级清晰、每条只留关键短语与公式。',
    CONCISE_MINDMAP: '极简大纲风：高度凝练、层级清晰、每条只留关键短语与公式。',
    COMPARE_TABLE: '对比表格风：多用表格横向对比易混概念、机制与核心指标。',
    DEEP_TEXTBOOK: '教材精讲风：概念严谨、推导完整、条理分明并附核心例题思路。',
    CASE_CLINICAL: '实务/案例风：结合典型情境、判定流程与常见陷阱。'
  };

  var DIFFICULTY_DESCS = {
    EASY: '基础巩固：侧重核心定义、基础概念与直接记忆题',
    MEDIUM: '中等进阶：结合理解辨析、常见考点与适度干扰项',
    HARD: '高难拔高：强调跨章节综合推理、易错陷阱与深层机制',
    MIXED: '混合梯度：基础/中等/拔高按比例梯度搭配'
  };

  var TYPE_LABELS = {
    SINGLE: 'SINGLE',
    MULTIPLE: 'MULTIPLE',
    JUDGE: 'JUDGE',
    FILL: 'FILL',
    SHORT_ANSWER: 'SHORT_ANSWER',
    TERM: 'TERM'
  };

  function extractJsonBlock(text) {
    var s = String(text || '').trim();
    var fence = s.match(/```(?:json)?\s*([\s\S]*?)```/i);
    if (fence) s = fence[1].trim();
    var firstBrace = s.indexOf('{');
    var firstBracket = s.indexOf('[');
    var start = -1;
    if (firstBrace !== -1 && (firstBracket === -1 || firstBrace < firstBracket)) start = firstBrace;
    else if (firstBracket !== -1) start = firstBracket;
    if (start > 0) s = s.slice(start);
    var lastBrace = s.lastIndexOf('}');
    var lastBracket = s.lastIndexOf(']');
    var end = Math.max(lastBrace, lastBracket);
    if (end !== -1 && end + 1 < s.length) s = s.slice(0, end + 1);
    return JSON.parse(s);
  }

  function chunkLines(text, maxChars) {
    var lines = String(text || '').split(/\r?\n/);
    var chunks = [];
    var cur = [];
    var len = 0;
    for (var i = 0; i < lines.length; i++) {
      var line = lines[i];
      if (len + line.length + 1 > maxChars && cur.length > 0) {
        chunks.push(cur.join('\n'));
        cur = [];
        len = 0;
      }
      cur.push(line);
      len += line.length + 1;
    }
    if (cur.length > 0) chunks.push(cur.join('\n'));
    return chunks.length ? chunks : [''];
  }

  function formatBankQuestions(questions) {
    return (questions || []).map(function (q, idx) {
      var parts = ['[' + (idx + 1) + '] (' + (q.type || 'SINGLE') + ') ' + (q.chapter ? '[' + q.chapter + '] ' : '') + (q.stem || '')];
      if (q.optionsJson) parts.push('选项: ' + q.optionsJson);
      if (q.answer) parts.push('答案: ' + q.answer);
      if (q.analysis) parts.push('解析: ' + q.analysis);
      return parts.join('\n');
    }).join('\n\n');
  }

  async function saveActiveJobMeta(meta) {
    await window.ShuaBridge.call('storage.kvSet', {
      key: 'active_batch_job',
      valueJson: JSON.stringify(meta || null)
    }).catch(function () {});
  }

  async function loadActiveJobMeta() {
    var raw = await window.ShuaBridge.call('storage.kvGet', { key: 'active_batch_job' }).catch(function () { return null; });
    if (!raw || raw === 'null') return null;
    try { return JSON.parse(raw); } catch (_) { return null; }
  }

  function buildStyleInstruction(styleKey, customPrompt) {
    if (customPrompt && customPrompt.trim()) {
      return '【最高权重自定义风格】\n' + customPrompt.trim();
    }
    var parts = String(styleKey || 'EXAM_CRAM').split(',').map(function (s) {
      return BUILTIN_STYLES[s.trim()];
    }).filter(Boolean);
    return parts.length ? parts.join('\n') : BUILTIN_STYLES.EXAM_CRAM;
  }

  function recommendedNodeCap(totalBatches) {
    if (totalBatches >= 18) return 3;
    if (totalBatches >= 10) return 4;
    if (totalBatches >= 5) return 5;
    return 7;
  }

  function formatQuestionOptionsInline(optionsJson) {
    if (!optionsJson) return '';
    try {
      var arr = JSON.parse(optionsJson);
      if (Array.isArray(arr) && arr.length) {
        return arr.map(function (o) {
          if (typeof o === 'string') return o;
          return (o.key || '') + '.' + (o.text || '');
        }).join(' | ');
      }
    } catch (_) {}
    return String(optionsJson);
  }

  var KNOWLEDGE_BUILD_SYSTEM_PROMPT =
    '你是严谨的学科知识工程引擎，负责把题目或学习资料提炼为结构化、多级树状的「知识库」与「概念关联图」。\n' +
    '只输出严格 JSON，不要解释、不要代码块包裹、不要展示思考过程。\n\n' +
    '输出 JSON 格式：\n' +
    '{\n' +
    '  "nodes": [\n' +
    '    {\n' +
    '      "tempId": "n1",\n' +
    '      "parentTempId": null,\n' +
    '      "title": "知识点标题",\n' +
    '      "summary": "不超过50字的一句话核心摘要",\n' +
    '      "contentMarkdown": "Markdown 正文（支持表格/列表与 $LaTeX$ 公式）",\n' +
    '      "keywords": ["关键词1", "关键词2"],\n' +
    '      "sourceQuestionIds": [101, 102]\n' +
    '    }\n' +
    '  ],\n' +
    '  "links": [\n' +
    '    {"fromTempId": "n1", "toTempId": "n2", "relationLabel": "对比", "weight": 1.0}\n' +
    '  ]\n' +
    '}\n\n' +
    '规则：\n' +
    '1. 支持多级嵌套树（模块/章节 → 核心知识点 → 细分考点/易错点），通过 parentTempId 指向父节点 tempId，顶层节点填 null；严格控制节点粒度，一般 2~3 层最清晰，遵守用户给出的单批节点数上限，避免碎片化拆出过多零散小节点。\n' +
    '2. 同一章节/主题高度合并去重，绝不要按题逐条机械拆成节点；合并同类考点并在 sourceQuestionIds 中列出对应题号（文档输入传 []）。\n' +
    '3. contentMarkdown 必须严格遵守用户指定的「风格要求」，数学公式、化学式、上下标一律用 LaTeX 写在美元符号内（JSON 字符串内所有反斜杠必须双写为 \\\\）。\n' +
    '4. links 用于建立概念间的「前置」「对比」「因果」「鉴别」「相关」关系（1~4字标签），不要重复添加父子关系边。\n' +
    '5. tempId 必须在本批输出内唯一，禁止产生 parentTempId 循环引用。';

  function splitDocumentByTopHeadings(sourceText) {
    var lines = String(sourceText || '').replace(/\r\n/g, '\n').split('\n');
    var inFence = false;
    var mdMatches = [];
    for (var i = 0; i < lines.length; i++) {
      var trimmed = lines[i].trim();
      if (trimmed.indexOf('```') === 0) {
        inFence = !inFence;
        continue;
      }
      if (inFence) continue;
      var m = trimmed.match(/^(#{1,6})\s+(.+?)\s*#*$/);
      if (m) {
        mdMatches.push({ lineIdx: i, level: m[1].length, title: m[2].trim() });
      }
    }

    function sliceSections(matchList) {
      if (!matchList.length) return null;
      var sections = [];
      var preamble = lines.slice(0, matchList[0].lineIdx).join('\n').trim();
      if (preamble.length > 80) {
        sections.push({ title: '导言与总览', body: preamble });
      }
      for (var k = 0; k < matchList.length; k++) {
        var cur = matchList[k];
        var nextIdx = (k + 1 < matchList.length) ? matchList[k + 1].lineIdx : lines.length;
        var body = lines.slice(cur.lineIdx + 1, nextIdx).join('\n').trim();
        sections.push({
          title: cur.title || ('章节 ' + (k + 1)),
          body: body || cur.title
        });
      }
      return sections.length ? sections : null;
    }

    if (mdMatches.length > 0) {
      var byLevel = Object.create(null);
      var minLv = 99;
      mdMatches.forEach(function (x) {
        if (!byLevel[x.level]) byLevel[x.level] = [];
        byLevel[x.level].push(x);
        if (x.level < minLv) minLv = x.level;
      });
      var targetLv = minLv;
      if ((byLevel[minLv] || []).length === 1 && (byLevel[minLv + 1] || []).length >= 2) {
        targetLv = minLv + 1;
      }
      return sliceSections(byLevel[targetLv] || []);
    }

    // Plain text / Word / PDF headings: 4 descending tiers
    var tiers = [
      /^第[一二三四五六七八九十百千0-9]+[篇部编](?:\s+.*|$)/,
      /^(?:第[一二三四五六七八九十百千0-9]+章|(?:Chapter|CHAPTER|Unit|UNIT|Module|MODULE)\s+[0-9IVXivx]+)(?:[\s:：.-].*|$)/,
      /^[一二三四五六七八九十百千]+[、.]\s*\S.{0,40}$/,
      /^第[一二三四五六七八九十百千0-9]+节(?:\s+.*|$)/
    ];
    var tierMatches = [[], [], [], []];
    inFence = false;
    for (var li = 0; li < lines.length; li++) {
      var t = lines[li].trim();
      if (t.indexOf('```') === 0) { inFence = !inFence; continue; }
      if (inFence) continue;
      if (t.length < 2 || t.length > 50) continue;
      if (/[。！？；，,;.!?]$/.test(t)) continue;
      for (var ti = 0; ti < tiers.length; ti++) {
        if (tiers[ti].test(t)) {
          tierMatches[ti].push({ lineIdx: li, title: t });
          break;
        }
      }
    }

    for (var t2 = 0; t2 < tierMatches.length; t2++) {
      if (tierMatches[t2].length >= 2) {
        return sliceSections(tierMatches[t2]);
      }
    }
    for (var t1 = 0; t1 < tierMatches.length; t1++) {
      if (tierMatches[t1].length >= 1) {
        return sliceSections(tierMatches[t1]);
      }
    }
    return null;
  }

  async function startKnowledgeBuildJob(opts) {
    var kbName = opts.name || '未命名知识库';
    var styleDesc = buildStyleInstruction(opts.styleKey, opts.customStylePrompt);
    var items = [];

    if (opts.bankId) {
      var allQs = [];
      var offset = 0;
      while (true) {
        var page = await window.ShuaBridge.call('bank.getQuestionsFull', {
          bankId: Number(opts.bankId),
          offset: offset,
          limit: 500
        });
        if (!Array.isArray(page) || page.length === 0) break;
        allQs = allQs.concat(page);
        if (page.length < 500) break;
        offset += page.length;
      }
      if (allQs.length === 0) {
        throw new Error('源题库暂无题目，无法建立知识库');
      }

      var hasRealChapters = allQs.some(function (q) { return Boolean((q.chapter || '').trim()); });
      var chapterOrder = [];
      var chapterMap = Object.create(null);
      allQs.forEach(function (q) {
        var ch = (q.chapter || '').trim() || '综合考点';
        if (!chapterMap[ch]) {
          chapterMap[ch] = [];
          chapterOrder.push(ch);
        }
        chapterMap[ch].push(q);
      });

      var batches = [];
      chapterOrder.forEach(function (ch) {
        var list = chapterMap[ch];
        for (var i = 0; i < list.length; i += 25) {
          batches.push({
            chapter: ch,
            totalInChapter: list.length,
            questions: list.slice(i, i + 25)
          });
        }
      });

      var nodeCap = recommendedNodeCap(batches.length);
      items = batches.map(function (b, idx) {
        var lines = [
          '知识库名称：' + kbName,
          '当前章节：' + b.chapter,
          '节点规模控制：本批请高度合并同类考点，输出总节点数控制在 2~' + nodeCap + ' 个（宁精勿碎）。'
        ];
        if (hasRealChapters) {
          lines.push('层级约束：系统已自动以原题库分章「' + b.chapter + '」作为一级主标题节点；你输出的顶层节点（parentTempId: null）将直接作为该章下的二级核心知识点挂载。请勿重复输出与本章同名的总标题节点，直接提炼本章核心知识点与细分考点。');
        }
        lines.push(styleDesc, '', '请基于以下题目提炼本章节的结构化知识点：');
        b.questions.forEach(function (q) {
          lines.push('- 题目ID=' + q.id + ' [' + (q.type || 'SINGLE') + ']');
          lines.push('  题干：' + (q.stem || ''));
          var optText = formatQuestionOptionsInline(q.optionsJson);
          if (optText) lines.push('  选项：' + optText);
          if (q.answer) lines.push('  答案：' + q.answer);
          if (q.analysis) lines.push('  原解析：' + String(q.analysis).slice(0, 200));
        });
        return {
          id: 'kb_bank_' + idx,
          maxTokens: 4096,
          role: 'TEXT_DEFAULT',
          jsonMode: true,
          chapterGroup: hasRealChapters ? b.chapter : null,
          chapterTotalQuestions: b.totalInChapter,
          messages: [
            { role: 'system', content: KNOWLEDGE_BUILD_SYSTEM_PROMPT },
            { role: 'user', content: lines.join('\n') }
          ]
        };
      });
    } else {
      var sourceText = opts.sourceText || '';
      if (!sourceText || !sourceText.trim()) {
        throw new Error('请先选择题库、导入文档或粘贴知识内容');
      }
      var docSections = splitDocumentByTopHeadings(sourceText);
      if (docSections && docSections.length > 0) {
        var secBatches = [];
        docSections.forEach(function (sec) {
          var subChunks = chunkLines(sec.body, 4200);
          subChunks.forEach(function (subText, sIdx) {
            secBatches.push({
              title: sec.title,
              partIdx: sIdx + 1,
              partTotal: subChunks.length,
              text: subText
            });
          });
        });
        secBatches = secBatches.slice(0, 40);
        var secNodeCap = recommendedNodeCap(secBatches.length);
        items = secBatches.map(function (sb, idx) {
          var partTag = sb.partTotal > 1 ? ('（第 ' + sb.partIdx + '/' + sb.partTotal + ' 部分）') : '';
          var userMsg =
            '知识库名称：' + kbName + '\n' +
            '当前一级标题：' + sb.title + partTag + '\n' +
            '层级约束：系统已自动以原文档最高级标题「' + sb.title + '」作为一级主标题节点；你输出的顶层节点（parentTempId: null）将直接作为该标题下的二级核心知识点挂载。请勿重复输出与该标题同名的总节点，直接提炼本节核心知识点与细分考点。\n' +
            '节点规模控制：本段请高度浓缩合并，输出总节点数控制在 2~' + secNodeCap + ' 个（宁精勿碎）。\n' +
            styleDesc + '\n\n' +
            '请把以下学习资料提炼为树状知识点并标出概念关联边：\n' + sb.text;
          return {
            id: 'kb_doc_' + idx,
            maxTokens: 4096,
            role: 'TEXT_DEFAULT',
            jsonMode: true,
            chapterGroup: sb.title,
            chapterTotalQuestions: 0,
            messages: [
              { role: 'system', content: KNOWLEDGE_BUILD_SYSTEM_PROMPT },
              { role: 'user', content: userMsg }
            ]
          };
        });
      } else {
        var chunks = chunkLines(sourceText, 4200).slice(0, 40);
        var docNodeCap = recommendedNodeCap(chunks.length);
        items = chunks.map(function (chunk, idx) {
          var userMsg =
            '知识库名称：' + kbName + '（第 ' + (idx + 1) + '/' + chunks.length + ' 段）\n' +
            '节点规模控制：本段请高度浓缩合并，输出总节点数控制在 2~' + docNodeCap + ' 个（宁精勿碎）。\n' +
            styleDesc + '\n\n' +
            '请把以下学习资料提炼为树状知识点并标出概念关联边：\n' + chunk;
          return {
            id: 'kb_doc_' + idx,
            maxTokens: 4096,
            role: 'TEXT_DEFAULT',
            jsonMode: true,
            messages: [
              { role: 'system', content: KNOWLEDGE_BUILD_SYSTEM_PROMPT },
              { role: 'user', content: userMsg }
            ]
          };
        });
      }
    }

    var kbRes = await window.ShuaBridge.call('knowledge.createBase', {
      name: kbName,
      description: opts.description || '',
      sourceBankId: opts.bankId || null,
      sourceFileName: opts.sourceFileName || null,
      styleKey: opts.styleKey || 'EXAM_CRAM',
      customStylePrompt: opts.customStylePrompt || null,
      status: 'BUILDING'
    });

    var kbId = kbRes.id;
    var jobRes = await window.ShuaBridge.call('ai.startBatchJob', {
      title: '构建知识库：' + kbName,
      concurrency: 3,
      items: items,
      sink: {
        type: 'KB_BUILD',
        kbId: kbId,
        kbName: kbName
      }
    });

    var meta = {
      jobId: jobRes.jobId,
      kind: 'KB_BUILD',
      kbId: kbId,
      kbName: kbName,
      createdAt: Date.now()
    };
    await saveActiveJobMeta(meta);
    return meta;
  }

  async function finalizeKnowledgeBuildJob(meta, jobStatus) {
    var allNodes = [];
    var allLinks = [];
    var results = jobStatus.results || [];
    for (var i = 0; i < results.length; i++) {
      var r = results[i];
      if (!r.ok || !r.content) continue;
      try {
        var parsed = extractJsonBlock(r.content);
        var prefix = 'c' + i + '_';
        (parsed.nodes || []).forEach(function (n, idx) {
          allNodes.push({
            tempId: prefix + (n.tempId || ('n' + idx)),
            parentTempId: n.parentTempId ? (prefix + n.parentTempId) : null,
            title: n.title || '未命名知识点',
            summary: n.summary || null,
            contentMarkdown: n.contentMarkdown || '',
            keywords: Array.isArray(n.keywords) ? n.keywords : []
          });
        });
        (parsed.links || []).forEach(function (l) {
          if (l.fromTempId && l.toTempId) {
            allLinks.push({
              fromTempId: prefix + l.fromTempId,
              toTempId: prefix + l.toTempId,
              relationLabel: l.relationLabel || '相关',
              weight: 1.0
            });
          }
        });
      } catch (_) {}
    }

    if (allNodes.length === 0) {
      await window.ShuaBridge.call('knowledge.updateBase', { kbId: meta.kbId, status: 'FAILED' }).catch(function () {});
      await saveActiveJobMeta(null);
      throw new Error('AI 返回内容未能解析出有效知识点，请重试');
    }

    await window.ShuaBridge.call('knowledge.replaceTree', {
      kbId: meta.kbId,
      nodes: allNodes,
      links: allLinks
    });
    await saveActiveJobMeta(null);
    return { kbId: meta.kbId, count: allNodes.length };
  }

  async function startPracticeJob(opts) {
    var sourceMode = opts.sourceMode || 'KB';
    var kb = opts.kb || null;
    var selectedNodes = opts.nodes || [];
    var sourceText = String(opts.sourceText || '').trim();
    if (sourceMode === 'KB') {
      if (!kb || selectedNodes.length === 0) {
        throw new Error('请先选择知识库与至少 1 个知识点');
      }
    } else {
      if (!sourceText) {
        throw new Error('请先上传知识文档或粘贴内容');
      }
    }

    var totalCount = Math.max(1, Math.min(200, Number(opts.count) || 10));
    var batchSize = totalCount > 40 ? 10 : 5;
    var batchCount = Math.ceil(totalCount / batchSize);
    var types = Array.isArray(opts.types) && opts.types.length ? opts.types : ['SINGLE'];
    var typeMixDesc = types.map(function (t) { return TYPE_LABELS[t] || t; }).join(', ');
    var diffKey = opts.difficulty || 'MIXED';
    var diffDesc = DIFFICULTY_DESCS[diffKey] || DIFFICULTY_DESCS.MIXED;
    var styleDirective = opts.customStylePrompt && opts.customStylePrompt.trim()
      ? ('【最高优先级 · 用户自定义出题风格要求（必须首要贯彻）】\n' + opts.customStylePrompt.trim() + '\n\n')
      : '';

    var sysPrompt =
      '你是严谨的学科命题专家，负责根据给定的知识点材料（或参考文档）按要求命制高质量练习题。\n' +
      '只输出严格 JSON，不要解释、不要代码块、不要展示思考过程。\n\n' +
      '输出 JSON 格式：\n' +
      '{\n' +
      '  "questions": [\n' +
      '    {\n' +
      '      "type": "SINGLE",\n' +
      '      "subtype": "A1",\n' +
      '      "stem": "题干正文",\n' +
      '      "options": [{"key":"A","text":"选项1"},{"key":"B","text":"选项2"},{"key":"C","text":"选项3"},{"key":"D","text":"选项4"}],\n' +
      '      "answer": "B",\n' +
      '      "analysis": "清晰解析：说明正确依据、排除其余选项、点明易错点",\n' +
      '      "knowledgeNodeIds": [12],\n' +
      '      "knowledgeTags": ["知识点标题"]\n' +
      '    }\n' +
      '  ]\n' +
      '}\n\n' +
      '规则：\n' +
      '1. type 只能是 SINGLE / MULTIPLE / JUDGE / FILL / SHORT_ANSWER / TERM 六者之一。\n' +
      '2. SINGLE/MULTIPLE 必须给 A/B/C/D 四个选项，单选 answer 为单个大写字母，多选为连续大写字母如 "ABD"；JUDGE 必须给 [{"key":"A","text":"正确"},{"key":"B","text":"错误"}] 且 answer 写 "A" 或 "B"；FILL 题干用 ___ 标出空格，多空 answer 用 | 分隔；SHORT_ANSWER/TERM 不给 options，提供准确要点式 answer。\n' +
      '3. 严禁照抄给定示例，题干情境与干扰项要有区分度，严格贴合用户指定的「难度」和「题型配比」；若用户输入包含「【最高优先级 · 用户自定义出题风格要求】」，在严格保证 JSON 结构与科学准确性的前提下，必须以最高权重优先贯彻该自定义风格。\n' +
      '4. knowledgeNodeIds 必须从输入提供的节点 ID 中挑选（若为无知识库临时文档出题则填 []），knowledgeTags 必填 1~2 个简明知识点名称。\n' +
      '5. 数学公式/化学式一律使用 LaTeX 写在美元符号内。';

    var titleBase = sourceMode === 'KB' ? kb.name : (opts.sourceFileName || '文档专项练习');
    var items = [];
    var remain = totalCount;
    for (var b = 0; b < batchCount; b++) {
      var nThis = Math.min(batchSize, remain);
      remain -= nThis;
      var userBody;
      if (sourceMode === 'KB') {
        var sliceStart = (b * 8) % selectedNodes.length;
        var picked = [];
        for (var k = 0; k < Math.min(10, selectedNodes.length); k++) {
          picked.push(selectedNodes[(sliceStart + k) % selectedNodes.length]);
        }
        var nodeLines = picked.map(function (n) {
          return '[节点ID=' + n.id + '] 标题：' + n.title + '\n' +
            (n.summary ? ('摘要：' + n.summary + '\n') : '') +
            '内容：' + String(n.contentMarkdown || '').slice(0, 500) + '\n';
        }).join('\n');
        userBody =
          styleDirective +
          '出题数量：精确 ' + nThis + ' 道（第 ' + (b + 1) + '/' + batchCount + ' 批）\n' +
          '允许题型：' + typeMixDesc + '\n' +
          '目标难度：' + diffDesc + '\n\n' +
          '请围绕以下知识库节点命制题目，并在每题的 knowledgeNodeIds 中填入对应的数字 ID：\n' + nodeLines;
      } else {
        var docChunks = chunkLines(sourceText, 3600);
        var chunkText = docChunks[b % docChunks.length] || sourceText.slice(0, 3600);
        userBody =
          styleDirective +
          '出题数量：精确 ' + nThis + ' 道（第 ' + (b + 1) + '/' + batchCount + ' 批）\n' +
          '允许题型：' + typeMixDesc + '\n' +
          '目标难度：' + diffDesc + '\n\n' +
          '请基于以下参考文档内容出题（knowledgeNodeIds 填 []，knowledgeTags 务必写明每题考查的核心知识点名称）：\n' + chunkText;
      }
      items.push({
        id: 'prac_' + b,
        maxTokens: 4096,
        role: 'TEXT_DEFAULT',
        messages: [
          { role: 'system', content: sysPrompt },
          { role: 'user', content: userBody }
        ]
      });
    }

    var bankName = opts.bankName || (titleBase + ' · AI 专项练习');
    var defaultNodeIds = selectedNodes.map(function (n) { return n.id; });
    var jobRes = await window.ShuaBridge.call('ai.startBatchJob', {
      title: 'AI 出题：' + titleBase + '（' + totalCount + ' 题）',
      concurrency: 3,
      items: items,
      sink: {
        type: 'AI_PRACTICE',
        kbId: kb ? kb.id : null,
        kbName: titleBase,
        bankName: bankName,
        aiCategory: titleBase,
        defaultNodeIds: defaultNodeIds
      }
    });

    var meta = {
      jobId: jobRes.jobId,
      kind: 'AI_PRACTICE',
      kbId: kb ? kb.id : null,
      kbName: titleBase,
      bankName: bankName,
      defaultNodeIds: defaultNodeIds,
      createdAt: Date.now()
    };
    await saveActiveJobMeta(meta);
    return meta;
  }

  async function finalizePracticeJob(meta, jobStatus) {
    var questions = [];
    var results = jobStatus.results || [];
    for (var i = 0; i < results.length; i++) {
      var r = results[i];
      if (!r.ok || !r.content) continue;
      try {
        var parsed = extractJsonBlock(r.content);
        var arr = Array.isArray(parsed) ? parsed : (parsed.questions || []);
        arr.forEach(function (q) {
          if (!q || !q.stem) return;
          var optsArr = Array.isArray(q.options) ? q.options : [];
          questions.push({
            type: q.type || 'SINGLE',
            stem: String(q.stem),
            optionsJson: JSON.stringify(optsArr),
            answer: q.answer ? String(q.answer) : '',
            analysis: q.analysis ? String(q.analysis) : '',
            chapter: q.chapter ? String(q.chapter) : meta.kbName,
            knowledgeNodeIds: Array.isArray(q.knowledgeNodeIds) && q.knowledgeNodeIds.length
              ? q.knowledgeNodeIds
              : meta.defaultNodeIds.slice(0, 3),
            knowledgeTags: Array.isArray(q.knowledgeTags) ? q.knowledgeTags : []
          });
        });
      } catch (_) {}
    }

    if (questions.length === 0) {
      await saveActiveJobMeta(null);
      throw new Error('AI 未生成有效题目，请检查模型配置或重试');
    }

    var bankRes = await window.ShuaBridge.call('bank.createAiBank', {
      name: meta.bankName,
      aiCategory: meta.kbName,
      aiKbId: meta.kbId,
      questions: questions
    });
    await saveActiveJobMeta(null);
    return bankRes;
  }

  async function generateNodeDiagram(node, mode, customPrompt) {
    var isHtml = mode === 'html';
    var sysPrompt = isHtml
      ? '你是教学可视化工程师。请生成一个完全自包含、单文件的交互式 HTML 原理图（仅使用原生 HTML/CSS/SVG/JS，禁止引用任何外部 CDN 或图片 URL），适配移动端竖屏（宽度 100%，高度约 260px-340px，背景浅色清晰）。只输出完整 <!doctype html>...</html> 代码。'
      : '你是专业教材插图师。请生成一个清晰的 SVG 原理图（必须含 viewBox，宽高自适应，中文标签清晰不重叠，配色克制高级）。只输出 <svg ...>...</svg> 代码，不要附加多余解释。';

    var userPrompt =
      '知识点标题：' + node.title + '\n' +
      (node.summary ? ('核心摘要：' + node.summary + '\n') : '') +
      (node.contentMarkdown ? ('正文内容：\n' + node.contentMarkdown.slice(0, 1200) + '\n') : '') +
      (customPrompt ? ('补充要求：' + customPrompt) : '请用清晰直观的示意图表达其核心结构、流程或关系。');

    var res = await window.ShuaBridge.call('ai.chat', {
      role: 'TEXT_DEFAULT',
      maxTokens: 3600,
      messages: [
        { role: 'system', content: sysPrompt },
        { role: 'user', content: userPrompt }
      ]
    });

    var content = String(res && res.content || '').trim();
    var fence = content.match(/```(?:svg|html|xml)?\s*([\s\S]*?)```/i);
    if (fence) content = fence[1].trim();

    if (isHtml) {
      if (content.indexOf('<html') === -1 && content.indexOf('<div') === -1 && content.indexOf('<svg') === -1) {
        throw new Error('AI 未返回有效 HTML 内容');
      }
      if (content.indexOf('<html') === -1) {
        content = '<!doctype html><html><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"></head><body style="margin:0;padding:8px;font-family:sans-serif">' + content + '</body></html>';
      }
      return { format: 'html', mimeType: 'text/html', code: content };
    } else {
      var svgStart = content.indexOf('<svg');
      var svgEnd = content.lastIndexOf('</svg>');
      if (svgStart === -1 || svgEnd === -1) {
        throw new Error('AI 未返回有效 <svg> 代码');
      }
      var svg = window.ShuaMarkdown.sanitizeSvg(content.slice(svgStart, svgEnd + 6));
      return { format: 'svg', mimeType: 'image/svg+xml', code: svg };
    }
  }

  async function saveDiagramToNode(node, diagram, caption) {
    var title = (caption || (node.title + ' · 原理图')).trim();
    var saved = await window.ShuaBridge.call('asset.save', {
      kind: 'DIAGRAM',
      mimeType: diagram.mimeType,
      textUtf8: diagram.code,
      meta: {
        generator: 'knowledge-studio',
        format: diagram.format,
        nodeTitle: node.title,
        caption: title
      }
    });

    await window.ShuaBridge.call('asset.attach', {
      ownerUri: node.uri,
      assetUri: saved.assetUri,
      role: 'diagram',
      caption: title
    });

    var nextMd = (node.contentMarkdown || '').trimEnd() + '\n\n![' + title + '](' + saved.assetUri + ')\n';
    await window.ShuaBridge.call('knowledge.updateNode', {
      nodeId: node.id,
      contentMarkdown: nextMd
    });
    return { assetUri: saved.assetUri, nextMarkdown: nextMd };
  }

  window.ShuaAiWorkflows = {
    BUILTIN_STYLES: BUILTIN_STYLES,
    DIFFICULTY_DESCS: DIFFICULTY_DESCS,
    TYPE_LABELS: TYPE_LABELS,
    loadActiveJobMeta: loadActiveJobMeta,
    saveActiveJobMeta: saveActiveJobMeta,
    splitDocumentByTopHeadings: splitDocumentByTopHeadings,
    startKnowledgeBuildJob: startKnowledgeBuildJob,
    finalizeKnowledgeBuildJob: finalizeKnowledgeBuildJob,
    startPracticeJob: startPracticeJob,
    finalizePracticeJob: finalizePracticeJob,
    generateNodeDiagram: generateNodeDiagram,
    saveDiagramToNode: saveDiagramToNode
  };
})();
