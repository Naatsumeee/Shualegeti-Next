package top.naatsumeee.shua.next.contract

import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.Serializable
import top.naatsumeee.shua.next.contract.uri.ShuaUri

/* ==================== Shared Value Objects ==================== */

@Serializable
enum class ReasoningEffort(val apiValue: String, val label: String) {
    NONE("none", "Off"),
    LOW("low", "Low"),
    HIGH("high", "High"),
    MAX("max", "Max");

    companion object {
        fun fromName(raw: String?): ReasoningEffort =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: LOW
    }
}

@Serializable
data class GraphSettings(
    val showArrows: Boolean = false,
    val textAlpha: Float = 1.0f,
    val nodeScale: Float = 1.0f,
    val linkThickness: Float = 1.55f,
    val centerForce: Float = 0.52f,
    val repelForce: Float = 10.0f,
    val linkForce: Float = 1.0f,
    val linkDistance: Float = 250f
) {
    fun clamped(): GraphSettings = copy(
        textAlpha = textAlpha.coerceIn(0f, 1f),
        nodeScale = nodeScale.coerceIn(0.5f, 2.2f),
        linkThickness = linkThickness.coerceIn(0.5f, 3.0f),
        centerForce = centerForce.coerceIn(0f, 1.0f),
        repelForce = repelForce.coerceIn(1f, 20f),
        linkForce = linkForce.coerceIn(0.1f, 2.0f),
        linkDistance = linkDistance.coerceIn(80f, 500f)
    )
}

/* ==================== 1. AiGateway ==================== */

@Serializable
enum class AiTaskRole {
    TEXT_DEFAULT,
    DEEP_REASONING,
    VISION,
    AUDIO_STT,
    AUDIO_TTS,
    EMBEDDING
}

@Serializable
data class AiMessage(
    val role: String,
    val content: String,
    val imageAssetUris: List<String> = emptyList()
)

@Serializable
data class AiUsage(
    val cacheHitTokens: Long = 0,
    val cacheMissTokens: Long = 0,
    val outputTokens: Long = 0
)

sealed interface AiStreamChunk {
    data class Delta(val text: String) : AiStreamChunk
    data class Completed(val fullText: String, val usage: AiUsage) : AiStreamChunk
    data class Failed(val code: Int, val message: String) : AiStreamChunk
}

interface AiGateway {
    fun streamChat(
        callerId: String,
        role: AiTaskRole,
        messages: List<AiMessage>,
        maxTokens: Int = 2048,
        temperature: Float? = null,
        jsonMode: Boolean = false
    ): Flow<AiStreamChunk>

    suspend fun embed(callerId: String, texts: List<String>): Result<List<FloatArray>>
}

/* ==================== 2. 4-Stage Document Pipeline & Export ==================== */

@Serializable
data class RawPageRef(
    val pageIndex: Int,
    val sourcePath: String,
    val mimeType: String
)

@Serializable
data class ExtractedPageContent(
    val pageIndex: Int,
    val text: String,
    val blocksJson: String? = null
)

@Serializable
data class StructuredQuestionDto(
    val type: String,
    val stem: String,
    val optionsJson: String? = null,
    val answer: String? = null,
    val analysis: String? = null,
    val chapter: String? = null
)

interface SourceAdapter {
    val id: String
    fun supports(mimeType: String?, fileName: String?): Boolean
    suspend fun openPages(sourcePath: String): List<RawPageRef>
}

interface PagePreprocessor {
    val id: String
    suspend fun process(imagePath: String, options: Map<String, String>): String
}

interface ContentExtractor {
    val id: String
    val requiredCapability: String?
    suspend fun extract(page: RawPageRef): ExtractedPageContent
}

interface QuestionStructurer {
    val id: String
    suspend fun structure(
        pages: List<ExtractedPageContent>,
        options: Map<String, String>
    ): List<StructuredQuestionDto>
}

interface ExportProvider {
    val formatId: String
    val displayName: String
    suspend fun export(
        scopeUri: ShuaUri,
        targetPath: String,
        options: Map<String, String>
    ): Result<Unit>
}

/* ==================== 3. AssetPackManager & LocalModelRuntime ==================== */

@Serializable
data class InstalledPackInfo(
    val id: String,
    val version: String,
    val versionCode: Int,
    val provides: List<String>,
    val installDir: String,
    val verified: Boolean,
    val name: String = id,
    val enabled: Boolean = true,
    val sizeBytes: Long = 0L,
    val description: String = ""
)

@Serializable
data class PackDownloadProgress(
    val packId: String,
    val bytesRead: Long,
    val totalBytes: Long,
    val stage: String // DOWNLOADING / VERIFYING / EXTRACTING / DONE / FAILED
)

