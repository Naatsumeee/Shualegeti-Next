package top.naatsumeee.shua.next.ui.extension

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.naatsumeee.shua.next.contract.AssetPackManager
import top.naatsumeee.shua.next.contract.InstalledPackInfo
import top.naatsumeee.shua.next.contract.plugin.DownloadMirrorPolicy
import top.naatsumeee.shua.next.contract.plugin.PluginIndexEntry
import top.naatsumeee.shua.next.contract.plugin.PluginType
import top.naatsumeee.shua.next.contract.plugin.PluginsIndex
import top.naatsumeee.shua.next.contract.plugin.PreferredMirrorSource
import top.naatsumeee.shua.next.data.db.InstalledPluginEntity
import top.naatsumeee.shua.next.data.settings.SettingsStore
import top.naatsumeee.shua.next.ocr.pack.DefaultAssetPackManager
import top.naatsumeee.shua.next.plugin.PluginManager

data class InstallTaskUi(
    val id: String,
    val name: String,
    val sourceLabel: String,
    val stageText: String,
    val progress: Float?,
    val bytesRead: Long = 0L,
    val totalBytes: Long = -1L
)

data class ExtensionCenterUiState(
    val catalog: PluginsIndex? = null,
    val catalogVersion: Int = 0,
    val indexSource: String? = null,
    val loadingIndex: Boolean = false,
    val statusMessage: String? = null,
    val activeInstall: InstallTaskUi? = null,
    val itemStatuses: Map<String, Pair<Boolean, String>> = emptyMap(),
    val pendingSideload: Pair<String, ByteArray>? = null
)

/**
 * 应用级扩展中心控制器：
 * - 持有下载与安装协程作用域，切换页面 / 返回设置页后进度不中断不重置；
 * - 顶部状态消息在 3 秒后自动关闭；
 * - 统一管理在线目录、资源包/插件安装、重装、启停与本地导入。
 */
