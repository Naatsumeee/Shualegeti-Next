package top.naatsumeee.shua.next.ocr.pack

import android.content.Context
import android.util.Base64
import com.google.crypto.tink.subtle.Ed25519Verify
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import top.naatsumeee.shua.next.contract.AssetPackManager
import top.naatsumeee.shua.next.contract.InstalledPackInfo
import top.naatsumeee.shua.next.contract.PackDownloadProgress
import top.naatsumeee.shua.next.contract.plugin.AssetPackManifest
import top.naatsumeee.shua.next.data.storage.AppStorage
import java.io.ByteArrayInputStream
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import java.util.zip.ZipInputStream

/**
 * 官方资产包（.pack.zip）管理器：
 * - 支持下载、SHA-256 完整性校验、Ed25519 官方公钥验签（Tink）；
 * - 解压至 `filesDir/packs/<packId>/`，供 PDF 字体、未来 OCR/公式/语音模型按需读取。
 */
class DefaultAssetPackManager(
    private val context: Context,
    private val officialPublicKeyBase64: String = OFFICIAL_PUBLIC_KEY_BASE64
) : AssetPackManager {

    companion object {
        const val OFFICIAL_PUBLIC_KEY_BASE64 = "I60YJqwaSo8B+mZEFNtioo1FovNdPJdE506sH3pU5yY="
        const val PDF_FONTS_PACK_ID = "top.naatsumeee.pack.pdf-fonts-cn"
        const val CAPABILITY_PDF_FONTS_CN = "pdf.fonts.cn"
        const val RAPIDOCR_PACK_ID = "top.naatsumeee.pack.rapidocr-ppv5"
        const val CAPABILITY_RAPIDOCR_PPV5 = "ocr.rapidocr.ppv5"
        const val CAMERA_SCAN_PACK_ID = "top.naatsumeee.pack.camera-scan"
        const val CAPABILITY_CAMERA_SCAN = "scan.camera.import"
        private const val DISABLED_MARKER = ".disabled"
        private const val DESCRIPTION_FILE = ".description.txt"
    }

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .build()

    private val packsState = MutableStateFlow(scanInstalledPacks())

    override fun observeInstalledPacks(): Flow<List<InstalledPackInfo>> = packsState.asStateFlow()

    override suspend fun isCapabilityReady(capability: String): Boolean = withContext(Dispatchers.IO) {
        scanInstalledPacks().any { it.enabled && capability in it.provides }
    }

    override suspend fun resolveModelFile(packId: String, relativePath: String): String? =
        withContext(Dispatchers.IO) {
            val clean = relativePath.replace('\\', '/').trimStart('/')
            if (clean.contains("..")) return@withContext null
            val packDir = File(AppStorage.packsDir(context), packId)
            if (File(packDir, DISABLED_MARKER).exists()) return@withContext null
            val direct = File(packDir, clean)
            if (direct.isFile) return@withContext direct.absolutePath
            val underFiles = File(packDir, "files/$clean")
            if (underFiles.isFile) return@withContext underFiles.absolutePath
            null
        }

    override fun installPack(
        packUrl: String,
        expectedSha256: String,
        expectedSignature: String?,
        description: String?
    ): Flow<PackDownloadProgress> = flow {
        val tempFile = File(context.cacheDir, "pack_dl_${System.currentTimeMillis()}.pack.zip")
        try {
            emit(PackDownloadProgress("", 0L, -1L, "DOWNLOADING"))
            val req = Request.Builder().url(packUrl).build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) error("下载失败: HTTP ${resp.code}")
                val body = resp.body ?: error("空响应体")
                val total = body.contentLength()
                var readTotal = 0L
                var lastEmitBytes = 0L
                var lastEmitMs = 0L
                val buf = ByteArray(16 * 1024)
                tempFile.outputStream().use { out ->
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
                                emit(PackDownloadProgress("", readTotal, total, "DOWNLOADING"))
                            }
                        }
                    }
                }
                if (readTotal != lastEmitBytes) {
                    emit(PackDownloadProgress("", readTotal, total, "DOWNLOADING"))
                }
            }
            emit(PackDownloadProgress("", tempFile.length(), tempFile.length(), "VERIFYING"))
            val bytes = tempFile.readBytes()
            emit(PackDownloadProgress("", tempFile.length(), tempFile.length(), "EXTRACTING"))
            val info = installPackBytes(
                bytes = bytes,
                expectedSha256 = expectedSha256,
                requireOfficialSignature = true,
                description = description
            )
            emit(PackDownloadProgress(info.id, tempFile.length(), tempFile.length(), "DONE"))
        } catch (t: Throwable) {
            emit(PackDownloadProgress("", 0L, 0L, "FAILED"))
            throw t
        } finally {
            tempFile.delete()
        }
    }.flowOn(Dispatchers.IO)

    fun installPackBytes(
        bytes: ByteArray,
        expectedSha256: String? = null,
        requireOfficialSignature: Boolean = true,
        description: String? = null
    ): InstalledPackInfo {
        if (!expectedSha256.isNullOrBlank()) {
            val actual = sha256Hex(bytes)
            require(actual.equals(expectedSha256, ignoreCase = true)) {
                "资产包 SHA-256 校验失败: expected=$expectedSha256 actual=$actual"
            }
        }
        val entries = linkedMapOf<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            var e = zip.nextEntry
            while (e != null) {
                if (!e.isDirectory) {
                    val name = e.name.replace('\\', '/').trimStart('/')
                    require(!name.contains("..")) { "非法路径: $name" }
                    entries[name] = zip.readBytes()
                }
                e = zip.nextEntry
            }
        }
        val packJsonBytes = entries["pack.json"] ?: error("资产包缺少 pack.json")
        val manifest = json.decodeFromString(AssetPackManifest.serializer(), packJsonBytes.toString(Charsets.UTF_8))

        val manifestShaBytes = entries["manifest.sha256"] ?: error("资产包缺少 manifest.sha256")
        verifyFileHashes(manifestShaBytes.toString(Charsets.UTF_8), entries)

        val sigBytes = entries["SIGNATURE"]
        var verified = false
        if (sigBytes != null) {
            verifyEd25519(officialPublicKeyBase64, manifestShaBytes, sigBytes.toString(Charsets.UTF_8).trim())
            verified = true
        } else if (requireOfficialSignature) {
            throw SecurityException("资产包缺少官方 Ed25519 签名")
        }

        val targetDir = File(AppStorage.packsDir(context), manifest.id)
        val stageDir = File(AppStorage.packsDir(context), "${manifest.id}.staging")
        if (stageDir.exists()) stageDir.deleteRecursively()
        stageDir.mkdirs()

        entries.forEach { (rel, data) ->
            val outFile = File(stageDir, rel)
            outFile.parentFile?.mkdirs()
            outFile.writeBytes(data)
        }
        val resolvedDesc = manifest.description.ifBlank { description?.trim().orEmpty() }
        if (resolvedDesc.isNotBlank()) {
            File(stageDir, DESCRIPTION_FILE).writeText(resolvedDesc, Charsets.UTF_8)
        }
        if (targetDir.exists()) targetDir.deleteRecursively()
        check(stageDir.renameTo(targetDir)) { "无法原子安装资产包到 ${targetDir.absolutePath}" }

        val info = InstalledPackInfo(
            id = manifest.id,
            version = manifest.version,
            versionCode = manifest.versionCode,
            provides = manifest.provides,
            installDir = targetDir.absolutePath,
            verified = verified,
            name = manifest.name.ifBlank { manifest.id },
            enabled = true,
            sizeBytes = computePackSize(targetDir),
            description = resolvedDesc
        )
        packsState.value = scanInstalledPacks()
        return info
    }

    override suspend fun setPackEnabled(packId: String, enabled: Boolean): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            require(!packId.contains("..") && !packId.contains('/')) { "非法 packId" }
            val dir = File(AppStorage.packsDir(context), packId)
            require(dir.isDirectory) { "资源包未安装: $packId" }
            val marker = File(dir, DISABLED_MARKER)
            if (enabled) {
                if (marker.exists()) marker.delete()
            } else {
                if (!marker.exists()) marker.createNewFile()
            }
            packsState.value = scanInstalledPacks()
        }
    }

    override suspend fun uninstallPack(packId: String): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            require(!packId.contains("..") && !packId.contains('/')) { "非法 packId" }
            val dir = File(AppStorage.packsDir(context), packId)
            if (dir.exists()) dir.deleteRecursively()
            packsState.value = scanInstalledPacks()
        }
    }

    private fun scanInstalledPacks(): List<InstalledPackInfo> {
        val root = AppStorage.packsDir(context)
        if (!root.isDirectory) return emptyList()
        return root.listFiles()?.mapNotNull { dir ->
            if (!dir.isDirectory || dir.name.endsWith(".staging")) return@mapNotNull null
            val packFile = File(dir, "pack.json")
            if (!packFile.isFile) return@mapNotNull null
            runCatching {
                val m = json.decodeFromString(AssetPackManifest.serializer(), packFile.readText(Charsets.UTF_8))
                val sidecarDesc = File(dir, DESCRIPTION_FILE)
                    .takeIf { it.isFile }
                    ?.readText(Charsets.UTF_8)
                    ?.trim()
                    .orEmpty()
                InstalledPackInfo(
                    id = m.id,
                    version = m.version,
                    versionCode = m.versionCode,
                    provides = m.provides,
                    installDir = dir.absolutePath,
                    verified = File(dir, "SIGNATURE").isFile,
                    name = m.name.ifBlank { m.id },
                    enabled = !File(dir, DISABLED_MARKER).exists(),
                    sizeBytes = computePackSize(dir),
                    description = m.description.ifBlank { sidecarDesc }
                )
            }.getOrNull()
        }.orEmpty()
    }

    private fun computePackSize(dir: File): Long =
        dir.walkTopDown()
            .filter { it.isFile && it.name != DISABLED_MARKER && it.name != DESCRIPTION_FILE }
            .sumOf { it.length() }

    private fun verifyFileHashes(manifestSha: String, entries: Map<String, ByteArray>) {
        manifestSha.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .forEach { line ->
                val parts = line.split(Regex("\\s+"), limit = 2)
                require(parts.size == 2) { "manifest.sha256 格式非法: $line" }
                val expectedHash = parts[0]
                val relPath = parts[1]
                val data = entries[relPath] ?: error("manifest.sha256 引用的文件缺失: $relPath")
                val actual = sha256Hex(data)
                require(actual.equals(expectedHash, ignoreCase = true)) {
                    "文件哈希校验失败: $relPath"
                }
            }
    }

    private fun verifyEd25519(pubBase64: String, payload: ByteArray, sigBase64: String) {
        val pubBytes = Base64.decode(pubBase64.trim(), Base64.DEFAULT)
        val sigBytes = Base64.decode(sigBase64.trim(), Base64.DEFAULT)
        Ed25519Verify(pubBytes).verify(sigBytes, payload)
    }

    private fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
}
