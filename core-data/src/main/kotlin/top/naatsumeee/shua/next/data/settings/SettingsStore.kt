package top.naatsumeee.shua.next.data.settings

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.encodeToString
import top.naatsumeee.shua.next.contract.GraphSettings
import top.naatsumeee.shua.next.contract.ReasoningEffort
import top.naatsumeee.shua.next.contract.plugin.PreferredMirrorSource
import top.naatsumeee.shua.next.contract.theme.UiStyle
import top.naatsumeee.shua.next.data.model.JsonCodec

private val Context.dataStore by preferencesDataStore(name = "settings")

/** OCR 引擎选项（Next 底座默认保留轻量 ML Kit，高精度模型后续通过 AssetPack 扩展） */
object OcrEngine {
    const val ML_KIT = "mlkit"
    const val RAPID_OCR = "rapidocr"
}

data class AppSettings(
    val ocrEngine: String = OcrEngine.ML_KIT,
    val rapidOcrConcurrency: Int = 1,
    val speedModeSeconds: Int = 2,
    val sanShengLiuBu: Boolean = false,
    val parseConcurrency: Int = 4,
    val fontScale: Float = 1.0f,
    val uiScale: Float = 1.0f,
    val hapticEnabled: Boolean = true,
    val hapticStrength: Int = 3,
    val hapticDuration: Int = 3,
    val darkMode: Boolean? = null,
    val uiStyle: UiStyle = UiStyle.WARM_PAPER,
    val customParsePrompt: String = "",
    val customAnswerPrompt: String = "",
    val reasoningEffort: ReasoningEffort = ReasoningEffort.LOW,
    val onboarded: Boolean = false,
    val showKnowledgeTab: Boolean = false,
    val showExtensionsTab: Boolean = true,
    val graphSettings: GraphSettings = GraphSettings(),
    /** 允许安装第三方来源插件（L3 自签或未签名包），默认关闭 */
    val allowThirdPartyPlugins: Boolean = false,
    /** 更新与扩展首选下载源（Gitee / GitHub），不可用时自动切换另一源 */
    val updateSource: PreferredMirrorSource = PreferredMirrorSource.GITEE
)

class SettingsStore(private val context: Context) {
    private object Keys {
        val OCR_ENGINE = stringPreferencesKey("ocr_engine")
        val RAPID_OCR_CONCURRENCY = intPreferencesKey("rapid_ocr_concurrency")
        val SPEED_SECONDS = intPreferencesKey("speed_seconds")
        val SAN_SHENG = booleanPreferencesKey("san_sheng_liu_bu")
        val PARSE_CONCURRENCY = intPreferencesKey("parse_concurrency")
        val FONT_SCALE = floatPreferencesKey("font_scale")
        val UI_SCALE = floatPreferencesKey("ui_scale")
        val HAPTIC_ENABLED = booleanPreferencesKey("haptic_enabled")
        val HAPTIC_STRENGTH = intPreferencesKey("haptic_strength_v2")
        val HAPTIC_DURATION = intPreferencesKey("haptic_duration_v2")
        val DARK_MODE = stringPreferencesKey("dark_mode")
        val UI_STYLE = stringPreferencesKey("ui_style")
        val CUSTOM_PARSE_PROMPT = stringPreferencesKey("custom_parse_prompt")
        val CUSTOM_ANSWER_PROMPT = stringPreferencesKey("custom_answer_prompt")
        val REASONING_EFFORT = stringPreferencesKey("reasoning_effort")
        val ONBOARDED = booleanPreferencesKey("onboarded")
        val SHOW_KNOWLEDGE_TAB = booleanPreferencesKey("show_knowledge_tab")
        val SHOW_EXTENSIONS_TAB = booleanPreferencesKey("show_extensions_tab")
        val GRAPH_SETTINGS = stringPreferencesKey("graph_settings")
        val ALLOW_THIRD_PARTY_PLUGINS = booleanPreferencesKey("allow_third_party_plugins")
        val UPDATE_SOURCE = stringPreferencesKey("update_source")
    }