class ExtensionCenterController(
    private val context: Context,
    private val pluginManager: PluginManager,
    private val assetPackManager: AssetPackManager,
    private val settingsStore: SettingsStore
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val _state = MutableStateFlow(ExtensionCenterUiState())
    val state: StateFlow<ExtensionCenterUiState> = _state.asStateFlow()

    private var statusDismissJob: Job? = null
    private var lastPreferredSource: PreferredMirrorSource? = null

    fun ensureLoaded(preferred: PreferredMirrorSource) {
        if (_state.value.catalog == null || lastPreferredSource != preferred) {
            refreshIndex(preferred)
        }
    }

    fun refreshIndex(preferred: PreferredMirrorSource) {
        if (_state.value.loadingIndex) return
        lastPreferredSource = preferred
        _state.update { it.copy(loadingIndex = true) }
        scope.launch {
            val res = pluginManager.fetchIndex(preferred)
            res.fold(
                onSuccess = { idx ->
                    _state.update { cur ->
                        cur.copy(
                            catalog = idx,
                            catalogVersion = cur.catalogVersion + 1,
                            indexSource = pluginManager.lastIndexSource ?: preferred.label,
                            loadingIndex = false
                        )
                    }
                },
                onFailure = { err ->
                    _state.update { it.copy(loadingIndex = false) }
                    showStatus("获取在线索引失败：${err.message}")
                }
            )
        }
    }

    fun dismissStatus() {
        statusDismissJob?.cancel()
        _state.update { it.copy(statusMessage = null) }
    }

    private fun showStatus(msg: String) {
        statusDismissJob?.cancel()
        _state.update { it.copy(statusMessage = msg) }
        statusDismissJob = scope.launch {
            delay(3000L)
            _state.update { cur ->
                if (cur.statusMessage == msg) cur.copy(statusMessage = null) else cur
            }
        }
    }

    fun installFromCatalog(entry: PluginIndexEntry, preferred: PreferredMirrorSource) {
        if (_state.value.activeInstall != null) return
        val orderedDownloads = DownloadMirrorPolicy.prioritize(entry.downloads, preferred)
        if (orderedDownloads.isEmpty()) return
        val firstSource = DownloadMirrorPolicy.sourceLabel(orderedDownloads.first())
        _state.update {
            it.copy(
                activeInstall = InstallTaskUi(
                    id = entry.id,
                    name = entry.name,
                    sourceLabel = firstSource,
                    stageText = "准备下载…",
                    progress = 0f
                )
            )
        }
        scope.launch {
            if (entry.type == PluginType.ASSET_PACK) {
                var ok = false
                var lastErr: Throwable? = null
                var usedSource = firstSource
                for ((idx, url) in orderedDownloads.withIndex()) {
                    usedSource = DownloadMirrorPolicy.sourceLabel(url)
                    _state.update {
                        it.copy(
                            activeInstall = InstallTaskUi(
                                id = entry.id,
                                name = entry.name,
                                sourceLabel = usedSource,
                                stageText = "连接中…",
                                progress = 0f
                            )
                        )
                    }
                    val res = runCatching {
                        assetPackManager.installPack(
                            packUrl = url,
                            expectedSha256 = entry.sha256,
                            expectedSignature = entry.signature,
                            description = entry.description
                        ).collect { p ->
                            val frac = if (p.totalBytes > 0L) {
                                (p.bytesRead.toFloat() / p.totalBytes.toFloat()).coerceIn(0f, 1f)
                            } else null
                            val stageLabel = when (p.stage) {
                                "DOWNLOADING" -> if (frac != null) "下载中 ${(frac * 100).toInt()}%" else "下载中…"
                                "VERIFYING" -> "校验 SHA-256 与签名…"
                                "EXTRACTING" -> "正在解压安装…"
                                "DONE" -> "安装完成"
                                "FAILED" -> "安装失败"
                                else -> p.stage
                            }
                            _state.update {
                                it.copy(
                                    activeInstall = InstallTaskUi(
                                        id = entry.id,
                                        name = entry.name,
                                        sourceLabel = usedSource,
                                        stageText = stageLabel,
                                        progress = if (p.stage == "VERIFYING" || p.stage == "EXTRACTING") null else frac,
                                        bytesRead = p.bytesRead,
                                        totalBytes = p.totalBytes
                                    )
                                )
                            }
                            if (p.stage == "DONE") ok = true
                        }
                    }
                    if (res.isSuccess && ok) break
                    lastErr = res.exceptionOrNull()
                    if (idx + 1 < orderedDownloads.size) {
                        _state.update {
                            it.copy(
                                activeInstall = InstallTaskUi(
                                    id = entry.id,
                                    name = entry.name,
                                    sourceLabel = usedSource,
                                    stageText = "$usedSource 不可用，正在切换下一源…",
                                    progress = null
                                )
                            )
                        }
                    }
                }
                if (ok) {
                    val msg = "已通过 $usedSource 安装"
                    _state.update { cur ->
                        cur.copy(
                            activeInstall = null,
                            itemStatuses = cur.itemStatuses + (entry.id to (true to msg))
                        )
                    }
                    showStatus("已安装资源包「${entry.name}」（$usedSource）")
                } else {
                    val errText = lastErr?.message ?: "未知错误"
                    _state.update { cur ->
                        cur.copy(
                            activeInstall = null,
                            itemStatuses = cur.itemStatuses + (entry.id to (false to "安装失败：$errText"))
                        )
                    }
                    showStatus("资源包安装失败：$errText")
                }
            } else {
                var usedSource = firstSource
                val res = pluginManager.installFromEntry(entry, preferred) { src, stage, read, total ->
                    usedSource = src
                    val frac = if (total > 0L) (read.toFloat() / total.toFloat()).coerceIn(0f, 1f) else null
                    val stageLabel = when (stage) {
                        "DOWNLOADING" -> if (frac != null) "下载中 ${(frac * 100).toInt()}%" else "下载中…"
                        "VERIFYING" -> "校验 SHA-256 与签名…"
                        else -> stage
                    }
                    _state.update {
                        it.copy(
                            activeInstall = InstallTaskUi(
                                id = entry.id,
                                name = entry.name,
                                sourceLabel = src,
                                stageText = stageLabel,
                                progress = if (stage == "VERIFYING") null else frac,
                                bytesRead = read,
                                totalBytes = total
                            )
                        )
                    }
                }
                res.fold(
                    onSuccess = {
                        _state.update { cur ->
                            cur.copy(
                                activeInstall = null,
                                itemStatuses = cur.itemStatuses + (entry.id to (true to "已通过 $usedSource 安装"))
                            )
                        }
                        showStatus("已安装插件「${it.name}」（$usedSource）")
                    },
                    onFailure = { err ->
                        val errText = err.message ?: "未知错误"
                        _state.update { cur ->
                            cur.copy(
                                activeInstall = null,
                                itemStatuses = cur.itemStatuses + (entry.id to (false to "安装失败：$errText"))
                            )
                        }
                        showStatus("安装失败：$errText")
                    }
                )
            }
        }
    }

    fun setPackEnabled(pack: InstalledPackInfo, enabled: Boolean) {
        scope.launch {
            assetPackManager.setPackEnabled(pack.id, enabled)
            val label = if (enabled) "已启用" else "已禁用"
            _state.update { cur -> cur.copy(itemStatuses = cur.itemStatuses + (pack.id to (true to label))) }
            showStatus("${label}资源包「${pack.name}」")
        }
    }

    fun deletePack(pack: InstalledPackInfo) {
        scope.launch {
            assetPackManager.uninstallPack(pack.id)
            _state.update { cur -> cur.copy(itemStatuses = cur.itemStatuses - pack.id) }
            showStatus("已删除资源包「${pack.name}」")
        }
    }

    fun setPluginEnabled(plugin: InstalledPluginEntity, enabled: Boolean) {
        scope.launch {
            pluginManager.setEnabled(plugin.pluginId, enabled)
            val label = if (enabled) "已启用" else "已禁用"
            _state.update { cur -> cur.copy(itemStatuses = cur.itemStatuses + (plugin.pluginId to (true to label))) }
            showStatus("${label}插件「${plugin.name}」")
        }
    }

    fun deletePlugin(plugin: InstalledPluginEntity) {
        scope.launch {
            pluginManager.uninstall(plugin.pluginId)
            _state.update { cur -> cur.copy(itemStatuses = cur.itemStatuses - plugin.pluginId) }
            showStatus("已删除插件「${plugin.name}」")
        }
    }

    fun importLocalUri(uri: Uri) {
        scope.launch {
            val bytes = withContext(Dispatchers.IO) {
                context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            }
            if (bytes == null) {
                showStatus("无法读取所选扩展包")
                return@launch
            }
            val fileName = uri.lastPathSegment ?: "local.shua-plugin"
            if (fileName.endsWith(".pack.zip", ignoreCase = true)) {
                val mgr = assetPackManager as? DefaultAssetPackManager
                if (mgr == null) {
                    showStatus("当前资源包管理器不支持本地导入")
                    return@launch
                }
                val res = withContext(Dispatchers.IO) {
                    runCatching {
                        mgr.installPackBytes(bytes, expectedSha256 = null, requireOfficialSignature = false)
                    }
                }
                res.fold(
                    onSuccess = { info ->
                        _state.update { cur ->
                            cur.copy(itemStatuses = cur.itemStatuses + (info.id to (true to "本地导入成功")))
                        }
                        showStatus("资源包「${info.name}」已安装")
                    },
                    onFailure = { err -> showStatus("资源包安装失败：${err.message}") }
                )
            } else {
                val directRes = pluginManager.installFromBytes(bytes)
                directRes.fold(
                    onSuccess = {
                        _state.update { cur ->
                            cur.copy(itemStatuses = cur.itemStatuses + (it.pluginId to (true to "本地导入成功")))
                        }
                        showStatus("已安装插件「${it.name}」")
                    },
                    onFailure = { err ->
                        val msg = err.message.orEmpty()
                        if (msg.contains("TOFU") || msg.contains("第三方") || msg.contains("未签名")) {
                            val allowThirdParty = settingsStore.settings.first().allowThirdPartyPlugins
                            if (!allowThirdParty) {
                                showStatus("已阻止安装未认证第三方插件，请先在「设置 → 扩展与插件」开启第三方扩展开关")
                            } else {
                                _state.update { it.copy(pendingSideload = fileName to bytes) }
                            }
                        } else {
                            showStatus("插件安装失败：$msg")
                        }
                    }
                )
            }
        }
    }

    fun dismissSideload() {
        _state.update { it.copy(pendingSideload = null) }
    }

    fun confirmSideload() {
        val data = _state.value.pendingSideload?.second ?: return
        _state.update { it.copy(pendingSideload = null) }
        scope.launch {
            val res = pluginManager.installFromBytes(data)
            res.fold(
                onSuccess = {
                    _state.update { cur ->
                        cur.copy(itemStatuses = cur.itemStatuses + (it.pluginId to (true to "已信任并安装")))
                    }
                    showStatus("已信任并安装「${it.name}」")
                },
                onFailure = { showStatus("安装失败：${it.message}") }
            )
        }
    }
}
