package top.naatsumeee.shua.next.ui.import_

import android.app.Application
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.pdf.PdfDocument
import android.media.ExifInterface
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.benjaminwan.ocrlibrary.DocumentScanner
import top.naatsumeee.shua.next.data.NextHost
import top.naatsumeee.shua.next.data.db.ImportJob
import top.naatsumeee.shua.next.data.importjob.ImportPipelineWorker
import top.naatsumeee.shua.next.data.ingest.DocumentQuadGeometry
import top.naatsumeee.shua.next.data.model.JsonCodec
import top.naatsumeee.shua.next.data.model.ParsedLine
import top.naatsumeee.shua.next.data.model.toParsedQuestion
import top.naatsumeee.shua.next.data.parse.ParseReport
import top.naatsumeee.shua.next.data.parse.OptionNormalizer
import top.naatsumeee.shua.next.data.storage.AppStorage
import top.naatsumeee.shua.next.data.storage.OcrCache
import top.naatsumeee.shua.next.data.db.QuestionType
import top.naatsumeee.shua.next.data.model.QuestionOption
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

class ImportViewModel(application: Application) : AndroidViewModel(application) {

    enum class Stage { IDLE, CAMERA_CAPTURE, IMAGE_REVIEW, CHOOSING_PARSE, RUNNING, PREVIEW, SAVING }

    enum class ScanFilterMode(val nativeMode: Int, val label: String) {
        COLOR_WHITEBOARD(DocumentScanner.MODE_COLOR_WHITEBOARD, "彩色白底"),
        BW_SCAN(DocumentScanner.MODE_BW_SCAN, "黑白扫描"),
        ORIGINAL(DocumentScanner.MODE_ORIGINAL, "原图")
    }

    data class PendingImagePage(
        val id: String,
        val uri: Uri,
        val name: String,
        val rotationDeg: Int = 0,
        val quad: FloatArray? = null,
        val autoDetected: Boolean = false,
        val previewPath: String? = null,
        val processedThumbPath: String? = null
    )

    data class UiState(
        val stage: Stage = Stage.IDLE,
        val jobId: String? = null,
        val job: ImportJob? = null,
        val preview: List<ParsedLine> = emptyList(),
        val bankName: String = "",
        val targetBankId: Long? = null,
        val targetBankName: String = "",
        val sourceName: String = "",
        val pendingUri: Uri? = null,
        val pendingImageBatchDir: String? = null,
        val pendingDraftJobId: String? = null,
        val imagePages: List<PendingImagePage> = emptyList(),
        val scanFilter: ScanFilterMode = ScanFilterMode.COLOR_WHITEBOARD,
        val autoDewarp: Boolean = true,
        val processingImages: Boolean = false,
        val editingQuadPageId: String? = null,
        val exportNotice: String? = null,
        val notice: String? = null,
        val error: String? = null,
        val providersReady: Boolean = false,
        /** 本次解析所用模型的 model 名（成本按它挑价目挡位：flash / v4-pro 差一个数量级） */
        val providerModel: String? = null,
        val parseReport: ParseReport? = null,
        val concurrency: Int = 4,
        /** 本次导入使用的 OCR 引擎 */
        val ocrEngine: String = top.naatsumeee.shua.next.data.settings.OcrEngine.ML_KIT,
        val rapidOcrConcurrency: Int = 1,
        val rapidOcrReady: Boolean = false,
        val cameraScanReady: Boolean = false,
        val ocrFingerprint: String? = null,
        val cachedOcrAt: Long? = null,
        val checkingOcrCache: Boolean = false,
        val ocrChoiceResolved: Boolean = false,
        val reuseCachedOcr: Boolean = false,
        val extractImages: Boolean = false,
        /** 分析过程日志（最新在下） */
        val log: List<String> = emptyList()
    )

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state

    private val container = NextHost.container
    private val bankRepo = container.bankRepo
    private val providerDao = container.database.providerDao()
    private val jobDao = container.database.importJobDao()
    private val settings = container.settings
    private var ocrCacheCheckVersion = 0
    private var thumbRefreshJob: Job? = null

    /** 活跃任务（题库页 banner 用） */
    val activeJobs = jobDao.observeAll()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    init {
        viewModelScope.launch {
            container.assetPackManager.observeInstalledPacks().collect { packs ->
                val rapidReady = packs.any {
                    it.enabled && top.naatsumeee.shua.next.ocr.pack.DefaultAssetPackManager.CAPABILITY_RAPIDOCR_PPV5 in it.provides
                }
                val cameraReady = packs.any {
                    it.enabled && top.naatsumeee.shua.next.ocr.pack.DefaultAssetPackManager.CAPABILITY_CAMERA_SCAN in it.provides
                }
                _state.value = _state.value.copy(
                    rapidOcrReady = rapidReady,
                    cameraScanReady = cameraReady
                )
            }
        }
        viewModelScope.launch {
            val prefs = settings.settings.first()
            val providers = providerDao.observeAll().first()
            _state.value = _state.value.copy(
                concurrency = prefs.parseConcurrency,
                // 尊重设置页选的引擎，别把用户的选择覆盖成默认值
                ocrEngine = prefs.ocrEngine,
                rapidOcrConcurrency = prefs.rapidOcrConcurrency,
                providersReady = providers.any { it.enabled }
            )
            // 自动恢复进行中的任务（切走/重开后回来自动续上）
            jobDao.observeAll().first()
                .filter { it.stage == "INGEST" || it.stage == "PARSE" }
                .maxByOrNull { it.createdAt }
                ?.let { resumeJob(it.id) }
        }
    }