    val settings: Flow<AppSettings> = context.dataStore.data.map { p ->
        AppSettings(
            ocrEngine = p[Keys.OCR_ENGINE] ?: OcrEngine.ML_KIT,
            rapidOcrConcurrency = (p[Keys.RAPID_OCR_CONCURRENCY] ?: 1).coerceIn(1, 4),
            speedModeSeconds = (p[Keys.SPEED_SECONDS] ?: 2).coerceIn(1, 10),
            sanShengLiuBu = p[Keys.SAN_SHENG] ?: false,
            parseConcurrency = (p[Keys.PARSE_CONCURRENCY] ?: 4).coerceIn(1, 8),
            fontScale = (p[Keys.FONT_SCALE] ?: 1.0f).coerceIn(0.8f, 1.5f),
            uiScale = (p[Keys.UI_SCALE] ?: 1.0f).coerceIn(0.8f, 1.25f),
            hapticEnabled = p[Keys.HAPTIC_ENABLED] ?: true,
            hapticStrength = (p[Keys.HAPTIC_STRENGTH] ?: 3).coerceIn(1, 5),
            hapticDuration = (p[Keys.HAPTIC_DURATION] ?: 3).coerceIn(1, 5),
            darkMode = when (p[Keys.DARK_MODE]) {
                "on" -> true
                "off" -> false
                else -> null
            },
            uiStyle = UiStyle.fromId(p[Keys.UI_STYLE]),
            customParsePrompt = p[Keys.CUSTOM_PARSE_PROMPT] ?: "",
            customAnswerPrompt = p[Keys.CUSTOM_ANSWER_PROMPT] ?: "",
            reasoningEffort = ReasoningEffort.fromName(p[Keys.REASONING_EFFORT]),
            onboarded = p[Keys.ONBOARDED] ?: false,
            showKnowledgeTab = p[Keys.SHOW_KNOWLEDGE_TAB] ?: false,
            showExtensionsTab = p[Keys.SHOW_EXTENSIONS_TAB] ?: true,
            graphSettings = p[Keys.GRAPH_SETTINGS]?.let { raw ->
                runCatching { JsonCodec.json.decodeFromString<GraphSettings>(raw).clamped() }.getOrNull()
            } ?: GraphSettings(),
            allowThirdPartyPlugins = p[Keys.ALLOW_THIRD_PARTY_PLUGINS] ?: false,
            updateSource = PreferredMirrorSource.fromId(p[Keys.UPDATE_SOURCE])
        )
    }

    suspend fun setOcrEngine(v: String) = context.dataStore.edit { it[Keys.OCR_ENGINE] = v }
    suspend fun setRapidOcrConcurrency(v: Int) = context.dataStore.edit { it[Keys.RAPID_OCR_CONCURRENCY] = v.coerceIn(1, 4) }
    suspend fun setSpeedSeconds(v: Int) = context.dataStore.edit { it[Keys.SPEED_SECONDS] = v.coerceIn(1, 10) }
    suspend fun setSanShengLiuBu(v: Boolean) = context.dataStore.edit { it[Keys.SAN_SHENG] = v }
    suspend fun setParseConcurrency(v: Int) = context.dataStore.edit { it[Keys.PARSE_CONCURRENCY] = v.coerceIn(1, 8) }
    suspend fun setFontScale(v: Float) = context.dataStore.edit { it[Keys.FONT_SCALE] = v.coerceIn(0.8f, 1.5f) }
    suspend fun setUiScale(v: Float) = context.dataStore.edit { it[Keys.UI_SCALE] = v.coerceIn(0.8f, 1.25f) }
    suspend fun setHapticEnabled(v: Boolean) = context.dataStore.edit { it[Keys.HAPTIC_ENABLED] = v }
    suspend fun setHapticStrength(v: Int) = context.dataStore.edit { it[Keys.HAPTIC_STRENGTH] = v.coerceIn(1, 5) }
    suspend fun setHapticDuration(v: Int) = context.dataStore.edit { it[Keys.HAPTIC_DURATION] = v.coerceIn(1, 5) }
    suspend fun setDarkMode(v: Boolean?) = context.dataStore.edit {
        it[Keys.DARK_MODE] = when (v) {
            true -> "on"
            false -> "off"
            null -> "system"
        }
    }
    suspend fun setUiStyle(v: UiStyle) = context.dataStore.edit { it[Keys.UI_STYLE] = v.id }
    suspend fun setCustomParsePrompt(v: String) = context.dataStore.edit { it[Keys.CUSTOM_PARSE_PROMPT] = v.take(8000) }
    suspend fun setCustomAnswerPrompt(v: String) = context.dataStore.edit { it[Keys.CUSTOM_ANSWER_PROMPT] = v.take(8000) }
    suspend fun setReasoningEffort(v: ReasoningEffort) = context.dataStore.edit { it[Keys.REASONING_EFFORT] = v.name }
    suspend fun setShowKnowledgeTab(v: Boolean) = context.dataStore.edit { it[Keys.SHOW_KNOWLEDGE_TAB] = v }
    suspend fun setShowExtensionsTab(v: Boolean) = context.dataStore.edit { it[Keys.SHOW_EXTENSIONS_TAB] = v }
    suspend fun setGraphSettings(v: GraphSettings) =
        context.dataStore.edit { it[Keys.GRAPH_SETTINGS] = JsonCodec.json.encodeToString(v.clamped()) }
    suspend fun setAllowThirdPartyPlugins(v: Boolean) =
        context.dataStore.edit { it[Keys.ALLOW_THIRD_PARTY_PLUGINS] = v }
    suspend fun setUpdateSource(v: PreferredMirrorSource) =
        context.dataStore.edit { it[Keys.UPDATE_SOURCE] = v.id }
}
