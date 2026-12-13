package top.naatsumeee.shua.next.ui.extension

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.naatsumeee.shua.next.ShuaNextApp
import top.naatsumeee.shua.next.contract.InstalledPackInfo
import top.naatsumeee.shua.next.contract.plugin.DownloadMirrorPolicy
import top.naatsumeee.shua.next.contract.plugin.PluginIndexEntry
import top.naatsumeee.shua.next.contract.plugin.PluginTrustLevel
import top.naatsumeee.shua.next.contract.plugin.PluginType
import top.naatsumeee.shua.next.contract.plugin.PluginsIndex
import top.naatsumeee.shua.next.contract.plugin.PreferredMirrorSource
import top.naatsumeee.shua.next.data.NextHost
import top.naatsumeee.shua.next.data.db.InstalledPluginEntity
import top.naatsumeee.shua.next.data.settings.AppSettings
import top.naatsumeee.shua.next.ocr.pack.DefaultAssetPackManager
import top.naatsumeee.shua.next.ui.theme.ChipTone
import top.naatsumeee.shua.next.ui.theme.CompactTopBar
import top.naatsumeee.shua.next.ui.theme.PaperCard
import top.naatsumeee.shua.next.ui.theme.SectionLabel
import top.naatsumeee.shua.next.ui.theme.SemanticChip
import top.naatsumeee.shua.next.ui.theme.safeBottomPadding
import top.naatsumeee.shua.next.ui.theme.safeTopPadding
import top.naatsumeee.shua.next.ui.theme.serifTitle
import top.naatsumeee.shua.next.ui.theme.shuaColors
import java.util.Locale

private data class InstallTaskUi(
    val id: String,
    val name: String,
    val sourceLabel: String,
    val stageText: String,
    val progress: Float?,
    val bytesRead: Long = 0L,
    val totalBytes: Long = -1L
)

private sealed interface CatalogUiState {
    data object Loading : CatalogUiState
    data object Empty : CatalogUiState
    data class Loaded(val version: Int, val entries: List<PluginIndexEntry>) : CatalogUiState
}

