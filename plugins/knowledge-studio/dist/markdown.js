(function () {
  function escHtml(s) {
    return String(s || '')
      .replace(/&/g, '&amp;')
      .replace(/</g, '&lt;')
      .replace(/>/g, '&gt;')
      .replace(/"/g, '&quot;');
  }

  function renderKatex(tex, displayMode) {
    var clean = String(tex || '').trim();
    if (!clean) return '';
    if (window.katex && typeof window.katex.renderToString === 'function') {
      try {
        return window.katex.renderToString(clean, {
          displayMode: Boolean(displayMode),
          throwOnError: false,
          strict: false,
          trust: false
        });
      } catch (_) {}
    }
    return displayMode
      ? '<div class="math-display">' + escHtml(clean) + '</div>'
      : '<span class="math-inline">' + escHtml(clean) + '</span>';
  }

  function renderInlineMath(raw) {
    var s = String(raw || '');
    if (s.indexOf('$') === -1 && s.indexOf('\\(') === -1 && s.indexOf('\\[') === -1) {
      return escHtml(s);
    }
    var tokens = [];
    // $$...$$
    s = s.replace(/\$\$([\s\S]+?)\$\$/g, function (_, tex) {
      var idx = tokens.length;
      tokens.push('<span class="math-inline">' + renderKatex(tex, false) + '</span>');
      return '\u0000M' + idx + '\u0000';
    });
    // \[...\]
    s = s.replace(/\\\[([\s\S]+?)\\\]/g, function (_, tex) {
      var idx = tokens.length;
      tokens.push('<span class="math-inline">' + renderKatex(tex, false) + '</span>');
      return '\u0000M' + idx + '\u0000';
    });
    // \(...\)
    s = s.replace(/\\\((.+?)\\\)/g, function (_, tex) {
      var idx = tokens.length;
      tokens.push('<span class="math-inline">' + renderKatex(tex, false) + '</span>');
      return '\u0000M' + idx + '\u0000';
    });
    // $...$
    s = s.replace(/(?<!\\)\$([^$\n]+?)(?<!\\)\$/g, function (_, tex) {
      var idx = tokens.length;
      tokens.push('<span class="math-inline">' + renderKatex(tex, false) + '</span>');
      return '\u0000M' + idx + '\u0000';
    });
    s = escHtml(s);
    return s.replace(/\u0000M(\d+)\u0000/g, function (_, idx) {
      return tokens[Number(idx)] || '';
    });
  }

  function sanitizeSvg(rawSvg) {
    var s = String(rawSvg || '');
    s = s.replace(/<script[\s\S]*?<\/script>/gi, '');
    s = s.replace(/\son[a-z]+\s*=\s*("[^"]*"|'[^']*'|[^\s>]+)/gi, '');
    s = s.replace(/javascript:/gi, '');
    return s;
  }

  function renderInline(raw) {
    var tokens = [];
    var s = String(raw || '');

    // Protect inline code
    s = s.replace(/`([^`]+)`/g, function (_, code) {
      var idx = tokens.length;
      tokens.push('<code>' + escHtml(code) + '</code>');
      return '\u0000T' + idx + '\u0000';
    });

    // Protect inline display math $$...$$ or \[...\]
    s = s.replace(/\$\$([\s\S]+?)\$\$/g, function (_, tex) {
      var idx = tokens.length;
      tokens.push('<div class="math-display">' + renderKatex(tex, true) + '</div>');
      return '\u0000T' + idx + '\u0000';
    });
    s = s.replace(/\\\[([\s\S]+?)\\\]/g, function (_, tex) {
      var idx = tokens.length;
      tokens.push('<div class="math-display">' + renderKatex(tex, true) + '</div>');
      return '\u0000T' + idx + '\u0000';
    });
    // Protect inline math \(...\) and $...$
    s = s.replace(/\\\((.+?)\\\)/g, function (_, tex) {
      var idx = tokens.length;
      tokens.push('<span class="math-inline">' + renderKatex(tex, false) + '</span>');
      return '\u0000T' + idx + '\u0000';
    });
    s = s.replace(/(?<!\\)\$([^$\n]+?)(?<!\\)\$/g, function (_, tex) {
      var idx = tokens.length;
      tokens.push('<span class="math-inline">' + renderKatex(tex, false) + '</span>');
      return '\u0000T' + idx + '\u0000';
    });

    // Images / diagrams ![caption](url)
    s = s.replace(/!\[([^\]]*)\]\(([^)\s]+)\)/g, function (_, alt, url) {
      var idx = tokens.length;
      if (url.indexOf('shua://asset/') === 0) {
        var uuid = url.slice('shua://asset/'.length);
        tokens.push(
          '<div class="diagram-card" data-shua-asset="' + escHtml(uuid) + '" data-caption="' + escHtml(alt || '原理图') + '">' +
            '<div class="diagram-header"><span>' + escHtml(alt || '原理图') + '</span><span>加载中…</span></div>' +
          '</div>'
        );
      } else {
        tokens.push('<img class="diagram-img" src="' + escHtml(url) + '" alt="' + escHtml(alt) + '" />');
      }
      return '\u0000T' + idx + '\u0000';
    });

    s = escHtml(s);
    s = s.replace(/\*\*([^*\n]+)\*\*/g, '<strong>$1</strong>');
    s = s.replace(/\*([^*\n]+)\*/g, '<em>$1</em>');
    s = s.replace(/\[([^\]]+)\]\((https?:\/\/[^)]+)\)/g, '<span>$1</span>');

    return s.replace(/\u0000T(\d+)\u0000/g, function (_, idx) {
      return tokens[Number(idx)] || '';
    });
  }

  function renderMarkdown(md) {
    var lines = String(md || '').replace(/\r\n/g, '\n').split('\n');
    var html = [];
    var i = 0;

    while (i < lines.length) {
      var line = lines[i];
      var trimmed = line.trim();

      if (!trimmed) {
        i++;
        continue;
      }

      // Fenced code block
      if (trimmed.indexOf('```') === 0) {
        var lang = trimmed.slice(3).trim().toLowerCase();
        var codeLines = [];
        i++;
        while (i < lines.length && lines[i].trim().indexOf('```') !== 0) {
          codeLines.push(lines[i]);
          i++;
        }
        i++;
        var body = codeLines.join('\n');
        if (lang === 'svg' && body.indexOf('<svg') !== -1) {
          html.push('<div class="diagram-card"><div class="diagram-header"><span>SVG 原理图</span></div><div class="diagram-svg-box">' + sanitizeSvg(body) + '</div></div>');
        } else {
          html.push('<pre><code>' + escHtml(body) + '</code></pre>');
        }
        continue;
      }

      // Display math $$...$$ or \[...\]
      if (trimmed.indexOf('$$') === 0 || trimmed.indexOf('\\[') === 0) {
        var isBracket = trimmed.indexOf('\\[') === 0;
        var closeTok = isBracket ? '\\]' : '$$';
        var tex = '';
        if (trimmed.length > 4 && trimmed.slice(-2) === closeTok) {
          tex = trimmed.slice(2, -2);
          i++;
        } else {
          var mathLines = [trimmed.slice(2)];
          i++;
          while (i < lines.length) {
            var cur = lines[i].trim();
            if (cur.slice(-2) === closeTok) {
              mathLines.push(cur.slice(0, -2));
              i++;
              break;
            }
            mathLines.push(lines[i]);
            i++;
          }
          tex = mathLines.join('\n');
        }
        html.push('<div class="math-display">' + renderKatex(tex, true) + '</div>');
        continue;
      }

      // Standalone image line
      var imgMatch = trimmed.match(/^!\[([^\]]*)\]\(([^)\s]+)\)$/);
      if (imgMatch) {
        html.push(renderInline(trimmed));
        i++;
        continue;
      }

      // Headings
      var hMatch = trimmed.match(/^(#{1,3})\s+(.+)$/);
      if (hMatch) {
        var level = hMatch[1].length;
        html.push('<h' + level + '>' + renderInline(hMatch[2]) + '</h' + level + '>');
        i++;
        continue;
      }

      // Horizontal rule
      if (/^(-{3,}|\*{3,})$/.test(trimmed)) {
        html.push('<hr style="border:none;border-top:1px solid var(--shua-border);margin:10px 0" />');
        i++;
        continue;
      }

      // Blockquote
      if (trimmed[0] === '>') {
        var qLines = [];
        while (i < lines.length && lines[i].trim()[0] === '>') {
          qLines.push(lines[i].trim().replace(/^>\s?/, ''));
          i++;
        }
        html.push('<blockquote>' + qLines.map(renderInline).join('<br/>') + '</blockquote>');
        continue;
      }

      // Table
      if (trimmed.indexOf('|') !== -1 && i + 1 < lines.length && /^\|?[\s:-]+\|/.test(lines[i + 1].trim())) {
        var parseRow = function (r) {
          return r.trim().replace(/^\||\|$/g, '').split('|').map(function (c) { return c.trim(); });
        };
        var headers = parseRow(line);
        i += 2;
        var rows = [];
        while (i < lines.length && lines[i].trim().indexOf('|') !== -1) {
          rows.push(parseRow(lines[i]));
          i++;
        }
        var th = '<tr>' + headers.map(function (h) { return '<th>' + renderInline(h) + '</th>'; }).join('') + '</tr>';
        var tb = rows.map(function (r) {
          return '<tr>' + r.map(function (c) { return '<td>' + renderInline(c) + '</td>'; }).join('') + '</tr>';
        }).join('');
        html.push('<table><thead>' + th + '</thead><tbody>' + tb + '</tbody></table>');
        continue;
      }

      // Unordered list
      if (/^[-*+]\s+/.test(trimmed)) {
        var ul = [];
        while (i < lines.length && /^[-*+]\s+/.test(lines[i].trim())) {
          ul.push('<li>' + renderInline(lines[i].trim().replace(/^[-*+]\s+/, '')) + '</li>');
          i++;
        }
        html.push('<ul>' + ul.join('') + '</ul>');
        continue;
      }

      // Ordered list
      if (/^\d+\.\s+/.test(trimmed)) {
        var ol = [];
        while (i < lines.length && /^\d+\.\s+/.test(lines[i].trim())) {
          ol.push('<li>' + renderInline(lines[i].trim().replace(/^\d+\.\s+/, '')) + '</li>');
          i++;
        }
        html.push('<ol>' + ol.join('') + '</ol>');
        continue;
      }

      // Paragraph
      var pLines = [trimmed];
      i++;
      while (i < lines.length) {
        var next = lines[i].trim();
        if (!next || /^(#{1,3}\s|```|\$\$|\\\[|>|[-*+]\s|\d+\.\s|!\[)/.test(next)) break;
        pLines.push(next);
        i++;
      }
      html.push('<p>' + pLines.map(renderInline).join(' ') + '</p>');
    }

    return '<div class="md-body">' + html.join('') + '</div>';
  }

  function openDiagramPreviewModal(caption, kind, payload) {
    if (window.ShuaStudioApp && typeof window.ShuaStudioApp.openDiagramFullscreen === 'function') {
      window.ShuaStudioApp.openDiagramFullscreen(caption, kind, payload);
    }
  }

  async function hydrateAssets(container) {
    if (!container) return;
    var cards = container.querySelectorAll('[data-shua-asset]');
    for (var i = 0; i < cards.length; i++) {
      var card = cards[i];
      var uuid = card.getAttribute('data-shua-asset');
      var caption = card.getAttribute('data-caption') || '原理图';
      var uri = 'shua://asset/' + uuid;
      try {
        var meta = await window.ShuaBridge.call('asset.getMeta', { assetUri: uri });
        var localUrl = await window.ShuaBridge.call('asset.getLocalUrl', { assetUri: uri });
        var mime = (meta && meta.mimeType || '').toLowerCase();

        if (mime.indexOf('svg') !== -1) {
          var svgResp = await fetch(localUrl);
          var svgText = sanitizeSvg(await svgResp.text());
          card.innerHTML =
            '<div class="diagram-header"><span>' + escHtml(caption) + ' · SVG</span>' +
            '<button class="btn btn-soft btn-sm js-expand-diagram">全屏</button></div>' +
            '<div class="diagram-svg-box">' + svgText + '</div>';
          card.querySelector('.js-expand-diagram').addEventListener('click', (function (c, s) {
            return function () { openDiagramPreviewModal(c, 'svg', s); };
          })(caption, svgText));
        } else if (mime.indexOf('html') !== -1) {
          var htmlResp = await fetch(localUrl);
          var htmlText = await htmlResp.text();
          card.innerHTML =
            '<div class="diagram-header"><span>' + escHtml(caption) + ' · 交互 HTML</span>' +
            '<button class="btn btn-soft btn-sm js-expand-diagram">全屏</button></div>' +
            '<iframe class="diagram-iframe" sandbox="allow-scripts"></iframe>';
          var iframe = card.querySelector('iframe');
          iframe.srcdoc = htmlText;
          card.querySelector('.js-expand-diagram').addEventListener('click', (function (c, h) {
            return function () { openDiagramPreviewModal(c, 'html', h); };
          })(caption, htmlText));
        } else {
          card.innerHTML =
            '<div class="diagram-header"><span>' + escHtml(caption) + '</span></div>' +
            '<img class="diagram-img" src="' + escHtml(localUrl) + '" alt="' + escHtml(caption) + '" />';
        }
      } catch (e) {
        card.innerHTML =
          '<div class="diagram-header"><span>' + escHtml(caption) + '</span><span style="color:var(--shua-danger)">资源读取失败</span></div>';
      }
    }
  }

  window.ShuaMarkdown = {
    escHtml: escHtml,
    sanitizeSvg: sanitizeSvg,
    renderInlineMath: renderInlineMath,
    render: renderMarkdown,
    hydrateAssets: hydrateAssets
  };
})();
