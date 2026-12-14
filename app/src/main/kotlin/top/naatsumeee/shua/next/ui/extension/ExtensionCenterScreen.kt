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
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.serialization.json.Json
import top.naatsumeee.shua.next.ShuaNextApp
import top.naatsumeee.shua.next.contract.InstalledPackInfo
import top.naatsumeee.shua.next.contract.plugin.PluginIndexEntry
import top.naatsumeee.shua.next.contract.plugin.PluginManifest
import top.naatsumeee.shua.next.contract.plugin.PluginTrustLevel
import top.naatsumeee.shua.next.contract.plugin.PluginType
import top.naatsumeee.shua.next.data.NextHost
import top.naatsumeee.shua.next.data.db.InstalledPluginEntity
import top.naatsumeee.shua.next.data.settings.AppSettings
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

private sealed interface CatalogUiState {
    data object Loading : CatalogUiState
    data object Empty : CatalogUiState
    data class Loaded(val version: Int, val entries: List<PluginIndexEntry>) : CatalogUiState
}

private val manifestJsonParser = Json { ignoreUnknownKeys = true; isLenient = true }

@Composable
fun ExtensionCenterScreen(
    contentPadding: PaddingValues = PaddingValues(0.dp),
    onBack: (() -> Unit)? = null,
    onOpenPlugin: (pluginId: String, route: String) -> Unit = { _, _ -> }
) {
    val context = LocalContext.current
    val app = context.applicationContext as ShuaNextApp
    val controller = remember { app.extensionController }
    val pluginManager = remember { app.pluginManager }
    val assetPackManager = remember { NextHost.container.assetPackManager }
    val settings by NextHost.container.settings.settings.collectAsState(initial = AppSettings())
    val installedPlugins by pluginManager.observeInstalled().collectAsState(initial = emptyList())
    val installedPacks by assetPackManager.observeInstalledPacks().collectAsState(initial = emptyList())
    val uiState by controller.state.collectAsState()

    val extra = shuaColors
    val catalog = uiState.catalog
    val catalogById = remember(catalog) { catalog?.plugins.orEmpty().associateBy { it.id } }

    LaunchedEffect(settings.updateSource) {
        controller.ensureLoaded(settings.updateSource)
    }

    val localPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) controller.importLocalUri(uri)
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
                IconButton(onClick = { controller.refreshIndex(settings.updateSource) }) {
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
            uiState.statusMessage?.let { msg ->
                item(key = "banner:status") {
                    PaperCard(Modifier.fillMaxWidth()) {
                        Row(
                            Modifier.fillMaxWidth().padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(msg, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                            TextButton(onClick = { controller.dismissStatus() }) { Text("关闭") }
                        }
                    }
                }
            }

            uiState.activeInstall?.let { task ->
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
                            "暂无已安装的按需资源包（如中文 PDF 字体包、RapidOCR 模型包、拍照扫描模块等）。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(14.dp)
                        )
                    }
                }
            } else {
                items(installedPacks, key = { "pack:${it.id}" }) { pack ->
                    val catalogEntry = catalogById[pack.id]
                    val resolvedDesc = pack.description.ifBlank { catalogEntry?.description.orEmpty() }
                    InstalledPackCard(
                        pack = pack,
                        description = resolvedDesc,
                        installTask = uiState.activeInstall?.takeIf { it.id == pack.id },
                        anyBusy = uiState.activeInstall != null,
                        canReinstall = catalogEntry?.downloads?.isNotEmpty() == true,
                        modifier = Modifier.animateItem(),
                        onToggle = { enabled -> controller.setPackEnabled(pack, enabled) },
                        onReinstall = {
                            if (catalogEntry != null) controller.installFromCatalog(catalogEntry, settings.updateSource)
                        },
                        onDelete = { controller.deletePack(pack) }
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
                    val catalogEntry = catalogById[plugin.pluginId]
                    val parsedDesc = remember(plugin.manifestJson, catalogEntry) {
                        extractManifestDescription(plugin.manifestJson)
                            .ifBlank { catalogEntry?.description.orEmpty() }
                    }
                    val availableUpdateVersion = catalogEntry?.takeIf {
                        it.versionCode > plugin.versionCode || (it.version.isNotBlank() && it.version != plugin.version)
                    }?.version
                    InstalledPluginCard(
                        plugin = plugin,
                        description = parsedDesc,
                        availableUpdateVersion = availableUpdateVersion,
                        installTask = uiState.activeInstall?.takeIf { it.id == plugin.pluginId },
                        anyBusy = uiState.activeInstall != null,
                        canReinstall = catalogEntry?.downloads?.isNotEmpty() == true,
                        modifier = Modifier.animateItem(),
                        onToggle = { enabled -> controller.setPluginEnabled(plugin, enabled) },
                        onReinstall = {
                            if (catalogEntry != null) controller.installFromCatalog(catalogEntry, settings.updateSource)
                        },
                        onOpen = { onOpenPlugin(plugin.pluginId, "/") },
                        onUninstall = { controller.deletePlugin(plugin) }
                    )
                }
            }

            item(key = "section:catalog") {
                val trailingText = listOfNotNull(
                    uiState.indexSource,
                    catalog?.updatedAt?.takeIf { it.isNotBlank() }
                ).joinToString(" · ")
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    SectionLabel("在线官方与社区目录", trailing = trailingText)
                    if (uiState.loadingIndex) {
                        Spacer(Modifier.width(8.dp))
                        CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                    }
                }
            }

            val entries = catalog?.plugins.orEmpty().distinctBy { it.id }
            val catalogUiState: CatalogUiState = when {
                uiState.loadingIndex && entries.isEmpty() -> CatalogUiState.Loading
                entries.isEmpty() -> CatalogUiState.Empty
                else -> CatalogUiState.Loaded(uiState.catalogVersion, entries)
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
                                        onClick = { controller.refreshIndex(settings.updateSource) },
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
                                    val isInstalled = if (entry.type == PluginType.ASSET_PACK) {
                                        installedPacks.any { it.id == entry.id }
                                    } else {
                                        installedPlugins.any { it.pluginId == entry.id }
                                    }
                                    CatalogEntryCard(
                                        entry = entry,
                                        installed = isInstalled,
                                        installTask = uiState.activeInstall?.takeIf { it.id == entry.id },
                                        anyBusy = uiState.activeInstall != null,
                                        itemStatus = uiState.itemStatuses[entry.id],
                                        onInstall = { controller.installFromCatalog(entry, settings.updateSource) }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    uiState.pendingSideload?.let { (fileName, _) ->
        AlertDialog(
            onDismissRequest = { controller.dismissSideload() },
            title = { Text("确认安装第三方扩展？") },
            text = {
                Text(
                    "文件「$fileName」未通过官方或社区签名验证（L3 第三方自签名 / 未签名）。" +
                        "首次信任后将记录其公钥指纹；仅在信任来源时继续安装。"
                )
            },
            confirmButton = {
                Button(onClick = { controller.confirmSideload() }) { Text("信任并安装") }
            },
            dismissButton = {
                TextButton(onClick = { controller.dismissSideload() }) { Text("取消") }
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
    description: String,
    installTask: InstallTaskUi?,
    anyBusy: Boolean,
    canReinstall: Boolean,
    modifier: Modifier = Modifier,
    onToggle: (Boolean) -> Unit,
    onReinstall: () -> Unit,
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
                if (description.isNotBlank()) {
                    Text(
                        description,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Text(
                    pack.id,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.outline
                )
            }
            if (installTask != null) {
                InlineInstallProgress(installTask)
            }
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(onClick = onDelete, enabled = !anyBusy) {
                    Text("删除", color = extra.sage)
                }
                if (canReinstall) {
                    Spacer(Modifier.width(6.dp))
                    OutlinedButton(
                        onClick = onReinstall,
                        enabled = !anyBusy,
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Text(if (installTask != null) "安装中…" else "重装")
                    }
                }
                Spacer(Modifier.weight(1f))
                EnableSwitchControl(enabled = pack.enabled, actionAllowed = !anyBusy, onToggle = onToggle)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun InstalledPluginCard(
    plugin: InstalledPluginEntity,
    description: String,
    availableUpdateVersion: String?,
    installTask: InstallTaskUi?,
    anyBusy: Boolean,
    canReinstall: Boolean,
    modifier: Modifier = Modifier,
    onToggle: (Boolean) -> Unit,
    onReinstall: () -> Unit,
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
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    plugin.name,
                    style = serifTitle(16.sp, FontWeight.SemiBold),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).alpha(contentAlpha)
                )
                if (plugin.enabled && plugin.type == PluginType.MINIAPP.name) {
                    OutlinedButton(
                        onClick = onOpen,
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        modifier = Modifier.height(32.dp)
                    ) {
                        Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(3.dp))
                        Text("打开", style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
            Column(Modifier.alpha(contentAlpha), verticalArrangement = Arrangement.spacedBy(8.dp)) {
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
                if (description.isNotBlank()) {
                    Text(
                        description,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Text(
                    plugin.pluginId,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.outline
                )
            }
            if (!availableUpdateVersion.isNullOrBlank() && installTask == null) {
                Text(
                    "发现新版本 v$availableUpdateVersion，请点击左下角「重装」更新",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Medium,
                    color = extra.terracottaDeep
                )
            }
            if (installTask != null) {
                InlineInstallProgress(installTask)
            }
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Start,
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(onClick = onUninstall, enabled = !anyBusy) {
                    Text("删除", color = extra.sage)
                }
                if (canReinstall) {
                    Spacer(Modifier.width(6.dp))
                    OutlinedButton(
                        onClick = onReinstall,
                        enabled = !anyBusy,
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Text(if (installTask != null) "安装中…" else "重装")
                    }
                }
                Spacer(Modifier.weight(1f))
                EnableSwitchControl(enabled = plugin.enabled, actionAllowed = !anyBusy, onToggle = onToggle)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CatalogEntryCard(
    entry: PluginIndexEntry,
    installed: Boolean,
    installTask: InstallTaskUi?,
    anyBusy: Boolean,
    itemStatus: Pair<Boolean, String>?,
    onInstall: () -> Unit
) {
    val extra = shuaColors
    PaperCard(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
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

            if (installTask != null && !installed) {
                InlineInstallProgress(installTask)
            } else if (!installed && itemStatus != null) {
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
                if (installed) {
                    SemanticChip("已安装", ChipTone.Verdant)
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
private fun InlineInstallProgress(task: InstallTaskUi) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            "${task.sourceLabel} · ${buildProgressDetail(task)}",
            style = MaterialTheme.typography.labelSmall,
            color = shuaColors.terracottaDeep
        )
        val p = task.progress
        if (p != null) {
            LinearProgressIndicator(progress = { p }, modifier = Modifier.fillMaxWidth())
        } else {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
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

private fun extractManifestDescription(manifestJson: String): String =
    runCatching {
        manifestJsonParser.decodeFromString(PluginManifest.serializer(), manifestJson).description.trim()
    }.getOrDefault("")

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