    /** 恢复某个已有任务（从题库 banner 点入） */
    fun resumeJob(jobId: String) {
        viewModelScope.launch {
            val job = jobDao.getById(jobId) ?: return@launch
            val preview = readPreview(job)
            _state.value = _state.value.copy(
                stage = when (job.stage) {
                    "DONE" -> Stage.PREVIEW
                    "CANCELED" -> if (preview.isEmpty()) Stage.IDLE else Stage.PREVIEW
                    "FAILED" -> Stage.PREVIEW
                    else -> Stage.RUNNING
                },
                jobId = jobId,
                job = job,
                preview = preview,
                bankName = job.bankName,
                targetBankId = job.targetBankId,
                targetBankName = job.targetBankId?.let { bankRepo.getBank(it)?.name }.orEmpty(),
                sourceName = job.sourceName,
                providerModel = resolveProviderModel(),
                parseReport = ParseReport.decode(job.parseReportJson),
                ocrFingerprint = null,
                cachedOcrAt = null,
                checkingOcrCache = false,
                ocrChoiceResolved = true,
                reuseCachedOcr = false
            )
            observeJob(jobId)
        }
    }

    /** 当前可用于解析的模型名（成本展示按它挑价目） */
    private suspend fun resolveProviderModel(): String? = runCatching {
        (providerDao.getPrimary() ?: providerDao.observeAll().first().firstOrNull { it.enabled })?.model
    }.getOrNull()

    /** 选好文件后：等待用户选择解析方式 */
    fun filePicked(uri: Uri, name: String) {
        _state.value = _state.value.copy(
            stage = Stage.CHOOSING_PARSE,
            pendingUri = uri,
            pendingImageBatchDir = null,
            pendingDraftJobId = null,
            exportNotice = null,
            sourceName = name,
            ocrFingerprint = null,
            cachedOcrAt = null,
            checkingOcrCache = true,
            ocrChoiceResolved = false,
            reuseCachedOcr = false,
            bankName = _state.value.bankName.ifBlank {
                _state.value.targetBankName.ifBlank { name.substringBeforeLast('.') }
            }
        )
        refreshOcrCache(uri, _state.value.ocrEngine)
    }

    /** 打开应用内连拍扫描相机 */
    fun openCameraCapture() {
        _state.value = _state.value.copy(stage = Stage.CAMERA_CAPTURE, error = null)
    }

    /** 结束连拍，有图则进多图整理，否则回首页 */
    fun finishCameraCapture() {
        _state.value = _state.value.copy(
            stage = if (_state.value.imagePages.isNotEmpty()) Stage.IMAGE_REVIEW else Stage.IDLE
        )
    }

    /** 添加多张图片 / 拍照图片进入扫描预处理阶段 */
    fun addImages(uris: List<Uri>, names: List<String> = emptyList(), stayInCamera: Boolean = false) {
        if (uris.isEmpty()) return
        val newPages = uris.mapIndexed { idx, uri ->
            PendingImagePage(
                id = UUID.randomUUID().toString().take(12),
                uri = uri,
                name = names.getOrNull(idx)?.takeIf { it.isNotBlank() } ?: "图片 ${idx + 1}.jpg"
            )
        }
        _state.value = _state.value.copy(
            stage = if (stayInCamera) Stage.CAMERA_CAPTURE else Stage.IMAGE_REVIEW,
            pendingUri = null,
            pendingImageBatchDir = null,
            pendingDraftJobId = null,
            imagePages = _state.value.imagePages + newPages,
            error = null
        )
        viewModelScope.launch(Dispatchers.IO) {
            newPages.forEach { page ->
                val previewBmp = decodeUprightBitmap(page.uri, maxSide = 1280)
                if (previewBmp != null) {
                    val previewFile = AppStorage.newScanTempImage(getApplication())
                    runCatching {
                        previewFile.outputStream().use { previewBmp.compress(Bitmap.CompressFormat.JPEG, 90, it) }
                    }
                    val quad = if (_state.value.cameraScanReady) {
                        runCatching { DocumentScanner.detectQuad(previewBmp) }.getOrNull()
                    } else null
                    previewBmp.recycle()
                    val currentState = _state.value
                    val resolvedQuad = quad ?: DocumentQuadGeometry.FULL_QUAD.copyOf()
                    val thumbPath = renderProcessedThumb(
                        previewPath = previewFile.absolutePath,
                        quad = resolvedQuad,
                        autoDewarp = currentState.cameraScanReady && currentState.autoDewarp,
                        rotationDeg = page.rotationDeg,
                        filter = if (currentState.cameraScanReady) currentState.scanFilter else ScanFilterMode.ORIGINAL
                    )
                    withContext(Dispatchers.Main) {
                        _state.value = _state.value.copy(
                            imagePages = _state.value.imagePages.map {
                                if (it.id == page.id) {
                                    it.copy(
                                        quad = resolvedQuad,
                                        autoDetected = quad != null,
                                        previewPath = previewFile.absolutePath,
                                        processedThumbPath = thumbPath
                                    )
                                } else it
                            }
                        )
                    }
                }
            }
        }
    }

