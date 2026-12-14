(function () {
  if (!window.ShuaHost) {
    var seq = 0;
    var pending = Object.create(null);
    var listeners = Object.create(null);

    window.__shuaOnResponse = function (msg) {
      if (!msg || !msg.id) return;
      var cb = pending[msg.id];
      if (!cb) return;
      delete pending[msg.id];
      if (msg.error) cb.reject(msg.error);
      else cb.resolve(msg.result);
    };

    window.__shuaOnNotify = function (msg) {
      if (!msg || !msg.method) return;
      var list = listeners[msg.method] || [];
      for (var i = 0; i < list.length; i++) {
        try { list[i](msg.params); } catch (_) {}
      }
    };

    window.ShuaHost = {
      call: function (method, params) {
        return new Promise(function (resolve, reject) {
          if (!window._ShuaAndroidBridge || typeof window._ShuaAndroidBridge.postMessage !== 'function') {
            reject({ code: -1, message: 'Host bridge unavailable' });
            return;
          }
          var id = 'ks-' + (++seq);
          pending[id] = { resolve: resolve, reject: reject };
          window._ShuaAndroidBridge.postMessage(JSON.stringify({
            jsonrpc: '2.0',
            id: id,
            method: method,
            params: params || {}
          }));
        });
      },
      on: function (event, fn) {
        if (!listeners[event]) listeners[event] = [];
        listeners[event].push(fn);
        return function () {
          listeners[event] = (listeners[event] || []).filter(function (f) { return f !== fn; });
        };
      }
    };
  }

  window.ShuaBridge = {
    call: function (method, params) {
      return window.ShuaHost.call(method, params || {});
    },
    on: function (event, fn) {
      return window.ShuaHost.on(event, fn);
    },
    setCanGoBack: function (can) {
      try {
        if (window._ShuaAndroidBridge && typeof window._ShuaAndroidBridge.setCanGoBack === 'function') {
          window._ShuaAndroidBridge.setCanGoBack(Boolean(can));
        }
      } catch (_) {}
    },
    setBottomBarVisible: function (visible) {
      try {
        if (window._ShuaAndroidBridge && typeof window._ShuaAndroidBridge.setBottomBarVisible === 'function') {
          window._ShuaAndroidBridge.setBottomBarVisible(Boolean(visible));
        }
      } catch (_) {}
    },
    toast: function (msg) {
      if (!msg) return;
      window.ShuaHost.call('host.toast', { message: String(msg) }).catch(function () {});
    },
    haptic: function (type) {
      window.ShuaHost.call('host.haptic', { type: type || 'tick' }).catch(function () {});
    },
    applyThemeTokens: function (t) {
      if (!t) return;
      var r = document.documentElement;
      if (t.background) r.style.setProperty('--shua-bg', t.background);
      if (t.surface) r.style.setProperty('--shua-surface', t.surface);
      if (t.surfaceVariant) r.style.setProperty('--shua-surface-variant', t.surfaceVariant);
      if (t.primary) r.style.setProperty('--shua-primary', t.primary);
      if (t.onPrimary) r.style.setProperty('--shua-on-primary', t.onPrimary);
      if (t.textPrimary) r.style.setProperty('--shua-text', t.textPrimary);
      if (t.textSecondary) r.style.setProperty('--shua-text-secondary', t.textSecondary);
      if (t.border) r.style.setProperty('--shua-border', t.border);
      if (t.ok) r.style.setProperty('--shua-ok', t.ok);
      if (t.danger) r.style.setProperty('--shua-danger', t.danger);
      if (typeof t.cardCornerDp === 'number') r.style.setProperty('--shua-radius', t.cardCornerDp + 'px');
      if (t.styleId) r.dataset.shuaTheme = t.styleId;
      if (typeof t.dark === 'boolean') r.dataset.shuaDark = String(t.dark);
      if (typeof t.serifTitle === 'boolean') r.dataset.shuaSerif = String(t.serifTitle);
    },
    syncTheme: function () {
      return window.ShuaHost.call('host.getThemeTokens', {}).then(function (t) {
        window.ShuaBridge.applyThemeTokens(t);
        return t;
      }).catch(function () { return null; });
    }
  };
})();
