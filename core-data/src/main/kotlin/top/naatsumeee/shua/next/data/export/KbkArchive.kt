package top.naatsumeee.shua.next.data.export

import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import top.naatsumeee.shua.next.data.ingest.TextDecoder
import top.naatsumeee.shua.next.data.model.JsonCodec

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * `.kbk` 知识库压缩包：`kb.json` + `assets/<entryPath>`。
 *
 * - 知识库本体（主表 / 节点树 / 概念连线）全部以 UUID 互相引用，可跨设备无损还原；
 * - 图片、SVG / HTML 原理图、思维导图、音频等富媒体以附件条目（[KbkAttachmentDto]）记录，
 *   并原样带出资产 `metaJson`，保证矢量原理图的分辨率、主题、初值等元数据不丢失；
 * - Markdown 正文中的 `shua://asset/<uuid>` 引用随资产一起导出，导入时整体重映射。
 *
 * 安全约束：打包与读取都对 [KbkAssetDto.entryPath] 做规范化，任何 `..`、绝对路径或盘符路径
 * 都会被拒绝或改写，杜绝压缩包路径穿越。
 */
object KbkArchive {
    const val EXTENSION = ".kbk"
    const val KB_JSON = "kb.json"
    const val ASSETS_DIR = "assets/"
    const val SCHEMA_VERSION = 1

    /** 单个 ZIP 条目解压上限（256 MB），防止压缩炸弹撑爆内存 */
    private const val MAX_ENTRY_BYTES = 256 * 1024 * 1024

    /** 部分工具打包时会多套一层根目录，读取时兼容 `kbk/` 前缀 */
    private const val ROOT_PREFIX = "kbk/"

    /** Markdown 中对资产的引用：`shua://asset/<uuid>`，只认十六进制与连字符 */
    private val ASSET_URI_RE = Regex("""shua://asset/([0-9a-fA-F-]+)""")

    /** 包根元信息 */
    @Serializable
    data class KbkFileDto(
        val schemaVersion: Int = SCHEMA_VERSION,
        val exportedAt: Long = System.currentTimeMillis(),
        val base: KbkBaseDto,
        val nodes: List<KbkNodeDto>,
        val links: List<KbkLinkDto>,
        val assets: List<KbkAssetDto> = emptyList(),
        val attachments: List<KbkAttachmentDto> = emptyList()
    )

    /** 知识库主表快照 */
    @Serializable
    data class KbkBaseDto(
        val uuid: String,
        val name: String,
        val description: String = "",
        val sourceFileName: String? = null,
        val styleKey: String = "EXAM_CRAM",
        val customStylePrompt: String? = null
    )

    /** 知识点节点：父子关系用 UUID 表达，避免依赖本机自增主键 */
    @Serializable
    data class KbkNodeDto(
        val uuid: String,
        val parentUuid: String? = null,
        val orderIndex: Int = 0,
        val title: String,
        val summary: String? = null,
        val contentMarkdown: String = "",
        val keywords: List<String> = emptyList(),
        val masteryCorrect: Int = 0,
        val masteryTotal: Int = 0,
        val lastPracticedAt: Long? = null
    )

    /** 知识点概念关联边 */
    @Serializable
    data class KbkLinkDto(
        val fromNodeUuid: String,
        val toNodeUuid: String,
        val relationLabel: String = "相关",
        val weight: Float = 1f
    )

    /** 富媒体资产：`entryPath` 为包内资产相对路径（相对 [ASSETS_DIR]），`metaJson` 完整保留 SVG / HTML 原理图元数据 */
    @Serializable
    data class KbkAssetDto(
        val uuid: String,
        val kind: String,
        val mimeType: String,
        val entryPath: String,
        val sha256: String,
        val metaJson: String? = null
    )

    /** 资产与知识节点的挂载关系（角色 / 顺序 / 图注 / 扩展元数据一并保留） */
    @Serializable
    data class KbkAttachmentDto(
        val ownerNodeUuid: String,
        val assetUuid: String,
        val role: String = "diagram",
        val sortOrder: Int = 0,
        val caption: String? = null,
        val extraJson: String? = null
    )

    data class ParsedKbk(
        val file: KbkFileDto,
        /** key 为规范化后的资产相对路径（相对 [ASSETS_DIR]，如 `0193aa.png`） */
        val assets: Map<String, ByteArray>
    )

    fun isKbkZip(bytes: ByteArray): Boolean =
        bytes.size >= 4 &&
            bytes[0] == 'P'.code.toByte() &&
            bytes[1] == 'K'.code.toByte() &&
            (bytes[2] == 3.toByte() || bytes[2] == 5.toByte() || bytes[2] == 7.toByte())

