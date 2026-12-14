package top.naatsumeee.shua.next.plugin

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Base64
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.webkit.ConsoleMessage
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.webkit.WebViewAssetLoader
import kotlinx.coroutines.CompletableDeferred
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
    immersive: Boolean = false,
    active: Boolean = true,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    onPickDocumentText: (suspend (Context, Uri) -> String)? = null,
    onBottomBarVisibilityChange: (Boolean) -> Unit = {},
    onBack: (() -> Unit)? = null
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val json = remember { Json { ignoreUnknownKeys = true } }

    var title by remember { mutableStateOf(pluginId) }
    var manifest by remember { mutableStateOf<PluginManifest?>(null) }
    var grantedPerms by remember { mutableStateOf<Set<String>>(emptySet()) }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    var themeTokens by remember { mutableStateOf<ThemeTokensDto?>(null) }

    var pendingPickUri by remember { mutableStateOf<CompletableDeferred<Uri?>?>(null) }
    var pendingExportBytes by remember { mutableStateOf<Pair<ByteArray, CompletableDeferred<Boolean>>?>(null) }

    val openDocLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val def = pendingPickUri
        pendingPickUri = null
        def?.complete(uri)
    }

    val createDocLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val pair = pendingExportBytes
        pendingExportBytes = null
        if (pair == null) return@rememberLauncherForActivityResult
        val (bytes, def) = pair
        if (uri == null) {
            def.complete(false)
            return@rememberLauncherForActivityResult
        }
        scope.launch(Dispatchers.IO) {
            val ok = runCatching {
                context.contentResolver.openOutputStream(uri)?.use { out ->
                    out.write(bytes)
                    out.flush()
                } ?: error("无法写入文件")
                true
            }.getOrDefault(false)
            def.complete(ok)
        }
    }

    var jsCanGoBack by remember { mutableStateOf(false) }

    DisposableEffect(dispatcher, context, onBack, onPickDocumentText, active) {
        if (!active) return@DisposableEffect onDispose { }
        val previousBridge = dispatcher.uiBridge
        val bridge = object : PluginHostUiBridge {
            override suspend fun pickFileText(): Pair<String, String>? {
                val def = CompletableDeferred<Uri?>()
                withContext(Dispatchers.Main) {
                    pendingPickUri?.cancel()
                    pendingPickUri = def
                    openDocLauncher.launch(arrayOf("*/*"))
                }
                val uri = def.await() ?: return null
                val name = queryDisplayName(context, uri) ?: "document"
                val text = withContext(Dispatchers.IO) {
                    if (onPickDocumentText != null) {
                        onPickDocumentText.invoke(context, uri)
                    } else {
                        context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }.orEmpty()
                    }
                }
                return name to text
            }

            override suspend fun pickFileBase64(): Pair<String, String>? {
                val def = CompletableDeferred<Uri?>()
                withContext(Dispatchers.Main) {
                    pendingPickUri?.cancel()
                    pendingPickUri = def
                    openDocLauncher.launch(arrayOf("*/*"))
                }
                val uri = def.await() ?: return null
                val name = queryDisplayName(context, uri) ?: "file.bin"
                val b64 = withContext(Dispatchers.IO) {
                    val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: ByteArray(0)
                    Base64.encodeToString(bytes, Base64.NO_WRAP)
                }
                return name to b64
            }

            override suspend fun exportBinaryFile(suggestedName: String, mimeType: String, bytes: ByteArray): Boolean {
                val def = CompletableDeferred<Boolean>()
                withContext(Dispatchers.Main) {
                    pendingExportBytes?.second?.complete(false)
                    pendingExportBytes = bytes to def
                    createDocLauncher.launch(suggestedName)
                }
                return def.await()
            }

            override fun closePlugin() {
                onBack?.invoke()
            }
        }
        dispatcher.uiBridge = bridge
        onDispose {
            if (dispatcher.uiBridge === bridge) dispatcher.uiBridge = previousBridge
        }
    }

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
            .let {
                if (immersive) {
                    val topPad = contentPadding.calculateTopPadding()
                    val bottomPad = contentPadding.calculateBottomPadding()
                    if (topPad > 0.dp || bottomPad > 0.dp) it.padding(contentPadding)
                    else it.safeTopPadding().safeBottomPadding()
                } else {
                    it.safeTopPadding().safeBottomPadding()
                }
            }
    ) {
        if (!immersive) {
            CompactTopBar(title = title, onBack = onBack)
        }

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
        val bgArgb = MaterialTheme.colorScheme.background.toArgb()
        DisposableEffect(Unit) {
            onDispose { webViewRef?.destroy() }
        }
        LaunchedEffect(active, webViewRef) {
            if (active) {
                webViewRef?.evaluateJavascript("window.__shuaOnResume && window.__shuaOnResume();", null)
            }
        }

        BackHandler(enabled = active && (onBack != null || jsCanGoBack)) {
            val wv = webViewRef
            if (wv != null) {
                wv.evaluateJavascript("window.__shuaHandleBack ? String(window.__shuaHandleBack()) : 'false'") { res ->
                    val handled = res?.trim('"') == "true"
                    if (!handled) onBack?.invoke()
                }
            } else {
                onBack?.invoke()
            }
        }

        LaunchedEffect(themeTokens, webViewRef, bgArgb) {
            val wv = webViewRef ?: return@LaunchedEffect
            wv.setBackgroundColor(bgArgb)
            val tokens = themeTokens ?: return@LaunchedEffect
            val cssJs = buildThemeCssInjectionJs(tokens)
            wv.evaluateJavascript(cssJs, null)
        }

        AndroidView(
            modifier = Modifier.fillMaxSize(),
            update = { wv ->
                wv.setBackgroundColor(bgArgb)
                val targetVis = if (active) View.VISIBLE else View.GONE
                if (wv.visibility != targetVis) wv.visibility = targetVis
            },
            factory = { ctx ->
                val assetLoader = WebViewAssetLoader.Builder()
                    .setDomain("plugin.shua.local")
                    .addPathHandler("/host-assets/", WebViewAssetLoader.InternalStoragePathHandler(ctx, AppStorage.assetsDir(ctx)))
                    .addPathHandler("/", WebViewAssetLoader.InternalStoragePathHandler(ctx, pluginDir))
                    .build()

                WebView(ctx).apply {
                    layoutParams = ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    )
                    setBackgroundColor(bgArgb)
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.allowFileAccess = false
                    settings.allowContentAccess = false
                    settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                    settings.setSupportZoom(false)
                    settings.builtInZoomControls = false
                    settings.displayZoomControls = false

                    addJavascriptInterface(
                        object {
                            @JavascriptInterface
                            fun setCanGoBack(can: Boolean) {
                                scope.launch(Dispatchers.Main) {
                                    jsCanGoBack = can
                                }
                            }

                            @JavascriptInterface
                            fun setBottomBarVisible(visible: Boolean) {
                                scope.launch(Dispatchers.Main) {
                                    onBottomBarVisibilityChange(visible)
                                }
                            }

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
                                    if (respJson.contains("\"error\":{")) {
                                        Log.w("PluginWebView", "RPC error for $pluginId: $respJson")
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

                    webChromeClient = object : WebChromeClient() {
                        override fun onConsoleMessage(cm: ConsoleMessage): Boolean {
                            Log.i(
                                "PluginWebView",
                                "[${cm.messageLevel()}] ${cm.message()} (${cm.sourceId()}:${cm.lineNumber()})"
                            )
                            return super.onConsoleMessage(cm)
                        }
                    }

                    webViewClient = object : WebViewClient() {
                        override fun shouldInterceptRequest(
                            view: WebView,
                            request: WebResourceRequest
                        ): WebResourceResponse? {
                            val url = request.url
                            val scheme = url.scheme?.lowercase().orEmpty()
                            if (scheme == "about" || scheme == "data" || scheme == "blob") {
                                return null
                            }
                            val host = url.host?.lowercase().orEmpty()
                            if (host == "plugin.shua.local") {
                                if (url.path == "/favicon.ico") {
                                    return WebResourceResponse(
                                        "image/x-icon",
                                        null,
                                        204,
                                        "No Content",
                                        emptyMap(),
                                        ByteArrayInputStream(ByteArray(0))
                                    )
                                }
                                return assetLoader.shouldInterceptRequest(url)
                            }
                            if (allowNetwork && scheme == "https" && host in allowedHosts) {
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

                        override fun onReceivedError(
                            view: WebView,
                            request: WebResourceRequest,
                            error: WebResourceError
                        ) {
                            Log.e(
                                "PluginWebView",
                                "onReceivedError ${request.url}: ${error.errorCode} ${error.description}"
                            )
                        }

                        override fun onReceivedHttpError(
                            view: WebView,
                            request: WebResourceRequest,
                            errorResponse: WebResourceResponse
                        ) {
                            Log.e(
                                "PluginWebView",
                                "onReceivedHttpError ${request.url}: ${errorResponse.statusCode} ${errorResponse.reasonPhrase}"
                            )
                        }

                        override fun onRenderProcessGone(
                            view: WebView,
                            detail: RenderProcessGoneDetail
                        ): Boolean {
                            Log.e(
                                "PluginWebView",
                                "onRenderProcessGone didCrash=${detail.didCrash()} priority=${detail.rendererPriorityAtExit()}"
                            )
                            return true
                        }

                        override fun onPageFinished(view: WebView, url: String?) {
                            super.onPageFinished(view, url)
                            Log.i("PluginWebView", "onPageFinished: $url")
                            view.evaluateJavascript(
                                "window.__shuaImmersive = $immersive; window.__shuaHasBack = ${onBack != null};",
                                null
                            )
                            view.evaluateJavascript(SHUA_HOST_SHIM_JS, null)
                            themeTokens?.let { view.evaluateJavascript(buildThemeCssInjectionJs(it), null) }
                        }
                    }

                    val encodedRoute = Uri.encode(route)
                    loadUrl("https://plugin.shua.local/$entryRel?route=$encodedRoute&immersive=$immersive&hasBack=${onBack != null}")
                    webViewRef = this
                }
            }
        )
    }
}

private fun buildThemeCssInjectionJs(t: ThemeTokensDto): String = """
    (function() {
      var r = document.documentElement;
      if (!r || !r.style) return;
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

private fun queryDisplayName(context: Context, uri: Uri): String? = runCatching {
    context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
        if (c.moveToFirst()) c.getString(0) else null
    }
}.getOrNull()
