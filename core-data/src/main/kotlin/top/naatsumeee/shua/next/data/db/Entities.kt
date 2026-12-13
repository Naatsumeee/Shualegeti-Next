package top.naatsumeee.shua.next.data.db

import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import top.naatsumeee.shua.next.contract.LlmProviderConfig
import top.naatsumeee.shua.next.contract.sync.SyncMeta
import top.naatsumeee.shua.next.contract.sync.UuidV7

fun newSyncMeta(now: Long = System.currentTimeMillis()): SyncMeta = SyncMeta(
    uuid = UuidV7.next(now),
    createdAt = now,
    updatedAt = now
)

/** 题型 */
enum class QuestionType {
    SINGLE,
    MULTIPLE,
    JUDGE,
    FILL,
    SHORT_ANSWER,
    TERM
}

/** 医学题型子类型标注 */
object QuestionSubtype {
    const val A1 = "A1"
    const val A2 = "A2"
    const val A3 = "A3"
    const val B1 = "B1"
    const val B2 = "B2"
    const val B = "B"
    val ALL = listOf(A1, A2, A3, B1, B2, B)
}

/** 学习模式 */
enum class StudyMode {
    SEQUENTIAL,
    SPEED,
    RECITE,
    RANDOM,
    EXAM
}

/** 题库 */
@Entity(
    tableName = "banks",
    indices = [Index("groupId"), Index(value = ["uuid"], unique = true)]
)
data class QuestionBank(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val sourceFileName: String? = null,
    val questionCount: Int = 0,
    val pinned: Boolean = false,
    val archived: Boolean = false,
    val groupId: Long? = null,
    val isGroup: Boolean = false,
    val accentColor: Long? = null,
    val note: String? = null,
    val sortOrder: Int = 0,
    val mergedFromJson: String? = null,
    val mergeSnapshotJson: String? = null,
    val aiCategory: String? = null,
    val aiKbId: Long? = null,
    val showOnHome: Boolean = false,
    @Embedded val sync: SyncMeta = newSyncMeta()
) {
    val uuid: String get() = sync.uuid
    val createdAt: Long get() = sync.createdAt
    val updatedAt: Long get() = sync.updatedAt
}

/** 题目（配图已统一迁至 assets + entity_attachments 表，不再保留 imagesJson） */
@Entity(
    tableName = "questions",
    indices = [
        Index("bankId"),
        Index(value = ["bankId", "orderInBank"]),
        Index(value = ["uuid"], unique = true)
    ]
)
data class Question(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val bankId: Long,
    val orderInBank: Int,
    val chapter: String? = null,
    val type: QuestionType,
    val subtype: String? = null,
    val stem: String,
    val sharedStem: String? = null,
    val sharedOptionsJson: String? = null,
    val sourcePage: Int? = null,
    val optionsJson: String? = null,
    val answer: String? = null,
    val originalAnswer: String? = null,
    val aiAnswer: String? = null,
    val answerVerified: Boolean = false,
    val deepSolved: Boolean = false,
    val minimalSolved: Boolean = false,
    val analysis: String? = null,
    val aiGenerated: Boolean = false,
    val confidence: Int? = null,
    val agreement: String? = null,
    val dissentJson: String? = null,
    val askChatJson: String? = null,
    val notesJson: String? = null,
    val knowledgeNodeIdsJson: String? = null,
    val knowledgeTagsJson: String? = null,
    @Embedded val sync: SyncMeta = newSyncMeta()
) {
    val uuid: String get() = sync.uuid
    val createdAt: Long get() = sync.createdAt
    val updatedAt: Long get() = sync.updatedAt
}

/** 各模式学习进度 */
@Entity(tableName = "study_progress", primaryKeys = ["bankId", "mode"])
data class StudyProgress(
    val bankId: Long,
    val mode: StudyMode,
    val currentIndex: Int = 0,
    val randomOrderJson: String? = null,
    val randomCursor: Int = 0,
    val filterJson: String? = null,
    val updatedAt: Long = System.currentTimeMillis(),
    val roundId: String? = null,
    val lockedQuestionIdsJson: String? = null
)

