package top.naatsumeee.shua.next.plugin

import android.annotation.SuppressLint
import android.net.Uri
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.webkit.WebViewAssetLoader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import top.naatsumeee.shua.next.contract.plugin.PermissionScope
import top.naatsumeee.shua.next.contract.plugin.PluginManifest
import top.naatsumeee.shua.next.contract.theme.ThemeTokensDto
import top.naatsumeee.shua.next.data.NextHost
import top.naatsumeee.shua.next.data.storage.AppStorage
import top.naatsumeee.shua.next.ui.theme.CompactTopBar
import top.naatsumeee.shua.next.ui.theme.exportThemeTokens
import top.naatsumeee.shua.next.ui.theme.safeBottomPadding
import top.naatsumeee.shua.next.ui.theme.safeTopPadding
import java.io.ByteArrayInputStream
import java.io.File

/**
 * 离线 WebView 微应用容器：
 * - 通过 WebViewAssetLoader 将 `https://plugin.shua.local/` 映射到本地插件目录；
 * - 默认断网：拦截所有外部请求，仅当插件获批 `network.domain` 且域名在 `networkAllowlist` 时放行；
 * - 自动注入宿主 6 套主题 CSS 变量与 `window.ShuaHost` JSON-RPC 桥。
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun PluginWebViewScreen(
    pluginId: String,
    route: String = "/",
    dispatcher: HostBridgeDispatcher,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val json = remember { Json { ignoreUnknownKeys = true } }

    var title by remember { mutableStateOf(pluginId) }
    var manifest by remember { mutableStateOf<PluginManifest?>(null) }
    var grantedPerms by remember { mutableStateOf<Set<String>>(emptySet()) }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    var themeTokens by remember { mutableStateOf<ThemeTokensDto?>(null) }

    LaunchedEffect(pluginId) {
        val container = NextHost.container
        val entity = container.database.pluginDao().getById(pluginId)
        if (entity == null || !entity.enabled) {
            errorMsg = "插件未安装或已停用"
            return@LaunchedEffect
        }
        title = entity.name
        manifest = runCatching {
            json.decodeFromString(PluginManifest.serializer(), entity.manifestJson)
        }.getOrNull()
        grantedPerms = runCatching {
            json.decodeFromString<List<String>>(entity.grantedPermissionsJson).toSet()
        }.getOrDefault(emptySet())

        container.settings.settings.collect { s ->
            themeTokens = exportThemeTokens(s.uiStyle, s.darkMode ?: false)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .safeTopPadding()
            .safeBottomPadding()
    ) {
        CompactTopBar(title = title, onBack = onBack)

        if (errorMsg != null) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(errorMsg!!)
            }
            return@Column
        }

        val m = manifest ?: return@Column
        val pluginDir = remember(pluginId) { File(AppStorage.pluginsDir(context), pluginId) }
        val entryRel = (m.entry ?: "dist/index.html").trimStart('/')
        val allowNetwork = PermissionScope.NETWORK_DOMAIN.id in grantedPerms
        val allowedHosts = remember(m) { m.networkAllowlist.map { it.lowercase() }.toSet() }

        var webViewRef by remember { mutableStateOf<WebView?>(null) }
        DisposableEffect(Unit) {
            onDispose { webViewRef?.destroy() }
        }

        LaunchedEffect(themeTokens, webViewRef) {
            val wv = webViewRef ?: return@LaunchedEffect
            val tokens = themeTokens ?: return@LaunchedEffect
            val cssJs = buildThemeCssInjectionJs(tokens)
            wv.evaluateJavascript(cssJs, null)
        }

        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                val assetLoader = WebViewAssetLoader.Builder()
                    .setDomain("plugin.shua.local")
                    .addPathHandler("/", WebViewAssetLoader.InternalStoragePathHandler(ctx, pluginDir))
                    .addPathHandler("/host-assets/", WebViewAssetLoader.InternalStoragePathHandler(ctx, AppStorage.assetsDir(ctx)))
                    .build()

                WebView(ctx).apply {
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.allowFileAccess = false
                    settings.allowContentAccess = false
                    settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW

                    addJavascriptInterface(
                        object {
                            @JavascriptInterface
                            fun postMessage(rawJson: String) {
                                scope.launch {
                                    val respJson = withContext(Dispatchers.IO) {
                                        dispatcher.dispatchRaw(pluginId, grantedPerms, rawJson) { notif ->
                                            val notifStr = json.encodeToString(notif)
                                            post {
                                                evaluateJavascript(
                                                    "window.__shuaOnNotify && window.__shuaOnNotify($notifStr);",
                                                    null
                                                )
                                            }
                                        }
                                    }
                                    post {
                                        evaluateJavascript(
                                            "window.__shuaOnResponse && window.__shuaOnResponse($respJson);",
                                            null
                                        )
                                    }
                                }
                            }
                        },
                        "_ShuaAndroidBridge"
                    )

                    webViewClient = object : WebViewClient() {
                        override fun shouldInterceptRequest(
                            view: WebView,
                            request: WebResourceRequest
                        ): WebResourceResponse? {
                            val url = request.url
                            val host = url.host?.lowercase().orEmpty()
                            if (host == "plugin.shua.local") {
                                return assetLoader.shouldInterceptRequest(url)
                            }
                            if (allowNetwork && url.scheme == "https" && host in allowedHosts) {
                                return null
                            }
                            return WebResourceResponse(
                                "text/plain",
                                "utf-8",
                                403,
                                "Blocked by Shualegeti Sandbox",
                                emptyMap(),
                                ByteArrayInputStream(ByteArray(0))
                            )
                        }

                        override fun onPageFinished(view: WebView, url: String?) {
                            super.onPageFinished(view, url)
                            view.evaluateJavascript(SHUA_HOST_SHIM_JS, null)
                            themeTokens?.let { view.evaluateJavascript(buildThemeCssInjectionJs(it), null) }
                        }
                    }

                    val encodedRoute = Uri.encode(route)
                    loadUrl("https://plugin.shua.local/$entryRel?route=$encodedRoute")
                    webViewRef = this
                }
            }
        )
    }
}

private fun buildThemeCssInjectionJs(t: ThemeTokensDto): String = """
    (function() {
      var r = document.documentElement;
      r.style.setProperty('--shua-bg', '${t.background}');
      r.style.setProperty('--shua-surface', '${t.surface}');
      r.style.setProperty('--shua-surface-variant', '${t.surfaceVariant}');
      r.style.setProperty('--shua-primary', '${t.primary}');
      r.style.setProperty('--shua-on-primary', '${t.onPrimary}');
      r.style.setProperty('--shua-text', '${t.textPrimary}');
      r.style.setProperty('--shua-text-secondary', '${t.textSecondary}');
      r.style.setProperty('--shua-border', '${t.border}');
      r.style.setProperty('--shua-ok', '${t.ok}');
      r.style.setProperty('--shua-danger', '${t.danger}');
      r.style.setProperty('--shua-radius', '${t.cardCornerDp}px');
      r.dataset.shuaTheme = '${t.styleId}';
      r.dataset.shuaDark = '${t.dark}';
    })();
""".trimIndent()

private val SHUA_HOST_SHIM_JS = """
    (function() {
      if (window.ShuaHost) return;
      var seq = 0;
      var pending = {};
      var listeners = {};
      window.__shuaOnResponse = function(msg) {
        var cb = pending[msg.id];
        if (!cb) return;
        delete pending[msg.id];
        if (msg.error) cb.reject(msg.error);
        else cb.resolve(msg.result);
      };
      window.__shuaOnNotify = function(msg) {
        var list = listeners[msg.method] || [];
        for (var i = 0; i < list.length; i++) list[i](msg.params);
      };
      window.ShuaHost = {
        call: function(method, params) {
          return new Promise(function(resolve, reject) {
            var id = 'rpc-' + (++seq);
            pending[id] = { resolve: resolve, reject: reject };
            _ShuaAndroidBridge.postMessage(JSON.stringify({
              jsonrpc: '2.0',
              id: id,
              method: method,
              params: params || {}
            }));
          });
        },
        on: function(event, fn) {
          listeners[event] = listeners[event] || [];
          listeners[event].push(fn);
        }
      };
    })();
""".trimIndent()
