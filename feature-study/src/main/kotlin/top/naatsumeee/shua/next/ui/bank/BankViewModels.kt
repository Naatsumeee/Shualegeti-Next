package top.naatsumeee.shua.next.ui.bank

import android.app.Application
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import top.naatsumeee.shua.next.data.NextHost
import top.naatsumeee.shua.next.data.db.QuestionBank
import top.naatsumeee.shua.next.data.model.ParsedQuestion
import top.naatsumeee.shua.next.data.model.toParsedQuestion
import top.naatsumeee.shua.next.data.parse.TextQuestionParser
import top.naatsumeee.shua.next.data.repo.BankRepository
import top.naatsumeee.shua.next.data.repo.StudyRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb

class BankListViewModel @JvmOverloads constructor(
    private val bankRepo: BankRepository = NextHost.container.bankRepo
) : ViewModel() {
    val banks: StateFlow<List<QuestionBank>> = bankRepo.observeBanks()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    /** 导入任务横幅（进行中/待确认） */
    val jobs: StateFlow<List<top.naatsumeee.shua.next.data.db.ImportJob>> =
        NextHost.container.database.importJobDao().observeAll()
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    fun deleteBank(bankId: Long) {
        viewModelScope.launch { bankRepo.deleteBank(bankId) }
    }

    /** 长按菜单：置顶 / 取消置顶 */
    fun setPinned(bankId: Long, pinned: Boolean) {
        viewModelScope.launch {
            NextHost.container.database.bankDao()
                .setPinned(bankId, pinned, System.currentTimeMillis())
        }
    }

    /** 长按菜单：重命名题库 */
    fun renameBank(bankId: Long, name: String) {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return
        viewModelScope.launch {
            NextHost.container.database.bankDao()
                .rename(bankId, trimmed, System.currentTimeMillis())
        }
    }

    /** 首页右键/AI 文件夹菜单：显示或隐藏在主页 */
    fun setShowOnHome(bankId: Long, showOnHome: Boolean) {
        viewModelScope.launch {
            NextHost.container.database.bankDao()
                .setShowOnHome(bankId, showOnHome, System.currentTimeMillis())
        }
    }

    /** 长按菜单：归档 / 取消归档 */
    fun setArchived(bankId: Long, archived: Boolean) {
        viewModelScope.launch {
            NextHost.container.database.bankDao()
                .setArchived(bankId, archived, System.currentTimeMillis())
        }
    }

    fun renameAndNote(bankId: Long, name: String, note: String?, color: Long?) {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return
        viewModelScope.launch {
            val dao = NextHost.container.database.bankDao()
            dao.rename(bankId, trimmed, System.currentTimeMillis())
            dao.setNote(bankId, note?.trim()?.takeIf { it.isNotBlank() }, System.currentTimeMillis())
            dao.setAccentColor(bankId, color, System.currentTimeMillis())
        }
    }

    fun moveBank(bankId: Long, targetIndex: Int, visibleIds: List<Long>) {
        viewModelScope.launch {
            val now = System.currentTimeMillis()
            val dao = NextHost.container.database.bankDao()
            val ordered = visibleIds.toMutableList().apply {
                remove(bankId)
                add(targetIndex.coerceIn(0, size), bankId)
            }
            dao.setSortOrders(ordered, now)
        }
    }

    fun reorderBanks(orderedIds: List<Long>) {
        viewModelScope.launch {
            NextHost.container.database.bankDao()
                .setSortOrders(orderedIds, System.currentTimeMillis())
        }
    }

    fun createGroup(name: String, note: String?, color: Long?, ids: List<Long>, onDone: (Long) -> Unit) {
        viewModelScope.launch {
            val id = bankRepo.createGroup(name, note, color, ids)
            onDone(id)
        }
    }

    fun updateGroup(groupId: Long, name: String, note: String?, color: Long?, memberIds: List<Long>) {
        viewModelScope.launch {
            bankRepo.updateGroupMembership(groupId, name, note, color, memberIds)
        }
    }

    fun merge(name: String, note: String?, color: Long?, ids: List<Long>, onDone: (Long) -> Unit) {
        viewModelScope.launch {
            val id = bankRepo.mergeBanks(name, note, color, ids)
            onDone(id)
        }
    }

    fun undoMerge(bankId: Long) {
        viewModelScope.launch { bankRepo.undoMerge(bankId) }
    }

    fun batchDelete(ids: List<Long>) {
        viewModelScope.launch { ids.forEach { bankRepo.deleteBank(it) } }
    }

    fun batchArchive(ids: List<Long>, archived: Boolean) {
        viewModelScope.launch {
            val dao = NextHost.container.database.bankDao()
            ids.forEach { dao.setArchived(it, archived, System.currentTimeMillis()) }
        }
    }

    /** 首页直接确认导入「待确认」任务（支持 0 道题） */
    fun confirmImportJob(job: top.naatsumeee.shua.next.data.db.ImportJob) {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            runCatching {
                val lines = job.parsedPath
                    ?.let { top.naatsumeee.shua.next.data.model.JsonCodec.readParsedLines(java.io.File(it)) }
                    ?.sortedBy { it.chunkIndex * 100000 + it.indexInChunk }
                    .orEmpty()
                val parsed = lines.map { line ->
                    val pq = line.toParsedQuestion()
                    val (opts, ans) = top.naatsumeee.shua.next.data.parse.OptionNormalizer.normalize(pq.options, pq.answer)
                    val (sopts, _) = top.naatsumeee.shua.next.data.parse.OptionNormalizer.normalize(pq.sharedOptions, null)
                    pq.options.clear()
                    pq.options.addAll(opts)
                    pq.answer = ans
                    pq.sharedOptions.clear()
                    pq.sharedOptions.addAll(sopts)
                    pq
                }
                val targetId = job.targetBankId
                if (targetId != null) {
                    bankRepo.appendQuestions(targetId, parsed)
                } else {
                    bankRepo.createBank(job.bankName.ifBlank { "导入题库" }, job.sourceName.ifBlank { null }, parsed)
                }
            }.onSuccess {
                cleanupImportJob(job)
            }
        }
    }

    /** 首页直接舍弃「待确认」任务 */
    fun discardImportJob(job: top.naatsumeee.shua.next.data.db.ImportJob) {
        top.naatsumeee.shua.next.data.importjob.ImportPipelineWorker.cancel(NextHost.container.appContext, job.id)
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            cleanupImportJob(job)
        }
    }

    private suspend fun cleanupImportJob(job: top.naatsumeee.shua.next.data.db.ImportJob) {
        job.rawTextPath?.let { java.io.File(it).delete() }
        job.parsedPath?.let { java.io.File(it).delete() }
        top.naatsumeee.shua.next.data.storage.AppStorage.deleteImportArtifacts(NextHost.container.appContext, job.id)
        NextHost.container.database.importJobDao().delete(job.id)
    }
}