/** 作答记录 */
@Entity(
    tableName = "attempt_records",
    indices = [Index("bankId"), Index("questionId"), Index("answeredAt"), Index("runId")]
)
data class AttemptRecord(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val bankId: Long,
    val questionId: Long,
    val mode: StudyMode,
    val userAnswer: String,
    val correct: Boolean,
    val selfRated: Boolean = false,
    val runId: String? = null,
    val durationMs: Long? = null,
    val answeredAt: Long = System.currentTimeMillis(),
    val correctKnown: Boolean = true
)

/** 错题本 */
@Entity(
    tableName = "wrong_records",
    primaryKeys = ["questionId"],
    indices = [Index(value = ["uuid"], unique = true)]
)
data class WrongRecord(
    val questionId: Long,
    val bankId: Long,
    val wrongCount: Int = 1,
    val lastWrongAt: Long = System.currentTimeMillis(),
    val mastered: Boolean = false,
    val flagged: Boolean = false,
    val rebrushFailed: Boolean = false,
    @Embedded val sync: SyncMeta = newSyncMeta()
)

/** 收藏 */
@Entity(
    tableName = "favorites",
    primaryKeys = ["questionId"],
    indices = [Index(value = ["uuid"], unique = true)]
)
data class FavoriteRecord(
    val questionId: Long,
    val bankId: Long,
    @Embedded val sync: SyncMeta = newSyncMeta()
) {
    val createdAt: Long get() = sync.createdAt
}

/** 斩题 */
@Entity(
    tableName = "kill_records",
    primaryKeys = ["questionId"],
    indices = [Index(value = ["uuid"], unique = true)]
)
data class KillRecord(
    val questionId: Long,
    val bankId: Long,
    val killedAt: Long = System.currentTimeMillis(),
    @Embedded val sync: SyncMeta = newSyncMeta()
)

/** 后台 AI 生成任务 */
@Entity(tableName = "generate_jobs")
data class GenerateJob(
    @PrimaryKey val bankId: Long,
    val stage: String = "RUNNING",
    val forceAll: Boolean = false,
    val total: Int = 0,
    val done: Int = 0,
    val ok: Int = 0,
    val fail: Int = 0,
    val message: String? = null,
    val cacheHitTokens: Long = 0,
    val cacheMissTokens: Long = 0,
    val outputTokens: Long = 0,
    val errorMessage: String? = null,
    val updatedAt: Long = System.currentTimeMillis()
)

/** 大模型提供方 */
@Entity(tableName = "llm_providers")
data class LlmProvider(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val baseUrl: String,
    val apiKey: String,
    val model: String,
    val enabled: Boolean = true,
    val isPrimary: Boolean = false,
    val temperature: Float = 0.2f,
    val openCodeHeaderEnabled: Boolean = false,
    val openCodeUserAgent: String? = null,
    val createdAt: Long = System.currentTimeMillis()
) {
    fun toConfig(): LlmProviderConfig = LlmProviderConfig(
        id = id,
        name = name,
        baseUrl = baseUrl,
        apiKey = apiKey,
        model = model,
        enabled = enabled,
        isPrimary = isPrimary,
        temperature = temperature,
        openCodeHeaderEnabled = openCodeHeaderEnabled,
        openCodeUserAgent = openCodeUserAgent
    )
}

/** 后台导入/解析任务 */
@Entity(tableName = "import_jobs")
data class ImportJob(
    @PrimaryKey val id: String,
    val bankName: String,
    val sourceName: String,
    val targetBankId: Long? = null,
    val stage: String = "INGEST",
    val totalUnits: Int = 0,
    val doneUnits: Int = 0,
    val message: String? = null,
    val rawTextPath: String? = null,
    val parsedPath: String? = null,
    val parsedCount: Int = 0,
    val cacheHitTokens: Long = 0,
    val cacheMissTokens: Long = 0,
    val outputTokens: Long = 0,
    val streamTail: String? = null,
    val errorMessage: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
    val parseReportJson: String? = null
)

/** 账户余额快照 */
@Entity(
    tableName = "balance_snapshots",
    indices = [Index(value = ["providerId", "sampledAt"])]
)
data class BalanceSnapshot(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val providerId: Long,
    val amount: Double,
    val currency: String = "CNY",
    val sampledAt: Long = System.currentTimeMillis()
)