@Composable
fun ExtensionCenterScreen(
    contentPadding: PaddingValues = PaddingValues(0.dp),
    onBack: (() -> Unit)? = null,
    onOpenPlugin: (pluginId: String, route: String) -> Unit = { _, _ -> }
) {
    val context = LocalContext.current
    val app = context.applicationContext as ShuaNextApp
    val pluginManager = remember { app.pluginManager }
    val assetPackManager = remember { NextHost.container.assetPackManager }
    val settings by NextHost.container.settings.settings.collectAsState(initial = AppSettings())
    val installedPlugins by pluginManager.observeInstalled().collectAsState(initial = emptyList())
    val installedPacks by assetPackManager.observeInstalledPacks().collectAsState(initial = emptyList())

    val scope = rememberCoroutineScope()
    val extra = shuaColors

    var catalog by remember { mutableStateOf<PluginsIndex?>(null) }
    var catalogVersion by remember { mutableIntStateOf(0) }
    var indexSource by remember { mutableStateOf<String?>(null) }
    var loadingIndex by remember { mutableStateOf(false) }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var activeInstall by remember { mutableStateOf<InstallTaskUi?>(null) }
    var itemStatuses by remember { mutableStateOf<Map<String, Pair<Boolean, String>>>(emptyMap()) }
    var pendingSideloadBytes by remember { mutableStateOf<Pair<String, ByteArray>?>(null) }

    fun refreshIndex(preferred: PreferredMirrorSource = settings.updateSource) {
        if (loadingIndex) return
        loadingIndex = true
        scope.launch {
            val res = pluginManager.fetchIndex(preferred)
            res.fold(
                onSuccess = { idx ->
                    catalog = idx
                    catalogVersion += 1
                    indexSource = pluginManager.lastIndexSource ?: preferred.label
                },
                onFailure = { err -> statusMessage = "获取在线索引失败：${err.message}" }
            )
            loadingIndex = false
        }
    }

    LaunchedEffect(settings.updateSource) { refreshIndex(settings.updateSource) }

    val localPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val bytes = withContext(Dispatchers.IO) {
                context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            }
            if (bytes == null) {
                statusMessage = "无法读取所选扩展包"
                return@launch
            }
            val fileName = uri.lastPathSegment ?: "local.shua-plugin"
            if (fileName.endsWith(".pack.zip", ignoreCase = true)) {
                val mgr = assetPackManager as? DefaultAssetPackManager
                if (mgr == null) {
                    statusMessage = "当前资源包管理器不支持本地导入"
                    return@launch
                }
                val res = withContext(Dispatchers.IO) {
                    runCatching {
                        mgr.installPackBytes(bytes, expectedSha256 = null, requireOfficialSignature = false)
                    }
                }
                statusMessage = res.fold(
                    onSuccess = {
                        itemStatuses = itemStatuses + (it.id to (true to "本地导入成功"))
                        "资源包「${it.name}」已安装"
                    },
                    onFailure = { "资源包安装失败：${it.message}" }
                )
            } else {
                val directRes = pluginManager.installFromBytes(bytes)
                directRes.fold(
                    onSuccess = {
                        itemStatuses = itemStatuses + (it.pluginId to (true to "本地导入成功"))
                        statusMessage = "已安装插件「${it.name}」"
                    },
                    onFailure = { err ->
                        val msg = err.message.orEmpty()
                        if (msg.contains("TOFU") || msg.contains("第三方") || msg.contains("未签名")) {
                            if (!settings.allowThirdPartyPlugins) {
                                statusMessage = "已阻止安装未认证第三方插件，请先在「设置 → 扩展与插件」开启第三方扩展开关"
                            } else {
                                pendingSideloadBytes = fileName to bytes
                            }
                        } else {
                            statusMessage = "插件安装失败：$msg"
                        }
                    }
                )
            }
        }
    }

    fun startCatalogInstall(entry: PluginIndexEntry) {
        if (activeInstall != null) return
        val orderedDownloads = DownloadMirrorPolicy.prioritize(entry.downloads, settings.updateSource)
        if (orderedDownloads.isEmpty()) return
        val firstSource = DownloadMirrorPolicy.sourceLabel(orderedDownloads.first())
        activeInstall = InstallTaskUi(
            id = entry.id,
            name = entry.name,
            sourceLabel = firstSource,
            stageText = "准备下载…",
            progress = 0f
        )
        scope.launch {
            if (entry.type == PluginType.ASSET_PACK) {
                var ok = false
                var lastErr: Throwable? = null
                var usedSource = firstSource
                for ((idx, url) in orderedDownloads.withIndex()) {
                    usedSource = DownloadMirrorPolicy.sourceLabel(url)
                    activeInstall = InstallTaskUi(
                        id = entry.id,
                        name = entry.name,
                        sourceLabel = usedSource,
                        stageText = "连接中…",
                        progress = 0f
                    )
                    val res = runCatching {
                        assetPackManager.installPack(url, entry.sha256, entry.signature).collect { p ->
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
                            activeInstall = InstallTaskUi(
                                id = entry.id,
                                name = entry.name,
                                sourceLabel = usedSource,
                                stageText = stageLabel,
                                progress = if (p.stage == "VERIFYING" || p.stage == "EXTRACTING") null else frac,
                                bytesRead = p.bytesRead,
                                totalBytes = p.totalBytes
                            )
                            if (p.stage == "DONE") ok = true
                        }
                    }
                    if (res.isSuccess && ok) break
                    lastErr = res.exceptionOrNull()
                    if (idx + 1 < orderedDownloads.size) {
                        activeInstall = InstallTaskUi(
                            id = entry.id,
                            name = entry.name,
                            sourceLabel = usedSource,
                            stageText = "$usedSource 不可用，正在切换下一源…",
                            progress = null
                        )
                    }
                }
                if (ok) {
                    val msg = "已通过 $usedSource 安装"
                    itemStatuses = itemStatuses + (entry.id to (true to msg))
                    statusMessage = "已安装资源包「${entry.name}」（$usedSource）"
                } else {
                    val errText = lastErr?.message ?: "未知错误"
                    itemStatuses = itemStatuses + (entry.id to (false to "安装失败：$errText"))
                    statusMessage = "资源包安装失败：$errText"
                }
            } else {
                var usedSource = firstSource
                val res = pluginManager.installFromEntry(entry, settings.updateSource) { src, stage, read, total ->
                    usedSource = src
                    val frac = if (total > 0L) (read.toFloat() / total.toFloat()).coerceIn(0f, 1f) else null
                    val stageLabel = when (stage) {
                        "DOWNLOADING" -> if (frac != null) "下载中 ${(frac * 100).toInt()}%" else "下载中…"
                        "VERIFYING" -> "校验 SHA-256 与签名…"
                        else -> stage
                    }
                    activeInstall = InstallTaskUi(
                        id = entry.id,
                        name = entry.name,
                        sourceLabel = src,
                        stageText = stageLabel,
                        progress = if (stage == "VERIFYING") null else frac,
                        bytesRead = read,
                        totalBytes = total
                    )
                }
                res.fold(
                    onSuccess = {
                        itemStatuses = itemStatuses + (entry.id to (true to "已通过 $usedSource 安装"))
                        statusMessage = "已安装插件「${it.name}」（$usedSource）"
                    },
                    onFailure = { err ->
                        val errText = err.message ?: "未知错误"
                        itemStatuses = itemStatuses + (entry.id to (false to "安装失败：$errText"))
                        statusMessage = "安装失败：$errText"
                    }
                )
            }
            activeInstall = null
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .then(
                if (onBack != null) Modifier.safeTopPadding().safeBottomPadding(minBottom = 6.dp)
                else Modifier.padding(top = contentPadding.calculateTopPadding() + 4.dp)
            )
    ) {
        CompactTopBar(
            title = "扩展中心",
            onBack = onBack,
            actions = {
                IconButton(onClick = { refreshIndex(settings.updateSource) }) {
                    Icon(Icons.Filled.Refresh, contentDescription = "刷新索引")
                }
                IconButton(onClick = { localPicker.launch(arrayOf("application/zip", "application/octet-stream", "*/*")) }) {
                    Icon(Icons.Filled.Add, contentDescription = "导入本地扩展包")
                }
            }
        )

        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 100.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            statusMessage?.let { msg ->
                item(key = "banner:status") {
                    PaperCard(Modifier.fillMaxWidth()) {
                        Row(
                            Modifier.fillMaxWidth().padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(msg, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                            TextButton(onClick = { statusMessage = null }) { Text("关闭") }
                        }
                    }
                }
            }

            activeInstall?.let { task ->
                item(key = "banner:installing") {
                    PaperCard(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                "正在安装「${task.name}」· ${task.sourceLabel}",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Medium,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                buildProgressDetail(task),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            val p = task.progress
                            if (p != null) {
                                LinearProgressIndicator(progress = { p }, modifier = Modifier.fillMaxWidth())
                            } else {
                                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                            }
                        }
                    }
                }
            }

            item(key = "section:packs") { SectionLabel("已安装资源包", trailing = "${installedPacks.size} 个") }
            if (installedPacks.isEmpty()) {
                item(key = "empty:packs") {
                    PaperCard(Modifier.fillMaxWidth()) {
                        Text(
                            "暂无已安装的按需资源包（如中文 PDF 字体包、RapidOCR 模型包等）。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(14.dp)
                        )
                    }
                }
            } else {
                items(installedPacks, key = { "pack:${it.id}" }) { pack ->
                    InstalledPackCard(
                        pack = pack,
                        modifier = Modifier.animateItem(),
                        onToggle = { enabled ->
                            scope.launch {
                                assetPackManager.setPackEnabled(pack.id, enabled)
                                val label = if (enabled) "已启用" else "已禁用"
                                itemStatuses = itemStatuses + (pack.id to (true to label))
                                statusMessage = "${label}资源包「${pack.name}」"
                            }
                        },
                        onDelete = {
                            scope.launch {
                                assetPackManager.uninstallPack(pack.id)
                                itemStatuses = itemStatuses - pack.id
                                statusMessage = "已删除资源包「${pack.name}」"
                            }
                        }
                    )
                }
            }

            item(key = "section:plugins") { SectionLabel("已安装插件", trailing = "${installedPlugins.size} 个") }
            if (installedPlugins.isEmpty()) {
                item(key = "empty:plugins") {
                    PaperCard(Modifier.fillMaxWidth()) {
                        Row(
                            Modifier.fillMaxWidth().padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(Icons.Filled.Extension, contentDescription = null, tint = extra.terracotta)
                            Text(
                                "尚未安装任何功能插件。可从下方在线目录安装，或点击右上角 + 导入本地 .shua-plugin 包。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            } else {
                items(installedPlugins, key = { "plugin:${it.pluginId}" }) { plugin ->
                    InstalledPluginCard(
                        plugin = plugin,
                        modifier = Modifier.animateItem(),
                        onToggle = { enabled ->
                            scope.launch {
                                pluginManager.setEnabled(plugin.pluginId, enabled)
                                val label = if (enabled) "已启用" else "已禁用"
                                itemStatuses = itemStatuses + (plugin.pluginId to (true to label))
                                statusMessage = "${label}插件「${plugin.name}」"
                            }
                        },
                        onOpen = { onOpenPlugin(plugin.pluginId, "/") },
                        onUninstall = {
                            scope.launch {
                                pluginManager.uninstall(plugin.pluginId)
                                itemStatuses = itemStatuses - plugin.pluginId
                                statusMessage = "已删除插件「${plugin.name}」"
                            }
                        }
                    )
                }
            }

            item(key = "section:catalog") {
                val trailingText = listOfNotNull(
                    indexSource,
                    catalog?.updatedAt?.takeIf { it.isNotBlank() }
                ).joinToString(" · ")
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    SectionLabel("在线官方与社区目录", trailing = trailingText)
                    if (loadingIndex) {
                        Spacer(Modifier.width(8.dp))
                        CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                    }
                }
            }

            val entries = catalog?.plugins.orEmpty().distinctBy { it.id }
            val catalogUiState: CatalogUiState = when {
                loadingIndex && entries.isEmpty() -> CatalogUiState.Loading
                entries.isEmpty() -> CatalogUiState.Empty
                else -> CatalogUiState.Loaded(catalogVersion, entries)
            }

            item(key = "catalog:body") {
                AnimatedContent(
                    targetState = catalogUiState,
                    transitionSpec = {
                        (fadeIn(tween(260)) + slideInVertically(tween(260)) { it / 10 }) togetherWith fadeOut(tween(140))
                    },
                    label = "catalogTransition"
                ) { state ->
                    when (state) {
                        CatalogUiState.Loading -> CatalogLoadingSkeleton()
                        CatalogUiState.Empty -> {
                            PaperCard(Modifier.fillMaxWidth()) {
                                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text(
                                        "在线目录暂不可用，请检查网络或稍后重试。",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    OutlinedButton(
                                        onClick = { refreshIndex(settings.updateSource) },
                                        shape = RoundedCornerShape(12.dp)
                                    ) {
                                        Text("重新获取目录")
                                    }
                                }
                            }
                        }
                        is CatalogUiState.Loaded -> {
                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                state.entries.forEach { entry ->
                                    val installedPack = if (entry.type == PluginType.ASSET_PACK) {
                                        installedPacks.firstOrNull { it.id == entry.id }
                                    } else null
                                    val installedPlugin = if (entry.type != PluginType.ASSET_PACK) {
                                        installedPlugins.firstOrNull { it.pluginId == entry.id }
                                    } else null
                                    val installedEnabled: Boolean? = installedPack?.enabled ?: installedPlugin?.enabled

                                    CatalogEntryCard(
                                        entry = entry,
                                        installedEnabled = installedEnabled,
                                        installTask = activeInstall?.takeIf { it.id == entry.id },
                                        anyBusy = activeInstall != null,
                                        itemStatus = itemStatuses[entry.id],
                                        onInstall = { startCatalogInstall(entry) },
                                        onToggleEnabled = { enable ->
                                            scope.launch {
                                                if (entry.type == PluginType.ASSET_PACK) {
                                                    assetPackManager.setPackEnabled(entry.id, enable)
                                                } else {
                                                    pluginManager.setEnabled(entry.id, enable)
                                                }
                                                val label = if (enable) "已启用" else "已禁用"
                                                itemStatuses = itemStatuses + (entry.id to (true to label))
                                                statusMessage = "$label「${entry.name}」"
                                            }
                                        },
                                        onDelete = {
                                            scope.launch {
                                                if (entry.type == PluginType.ASSET_PACK) {
                                                    assetPackManager.uninstallPack(entry.id)
                                                } else {
                                                    pluginManager.uninstall(entry.id)
                                                }
                                                itemStatuses = itemStatuses - entry.id
                                                statusMessage = "已删除「${entry.name}」"
                                            }
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    pendingSideloadBytes?.let { (fileName, bytes) ->
        AlertDialog(
            onDismissRequest = { pendingSideloadBytes = null },
            title = { Text("确认安装第三方扩展？") },
            text = {
                Text(
                    "文件「$fileName」未通过官方或社区签名验证（L3 第三方自签名 / 未签名）。" +
                        "首次信任后将记录其公钥指纹；仅在信任来源时继续安装。"
                )
            },
            confirmButton = {
                Button(onClick = {
                    val data = bytes
                    pendingSideloadBytes = null
                    scope.launch {
                        val res = pluginManager.installFromBytes(data)
                        statusMessage = res.fold(
                            onSuccess = {
                                itemStatuses = itemStatuses + (it.pluginId to (true to "已信任并安装"))
                                "已信任并安装「${it.name}」"
                            },
                            onFailure = { "安装失败：${it.message}" }
                        )
                    }
                }) { Text("信任并安装") }
            },
            dismissButton = {
                TextButton(onClick = { pendingSideloadBytes = null }) { Text("取消") }
            }
        )
    }
}

@Composable
private fun CatalogLoadingSkeleton() {
    val transition = rememberInfiniteTransition(label = "catalogSkeleton")
    val pulseAlpha by transition.animateFloat(
        initialValue = 0.35f,
        targetValue = 0.75f,
        animationSpec = infiniteRepeatable(
            animation = tween(750),
            repeatMode = RepeatMode.Reverse
        ),
        label = "pulseAlpha"
    )
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        repeat(2) {
            PaperCard(Modifier.fillMaxWidth()) {
                Column(
                    Modifier.padding(14.dp).alpha(pulseAlpha),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Box(
                        Modifier
                            .fillMaxWidth(0.58f)
                            .height(16.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant)
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        repeat(4) {
                            Box(
                                Modifier
                                    .width(54.dp)
                                    .height(20.dp)
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(MaterialTheme.colorScheme.surfaceVariant)
                            )
                        }
                    }
                    Box(
                        Modifier
                            .fillMaxWidth(0.9f)
                            .height(14.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant)
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun InstalledPackCard(
    pack: InstalledPackInfo,
    modifier: Modifier = Modifier,
    onToggle: (Boolean) -> Unit,
    onDelete: () -> Unit
) {
    val extra = shuaColors
    val isDisabled = !pack.enabled
    val contentAlpha by animateFloatAsState(if (isDisabled) 0.50f else 1f, tween(200), label = "packAlpha")
    PaperCard(
        modifier = modifier.fillMaxWidth(),
        container = if (isDisabled) MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f) else MaterialTheme.colorScheme.surface,
        borderColor = if (isDisabled) MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f) else extra.creamLine
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(Modifier.alpha(contentAlpha), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    pack.name.ifBlank { pack.id },
                    style = serifTitle(15.sp, FontWeight.Medium),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth()
                )
                FixedMetaLine(
                    version = pack.version,
                    trustText = if (pack.verified) "L1 官方" else "本地包",
                    trustTone = if (pack.verified) ChipTone.Verdant else ChipTone.Neutral,
                    sizeBytes = pack.sizeBytes,
                    kindText = "资源包"
                )
                if (pack.provides.isNotEmpty()) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        pack.provides.forEach { SemanticChip(it, ChipTone.Brand) }
                    }
                }
                Text(
                    pack.id,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.outline
                )
            }
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(onClick = onDelete) {
                    Text("删除", color = extra.sage)
                }
                Spacer(Modifier.weight(1f))
                EnableSwitchControl(enabled = pack.enabled, onToggle = onToggle)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun InstalledPluginCard(
    plugin: InstalledPluginEntity,
    modifier: Modifier = Modifier,
    onToggle: (Boolean) -> Unit,
    onOpen: () -> Unit,
    onUninstall: () -> Unit
) {
    val extra = shuaColors
    val isDisabled = !plugin.enabled
    val contentAlpha by animateFloatAsState(if (isDisabled) 0.50f else 1f, tween(200), label = "pluginAlpha")
    PaperCard(
        modifier = modifier.fillMaxWidth(),
        container = if (isDisabled) MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f) else MaterialTheme.colorScheme.surface,
        borderColor = if (isDisabled) MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f) else extra.creamLine
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(Modifier.alpha(contentAlpha), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    plugin.name,
                    style = serifTitle(15.sp, FontWeight.Medium),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth()
                )
                FixedMetaLine(
                    version = plugin.version,
                    trustText = trustLabel(plugin.trustLevel),
                    trustTone = trustTone(plugin.trustLevel),
                    sizeBytes = 0L,
                    kindText = "插件"
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    SemanticChip(plugin.type, ChipTone.Brand)
                }
                Text(
                    plugin.pluginId,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.outline
                )
            }
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (plugin.enabled && plugin.type == PluginType.MINIAPP.name) {
                    OutlinedButton(onClick = onOpen, shape = RoundedCornerShape(10.dp)) {
                        Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("打开")
                    }
                    Spacer(Modifier.width(8.dp))
                }
                TextButton(onClick = onUninstall) {
                    Text("删除", color = extra.sage)
                }
                Spacer(Modifier.weight(1f))
                EnableSwitchControl(enabled = plugin.enabled, onToggle = onToggle)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CatalogEntryCard(
    entry: PluginIndexEntry,
    installedEnabled: Boolean?,
    installTask: InstallTaskUi?,
    anyBusy: Boolean,
    itemStatus: Pair<Boolean, String>?,
    onInstall: () -> Unit,
    onToggleEnabled: (Boolean) -> Unit,
    onDelete: () -> Unit
) {
    val extra = shuaColors
    val isDisabled = installedEnabled == false
    val contentAlpha by animateFloatAsState(if (isDisabled) 0.50f else 1f, tween(200), label = "catalogAlpha")
    PaperCard(
        modifier = Modifier.fillMaxWidth(),
        container = if (isDisabled) MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f) else MaterialTheme.colorScheme.surface,
        borderColor = if (isDisabled) MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f) else extra.creamLine
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(Modifier.alpha(contentAlpha), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    entry.name,
                    style = serifTitle(15.sp, FontWeight.Medium),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth()
                )
                FixedMetaLine(
                    version = entry.version,
                    trustText = trustLabel(entry.trustLevel.name),
                    trustTone = trustTone(entry.trustLevel.name),
                    sizeBytes = entry.sizeBytes,
                    kindText = if (entry.type == PluginType.ASSET_PACK) "资源包" else "插件"
                )
                if (entry.provides.isNotEmpty()) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        entry.provides.forEach { SemanticChip(it, ChipTone.Verdant) }
                    }
                }
                if (entry.description.isNotBlank()) {
                    Text(
                        entry.description,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            if (installTask != null) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        "${installTask.sourceLabel} · ${buildProgressDetail(installTask)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = extra.terracottaDeep
                    )
                    val p = installTask.progress
                    if (p != null) {
                        LinearProgressIndicator(progress = { p }, modifier = Modifier.fillMaxWidth())
                    } else {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }
                }
            } else if (itemStatus != null) {
                val (ok, msg) = itemStatus
                Text(
                    if (ok) "✓ $msg" else "✕ $msg",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (ok) extra.verdant else extra.terracottaDeep
                )
            }

            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (installedEnabled != null) {
                    TextButton(onClick = onDelete, enabled = !anyBusy) {
                        Text("删除", color = extra.sage)
                    }
                    Spacer(Modifier.width(6.dp))
                    OutlinedButton(
                        onClick = onInstall,
                        enabled = !anyBusy && entry.downloads.isNotEmpty(),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Text(if (installTask != null) "安装中…" else "重装")
                    }
                    Spacer(Modifier.weight(1f))
                    EnableSwitchControl(
                        enabled = installedEnabled,
                        actionAllowed = !anyBusy,
                        onToggle = onToggleEnabled
                    )
                } else {
                    Button(
                        onClick = onInstall,
                        enabled = !anyBusy && entry.downloads.isNotEmpty(),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Text(if (installTask != null) "安装中…" else "下载安装")
                    }
                }
            }
        }
    }
}

@Composable
private fun FixedMetaLine(
    version: String,
    trustText: String,
    trustTone: ChipTone,
    sizeBytes: Long,
    kindText: String
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        CompactPill("v$version", ChipTone.Neutral)
        CompactPill(trustText, trustTone)
        if (sizeBytes > 0L) {
            CompactPill(formatSizeBytes(sizeBytes), ChipTone.Neutral)
        }
        CompactPill(kindText, ChipTone.Brand)
    }
}

@Composable
private fun CompactPill(text: String, tone: ChipTone) {
    val extra = shuaColors
    val (bg, fg) = when (tone) {
        ChipTone.Neutral -> MaterialTheme.colorScheme.surfaceVariant to MaterialTheme.colorScheme.onSurfaceVariant
        ChipTone.Brand -> MaterialTheme.colorScheme.primaryContainer to MaterialTheme.colorScheme.onPrimaryContainer
        ChipTone.Sage -> extra.sageSoft to extra.sage
        ChipTone.Amber -> extra.amberSoft to extra.amber
        ChipTone.Verdant -> extra.verdantSoft to extra.verdant
    }
    val chipShape = RoundedCornerShape(extra.chipRadius)
    Box(
        Modifier
            .clip(chipShape)
            .background(bg)
            .then(
                if (extra.flatSurface) Modifier.border(0.75.dp, fg.copy(alpha = 0.35f), chipShape)
                else Modifier
            )
            .padding(horizontal = 7.dp, vertical = 2.dp)
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = fg,
            maxLines = 1,
            softWrap = false
        )
    }
}

@Composable
private fun EnableSwitchControl(
    enabled: Boolean,
    actionAllowed: Boolean = true,
    onToggle: (Boolean) -> Unit
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text(
            text = if (enabled) "已启用" else "已禁用",
            style = MaterialTheme.typography.labelSmall,
            color = if (enabled) shuaColors.verdant else MaterialTheme.colorScheme.outline
        )
        Switch(
            checked = enabled,
            onCheckedChange = onToggle,
            enabled = actionAllowed
        )
    }
}

private fun formatSizeBytes(sizeBytes: Long): String {
    val mb = sizeBytes / (1024.0 * 1024.0)
    return if (mb >= 1.0) {
        String.format(Locale.US, "%.1f MB", mb)
    } else {
        "${(sizeBytes / 1024).coerceAtLeast(1)} KB"
    }
}

private fun buildProgressDetail(task: InstallTaskUi): String {
    if (task.totalBytes > 0L && task.bytesRead > 0L) {
        val readText = String.format(Locale.US, "%.1f", task.bytesRead / (1024.0 * 1024.0))
        val totalText = String.format(Locale.US, "%.1f", task.totalBytes / (1024.0 * 1024.0))
        return "${task.stageText}（$readText / $totalText MB）"
    }
    return task.stageText
}

private fun trustLabel(level: String): String = when (level) {
    PluginTrustLevel.OFFICIAL.name -> "L1 官方"
    PluginTrustLevel.COMMUNITY_VERIFIED.name -> "L2 社区"
    else -> "L3 第三方"
}

private fun trustTone(level: String): ChipTone = when (level) {
    PluginTrustLevel.OFFICIAL.name -> ChipTone.Verdant
    PluginTrustLevel.COMMUNITY_VERIFIED.name -> ChipTone.Brand
    else -> ChipTone.Amber
}
