package top.naatsumeee.shua.next.ui.practice

import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import top.naatsumeee.shua.next.data.NextHost
import top.naatsumeee.shua.next.data.db.AiPracticeQuestion
import top.naatsumeee.shua.next.data.db.AiPracticeSession
import top.naatsumeee.shua.next.data.db.KnowledgeBase
import top.naatsumeee.shua.next.data.db.KnowledgeNode
import top.naatsumeee.shua.next.data.db.QuestionBank
import top.naatsumeee.shua.next.data.db.QuestionType
import top.naatsumeee.shua.next.data.knowledge.AiPracticeConfig
import top.naatsumeee.shua.next.data.knowledge.AiPracticeGenerateWorker
import top.naatsumeee.shua.next.data.knowledge.PracticeDifficulty
import top.naatsumeee.shua.next.data.knowledge.PracticeMode
import top.naatsumeee.shua.next.data.model.JsonCodec
import top.naatsumeee.shua.next.data.repo.AiPracticeRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.util.UUID

class AiPracticeViewModel(application: Application) : AndroidViewModel(application) {
    private val container = NextHost.container
    private val db = container.database
    private val practiceRepo = container.aiPracticeRepo
    private val kbRepo = container.knowledgeRepo

    val bases: StateFlow<List<KnowledgeBase>> = kbRepo.observeAllBases()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val sessions: StateFlow<List<AiPracticeSession>> = practiceRepo.observeAllSessions()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val banks: StateFlow<List<QuestionBank>> = db.bankDao().observeAll()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message

    fun consumeMessage() {
        _message.value = null
    }

    fun observeNodes(kbId: Long) = kbRepo.observeNodes(kbId)
    fun observeSession(sessionId: String) = practiceRepo.observeSession(sessionId)
    fun observeQuestions(sessionId: String) = practiceRepo.observeQuestions(sessionId)
    fun observeBankQuestions(bankId: Long) = db.questionDao().observeByBank(bankId)

    fun startFromKnowledgeBase(
        kb: KnowledgeBase,
        selectedNodeIds: Set<Long>,
        count: Int,
        types: Set<QuestionType>,
        difficulty: PracticeDifficulty,
        mode: PracticeMode,
        practiceStylePrompt: String? = null,
        onCreated: (String) -> Unit
    ) {
        viewModelScope.launch {
            val sessionId = UUID.randomUUID().toString()
            val config = AiPracticeConfig(
                sourceKind = "KB",
                kbId = kb.id,
                selectedNodeIds = selectedNodeIds.toList(),
                count = count,
                types = types.map { it.name },
                difficulty = difficulty.name,
                mode = mode.name,
                practiceStylePrompt = practiceStylePrompt?.trim()?.takeIf { it.isNotEmpty() }
            )
            db.aiPracticeDao().upsertSession(
                AiPracticeSession(
                    id = sessionId,
                    kbId = kb.id,
                    kbName = kb.name,
                    title = "${kb.name} · ${difficulty.label}",
                    mode = mode.name,
                    difficulty = difficulty.name,
                    configJson = JsonCodec.json.encodeToString(AiPracticeConfig.serializer(), config),
                    status = "GENERATING",
                    totalCount = count
                )
            )
            AiPracticeGenerateWorker.enqueue(getApplication(), sessionId)
            onCreated(sessionId)
        }
    }

    fun startFromDocument(
        uri: Uri,
        fileName: String,
        saveAsKb: Boolean,
        styleKey: String,
        customStylePrompt: String?,
        count: Int,
        types: Set<QuestionType>,
        difficulty: PracticeDifficulty,
        mode: PracticeMode,
        practiceStylePrompt: String? = null,
        onCreated: (String) -> Unit
    ) {
        viewModelScope.launch {
            runCatching {
                getApplication<Application>().contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }
            val sessionId = UUID.randomUUID().toString()
            val titleBase = fileName.substringBeforeLast('.').ifBlank { "文档出题" }
            val config = AiPracticeConfig(
                sourceKind = "DOC",
                saveDocAsKb = saveAsKb,
                docFileName = fileName,
                styleKey = styleKey,
                customStylePrompt = customStylePrompt,
                count = count,
                types = types.map { it.name },
                difficulty = difficulty.name,
                mode = mode.name,
                practiceStylePrompt = practiceStylePrompt?.trim()?.takeIf { it.isNotEmpty() }
            )
            db.aiPracticeDao().upsertSession(
                AiPracticeSession(
                    id = sessionId,
                    kbId = null,
                    kbName = titleBase,
                    title = "$titleBase · ${difficulty.label}",
                    mode = mode.name,
                    difficulty = difficulty.name,
                    configJson = JsonCodec.json.encodeToString(AiPracticeConfig.serializer(), config),
                    status = "GENERATING",
                    totalCount = count
                )
            )
            AiPracticeGenerateWorker.enqueue(getApplication(), sessionId, uri.toString())
            onCreated(sessionId)
        }
    }

