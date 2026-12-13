package top.naatsumeee.shua.next.contract.theme

import kotlinx.serialization.Serializable

/**
 * 应用视觉风格预设（纯 Kotlin 枚举，供核心 UI 与插件桥接共享）。
 */
@Serializable
enum class UiStyle(
    val id: String,
    val label: String,
    val subtitle: String
) {
    WARM_PAPER("warm_paper", "暖纸赤陶", "羊皮纸 · 液态玻璃"),
    E_INK("e_ink", "极简水墨", "纯白纸墨 · 零阴影线框"),
    SWISS_GRID("swiss_grid", "瑞士包豪斯", "钴蓝朱红 · 几何网格"),
    CLASSIC_CLEAN("classic_clean", "极简原生", "浅灰白卡 · 经典蓝"),
    OXFORD_STUDY("oxford_study", "复古书房", "学院墨绿 · 暖金衬线"),
    NORDIC_SLATE("nordic_slate", "北欧极夜", "冷调蓝灰 · 冰晶玻璃");

    companion object {
        fun fromId(id: String?): UiStyle = entries.firstOrNull { it.id == id } ?: WARM_PAPER
    }
}

/**
 * 注入给 WebView 微应用与 PC 伴侣端的主题 CSS 变量契约。
 */
@Serializable
data class ThemeTokensDto(
    val styleId: String,
    val dark: Boolean,
    val background: String,
    val surface: String,
    val surfaceVariant: String,
    val primary: String,
    val onPrimary: String,
    val textPrimary: String,
    val textSecondary: String,
    val border: String,
    val ok: String,
    val danger: String,
    val cardCornerDp: Int,
    val serifTitle: Boolean
)
