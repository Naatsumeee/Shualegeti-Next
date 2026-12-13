package top.naatsumeee.shua.next.plugin

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import top.naatsumeee.shua.next.contract.plugin.DownloadMirrorPolicy
import top.naatsumeee.shua.next.contract.plugin.PluginIndexEntry
import top.naatsumeee.shua.next.contract.plugin.PluginManifest
import top.naatsumeee.shua.next.contract.plugin.PluginsIndex
import top.naatsumeee.shua.next.contract.plugin.PreferredMirrorSource
import top.naatsumeee.shua.next.data.db.AppDatabase
import top.naatsumeee.shua.next.data.db.InstalledPluginEntity
import top.naatsumeee.shua.next.data.settings.SettingsStore
import top.naatsumeee.shua.next.data.storage.AppStorage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import java.util.zip.ZipInputStream

/**
 * 插件生命周期管理器：
 * - 多源拉取 `plugins-index.json`（Gitee Raw → jsDelivr → GitHub Raw）并自动禁用被吊销插件；
 * - 支持在线下载安装与本地 `.shua-plugin` 导入；
 * - 执行 SHA-256 + Ed25519 三级信任校验与 TOFU 锁定；
 * - 卸载时清理私有目录、plugin_kv 与 automation_rules。
 */
class PluginManager(
    private val context: Context,
    private val db: AppDatabase,
    private val settingsStore: SettingsStore
) {
    companion object {
        const val HOST_API_VERSION = 1

        val INDEX_SOURCES = listOf(
            "Gitee" to "https://gitee.com/Naatsumeee/Shualegeti-Next-Release/raw/master/plugins-index.json",
            "jsDelivr" to "https://cdn.jsdelivr.net/gh/Naatsumeee/Shualegeti-Next-Release@main/plugins-index.json",
            "GitHub Raw" to "https://raw.githubusercontent.com/Naatsumeee/Shualegeti-Next-Release/main/plugins-index.json"
        )
    }

    private val pluginDao = db.pluginDao()
    private val automationDao = db.automationDao()
    private val json = Json { ignoreUnknownKeys = true; isLenient = true; encodeDefaults = true }
    private val client = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()

    @Volatile
    var cachedRevokedIds: Set<String> = emptySet()
        private set

    @Volatile
    var lastIndexSource: String? = null
        private set

    fun observeInstalled(): Flow<List<InstalledPluginEntity>> = pluginDao.observeAll()

    suspend fun fetchIndex(preferred: PreferredMirrorSource? = null): Result<PluginsIndex> = withContext(Dispatchers.IO) {
        val pref = preferred ?: settingsStore.settings.first().updateSource
        val orderedSources = when (pref) {
            PreferredMirrorSource.GITEE -> INDEX_SOURCES
            PreferredMirrorSource.GITHUB -> listOf(
                INDEX_SOURCES[2],
                INDEX_SOURCES[1],
                INDEX_SOURCES[0]
            )
        }
        val errors = mutableListOf<String>()
        for ((name, url) in orderedSources) {
            try {
                val req = Request.Builder().url(url).build()
                client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        errors += "$name HTTP ${resp.code}"
                        return@use
                    }
                    val body = resp.body?.string().orEmpty()
                    val index = json.decodeFromString(PluginsIndex.serializer(), body)
                    lastIndexSource = name
                    cachedRevokedIds = index.revokedPluginIds.toSet()
                    enforceRevocations(cachedRevokedIds)
                    return@withContext Result.success(index)
                }
            } catch (t: Throwable) {
                errors += "$name: ${t.message ?: "error"}"
            }
        }
        Result.failure(IllegalStateException("拉取扩展索引失败（${errors.joinToString("；")}）"))
    }

    suspend fun installFromEntry(
        entry: PluginIndexEntry,
        preferred: PreferredMirrorSource? = null,
        onProgress: ((sourceLabel: String, stage: String, bytesRead: Long, totalBytes: Long) -> Unit)? = null
    ): Result<InstalledPluginEntity> =
        withContext(Dispatchers.IO) {
            runCatching {
                var lastErr: Throwable? = null
                val pref = preferred ?: settingsStore.settings.first().updateSource
                val orderedUrls = DownloadMirrorPolicy.prioritize(entry.downloads, pref)
                for (url in orderedUrls) {
                    val src = DownloadMirrorPolicy.sourceLabel(url)
                    try {
                        onProgress?.invoke(src, "DOWNLOADING", 0L, -1L)
                        val req = Request.Builder().url(url).build()
                        val bytes = client.newCall(req).execute().use { resp ->
                            if (!resp.isSuccessful) error("HTTP ${resp.code}")
                            val body = resp.body ?: error("Empty response")
                            val total = body.contentLength()
                            val out = ByteArrayOutputStream()
                            val buf = ByteArray(16 * 1024)
                            var readTotal = 0L
                            var lastEmitBytes = 0L
                            var lastEmitMs = 0L
                            body.byteStream().use { input ->
                                while (true) {
                                    val n = input.read(buf)
                                    if (n <= 0) break
                                    out.write(buf, 0, n)
                                    readTotal += n
                                    val now = System.currentTimeMillis()
                                    if (lastEmitBytes == 0L || readTotal - lastEmitBytes >= 64 * 1024 || now - lastEmitMs >= 100L) {
                                        lastEmitBytes = readTotal
                                        lastEmitMs = now
                                        onProgress?.invoke(src, "DOWNLOADING", readTotal, total)
                                    }
                                }
                            }
                            if (readTotal != lastEmitBytes) {
                                onProgress?.invoke(src, "DOWNLOADING", readTotal, total)
                            }
                            out.toByteArray()
                        }
                        onProgress?.invoke(src, "VERIFYING", bytes.size.toLong(), bytes.size.toLong())
                        return@runCatching installFromBytes(
                            bytes = bytes,
                            expectedSha256 = entry.sha256,
                            fromOfficialIndex = true
                        ).getOrThrow()
                    } catch (t: Throwable) {
                        lastErr = t
                    }
                }
                throw lastErr ?: IllegalStateException("所有下载地址均不可用")
            }
        }

    suspend fun installFromBytes(
        bytes: ByteArray,
        expectedSha256: String? = null,
        fromOfficialIndex: Boolean = false
    ): Result<InstalledPluginEntity> = withContext(Dispatchers.IO) {
        runCatching {
            if (!expectedSha256.isNullOrBlank()) {
                val actual = sha256Hex(bytes)
                require(actual.equals(expectedSha256, ignoreCase = true)) {
                    "插件包 SHA-256 校验失败"
                }
            }

            val entries = linkedMapOf<String, ByteArray>()
            ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
                var e = zip.nextEntry
                while (e != null) {
                    if (!e.isDirectory) {
                        val name = e.name.replace('\\', '/').trimStart('/')
                        require(!name.contains("..")) { "非法压缩包路径: $name" }
                        entries[name] = zip.readBytes()
                    }
                    e = zip.nextEntry
                }
            }

            val manifestBytes = entries["plugin.json"] ?: error("插件包缺少 plugin.json")
            val manifest = json.decodeFromString(PluginManifest.serializer(), manifestBytes.toString(Charsets.UTF_8))
            require(manifest.minHostApi <= HOST_API_VERSION) {
                "插件要求宿主 API v${manifest.minHostApi}，当前仅支持 v$HOST_API_VERSION"
            }

            val manifestShaBytes = entries["manifest.sha256"] ?: error("插件包缺少 manifest.sha256")
            verifyManifestSha(manifestShaBytes.toString(Charsets.UTF_8), entries)

            val existing = pluginDao.getById(manifest.id)
            val allowThirdParty = settingsStore.settings.first().allowThirdPartyPlugins
            val sigText = entries["SIGNATURE"]?.toString(Charsets.UTF_8)?.trim()
            val trust = PluginTrustEvaluator.evaluate(
                manifest = manifest,
                manifestShaBytes = manifestShaBytes,
                signatureBase64 = sigText,
                existingInstall = existing,
                allowThirdParty = allowThirdParty,
                revokedPluginIds = cachedRevokedIds,
                fromOfficialIndex = fromOfficialIndex
            )

            val pluginRoot = File(AppStorage.pluginsDir(context), manifest.id)
            val stageDir = File(AppStorage.pluginsDir(context), "${manifest.id}.staging")
            if (stageDir.exists()) stageDir.deleteRecursively()
            stageDir.mkdirs()

            entries.forEach { (rel, data) ->
                val out = File(stageDir, rel)
                out.parentFile?.mkdirs()
                out.writeBytes(data)
            }
            // Keep existing private directory across upgrades
            val privBackup = File(pluginRoot, "private")
            val privStage = File(stageDir, "private")
            if (privBackup.isDirectory) {
                privBackup.copyRecursively(privStage, overwrite = true)
            } else {
                privStage.mkdirs()
            }

            if (pluginRoot.exists()) pluginRoot.deleteRecursively()
            check(stageDir.renameTo(pluginRoot)) { "安装插件目录失败" }

            val now = System.currentTimeMillis()
            val entity = InstalledPluginEntity(
                pluginId = manifest.id,
                type = manifest.type.name,
                name = manifest.name,
                version = manifest.version,
                versionCode = manifest.versionCode,
                enabled = true,
                trustLevel = trust.trustLevel.name,
                pinnedPublicKey = trust.pinnedPublicKey,
                grantedPermissionsJson = json.encodeToString(manifest.permissions),
                installPath = pluginRoot.absolutePath,
                manifestJson = manifestBytes.toString(Charsets.UTF_8),
                installedAt = existing?.installedAt ?: now,
                updatedAt = now
            )
            pluginDao.upsert(entity)
            entity
        }
    }

    suspend fun setEnabled(pluginId: String, enabled: Boolean) = withContext(Dispatchers.IO) {
        pluginDao.setEnabled(pluginId, enabled)
    }

    suspend fun uninstall(pluginId: String) = withContext(Dispatchers.IO) {
        pluginDao.clearKvForPlugin(pluginId)
        automationDao.deleteByPlugin(pluginId)
        pluginDao.delete(pluginId)
        val dir = File(AppStorage.pluginsDir(context), pluginId)
        if (dir.exists()) dir.deleteRecursively()
    }

    fun resolveInstallDir(pluginId: String): File = File(AppStorage.pluginsDir(context), pluginId)

    private suspend fun enforceRevocations(revoked: Set<String>) {
        if (revoked.isEmpty()) return
        pluginDao.getAll().forEach { p ->
            if (p.pluginId in revoked && p.enabled) {
                pluginDao.setEnabled(p.pluginId, false)
            }
        }
    }

    private fun verifyManifestSha(manifestSha: String, entries: Map<String, ByteArray>) {
        manifestSha.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .forEach { line ->
                val parts = line.split(Regex("\\s+"), limit = 2)
                require(parts.size == 2) { "manifest.sha256 格式非法" }
                val expected = parts[0]
                val rel = parts[1]
                val data = entries[rel] ?: error("manifest.sha256 引用文件缺失: $rel")
                val actual = sha256Hex(data)
                require(actual.equals(expected, ignoreCase = true)) { "文件完整性校验失败: $rel" }
            }
    }

    private fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
}
