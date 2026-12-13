package top.naatsumeee.shua.next.data.ocr

import android.content.Context
import android.graphics.Bitmap
import com.benjaminwan.ocrlibrary.LayoutEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.Closeable
import java.io.File

/**
 * RapidOCR（PP-OCRv5 ONNX，离线高精度引擎）。
 * 模型与字典来自按需下载的资源包 `top.naatsumeee.pack.rapidocr-ppv5`，
 * 原生 JNI 引擎来自 :ocrlibrary。
 */
class RapidOcrEngine(
    context: Context,
    private val modelDir: File,
    concurrency: Int = RapidOcrConcurrency.DEFAULT
) : OcrProvider, Closeable {

    private val appContext = context.applicationContext
    private val level: Int = RapidOcrConcurrency.clamp(concurrency)
    override val concurrency: Int = RapidOcrConcurrency.pipelineSlotsForLevel(level)
    override val displayLanes: Int = level

    private val lock = Any()
    private val permit = Semaphore(this.concurrency)

    @Volatile
    private var sharedWorker: RapidOcrWorker? = null

    @Volatile
    private var closed = false

    val layoutEngineAvailable: Boolean
        get() = getOrCreateWorker().layoutEngineAvailable

    override suspend fun recognize(bitmap: Bitmap, detectOrientation: Boolean): OcrPageResult {
        val worker = getOrCreateWorker()
        return permit.withPermit {
            withContext(Dispatchers.Default) { worker.recognize(bitmap, detectOrientation) }
        }
    }

    override suspend fun analyzeLayout(bitmap: Bitmap): PageLayout {
        val worker = getOrCreateWorker()
        return withContext(Dispatchers.Default) { worker.analyzeLayout(bitmap) }
    }

    private fun getOrCreateWorker(): RapidOcrWorker {
        sharedWorker?.let { return it }
        synchronized(lock) {
            sharedWorker?.let { return it }
            check(!closed) { "RapidOCR 已释放" }
            val created = RapidOcrWorker(
                appContext = appContext,
                modelDir = modelDir,
                dbThreads = RapidOcrConcurrency.dbThreadsForLevel(level),
                recWorkers = RapidOcrConcurrency.recWorkersForLevel(level),
                layoutThreads = RapidOcrConcurrency.layoutThreadsPerLane(level)
            )
            sharedWorker = created
            return created
        }
    }

    override fun close() {
        val toClose = synchronized(lock) {
            if (closed) return
            closed = true
            sharedWorker.also { sharedWorker = null }
        }
        toClose?.close()
    }
}

private class RapidOcrWorker(
    appContext: Context,
    modelDir: File,
    dbThreads: Int,
    recWorkers: Int,
    layoutThreads: Int
) : Closeable {
    private val detectMaxSideLen: Int = 1920

    private val engine = com.benjaminwan.ocrlibrary.OcrEngine(
        context = appContext,
        threads = dbThreads,
        recWorkers = recWorkers,
        detModel = File(modelDir, "ch_PP-OCRv5_det_mobile.onnx").absolutePath,
        clsModel = File(modelDir, "ch_ppocr_mobile_v2.0_cls_infer.onnx").absolutePath,
        recModel = File(modelDir, "ch_PP-OCRv5_rec_mobile.onnx").absolutePath,
        keysFile = File(modelDir, "ppocrv5_dict.txt").absolutePath
    ).apply {
        padding = 50
        boxScoreThresh = 0.5f
        boxThresh = 0.2f
        unClipRatio = 1.8f
        doAngle = true
        mostAngle = true
    }

    private val layoutEngine: LayoutEngine? = runCatching {
        val layoutFile = File(modelDir, "pp_doclayout_s.onnx")
        if (!layoutFile.isFile) return@runCatching null
        LayoutEngine(
            context = appContext,
            threads = layoutThreads,
            modelPath = layoutFile.absolutePath
        ).takeIf { it.available }
    }.getOrNull()

    val layoutEngineAvailable: Boolean get() = layoutEngine != null

    fun analyzeLayout(bitmap: Bitmap): PageLayout = LayoutAnalyzer.analyze(layoutEngine, bitmap)

    suspend fun recognize(bitmap: Bitmap, detectOrientation: Boolean = true): OcrPageResult =
        withContext(Dispatchers.Default) {
            val rawLayout = LayoutAnalyzer.analyze(layoutEngine, bitmap)
            val result = engine.detectBoxes(
                bitmap,
                maxSideLen = detectMaxSideLen,
                doAngle = detectOrientation
            )
            val blocks = result.textBlocks.map { tb ->
                val xs = tb.boxPoint.map { it.x }
                val ys = tb.boxPoint.map { it.y }
                OcrBlock(
                    text = tb.text,
                    box = Box.of(
                        xs.minOrNull() ?: 0, ys.minOrNull() ?: 0,
                        xs.maxOrNull() ?: 0, ys.maxOrNull() ?: 0
                    )
                )
            }
            val layout = LayoutAnalyzer.withGutters(rawLayout, blocks.mapNotNull { it.box }, bitmap.width)
            OcrPageResult(
                text = MlKitOcrEngine.rebuildReadingOrder(blocks, bitmap.width, layout),
                blocks = blocks,
                pageWidth = bitmap.width,
                pageHeight = bitmap.height,
                layout = layout
            )
        }

    override fun close() {
        runCatching { engine.close() }
        runCatching { layoutEngine?.close() }
    }
}

object RapidOcrConcurrency {
    const val DEFAULT = 1
    const val MAX = 4

    fun clamp(value: Int): Int = value.coerceIn(DEFAULT, MAX)

    fun layoutThreadsPerLane(lanes: Int): Int = if (clamp(lanes) <= 2) 2 else 1

    fun dbThreadsForLevel(level: Int, cpuCores: Int = Runtime.getRuntime().availableProcessors()): Int {
        val cores = cpuCores.coerceAtLeast(1)
        return 2.coerceAtMost(cores)
    }

    fun recWorkersForLevel(level: Int, cpuCores: Int = Runtime.getRuntime().availableProcessors()): Int {
        val cores = cpuCores.coerceAtLeast(1)
        val desired = when (clamp(level)) {
            1 -> 4
            2 -> 5
            3 -> 5
            else -> 6
        }
        return desired.coerceAtMost(cores)
    }

    fun pipelineSlotsForLevel(level: Int): Int = if (clamp(level) <= 1) 1 else 2
}