interface AssetPackManager {
    fun observeInstalledPacks(): Flow<List<InstalledPackInfo>>
    suspend fun isCapabilityReady(capability: String): Boolean
    suspend fun resolveModelFile(packId: String, relativePath: String): String?
    fun installPack(
        packUrl: String,
        expectedSha256: String,
        expectedSignature: String? = null,
        description: String? = null
    ): Flow<PackDownloadProgress>
    suspend fun setPackEnabled(packId: String, enabled: Boolean): Result<Unit>
    suspend fun uninstallPack(packId: String): Result<Unit>
}

interface LocalModelRuntime {
    suspend fun infer(
        packId: String,
        modelName: String,
        input: ByteArray,
        params: Map<String, String>
    ): Result<ByteArray>
}

/* ==================== 4. DomainEventBus & ReviewScheduler ==================== */

@Serializable
sealed interface DomainEvent {
    val timestamp: Long

    @Serializable
    data class BankImported(
        val bankUri: String,
        val questionCount: Int,
        override val timestamp: Long
    ) : DomainEvent

    @Serializable
    data class QuestionAnswered(
        val questionUri: String,
        val bankUri: String,
        val correct: Boolean,
        val correctKnown: Boolean,
        val mode: String,
        override val timestamp: Long
    ) : DomainEvent

    @Serializable
    data class WrongStateChanged(
        val questionUri: String,
        val mastered: Boolean,
        val flagged: Boolean,
        override val timestamp: Long
    ) : DomainEvent

    @Serializable
    data class StudyRoundFinished(
        val bankUri: String,
        val roundId: String,
        val total: Int,
        val wrongCount: Int,
        override val timestamp: Long
    ) : DomainEvent

    @Serializable
    data class KnowledgeNodeUpdated(
        val nodeUri: String,
        override val timestamp: Long
    ) : DomainEvent

    @Serializable
    data class DailyTick(
        val dayKey: String,
        override val timestamp: Long
    ) : DomainEvent
}

interface DomainEventBus {
    val events: Flow<DomainEvent>
    suspend fun publish(event: DomainEvent)
}

@Serializable
data class MemoryStateDto(
    val targetUri: String,
    val schedulerId: String,
    val stateJson: String,
    val dueAt: Long,
    val stability: Float = 0f,
    val difficulty: Float = 0f,
    val reps: Int = 0,
    val lapses: Int = 0
)

interface ReviewScheduler {
    val schedulerId: String
    suspend fun onReviewed(targetUri: ShuaUri, rating: Int, nowMs: Long): MemoryStateDto
    suspend fun nextDueTargets(scopeUri: ShuaUri, limit: Int, nowMs: Long): List<ShuaUri>
}

/* ==================== 5. UI Slots, Sync, Backup, ScriptEngine, ResourcePack ==================== */

object UiSlots {
    const val DOCK_PIN = "dock.pin"
    const val TOOLBOX_HOME = "toolbox.home"
    const val IMPORT_MENU = "import.menu"
    const val STUDY_TOPBAR = "study.topbar"
    const val STUDY_AFTER_ANALYSIS = "study.after_analysis"
    const val STUDY_CARD_RENDERER = "study.card_renderer"
    const val KNOWLEDGE_NODE_ACTION = "knowledge.node_action"
    const val EDITOR_INSERT_TOOL = "editor.insert_tool"
    const val STATS_DASHBOARD_CARD = "stats.dashboard_card"
}

@Serializable
data class SlotAction(
    val pluginId: String,
    val slot: String,
    val title: String,
    val subtitle: String? = null,
    val iconPath: String? = null,
    val route: String
)

interface UiSlotRegistry {
    fun observeActions(slot: String): Flow<List<SlotAction>>
}

interface BackupContributor {
    suspend fun exportContribution(pluginId: String): ByteArray?
    suspend fun importContribution(pluginId: String, archiveBytes: ByteArray): Result<Unit>
}

@Serializable
data class SyncRecordDto(
    val table: String,
    val uuid: String,
    val payloadJson: String,
    val updatedAt: Long,
    val deletedAt: Long? = null,
    val syncRev: Long = 0L
)

@Serializable
data class SyncPullResult(
    val nextCursor: String,
    val records: List<SyncRecordDto>
)

interface SyncProvider {
    val providerId: String
    suspend fun pullDelta(sinceCursor: String?): Result<SyncPullResult>
    suspend fun pushDelta(records: List<SyncRecordDto>): Result<String>
    suspend fun uploadAsset(sha256: String, localPath: String): Result<Unit>
    suspend fun downloadAsset(sha256: String, targetPath: String): Result<Unit>
}

/**
 * 预留脚本引擎接口（本次不引入 QuickJS 原生 .so，避免 16KB 页对齐与体积空耗）。
 */
interface ScriptEngine {
    val engineId: String
    suspend fun eval(
        pluginId: String,
        script: String,
        contextJson: String,
        timeoutMs: Long = 5000L
    ): Result<String>
}

@Serializable
data class ResourcePackManifest(
    val id: String,
    val kind: String, // "theme" | "sound" | "prompt_bundle"
    val name: String,
    val version: String,
    val payloadJson: String
)
