package top.naatsumeee.shua.next.plugin

import android.content.Context
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import top.naatsumeee.shua.next.contract.BackupContributor
import top.naatsumeee.shua.next.contract.plugin.PluginManifest
import top.naatsumeee.shua.next.data.db.PluginDao
import top.naatsumeee.shua.next.data.db.PluginKvEntity
import top.naatsumeee.shua.next.data.storage.AppStorage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

class DefaultBackupContributor(
    private val context: Context,
    private val pluginDao: PluginDao
) : BackupContributor {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    override suspend fun exportContribution(pluginId: String): ByteArray? {
        val entity = pluginDao.getById(pluginId) ?: return null
        val manifest = runCatching {
            json.decodeFromString(PluginManifest.serializer(), entity.manifestJson)
        }.getOrNull() ?: return null
        val policy = manifest.backupPolicy
        if (!policy.includeKv && !policy.includeFiles) return null

        val out = ByteArrayOutputStream()
        var hasContent = false
        ZipOutputStream(out).use { zip ->
            if (policy.includeKv) {
                val kvs = pluginDao.kvAll(pluginId)
                if (kvs.isNotEmpty()) {
                    val map = kvs.associate { it.key to it.valueJson }
                    zip.putNextEntry(ZipEntry("kv.json"))
                    zip.write(json.encodeToString(map).toByteArray(Charsets.UTF_8))
                    zip.closeEntry()
                    hasContent = true
                }
            }
            if (policy.includeFiles) {
                val privDir = AppStorage.pluginPrivateDir(context, pluginId)
                if (privDir.isDirectory) {
                    privDir.walkTopDown().filter { it.isFile }.forEach { f ->
                        val rel = f.relativeTo(privDir).invariantSeparatorsPath
                        zip.putNextEntry(ZipEntry("files/$rel"))
                        zip.write(f.readBytes())
                        zip.closeEntry()
                        hasContent = true
                    }
                }
            }
        }
        return if (hasContent) out.toByteArray() else null
    }

    override suspend fun importContribution(pluginId: String, archiveBytes: ByteArray): Result<Unit> = runCatching {
        val privDir = AppStorage.pluginPrivateDir(context, pluginId)
        ZipInputStream(ByteArrayInputStream(archiveBytes)).use { zip ->
            var e = zip.nextEntry
            while (e != null) {
                if (!e.isDirectory) {
                    val name = e.name.replace('\\', '/')
                    if (name == "kv.json") {
                        val raw = zip.readBytes().toString(Charsets.UTF_8)
                        val obj = json.parseToJsonElement(raw).jsonObject
                        val now = System.currentTimeMillis()
                        obj.forEach { (k, v) ->
                            pluginDao.kvSet(
                                PluginKvEntity(
                                    pluginId = pluginId,
                                    key = k,
                                    valueJson = v.jsonPrimitive.content,
                                    updatedAt = now
                                )
                            )
                        }
                    } else if (name.startsWith("files/")) {
                        val rel = name.removePrefix("files/")
                        if (!rel.contains("..")) {
                            val target = File(privDir, rel)
                            target.parentFile?.mkdirs()
                            target.writeBytes(zip.readBytes())
                        }
                    }
                }
                e = zip.nextEntry
            }
        }
    }
}