class ImportTextViewModel @JvmOverloads constructor(
    private val bankRepo: BankRepository = NextHost.container.bankRepo
) : ViewModel() {

    data class UiState(
        val text: String = "",
        val parsed: List<ParsedQuestion>? = null,
        val bankName: String = "",
        val importing: Boolean = false,
        val error: String? = null
    )

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state

    fun updateText(text: String) {
        _state.value = _state.value.copy(text = text, parsed = null)
    }

    fun updateBankName(name: String) {
        _state.value = _state.value.copy(bankName = name)
    }

    fun parse() {
        val result = TextQuestionParser.parse(_state.value.text)
        _state.value = _state.value.copy(
            parsed = result,
            error = if (result.isEmpty()) "没有解析出题目，请检查格式（题号如 1. 或 1、，选项如 A.）" else null
        )
    }

    fun confirmImport(onDone: () -> Unit) {
        val s = _state.value
        val parsed = s.parsed ?: return
        if (parsed.isEmpty() || s.importing) return
        viewModelScope.launch {
            _state.value = s.copy(importing = true)
            val name = s.bankName.ifBlank { "导入题库 ${System.currentTimeMillis() % 10000}" }
            runCatching { bankRepo.createBank(name, null, parsed) }
                .onSuccess {
                    _state.value = _state.value.copy(importing = false)
                    onDone()
                }
                .onFailure {
                    _state.value = _state.value.copy(importing = false, error = "导入失败: ${it.message}")
                }
        }
    }
}