    /**
     * `entryPath` 规范化，返回相对 [ASSETS_DIR] 的资产相对路径：
     * - `assets/xxx` 或 `kbk/assets/xxx` 前缀会被剥掉，反斜杠统一为正斜杠；
     * - 丢弃 `.` 与空段，遇到 `..` 或盘符直接抛 [IllegalArgumentException]，空串 / 纯路径分隔符同样视为非法；
     * - 允许 `a/b.png` 这类多级路径，但任何写法都无法逃出 [ASSETS_DIR]。
     */
    fun normalizeAssetEntryPath(entryPath: String): String {
        var path = entryPath.replace('\\', '/').trim()
        if (path.isEmpty()) throw IllegalArgumentException("资产条目路径为空")
        if (path.contains('\u0000')) throw IllegalArgumentException("资产条目路径包含非法字符：$entryPath")
        while (true) {
            path = path.trimStart('/')
            when {
                path.startsWith(ASSETS_DIR, ignoreCase = true) -> path = path.substring(ASSETS_DIR.length)
                path.startsWith(ROOT_PREFIX, ignoreCase = true) -> path = path.substring(ROOT_PREFIX.length)
                else -> break
            }
        }
        val segments = ArrayList<String>()
        path.split('/').forEach { raw ->
            val seg = raw.trim()
            when {
                seg.isEmpty() || seg == "." -> Unit
                seg == ".." -> throw IllegalArgumentException("资产条目路径包含非法上级引用：$entryPath")
                seg.length >= 2 && seg[1] == ':' && seg[0].isLetter() ->
                    throw IllegalArgumentException("资产条目路径包含盘符：$entryPath")
                else -> segments += seg
            }
        }
        if (segments.isEmpty()) throw IllegalArgumentException("资产条目路径非法：$entryPath")
        return segments.joinToString("/")
    }

    /** 条目名是否危险：空名、绝对路径、盘符或任意 `..` 段 */
    fun isUnsafeEntryName(rawName: String): Boolean {
        val name = rawName.replace('\\', '/')
        if (name.isEmpty()) return true
        if (name.contains('\u0000')) return true
        if (name.trimStart('/').isEmpty()) return true
        if (name.startsWith("//")) return true
        if (name.length >= 2 && name[1] == ':' && name[0].isLetter()) return true
        return name.split('/').any { it.trim() == ".." }
    }