    fun moveImagePage(index: Int, delta: Int) {
        val list = _state.value.imagePages.toMutableList()
        val target = index + delta
        if (index !in list.indices || target !in list.indices) return
        val item = list.removeAt(index)
        list.add(target, item)
        _state.value = _state.value.copy(imagePages = list)
    }

    fun rotateImagePage(id: String) {
        _state.value = _state.value.copy(
            imagePages = _state.value.imagePages.map {
                if (it.id == id) {
                    it.copy(
                        rotationDeg = (it.rotationDeg + 90) % 360,
                        quad = it.quad?.let(DocumentQuadGeometry::rotate90Cw)
                    )
                } else it
            }
        )
        refreshPageThumb(id)
    }

    fun removeImagePage(id: String) {
        val next = _state.value.imagePages.filterNot { it.id == id }
        _state.value = _state.value.copy(
            imagePages = next,
            stage = if (next.isEmpty()) Stage.IDLE else Stage.IMAGE_REVIEW
        )
    }

    fun setScanFilter(mode: ScanFilterMode) {
        if (_state.value.scanFilter == mode) return
        _state.value = _state.value.copy(scanFilter = mode)
        refreshAllPageThumbs()
    }

    fun setAutoDewarp(enabled: Boolean) {
        if (_state.value.autoDewarp == enabled) return
        _state.value = _state.value.copy(autoDewarp = enabled)
        refreshAllPageThumbs()
    }

    fun openQuadEditor(id: String) {
        _state.value = _state.value.copy(editingQuadPageId = id)
    }

    fun closeQuadEditor() {
        _state.value = _state.value.copy(editingQuadPageId = null)
    }

    fun savePageQuad(id: String, quad: FloatArray, rotationDeg: Int) {
        val ordered = DocumentQuadGeometry.orderAndClamp(quad)
        _state.value = _state.value.copy(
            editingQuadPageId = null,
            autoDewarp = if (!DocumentQuadGeometry.isNearFullFrame(ordered)) true else _state.value.autoDewarp,
            imagePages = _state.value.imagePages.map {
                if (it.id == id) it.copy(quad = ordered, rotationDeg = rotationDeg) else it
            }
        )
        refreshPageThumb(id)
    }

    fun clearImageReview() {
        thumbRefreshJob?.cancel()
        val oldPages = _state.value.imagePages
        _state.value = _state.value.copy(
            stage = Stage.IDLE,
            imagePages = emptyList(),
            pendingImageBatchDir = null,
            pendingDraftJobId = null,
            editingQuadPageId = null,
            exportNotice = null,
            error = null
        )
        viewModelScope.launch(Dispatchers.IO) {
            oldPages.forEach { p ->
                p.previewPath?.let { runCatching { File(it).delete() } }
                p.processedThumbPath?.let { runCatching { File(it).delete() } }
            }
        }
    }

    private fun rotateBitmapIfNeeded(src: Bitmap, rotationDeg: Int, maxSide: Int): Bitmap {
        val norm = ((rotationDeg % 360) + 360) % 360
        val scale = minOf(1f, maxSide.toFloat() / maxOf(src.width, src.height).coerceAtLeast(1))
        if (norm == 0 && scale >= 0.999f) return src
        val m = Matrix().apply {
            if (scale < 0.999f) postScale(scale, scale)
            if (norm != 0) postRotate(norm.toFloat())
        }
        return Bitmap.createBitmap(src, 0, 0, src.width, src.height, m, true)
    }