/** 每次 AI 请求的本地账本 */
@Entity(
    tableName = "ai_usage_records",
    indices = [Index(value = ["providerId", "createdAt"]), Index("taskId")]
)
data class AiUsageRecord(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val callId: String,
    val taskId: String,
    val providerId: Long,
    val providerName: String,
    val model: String,
    val category: String,
    val cacheHitTokens: Long = 0,
    val cacheMissTokens: Long = 0,
    val outputTokens: Long = 0,
    val createdAt: Long = System.currentTimeMillis()
)

/** 每日刷题停留时长 */
@Entity(tableName = "study_daily_durations")
data class StudyDailyDuration(
    @PrimaryKey val dayKey: String,
    val durationMs: Long = 0L,
    val updatedAt: Long = System.currentTimeMillis()
)

/** 知识库主表 */
@Entity(
    tableName = "knowledge_bases",
    indices = [Index("sourceBankId"), Index("updatedAt"), Index(value = ["uuid"], unique = true)]
)
data class KnowledgeBase(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val description: String = "",
    val sourceBankId: Long? = null,
    val sourceFileName: String? = null,
    val styleKey: String = "EXAM_CRAM",
    val customStylePrompt: String? = null,
    val nodeCount: Int = 0,
    val status: String = "READY",
    val buildProgress: Int = 0,
    val buildTotal: Int = 0,
    val buildMessage: String? = null,
    @Embedded val sync: SyncMeta = newSyncMeta()
) {
    val uuid: String get() = sync.uuid
    val createdAt: Long get() = sync.createdAt
    val updatedAt: Long get() = sync.updatedAt
}

/** 知识库树状节点 */
@Entity(
    tableName = "knowledge_nodes",
    indices = [Index("kbId"), Index(value = ["kbId", "parentId", "orderIndex"]), Index(value = ["uuid"], unique = true)]
)
data class KnowledgeNode(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val kbId: Long,
    val parentId: Long? = null,
    val orderIndex: Int = 0,
    val title: String,
    val summary: String? = null,
    val contentMarkdown: String = "",
    val keywordsJson: String? = null,
    val sourceQuestionIdsJson: String? = null,
    val masteryCorrect: Int = 0,
    val masteryTotal: Int = 0,
    val lastPracticedAt: Long? = null,
    @Embedded val sync: SyncMeta = newSyncMeta()
) {
    val uuid: String get() = sync.uuid
    val createdAt: Long get() = sync.createdAt
    val updatedAt: Long get() = sync.updatedAt
}

/** 知识点概念关联边 */
@Entity(
    tableName = "knowledge_links",
    indices = [Index("kbId"), Index("fromNodeId"), Index("toNodeId"), Index(value = ["uuid"], unique = true)]
)
data class KnowledgeLink(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val kbId: Long,
    val fromNodeId: Long,
    val toNodeId: Long,
    val relationLabel: String = "相关",
    val weight: Float = 1f,
    @Embedded val sync: SyncMeta = newSyncMeta()
)

/** 用户保存的自定义知识库风格模板 */
@Entity(tableName = "knowledge_style_presets")
data class KnowledgeStylePreset(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val prompt: String,
    val createdAt: Long = System.currentTimeMillis()
)

/** AI 定制出题练习会话 */
@Entity(
    tableName = "ai_practice_sessions",
    indices = [Index("kbId"), Index("createdAt")]
)
data class AiPracticeSession(
    @PrimaryKey val id: String,
    val kbId: Long? = null,
    val kbName: String,
    val title: String,
    val mode: String = "INSTANT",
    val difficulty: String = "MEDIUM",
    val configJson: String = "{}",
    val status: String = "GENERATING",
    val totalCount: Int = 0,
    val answeredCount: Int = 0,
    val correctCount: Int = 0,
    val durationMs: Long = 0L,
    val savedBankId: Long? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val completedAt: Long? = null,
    val progressMessage: String? = null,
    val generatedCount: Int = 0,
    val batchDone: Int = 0,
    val batchTotal: Int = 0
)

