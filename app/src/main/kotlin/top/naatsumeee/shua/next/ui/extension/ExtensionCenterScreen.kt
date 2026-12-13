package top.naatsumeee.shua.next.ui.extension

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material.icons.filled.Delete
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.naatsumeee.shua.next.ShuaNextApp
import top.naatsumeee.shua.next.contract.plugin.PluginIndexEntry
import top.naatsumeee.shua.next.contract.plugin.PluginTrustLevel
import top.naatsumeee.shua.next.contract.plugin.PluginType
import top.naatsumeee.shua.next.contract.plugin.PluginsIndex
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

@OptIn(ExperimentalLayoutApi::class)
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
    var loadingIndex by remember { mutableStateOf(false) }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var installingId by remember { mutableStateOf<String?>(null) }
    var installProgress by remember { mutableStateOf<Float?>(null) }
    var pendingSideloadBytes by remember { mutableStateOf<Pair<String, ByteArray>?>(null) }

    fun refreshIndex() {
        if (loadingIndex) return
        loadingIndex = true
        scope.launch {
            val res = pluginManager.fetchIndex()
            res.fold(
                onSuccess = { idx -> catalog = idx },
                onFailure = { err -> statusMessage = "获取在线索引失败：${err.message}" }
            )
            loadingIndex = false
        }
    }

    LaunchedEffect(Unit) { refreshIndex() }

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
                    onSuccess = { "资源包 ${it.id} 已安装" },
                    onFailure = { "资源包安装失败：${it.message}" }
                )
            } else {
                val directRes = pluginManager.installFromBytes(bytes)
                directRes.fold(
                    onSuccess = { statusMessage = "已安装插件「${it.name}」" },
                    onFailure = { err ->
                        val msg = err.message.orEmpty()
                        if (msg.contains("TOFU") || msg.contains("第三方") || msg.contains("未签名")) {
                            if (!settings.allowThirdPartyPlugins) {
                                statusMessage = "已阻止安装未认证第三方插件，请先在「设置 → 识别与性能」开启第三方扩展开关"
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

    Column(
        Modifier
            .fillMaxSize()
            .then(if (onBack != null) Modifier.safeTopPadding().safeBottomPadding(minBottom = 6.dp) else Modifier.padding(top = contentPadding.calculateTopPadding() + 4.dp))
    ) {
        CompactTopBar(
            title = "扩展中心",
            onBack = onBack,
            actions = {
                IconButton(onClick = { refreshIndex() }) {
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
                item {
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

            if (installingId != null) {
                item {
                    PaperCard(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("正在安装：$installingId", style = MaterialTheme.typography.labelMedium)
                            val p = installProgress
                            if (p != null) {
                                LinearProgressIndicator(progress = { p }, modifier = Modifier.fillMaxWidth())
                            } else {
                                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                            }
                        }
                    }
                }
            }

            item { SectionLabel("已安装资源包", trailing = "${installedPacks.size} 个") }
            if (installedPacks.isEmpty()) {
                item {
                    PaperCard(Modifier.fillMaxWidth()) {
                        Text(
                            "暂无已安装的按需资源包（如中文 PDF 字体包等）。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(14.dp)
                        )
                    }
                }
            } else {
                items(installedPacks, key = { it.id }) { pack ->
                    PaperCard(Modifier.fillMaxWidth()) {
                        Row(
                            Modifier.fillMaxWidth().padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text(pack.id, style = serifTitle(14.sp, FontWeight.Medium))
                                    SemanticChip("v${pack.version}", ChipTone.Brand)
                                }
                                Text(
                                    "提供能力：${pack.provides.joinToString(", ")}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            IconButton(onClick = {
                                scope.launch {
                                    assetPackManager.uninstallPack(pack.id)
                                    statusMessage = "已卸载资源包 ${pack.id}"
                                }
                            }) {
                                Icon(Icons.Filled.Delete, contentDescription = "卸载", tint = extra.sage)
                            }
                        }
                    }
                }
            }

            item { SectionLabel("已安装插件", trailing = "${installedPlugins.size} 个") }
            if (installedPlugins.isEmpty()) {
                item {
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
                items(installedPlugins, key = { it.pluginId }) { plugin ->
                    InstalledPluginCard(
                        plugin = plugin,
                        onToggle = { enabled ->
                            scope.launch { pluginManager.setEnabled(plugin.pluginId, enabled) }
                        },
                        onOpen = { onOpenPlugin(plugin.pluginId, "/") },
                        onUninstall = {
                            scope.launch {
                                pluginManager.uninstall(plugin.pluginId)
                                statusMessage = "已卸载「${plugin.name}」"
                            }
                        }
                    )
                }
            }

            item {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    SectionLabel("在线官方与社区目录", trailing = catalog?.updatedAt?.takeIf { it.isNotBlank() } ?: "")
                    if (loadingIndex) {
                        Spacer(Modifier.width(8.dp))
                        CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                    }
                }
            }

            val entries = catalog?.plugins.orEmpty()
            if (entries.isEmpty() && !loadingIndex) {
                item {
                    PaperCard(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                "在线目录暂不可用，请检查网络或稍后重试。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            OutlinedButton(onClick = { refreshIndex() }, shape = RoundedCornerShape(12.dp)) {
                                Text("重新获取目录")
                            }
                        }
                    }
                }
            } else {
                items(entries, key = { it.id }) { entry ->
                    val alreadyInstalled = if (entry.type == PluginType.ASSET_PACK) {
                        installedPacks.any { it.id == entry.id }
                    } else {
                        installedPlugins.any { it.pluginId == entry.id }
                    }
                    CatalogEntryCard(
                        entry = entry,
                        installed = alreadyInstalled,
                        busy = installingId == entry.id,
                        onInstall = {
                            if (installingId != null) return@CatalogEntryCard
                            installingId = entry.id
                            installProgress = 0f
                            scope.launch {
                                if (entry.type == PluginType.ASSET_PACK) {
                                    var ok = false
                                    var lastErr: Throwable? = null
                                    for (url in entry.downloads) {
                                        val res = runCatching {
                                            assetPackManager.installPack(url, entry.sha256, entry.signature).collect { p ->
                                                if (p.totalBytes > 0L) {
                                                    installProgress = (p.bytesRead.toFloat() / p.totalBytes.toFloat()).coerceIn(0f, 1f)
                                                }
                                                if (p.stage == "DONE") ok = true
                                            }
                                        }
                                        if (res.isSuccess && ok) break
                                        lastErr = res.exceptionOrNull()
                                    }
                                    statusMessage = if (ok) {
                                        "已安装资源包「${entry.name}」"
                                    } else {
                                        "资源包安装失败：${lastErr?.message ?: "未知错误"}"
                                    }
                                } else {
                                    installProgress = null
                                    val res = pluginManager.installFromEntry(entry)
                                    statusMessage = res.fold(
                                        onSuccess = { "已安装插件「${it.name}」" },
                                        onFailure = { "安装失败：${it.message}" }
                                    )
                                }
                                installingId = null
                                installProgress = null
                            }
                        }
                    )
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
                            onSuccess = { "已信任并安装「${it.name}」" },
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun InstalledPluginCard(
    plugin: InstalledPluginEntity,
    onToggle: (Boolean) -> Unit,
    onOpen: () -> Unit,
    onUninstall: () -> Unit
) {
    val extra = shuaColors
    PaperCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(plugin.name, style = serifTitle(15.sp, FontWeight.Medium))
                        SemanticChip("v${plugin.version}", ChipTone.Neutral)
                        SemanticChip(trustLabel(plugin.trustLevel), trustTone(plugin.trustLevel))
                    }
                    Text(
                        plugin.pluginId,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.outline
                    )
                }
                Switch(checked = plugin.enabled, onCheckedChange = onToggle)
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                SemanticChip(plugin.type, ChipTone.Brand)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                if (plugin.enabled && plugin.type == PluginType.MINIAPP.name) {
                    OutlinedButton(onClick = onOpen, shape = RoundedCornerShape(10.dp)) {
                        Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("打开")
                    }
                    Spacer(Modifier.width(8.dp))
                }
                TextButton(onClick = onUninstall) {
                    Text("卸载", color = extra.sage)
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CatalogEntryCard(
    entry: PluginIndexEntry,
    installed: Boolean,
    busy: Boolean,
    onInstall: () -> Unit
) {
    PaperCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(entry.name, style = serifTitle(15.sp, FontWeight.Medium))
                        SemanticChip("v${entry.version}", ChipTone.Neutral)
                        SemanticChip(trustLabel(entry.trustLevel.name), trustTone(entry.trustLevel.name))
                    }
                    if (entry.description.isNotBlank()) {
                        Text(
                            entry.description,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                SemanticChip(
                    if (entry.type == PluginType.ASSET_PACK) "资源包" else entry.type.name,
                    ChipTone.Brand
                )
                if (entry.sizeBytes > 0L) {
                    val mb = entry.sizeBytes / (1024.0 * 1024.0)
                    val label = if (mb >= 1.0) "%.1f MB".format(mb) else "${(entry.sizeBytes / 1024).coerceAtLeast(1)} KB"
                    SemanticChip(label, ChipTone.Neutral)
                }
                entry.provides.forEach { SemanticChip(it, ChipTone.Verdant) }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                Button(
                    onClick = onInstall,
                    enabled = !busy && entry.downloads.isNotEmpty(),
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Text(
                        when {
                            busy -> "安装中…"
                            installed -> "重新安装"
                            else -> "下载安装"
                        }
                    )
                }
            }
        }
    }
}

private fun trustLabel(level: String): String = when (level) {
    PluginTrustLevel.OFFICIAL.name -> "L1 官方"
    PluginTrustLevel.COMMUNITY_VERIFIED.name -> "L2 社区认证"
    else -> "L3 第三方"
}

private fun trustTone(level: String): ChipTone = when (level) {
    PluginTrustLevel.OFFICIAL.name -> ChipTone.Verdant
    PluginTrustLevel.COMMUNITY_VERIFIED.name -> ChipTone.Brand
    else -> ChipTone.Amber
}