    private fun renderProcessedThumb(
        previewPath: String,
        quad: FloatArray?,
        autoDewarp: Boolean,
        rotationDeg: Int,
        filter: ScanFilterMode
    ): String? = runCatching {
        val opts = BitmapFactory.Options().apply {
            inPreferredConfig = Bitmap.Config.ARGB_8888
            inPreferredColorSpace = android.graphics.ColorSpace.get(android.graphics.ColorSpace.Named.SRGB)
        }
        val src = BitmapFactory.decodeFile(previewPath, opts) ?: return null
        try {
            if (_state.value.cameraScanReady) {
                val activeQuad = if (autoDewarp) {
                    quad?.takeIf { !DocumentQuadGeometry.isNearFullFrame(it) }
                } else null
                val (w, h) = DocumentQuadGeometry.targetSize(src.width, src.height, rotationDeg, activeQuad, maxSide = 480)
                val dst = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                try {
                    if (!DocumentScanner.processPage(src, dst, activeQuad, filter.nativeMode, rotationDeg)) {
                        return null
                    }
                    val file = AppStorage.newScanTempImage(getApplication())
                    file.outputStream().use { dst.compress(Bitmap.CompressFormat.JPEG, 86, it) }
                    file.absolutePath
                } finally {
                    dst.recycle()
                }
            } else {
                val dst = rotateBitmapIfNeeded(src, rotationDeg, maxSide = 480)
                try {
                    val file = AppStorage.newScanTempImage(getApplication())
                    file.outputStream().use { dst.compress(Bitmap.CompressFormat.JPEG, 86, it) }
                    file.absolutePath
                } finally {
                    if (dst !== src) dst.recycle()
                }
            }
        } finally {
            src.recycle()
        }
    }.getOrNull()

    private fun refreshPageThumb(pageId: String) {
        viewModelScope.launch(Dispatchers.IO) {
            val s = _state.value
            val page = s.imagePages.firstOrNull { it.id == pageId } ?: return@launch
            val previewPath = page.previewPath ?: return@launch
            val newThumb = renderProcessedThumb(
                previewPath = previewPath,
                quad = page.quad,
                autoDewarp = s.cameraScanReady && s.autoDewarp,
                rotationDeg = page.rotationDeg,
                filter = if (s.cameraScanReady) s.scanFilter else ScanFilterMode.ORIGINAL
            ) ?: return@launch
            val oldThumb = page.processedThumbPath
            withContext(Dispatchers.Main) {
                _state.value = _state.value.copy(
                    imagePages = _state.value.imagePages.map {
                        if (it.id == pageId) it.copy(processedThumbPath = newThumb) else it
                    }
                )
            }
            if (oldThumb != null && oldThumb != newThumb) {
                runCatching { File(oldThumb).delete() }
            }
        }
    }

    private fun refreshAllPageThumbs() {
        thumbRefreshJob?.cancel()
        thumbRefreshJob = viewModelScope.launch(Dispatchers.IO) {
            val s = _state.value
            val updatedMap = mutableMapOf<String, String>()
            val oldThumbs = mutableListOf<String>()
            for (page in s.imagePages) {
                val previewPath = page.previewPath ?: continue
                val newThumb = renderProcessedThumb(
                    previewPath = previewPath,
                    quad = page.quad,
                    autoDewarp = s.cameraScanReady && s.autoDewarp,
                    rotationDeg = page.rotationDeg,
                    filter = if (s.cameraScanReady) s.scanFilter else ScanFilterMode.ORIGINAL
                )
                if (newThumb != null) {
                    updatedMap[page.id] = newThumb
                    page.processedThumbPath?.takeIf { it != newThumb }?.let(oldThumbs::add)
                }
            }
            if (updatedMap.isNotEmpty()) {
                withContext(Dispatchers.Main) {
                    _state.value = _state.value.copy(
                        imagePages = _state.value.imagePages.map { p ->
                            updatedMap[p.id]?.let { p.copy(processedThumbPath = it) } ?: p
                        }
                    )
                }
                oldThumbs.forEach { runCatching { File(it).delete() } }
            }
        }
    }

    /** 对预览图执行一次扫描处理（供四角微调弹窗切换「效果预览」） */
    suspend fun renderScanPreview(
        page: PendingImagePage,
        quad: FloatArray?,
        rotationDeg: Int,
        filter: ScanFilterMode
    ): Bitmap? = withContext(Dispatchers.IO) {
        val path = page.previewPath ?: return@withContext null
        val src = BitmapFactory.decodeFile(path) ?: return@withContext null
        try {
            val activeQuad = quad?.takeIf { !DocumentQuadGeometry.isNearFullFrame(it) }
            val (w, h) = DocumentQuadGeometry.targetSize(src.width, src.height, rotationDeg, activeQuad, maxSide = 960)
            val dst = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val ok = DocumentScanner.processPage(src, dst, activeQuad, filter.nativeMode, rotationDeg)
            if (ok) dst else { dst.recycle(); null }
        } finally {
            src.recycle()
        }
    }