class BankDetailViewModel @JvmOverloads constructor(
    private val bankRepo: BankRepository = NextHost.container.bankRepo,
    private val studyRepo: StudyRepository = NextHost.container.studyRepo
) : ViewModel() {
    suspend fun loadBank(bankId: Long): QuestionBank? = bankRepo.getBank(bankId)
    suspend fun groupBanks(bankId: Long): List<QuestionBank> = bankRepo.getGroupBanks(bankId)
    suspend fun cardCount(bank: QuestionBank): Int = bankRepo.cardQuestionCount(bank)
    suspend fun countNoAnswer(bankId: Long): Int {
        val bank = bankRepo.getBank(bankId) ?: return 0
        if (bank.isGroup) return bankRepo.getGroupBanks(bankId).sumOf { bankRepo.countNoAnswer(it.id) }
        return bankRepo.countNoAnswer(bankId)
    }
    suspend fun countNoAnalysis(bankId: Long): Int {
        val bank = bankRepo.getBank(bankId) ?: return 0
        if (bank.isGroup) return bankRepo.getGroupBanks(bankId).sumOf { bankRepo.countNoAnalysis(it.id) }
        return bankRepo.countNoAnalysis(bankId)
    }
    fun deleteBank(bankId: Long, onDone: () -> Unit) {
        viewModelScope.launch {
            bankRepo.deleteBank(bankId)
            onDone()
        }
    }

    private val _exportMessage = MutableStateFlow<String?>(null)
    val exportMessage: StateFlow<String?> = _exportMessage
    private val _pdfExporting = MutableStateFlow(false)
    val pdfExporting: StateFlow<Boolean> = _pdfExporting

    fun consumeExportMessage() {
        _exportMessage.value = null
    }

    var lastExport: String? = null
        private set

    data class ExportStats(val total: Int, val withAnswer: Int, val aiCount: Int, val imageCount: Int = 0) {
        val hasImages: Boolean get() = imageCount > 0
    }

    suspend fun exportStats(bankId: Long): ExportStats? {
        val bank = bankRepo.getBank(bankId) ?: return null
        val noAnswer = bankRepo.countNoAnswer(bankId)
        return ExportStats(
            total = bank.questionCount,
            withAnswer = bank.questionCount - noAnswer,
            aiCount = bankRepo.countAiGenerated(bankId),
            imageCount = bankRepo.bankImageCount(bankId)
        )
    }

    /** 导出为标准题库 JSON 文件（includeAiGenerated=false 时剔除 AI 生成的答案解析） */
    fun exportTo(uri: android.net.Uri, bankId: Long, includeAiGenerated: Boolean, context: android.content.Context) {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            runCatching {
                val file = bankRepo.exportBank(bankId, includeAiGenerated) ?: error("题库不存在")
                // 换行缩进美化，便于用户阅读与二次编辑
                val text = kotlinx.serialization.json.Json {
                    prettyPrint = true
                    ignoreUnknownKeys = true
                }.encodeToString(file)
                context.contentResolver.openOutputStream(uri)?.use { out ->
                    out.write(text.toByteArray(Charsets.UTF_8))
                } ?: error("无法写入文件")
            }.onSuccess {
                lastExport = "导出成功（${if (includeAiGenerated) "含" else "不含"}AI答案）"
                _exportMessage.value = lastExport
            }.onFailure {
                lastExport = "导出失败：${it.message}"
                _exportMessage.value = lastExport
            }
        }
    }

    /** 含配图题库导出为 `.qbk` 压缩包（bank.json + images 目录） */
    fun exportQbkTo(uri: android.net.Uri, bankId: Long, includeAiGenerated: Boolean, context: android.content.Context) {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            runCatching {
                val file = bankRepo.exportBank(bankId, includeAiGenerated) ?: error("题库不存在")
                val jsonBytes = kotlinx.serialization.json.Json {
                    prettyPrint = true
                    ignoreUnknownKeys = true
                }.encodeToString(file).toByteArray(Charsets.UTF_8)
                val images = linkedMapOf<String, ByteArray>()
                val assetStore = NextHost.container.assetStore
                file.questions.flatMap { it.images }.distinct().forEach { relOrName ->
                    assetStore.readAssetBytes(relOrName)?.let { images[relOrName] = it }
                }
                val qbkBytes = top.naatsumeee.shua.next.data.export.QbkArchive.build(jsonBytes, images)
                context.contentResolver.openOutputStream(uri)?.use { out ->
                    out.write(qbkBytes)
                } ?: error("无法写入文件")
            }.onSuccess {
                lastExport = "已导出 .qbk 题库包（${if (includeAiGenerated) "含" else "不含"}AI答案）"
                _exportMessage.value = lastExport
            }.onFailure {
                lastExport = "导出失败：${it.message}"
                _exportMessage.value = lastExport
            }
        }
    }

    /** 导出整本题库为 PDF（复用错题本同一套字形安全 PDF 排版引擎） */
    fun exportPdfTo(
        uri: android.net.Uri,
        bankId: Long,
        includeAnswers: Boolean,
        placement: top.naatsumeee.shua.next.data.model.PdfAnswerPlacement,
        context: android.content.Context
    ) {
        if (_pdfExporting.value) return
        _pdfExporting.value = true
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            runCatching {
                val bank = bankRepo.getBank(bankId) ?: error("题库不存在")
                val questions = bankRepo.getQuestionsForCard(bank)
                if (questions.isEmpty()) error("题库暂无可导出的题目")
                com.tom_roush.pdfbox.android.PDFBoxResourceLoader.init(context.applicationContext)
                val assetStore = NextHost.container.assetStore
                val pdfQuestions = mutableListOf<top.naatsumeee.shua.next.data.model.PdfQuestion>()
                for (q in questions) {
                    val opts = top.naatsumeee.shua.next.data.model.JsonCodec.decodeOptions(q.optionsJson)
                        .ifEmpty { top.naatsumeee.shua.next.data.model.JsonCodec.decodeOptions(q.sharedOptionsJson) }
                    val imgPaths = assetStore.getQuestionImageFiles(q.uuid).map { it.absolutePath }
                    pdfQuestions.add(
                        top.naatsumeee.shua.next.data.model.PdfQuestion(
                            id = q.id,
                            bankId = q.bankId,
                            chapter = q.chapter,
                            type = q.type.name,
                            stem = q.stem,
                            options = opts.map { "${it.key}. ${it.text}" },
                            answer = q.answer,
                            analysis = q.analysis,
                            deepSolved = !q.analysis.isNullOrBlank(),
                            minimalSolved = !q.analysis.isNullOrBlank(),
                            imagePaths = imgPaths
                        )
                    )
                }
                val fonts = top.naatsumeee.shua.next.data.pdf.WrongBookPdfRenderer.openFonts(NextHost.container.assetPackManager)
                    ?: error("请先在扩展中心或错题导出页下载「中文 PDF 字体包」")
                val bytes = try {
                    top.naatsumeee.shua.next.data.pdf.WrongBookPdfRenderer.render(
                        title = bank.name,
                        bankName = bank.name,
                        export = top.naatsumeee.shua.next.data.model.WrongBookExport(
                            source = top.naatsumeee.shua.next.data.model.PdfExportSource.UNMASTERED,
                            questions = pdfQuestions
                        ),
                        options = top.naatsumeee.shua.next.data.model.PdfExportOptions(
                            includeAnswers = includeAnswers,
                            mode = top.naatsumeee.shua.next.data.model.PdfAnswerMode.DEEP,
                            placement = placement
                        ),
                        sansFont = fonts.first,
                        serifFont = fonts.second
                    )
                } finally {
                    runCatching { fonts.first.close() }
                    runCatching { fonts.second.close() }
                }
                context.contentResolver.openOutputStream(uri)?.use { out -> out.write(bytes) }
                    ?: error("无法写入 PDF 文件")
            }.onSuccess {
                _pdfExporting.value = false
                _exportMessage.value = "题库 PDF 已导出"
            }.onFailure {
                _pdfExporting.value = false
                _exportMessage.value = "PDF 导出失败：${it.message?.take(60)}"
            }
        }
    }
}