    /**
     * 打包为 `.kbk`：`kb.json` + 每个资产一个 `assets/<entryPath>` 条目。
     *
     * 资产路径全部经 [normalizeAssetEntryPath] 规范化（重复路径只写一次）；
     * DTO 中的 `entryPath` 也同步为规范化结果，保证读回时元数据与物理条目一致。
     */
    fun build(file: KbkFileDto, assetsByEntryPath: Map<String, ByteArray>): ByteArray {
        val normalizedAssets = LinkedHashMap<String, ByteArray>()
        assetsByEntryPath.forEach { (rawPath, data) ->
            if (data.isEmpty()) return@forEach
            val clean = normalizeAssetEntryPath(rawPath)
            normalizedAssets.putIfAbsent(clean, data)
        }
        val normalizedFile = file.copy(
            assets = file.assets.map { asset ->
                asset.copy(entryPath = normalizeAssetEntryPath(asset.entryPath))
            }
        )
        val jsonBytes = JsonCodec.json.encodeToString(KbkFileDto.serializer(), normalizedFile)
            .toByteArray(Charsets.UTF_8)
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            zip.putNextEntry(ZipEntry(KB_JSON))
            zip.write(jsonBytes)
            zip.closeEntry()

            normalizedAssets.forEach { (clean, data) ->
                zip.putNextEntry(ZipEntry(ASSETS_DIR + clean))
                zip.write(data)
                zip.closeEntry()
            }
        }
        return out.toByteArray()
    }

    /**
     * 读取 `.kbk`：
     * - 校验 ZIP 头，缺失 / 空白 / 损坏时抛 [IllegalArgumentException]；
     * - 跳过目录条目，拒绝含 `..`、盘符或绝对路径的危险条目（抛 [IllegalArgumentException]）；
     * - 只收 [ASSETS_DIR] 下的资产，其余条目（如 macOS `__MACOSX/`）忽略；
     * - 缺失 [KB_JSON] 或 JSON 结构非法时抛 [IllegalArgumentException]。
     */
    fun read(bytes: ByteArray, fallbackName: String? = null): ParsedKbk {
        if (!isKbkZip(bytes)) {
            throw IllegalArgumentException("所选文件不是有效的 $EXTENSION 知识库包")
        }
        var kbJsonBytes: ByteArray? = null
        val assets = linkedMapOf<String, ByteArray>()
        try {
            ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
                var entry = zip.nextEntry
                while (entry != null) {
                    if (!entry.isDirectory) {
                        val rawName = entry.name
                        if (isUnsafeEntryName(rawName)) {
                            throw IllegalArgumentException("知识库包含非法条目路径：$rawName")
                        }
                        val cleanName = rawName.replace('\\', '/').trimStart('/')
                        val relToRoot = if (cleanName.startsWith(ROOT_PREFIX, ignoreCase = true)) {
                            cleanName.substring(ROOT_PREFIX.length)
                        } else {
                            cleanName
                        }
                        val data = zip.readCapped(entry.size)
                        when {
                            relToRoot.equals(KB_JSON, ignoreCase = true) -> {
                                kbJsonBytes = data
                            }
                            relToRoot.startsWith(ASSETS_DIR, ignoreCase = true) -> {
                                val rel = relToRoot.substring(ASSETS_DIR.length)
                                if (rel.isNotBlank() && !rel.endsWith("/") && data.isNotEmpty()) {
                                    try {
                                        assets[normalizeAssetEntryPath(rel)] = data
                                    } catch (_: IllegalArgumentException) {
                                        // 资产条目名异常时只跳过该资产，不影响知识库主体导入
                                    }
                                }
                            }
                        }
                    }
                    entry = zip.nextEntry
                }
            }
        } catch (e: IllegalArgumentException) {
            throw e
        } catch (e: IOException) {
            throw IllegalArgumentException("知识库包已损坏，无法解压：${e.message ?: e.javaClass.simpleName}", e)
        }

        val jsonBytes = kbJsonBytes
            ?: throw IllegalArgumentException("知识库包缺少 $KB_JSON")
        val text = TextDecoder.decode(jsonBytes)
        if (text.isBlank()) {
            throw IllegalArgumentException("知识库包中的 $KB_JSON 为空")
        }
        val dto = try {
            JsonCodec.json.decodeFromString(KbkFileDto.serializer(), text)
        } catch (e: IllegalArgumentException) {
            throw IllegalArgumentException("知识库包中的 $KB_JSON 格式非法", e)
        } catch (e: SerializationException) {
            throw IllegalArgumentException("知识库包中的 $KB_JSON 格式非法", e)
        }

        val fallback = fallbackName?.trim()
            ?.takeIf { it.isNotEmpty() && it != KB_JSON }
            ?.let { stripKbkExtension(it.substringAfterLast('/').substringAfterLast('\\')) }
            ?.takeIf { it.isNotBlank() }
        val normalizedFile = if (dto.base.name.isBlank() && fallback != null) {
            dto.copy(base = dto.base.copy(name = fallback))
        } else {
            dto
        }
        return ParsedKbk(file = normalizedFile, assets = assets)
    }

    /** 提取 Markdown 中全部 `shua://asset/<uuid>` 引用的资产 UUID（去重、保持出现顺序） */
    fun extractAssetUuidsFromMarkdown(md: String): Set<String> {
        if (md.isEmpty() || !md.contains("shua://asset/")) return emptySet()
        val out = LinkedHashSet<String>()
        ASSET_URI_RE.findAll(md).forEach { m ->
            val uuid = m.groupValues[1]
            if (uuid.isNotEmpty()) out += uuid
        }
        return out
    }

    /** 按 [uuidMap] 重写 Markdown 中的 `shua://asset/<uuid>` 引用，未命中映射的引用原样保留 */
    fun rewriteAssetUuidsInMarkdown(md: String, uuidMap: Map<String, String>): String {
        if (md.isEmpty() || uuidMap.isEmpty() || !md.contains("shua://asset/")) return md
        return ASSET_URI_RE.replace(md) { m ->
            val old = m.groupValues[1]
            val new = uuidMap[old]?.trim()
            if (new.isNullOrEmpty()) m.value else "shua://asset/$new"
        }
    }

    private fun stripKbkExtension(name: String): String = when {
        name.endsWith(EXTENSION, ignoreCase = true) -> name.dropLast(EXTENSION.length)
        name.endsWith(".zip", ignoreCase = true) -> name.dropLast(4)
        else -> name
    }.trim()

    private fun ZipInputStream.readCapped(declaredSize: Long): ByteArray {
        if (declaredSize > MAX_ENTRY_BYTES) {
            throw IllegalArgumentException("知识库包含超大条目，拒绝解压")
        }
        val buf = ByteArrayOutputStream(if (declaredSize in 1..MAX_ENTRY_BYTES) declaredSize.toInt() else 8192)
        val chunk = ByteArray(8192)
        var total = 0L
        while (true) {
            val n = read(chunk)
            if (n <= 0) break
            total += n
            if (total > MAX_ENTRY_BYTES) {
                throw IllegalArgumentException("知识库包含超大条目，拒绝解压")
            }
            buf.write(chunk, 0, n)
        }
        return buf.toByteArray()
    }
}