    /** 批量写入临时目录（可选导出 PDF），随后进入选择解析方式 */
    fun confirmImagesAndNext(exportPdfUri: Uri? = null) {
        val s = _state.value
        if (s.processingImages || s.imagePages.isEmpty()) return
        _state.value = s.copy(processingImages = true, error = null)
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                val draftId = s.pendingDraftJobId ?: UUID.randomUUID().toString().take(18)
                val dir = AppStorage.importImageBatchDir(getApplication(), draftId)
                dir.listFiles()?.forEach { it.delete() }
                val pdfDoc = if (exportPdfUri != null) PdfDocument() else null
                val paint = if (exportPdfUri != null) Paint(Paint.FILTER_BITMAP_FLAG) else null
                try {
                    s.imagePages.forEachIndexed { idx, page ->
                        val src = decodeUprightBitmap(page.uri, maxSide = 3000)
                            ?: throw IllegalArgumentException("无法读取第 ${idx + 1} 张图片")
                        try {
                            val dst = if (s.cameraScanReady) {
                                val corners = if (s.autoDewarp) {
                                    page.quad?.takeIf { !DocumentQuadGeometry.isNearFullFrame(it) }
                                } else null
                                val (dstW, dstH) = DocumentQuadGeometry.targetSize(
                                    src.width, src.height, page.rotationDeg, corners, maxSide = 2400
                                )
                                Bitmap.createBitmap(dstW, dstH, Bitmap.Config.ARGB_8888).also { out ->
                                    DocumentScanner.processPage(
                                        srcBitmap = src,
                                        dstBitmap = out,
                                        corners = corners,
                                        mode = s.scanFilter.nativeMode,
                                        rotationDeg = page.rotationDeg
                                    )
                                }
                            } else {
                                rotateBitmapIfNeeded(src, page.rotationDeg, maxSide = 2400)
                            }
                            try {
                                val outFile = File(dir, "%04d.jpg".format(idx + 1))
                                outFile.outputStream().use { dst.compress(Bitmap.CompressFormat.JPEG, 94, it) }
                                if (pdfDoc != null && paint != null) {
                                    val (pageW, pageH) = DocumentQuadGeometry.pdfPageSizePt(dst.width, dst.height)
                                    val pageInfo = PdfDocument.PageInfo.Builder(pageW, pageH, idx + 1).create()
                                    val pdfPage = pdfDoc.startPage(pageInfo)
                                    pdfPage.canvas.drawBitmap(dst, null, Rect(0, 0, pageW, pageH), paint)
                                    pdfDoc.finishPage(pdfPage)
                                }
                            } finally {
                                if (dst !== src) dst.recycle()
                            }
                        } finally {
                            src.recycle()
                        }
                    }
                    if (pdfDoc != null && exportPdfUri != null) {
                        val outStream = getApplication<Application>().contentResolver.openOutputStream(exportPdfUri)
                            ?: throw IllegalStateException("无法写入目标 PDF 文件")
                        outStream.use { pdfDoc.writeTo(it) }
                    }
                } finally {
                    pdfDoc?.close()
                }
                draftId to dir.absolutePath
            }.onSuccess { (draftId, dirPath) ->
                withContext(Dispatchers.Main) {
                    _state.value = _state.value.copy(
                        stage = Stage.CHOOSING_PARSE,
                        processingImages = false,
                        pendingDraftJobId = draftId,
                        pendingImageBatchDir = dirPath,
                        exportNotice = if (exportPdfUri != null) "已导出扫描 PDF（${s.imagePages.size} 页）" else null,
                        sourceName = "多图扫描 (${s.imagePages.size} 页).jpg",
                        bankName = _state.value.bankName.ifBlank {
                            _state.value.targetBankName.ifBlank { "拍照扫描题库" }
                        },
                        ocrFingerprint = null,
                        cachedOcrAt = null,
                        checkingOcrCache = false,
                        ocrChoiceResolved = true,
                        reuseCachedOcr = false
                    )
                }
            }.onFailure { e ->
                withContext(Dispatchers.Main) {
                    _state.value = _state.value.copy(
                        processingImages = false,
                        error = "图片预处理失败：${e.message}"
                    )
                }
            }
        }
    }

    private fun decodeUprightBitmap(uri: Uri, maxSide: Int): Bitmap? = runCatching {
        val resolver = getApplication<Application>().contentResolver
        val exifRot = resolver.openInputStream(uri)?.use { stream ->
            val exif = ExifInterface(stream)
            when (exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                ExifInterface.ORIENTATION_ROTATE_90 -> 90
                ExifInterface.ORIENTATION_ROTATE_180 -> 180
                ExifInterface.ORIENTATION_ROTATE_270 -> 270
                else -> 0
            }
        } ?: 0
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        var sample = 1
        while (bounds.outWidth / sample > maxSide || bounds.outHeight / sample > maxSide) {
            sample *= 2
        }
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
            inPreferredColorSpace = android.graphics.ColorSpace.get(android.graphics.ColorSpace.Named.SRGB)
        }
        val bmp = resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) } ?: return null
        if (exifRot == 0) return bmp
        val m = Matrix().apply { postRotate(exifRot.toFloat()) }
        val rotated = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
        if (rotated !== bmp) bmp.recycle()
        rotated
    }.getOrNull()

    /** 从首页「继续添加题目」进入时，记住追加目标。 */
    fun prepareTarget(bankId: Long) {
        viewModelScope.launch {
            val bank = bankRepo.getBank(bankId) ?: return@launch
            _state.value = _state.value.copy(
                targetBankId = bankId,
                targetBankName = bank.name,
                bankName = bank.name
            )
        }
    }

    fun updateBankName(v: String) {
        _state.value = _state.value.copy(bankName = v)
        _state.value.jobId?.let { jid ->
            viewModelScope.launch {
                jobDao.getById(jid)?.let { jobDao.upsert(it.copy(bankName = v)) }
            }
        }
    }

    fun cancelChoosing() {
        _state.value = UiState(
            providersReady = _state.value.providersReady,
            concurrency = _state.value.concurrency,
            ocrEngine = _state.value.ocrEngine,
            targetBankId = _state.value.targetBankId,
            targetBankName = _state.value.targetBankName,
            bankName = _state.value.targetBankName,
            exportNotice = null,
            ocrFingerprint = null,
            cachedOcrAt = null,
            checkingOcrCache = false,
            ocrChoiceResolved = true,
            reuseCachedOcr = false
        )
    }

    fun setExtractImages(enabled: Boolean) {
        _state.value = _state.value.copy(extractImages = enabled)
    }

    /** 启动后台流水线 */
    fun startPipeline(parseMode: String, ocrEngine: String = _state.value.ocrEngine) {
        val uri = _state.value.pendingUri
        val batchDir = _state.value.pendingImageBatchDir
        if (uri == null && batchDir == null) return
        val current = _state.value
        if (current.checkingOcrCache ||
            (current.cachedOcrAt != null && !current.ocrChoiceResolved)
        ) return
        val jobId = _state.value.pendingDraftJobId ?: UUID.randomUUID().toString().take(18)
        val s = _state.value
        viewModelScope.launch {
            val provider = withContext(Dispatchers.IO) {
                providerDao.getPrimary() ?: providerDao.observeAll().first().firstOrNull { it.enabled }
            }
            val (effectiveParseMode, fallbackNotice) = ImportPipelineWorker.resolveEffectiveParseMode(
                requestedMode = parseMode,
                hasProvider = provider != null
            )
            // 预写任务行，抢占唯一工作名
            jobDao.upsert(
                ImportJob(
                    id = jobId, bankName = s.bankName.ifBlank { "导入题库" },
                    sourceName = s.sourceName, targetBankId = s.targetBankId,
                    stage = "INGEST",
                    message = fallbackNotice
                )
            )
            ImportPipelineWorker.enqueue(
                context = getApplication(),
                jobId = jobId, uri = uri,
                bankName = s.bankName.ifBlank { "导入题库" },
                sourceName = s.sourceName,
                parseMode = effectiveParseMode,
                providerId = provider?.id,
                concurrency = s.concurrency,
                ocrEngine = ocrEngine,
                ocrConcurrency = if (ocrEngine == top.naatsumeee.shua.next.data.settings.OcrEngine.RAPID_OCR) {
                    s.rapidOcrConcurrency
                } else 1,
                ocrFingerprint = s.ocrFingerprint,
                reuseCachedOcr = s.reuseCachedOcr && s.cachedOcrAt != null,
                imageBatchDir = batchDir
            )
            _state.value = _state.value.copy(
                stage = Stage.RUNNING,
                jobId = jobId,
                pendingUri = null,
                pendingImageBatchDir = null,
                pendingDraftJobId = null,
                imagePages = emptyList(),
                notice = fallbackNotice ?: _state.value.notice,
                // 必须把实际解析用的模型写回 state：成本展示按它挑价目挡位，
                // 漏了这一步 providerModel 永远是 null → 界面恒定显示「未知模型不计价」。
                providerModel = provider?.model ?: _state.value.providerModel
            )
            observeJob(jobId)
        }
    }

    fun setOcrEngine(v: String) {
        _state.value = _state.value.copy(
            ocrEngine = v,
            cachedOcrAt = null,
            checkingOcrCache = _state.value.pendingUri != null,
            ocrChoiceResolved = false,
            reuseCachedOcr = false
        )
        _state.value.pendingUri?.let { refreshOcrCache(it, v) }
    }

    fun resolveOcrCache(reuse: Boolean) {
        _state.value = _state.value.copy(
            ocrChoiceResolved = true,
            reuseCachedOcr = reuse && _state.value.cachedOcrAt != null
        )
    }

    private fun refreshOcrCache(uri: Uri, engine: String) {
        val version = ++ocrCacheCheckVersion
        viewModelScope.launch {
            val fingerprint = withContext(Dispatchers.IO) { OcrCache.fingerprint(getApplication(), uri) }
            val cachedAt = withContext(Dispatchers.IO) {
                OcrCache.find(getApplication(), fingerprint, engine)?.createdAt
            }
            if (version != ocrCacheCheckVersion || _state.value.pendingUri != uri) return@launch
            val hit = fingerprint != null && cachedAt != null
            _state.value = _state.value.copy(
                ocrFingerprint = fingerprint,
                cachedOcrAt = cachedAt,
                checkingOcrCache = false,
                ocrChoiceResolved = !hit,
                reuseCachedOcr = false
            )
        }
    }

    private fun observeJob(jobId: String) {
        viewModelScope.launch {
            var lastMessage: String? = null
            jobDao.observe(jobId).collect { job ->
                if (job == null) return@collect
                val needRefresh = job.parsedCount != _state.value.preview.size || job.stage == "DONE"
                val preview = if (needRefresh) readPreview(job) else _state.value.preview
                val newLog = if (job.message != null && job.message != lastMessage) {
                    lastMessage = job.message
                    val ts = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.getDefault())
                        .format(java.util.Date(job.updatedAt))
                    _state.value.log + "$ts  ${job.message}"
                } else _state.value.log
                _state.value = _state.value.copy(
                    job = job,
                    preview = preview,
                    parseReport = ParseReport.decode(job.parseReportJson),
                    log = newLog,
                    stage = when {
                        job.stage == "DONE" -> Stage.PREVIEW
                        job.stage == "INGEST" || job.stage == "PARSE" -> Stage.RUNNING
                        job.stage == "FAILED" -> Stage.PREVIEW
                        job.stage == "CANCELED" -> if (preview.isEmpty()) Stage.IDLE else Stage.PREVIEW
                        else -> _state.value.stage
                    }
                )
            }
        }
    }

    private suspend fun readPreview(job: ImportJob): List<ParsedLine> = withContext(Dispatchers.IO) {
        job.parsedPath?.let { JsonCodec.readParsedLines(File(it)) }?.sortedBy { it.chunkIndex * 100000 + it.indexInChunk }
            ?: emptyList()
    }

    /** 运行中刷新预览（增量） */
    fun refreshPreview() {
        val jid = _state.value.jobId ?: return
        viewModelScope.launch {
            val job = jobDao.getById(jid) ?: return@launch
            _state.value = _state.value.copy(preview = readPreview(job))
        }
    }

    /**
     * 取消当前任务，然后回到导入首页。
     *
     * 早先版本只写 `stage = "CANCELED"` 就结束了：`observeJob()` 的 when 里
     * CANCELED 落进 `else -> _state.value.stage`，界面于是永远停在「解析中」，
     * 用户的感觉就是「点了取消没反应」。这里主动把 stage 拨回 IDLE，
     * 并通过 [onCanceled] 让导航退回上一页。
     */
    fun cancelJob(onCanceled: (() -> Unit)? = null) {
        val jid = _state.value.jobId ?: return
        ImportPipelineWorker.cancel(getApplication(), jid)
        viewModelScope.launch {
            jobDao.getById(jid)?.let {
                jobDao.upsert(it.copy(stage = "CANCELED", message = "已取消（进度已保存，可继续）"))
            }
            _state.value = UiState(
                providersReady = _state.value.providersReady,
                concurrency = _state.value.concurrency,
                ocrEngine = _state.value.ocrEngine
            )
            onCanceled?.invoke()
        }
    }

    /** 取消后继续 / 失败段重跑 */
    fun resumeJob() {
        val jid = _state.value.jobId ?: return
        val s = _state.value
        val job = _state.value.job
        viewModelScope.launch {
            ImportPipelineWorker.enqueue(
                context = getApplication(),
                jobId = jid, uri = null,
                bankName = job?.bankName ?: s.bankName,
                sourceName = job?.sourceName ?: "",
                parseMode = "ai",
                providerId = null,
                concurrency = s.concurrency
            )
        }
    }

    fun save(onDone: () -> Unit) {
        val s = _state.value
        val job = s.job ?: return
        if (s.stage == Stage.SAVING) return
        viewModelScope.launch {
            _state.value = s.copy(stage = Stage.SAVING)
            runCatching {
                val parsed = s.preview.map { line ->
                    val pq = line.toParsedQuestion()
                    // 落库前再过一次选项规范化
                    val (opts, ans) = OptionNormalizer.normalize(pq.options, pq.answer)
                    val (sopts, _) = OptionNormalizer.normalize(pq.sharedOptions, null)
                    pq.options.clear()
                    pq.options.addAll(opts)
                    pq.answer = ans
                    pq.sharedOptions.clear()
                    pq.sharedOptions.addAll(sopts)
                    pq
                }
                val stagedDirs = listOf(AppStorage.importQuestionImagesDir(getApplication(), job.id))
                val targetId = s.targetBankId ?: job.targetBankId
                if (targetId != null) {
                    bankRepo.appendQuestions(targetId, parsed, imageSourceDirs = stagedDirs)
                } else {
                    bankRepo.createBank(s.bankName.ifBlank { job.bankName }, job.sourceName.ifBlank { null }, parsed, imageSourceDirs = stagedDirs)
                }
            }.onSuccess {
                cleanupJobFiles(job)
                jobDao.delete(job.id)
                onDone()
            }.onFailure {
                _state.value = _state.value.copy(stage = Stage.PREVIEW, error = "导入失败：${it.message}")
            }
        }
    }

    /** 舍弃本次导入结果并清理任务与临时文件 */
    fun discardJob(onDone: () -> Unit) {
        val s = _state.value
        val jid = s.jobId ?: s.job?.id ?: return
        ImportPipelineWorker.cancel(getApplication(), jid)
        viewModelScope.launch {
            val job = s.job ?: jobDao.getById(jid)
            if (job != null) cleanupJobFiles(job)
            top.naatsumeee.shua.next.data.storage.AppStorage.deleteImportArtifacts(getApplication(), jid)
            jobDao.delete(jid)
            _state.value = UiState(
                providersReady = s.providersReady,
                concurrency = s.concurrency,
                ocrEngine = s.ocrEngine
            )
            onDone()
        }
    }

    private fun cleanupJobFiles(job: ImportJob) {
        job.rawTextPath?.let { File(it).delete() }
        job.parsedPath?.let { File(it).delete() }
        top.naatsumeee.shua.next.data.storage.AppStorage.deleteImportArtifacts(getApplication(), job.id)
    }

    /** 标准题库 JSON 或带配图 .qbk 题库包直接导入（不经后台） */
    fun importBankFile(uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                val app = getApplication<Application>()
                val bytes = app.contentResolver.openInputStream(uri)
                    ?.use { it.readBytes() } ?: error("无法读取文件")
                val fallbackName = queryDisplayName(uri)?.substringBeforeLast('.').orEmpty()
                if (top.naatsumeee.shua.next.data.export.QbkArchive.isQbkZip(bytes)) {
                    val parsed = top.naatsumeee.shua.next.data.export.QbkArchive.read(bytes, fallbackName)
                    val tempDir = File(app.cacheDir, "qbk_import_${System.currentTimeMillis()}").apply { mkdirs() }
                    try {
                        parsed.images.forEach { (oldName, imgBytes) ->
                            val safeName = File(oldName).name
                            if (safeName.isNotBlank()) {
                                File(tempDir, safeName).writeBytes(imgBytes)
                            }
                        }
                        val parsedQs = parsed.bank.questions.map { q ->
                            top.naatsumeee.shua.next.data.model.ParsedQuestion(
                                chapter = q.chapter,
                                type = runCatching { QuestionType.valueOf(q.type) }.getOrDefault(QuestionType.SINGLE),
                                subtype = q.subtype,
                                stem = q.stem,
                                options = q.options.toMutableList(),
                                sharedStem = q.sharedStem,
                                sharedOptions = q.sharedOptions.toMutableList(),
                                answer = q.answer,
                                analysis = q.analysis,
                                sourcePage = q.sourcePage,
                                images = q.images.map { File(it).name }.toMutableList()
                            )
                        }
                        val targetId = _state.value.targetBankId
                        if (targetId != null) {
                            bankRepo.appendQuestions(targetId, parsedQs, listOf(tempDir))
                            _state.value = _state.value.copy(error = "已追加 ${parsedQs.size} 题")
                        } else {
                            bankRepo.createBank(parsed.bank.name, parsed.bank.sourceFileName, parsedQs, listOf(tempDir))
                            _state.value = _state.value.copy(error = "已导入《${parsed.bank.name}》${parsedQs.size} 题")
                        }
                    } finally {
                        tempDir.deleteRecursively()
                    }
                    null
                } else {
                    // 统一走 TextDecoder：带 BOM 的 JSON 会让 decodeFromString 直接抛
                    // 「Expected start of the object '{'」，而 GBK 存的中文题库会变乱码。
                    val text = top.naatsumeee.shua.next.data.ingest.TextDecoder.decode(bytes)
                    try {
                        top.naatsumeee.shua.next.data.model.JsonCodec.json
                            .decodeFromString<top.naatsumeee.shua.next.data.model.ShuaBankFile>(text)
                    } catch (e: Exception) {
                        // 不是本 App 导出的严格格式 → 走宽容解析，兼容 AI 直接生成的 JSON
                        top.naatsumeee.shua.next.data.model.BankJsonImport.parse(
                            text,
                            fallbackName = fallbackName
                        )
                    }
                }
            }.fold(
                onSuccess = { result ->
                    if (result is top.naatsumeee.shua.next.data.model.ShuaBankFile) {
                        val targetId = _state.value.targetBankId
                        if (targetId != null) {
                            bankRepo.appendBankFile(targetId, result)
                            _state.value = _state.value.copy(error = "已追加 ${result.questions.size} 题")
                        } else {
                            bankRepo.importBankFile(result)
                            _state.value = _state.value.copy(error = "已导入《${result.name}》${result.questions.size} 题")
                        }
                    }
                },
                onFailure = {
                    _state.value = _state.value.copy(error = "题库文件解析失败：${it.message}")
                }
            )
        }
    }

    fun clearError() {
        _state.value = _state.value.copy(error = null)
    }

    fun clearNotice() {
        _state.value = _state.value.copy(notice = null)
    }

    private fun queryDisplayName(uri: Uri): String? = runCatching {
        getApplication<Application>().contentResolver.query(uri, null, null, null, null)
            ?.use { c ->
                val idx = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                if (idx >= 0 && c.moveToFirst()) c.getString(idx) else null
            }
    }.getOrNull()
}