/** AI 定制出题生成的单道练习题 */
@Entity(
    tableName = "ai_practice_questions",
    indices = [Index("sessionId"), Index(value = ["sessionId", "orderIndex"])]
)
data class AiPracticeQuestion(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val sessionId: String,
    val orderIndex: Int = 0,
    val type: QuestionType,
    val subtype: String? = null,
    val stem: String,
    val optionsJson: String? = null,
    val answer: String,
    val analysis: String = "",
    val difficulty: String = "MEDIUM",
    val knowledgeNodeIdsJson: String? = null,
    val knowledgeTagsJson: String? = null,
    val userAnswer: String? = null,
    val correct: Boolean? = null,
    val durationMs: Long = 0L,
    val answeredAt: Long? = null
)

/* ==================== Next v1 新增 P0 扩展表 ==================== */

/** 通用富媒体物理资产表（替代旧版散落的 imagesJson） */
@Entity(
    tableName = "assets",
    indices = [Index("sha256"), Index("kind")]
)
data class AssetEntity(
    @PrimaryKey val uuid: String,
    val kind: String,
    val mimeType: String,
    val relativePath: String,
    val byteSize: Long,
    val sha256: String,
    val metaJson: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
    val deletedAt: Long? = null,
    val syncRev: Long = 0L
)

/** 通用实体-资产多对多挂载表（题目/错题笔记/知识节点共用） */
@Entity(
    tableName = "entity_attachments",
    indices = [Index("ownerUri"), Index("assetUuid")]
)
data class EntityAttachmentEntity(
    @PrimaryKey val uuid: String,
    val ownerUri: String,
    val assetUuid: String,
    val role: String,
    val sortOrder: Int = 0,
    val caption: String? = null,
    val extraJson: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
    val deletedAt: Long? = null,
    val syncRev: Long = 0L
)

/** 可插拔间隔重复记忆状态表 */
@Entity(
    tableName = "memory_states",
    primaryKeys = ["targetUri", "schedulerId"],
    indices = [Index("dueAt")]
)
data class MemoryStateEntity(
    val targetUri: String,
    val schedulerId: String,
    val stateJson: String,
    val dueAt: Long,
    val stability: Float = 0f,
    val difficulty: Float = 0f,
    val reps: Int = 0,
    val lapses: Int = 0,
    val updatedAt: Long = System.currentTimeMillis(),
    val deletedAt: Long? = null,
    val syncRev: Long = 0L
)

/** 已安装插件与资产包元数据 */
@Entity(tableName = "installed_plugins")
data class InstalledPluginEntity(
    @PrimaryKey val pluginId: String,
    val type: String,
    val name: String,
    val version: String,
    val versionCode: Int,
    val enabled: Boolean = true,
    val trustLevel: String,
    val pinnedPublicKey: String? = null,
    val grantedPermissionsJson: String = "[]",
    val installPath: String,
    val manifestJson: String,
    val installedAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
)

/** 宿主托管的插件隔离 KV 存储 */
@Entity(
    tableName = "plugin_kv",
    primaryKeys = ["pluginId", "key"]
)
data class PluginKvEntity(
    val pluginId: String,
    val key: String,
    val valueJson: String,
    val updatedAt: Long = System.currentTimeMillis(),
    val deletedAt: Long? = null,
    val syncRev: Long = 0L
)

/** 声明式自动化规则表 */
@Entity(
    tableName = "automation_rules",
    indices = [Index("pluginId")]
)
data class AutomationRuleEntity(
    @PrimaryKey val uuid: String,
    val pluginId: String,
    val name: String,
    val enabled: Boolean = true,
    val triggerJson: String,
    val actionJson: String,
    val lastRunAt: Long? = null,
    val lastStatus: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
    val deletedAt: Long? = null,
    val syncRev: Long = 0L
)

/** 跨端增量同步游标表 */
@Entity(tableName = "sync_cursors")
data class SyncCursorEntity(
    @PrimaryKey val providerId: String,
    val remoteCursor: String? = null,
    val lastSyncAt: Long = 0L,
    val lastStatus: String? = null
)
