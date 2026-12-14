package top.naatsumeee.shua.next.data.storage

import android.content.Context
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * 应用私有文件统一入口（含 Next 新增的 assets / packs / plugins / pdf_exports 目录）。
 */
object AppStorage {
    private const val DIR_IMPORT = "import"
    private const val DIR_OCR = "ocr"
    private const val DIR_TEMP = "temp"
    private const val DIR_CAMERA = "camera"
    private const val DIR_SFX = "sfx"
    private const val DIR_ASSETS = "assets"
    private const val DIR_PACKS = "packs"
    private const val DIR_PLUGINS = "plugins"
    private const val DIR_PDF_EXPORTS = "pdf_exports"

    private val IMPORT_RETENTION_MS = TimeUnit.DAYS.toMillis(7)
    private val OCR_RETENTION_MS = TimeUnit.DAYS.toMillis(30)
    private val TEMP_RETENTION_MS = TimeUnit.HOURS.toMillis(2)

    fun importDir(context: Context): File = ensureDir(File(context.cacheDir, DIR_IMPORT))
    fun importCacheDir(context: Context, jobId: String): File = ensureDir(File(importDir(context), jobId))
    fun importOcrDir(context: Context): File = importDir(context)
    fun ocrCacheDir(context: Context): File = ensureDir(File(context.cacheDir, DIR_OCR))
    fun tempDir(context: Context): File = ensureDir(File(context.cacheDir, DIR_TEMP))
    fun cameraDir(context: Context): File = ensureDir(File(tempDir(context), DIR_CAMERA))
    fun sfxDir(context: Context): File = ensureDir(File(context.cacheDir, DIR_SFX))
    fun pdfExportsDir(context: Context): File = ensureDir(File(context.cacheDir, DIR_PDF_EXPORTS))

    fun assetsDir(context: Context): File = ensureDir(File(context.filesDir, DIR_ASSETS))
    fun packsDir(context: Context): File = ensureDir(File(context.filesDir, DIR_PACKS))
    fun pluginsDir(context: Context): File = ensureDir(File(context.filesDir, DIR_PLUGINS))
    fun pluginPrivateDir(context: Context, pluginId: String): File =
        ensureDir(File(pluginsDir(context), "$pluginId/private"))
    fun pluginJobsDir(context: Context): File =
        ensureDir(File(context.filesDir, "plugin_jobs"))

    fun importRawFile(context: Context, jobId: String): File = File(importDir(context), "raw_$jobId.txt")
    fun knowledgeSourceFile(context: Context, key: String): File = File(importDir(context), "kb_src_$key.txt")
    fun knowledgeCheckpointFile(context: Context, kbId: Long): File = File(importDir(context), "kb_cp_$kbId.json")
    fun importParsedFile(context: Context, jobId: String): File = File(importDir(context), "parsed_$jobId.jsonl")
    fun importImageBatchDir(context: Context, jobId: String): File = ensureDir(File(importDir(context), "imgs_$jobId"))
    fun importQuestionImagesDir(context: Context, jobId: String): File = ensureDir(File(importDir(context), "qimgs_$jobId"))
    fun newScanTempImage(context: Context): File = File(tempDir(context), "scan_${System.currentTimeMillis()}_${counter()}.jpg")
    fun importOcrProgressFile(context: Context, jobId: String): File = File(importDir(context), "ocrp_$jobId.txt")
    fun cachedOcrTextFile(context: Context, fingerprint: String, engine: String): File =
        File(ocrCacheDir(context), "$fingerprint-${engine.lowercase()}.txt")
    fun newIngestPdf(context: Context): File = File(tempDir(context), "ingest_${System.currentTimeMillis()}_${counter()}.pdf")
    fun newCameraPhoto(context: Context): File = File(cameraDir(context), "shot_${System.currentTimeMillis()}_${counter()}.jpg")
    fun sfxFile(context: Context, name: String): File = File(sfxDir(context), "$name.wav")

    fun cleanupStale(context: Context) {
        val now = System.currentTimeMillis()
        runCatching { purge(tempDir(context), now - TEMP_RETENTION_MS, recursive = true) }
        runCatching { purge(importDir(context), now - IMPORT_RETENTION_MS) }
        runCatching { purge(ocrCacheDir(context), now - OCR_RETENTION_MS) }
        runCatching { purge(sfxDir(context), now - IMPORT_RETENTION_MS) }
        runCatching { purge(pdfExportsDir(context), now - TEMP_RETENTION_MS) }
    }

    fun deleteImportArtifacts(context: Context, jobId: String) {
        runCatching { importRawFile(context, jobId).delete() }
        runCatching { importOcrProgressFile(context, jobId).delete() }
        runCatching { importParsedFile(context, jobId).delete() }
        runCatching { importImageBatchDir(context, jobId).deleteRecursively() }
        runCatching { importQuestionImagesDir(context, jobId).deleteRecursively() }
    }

    private fun ensureDir(dir: File): File = dir.apply { if (!exists()) mkdirs() }

    private fun purge(dir: File, threshold: Long, recursive: Boolean = false) {
        if (!dir.isDirectory) return
        dir.listFiles()?.forEach { f ->
            if (f.isDirectory) {
                if (recursive) purge(f, threshold, recursive = true)
                if (f.listFiles()?.isEmpty() == true) f.delete()
            } else if (f.lastModified() < threshold) {
                f.delete()
            }
        }
    }

    private fun counter(): Int = (System.nanoTime() % 100_000L).toInt()
}