    fun cancelGeneration(sessionId: String) {
        AiPracticeGenerateWorker.cancel(getApplication(), sessionId)
        viewModelScope.launch {
            val cur = practiceRepo.getSession(sessionId) ?: return@launch
            val savedId = cur.savedBankId
            val keptCount = savedId?.let { db.questionDao().countByBank(it) } ?: cur.generatedCount
            if (savedId != null && keptCount == 0) {
                container.bankRepo.deleteBank(savedId)
            }
            db.aiPracticeDao().upsertSession(
                cur.copy(
                    status = "CANCELED",
                    savedBankId = if (keptCount > 0) savedId else null,
                    totalCount = keptCount,
                    generatedCount = keptCount,
                    progressMessage = if (keptCount > 0) "已停止，保留已生成的 $keptCount 题" else "已取消生成"
                )
            )
        }
    }

    fun deleteSession(sessionId: String) {
        viewModelScope.launch {
            AiPracticeGenerateWorker.cancel(getApplication(), sessionId)
            practiceRepo.deleteSession(sessionId)
            _message.value = "已删除练习记录"
        }
    }

    fun submitAnswer(question: AiPracticeQuestion, userAnswer: String, durationMs: Long, selfCorrect: Boolean? = null) {
        viewModelScope.launch {
            val correct = selfCorrect ?: AiPracticeRepository.judge(question, userAnswer)
            practiceRepo.saveAnswer(question, userAnswer, correct, durationMs)
        }
    }

    fun finishSession(sessionId: String, onDone: () -> Unit = {}) {
        viewModelScope.launch {
            practiceRepo.finishSessionAndCommitMastery(sessionId)
            onDone()
        }
    }

    suspend fun loadReport(sessionId: String): AiPracticeRepository.PracticeReport? {
        val bankIdPrefix = "bank_"
        if (sessionId.startsWith(bankIdPrefix)) {
            val bankId = sessionId.removePrefix(bankIdPrefix).toLongOrNull() ?: return null
            return practiceRepo.buildReportForBank(bankId)
        }
        val session = practiceRepo.getSession(sessionId) ?: return null
        val savedBankId = session.savedBankId
        if (savedBankId != null) {
            return practiceRepo.buildReportForBank(savedBankId)
        }
        val questions = practiceRepo.questionsOf(sessionId)
        val nodes: List<KnowledgeNode> = session.kbId?.let { kbRepo.nodesOf(it) }.orEmpty()
        return AiPracticeRepository.buildReport(session, questions, nodes)
    }

    suspend fun loadReportQuestions(sessionId: String): List<AiPracticeQuestion> {
        val report = loadReport(sessionId) ?: return emptyList()
        val savedBankId = report.session.savedBankId
        if (savedBankId != null) {
            val qs = db.questionDao().getByBank(savedBankId)
            val attempts = db.recordDao().attemptsByBank(savedBankId).groupBy { it.questionId }.mapValues { (_, rows) ->
                rows.maxWith(compareBy<top.naatsumeee.shua.next.data.db.AttemptRecord> { it.answeredAt }.thenBy { it.id })
            }
            return qs.mapIndexed { idx, q ->
                val latest = attempts[q.id]
                AiPracticeQuestion(
                    id = q.id,
                    sessionId = report.session.id,
                    orderIndex = idx,
                    type = q.type,
                    subtype = q.subtype,
                    stem = q.stem,
                    optionsJson = q.optionsJson,
                    answer = q.answer.orEmpty(),
                    analysis = q.analysis.orEmpty(),
                    difficulty = report.session.difficulty,
                    knowledgeNodeIdsJson = q.knowledgeNodeIdsJson,
                    knowledgeTagsJson = q.knowledgeTagsJson,
                    userAnswer = latest?.userAnswer,
                    correct = latest?.takeIf { it.correctKnown }?.correct,
                    durationMs = latest?.durationMs ?: 0L,
                    answeredAt = latest?.answeredAt
                )
            }
        }
        return practiceRepo.questionsOf(sessionId)
    }

    fun exportBankToPdf(
        context: android.content.Context,
        uri: Uri,
        bankId: Long,
        includeAnswers: Boolean,
        placement: top.naatsumeee.shua.next.data.model.PdfAnswerPlacement
    ) {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            runCatching {
                val bank = db.bankDao().getById(bankId) ?: error("题库不存在")
                val questions = db.questionDao().getByBank(bankId)
                if (questions.isEmpty()) error("暂无可导出的题目")
                com.tom_roush.pdfbox.android.PDFBoxResourceLoader.init(context.applicationContext)
                val pdfQuestions = mutableListOf<top.naatsumeee.shua.next.data.model.PdfQuestion>()
                for (q in questions) {
                    val opts = JsonCodec.decodeOptions(q.optionsJson)
                    val imgs = NextHost.container.assetStore.getQuestionImageFiles(q.uuid).map { it.absolutePath }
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
                            imagePaths = imgs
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
                context.contentResolver.openOutputStream(uri)?.use { it.write(bytes) } ?: error("无法写入 PDF")
            }.onSuccess {
                _message.value = "PDF 已导出"
            }.onFailure {
                _message.value = "PDF 导出失败：${it.message?.take(60)}"
            }
        }
    }

    fun exportToBank(
        sessionId: String,
        wrongOnly: Boolean,
        targetBankId: Long?,
        newBankName: String?
    ) {
        viewModelScope.launch {
            runCatching {
                practiceRepo.exportToOfficialBank(sessionId, wrongOnly, targetBankId, newBankName)
            }.onSuccess {
                _message.value = if (targetBankId != null) "已追加到目标题库" else "已保存为新题库"
            }.onFailure {
                _message.value = it.message ?: "转存失败"
            }
        }
    }
}
