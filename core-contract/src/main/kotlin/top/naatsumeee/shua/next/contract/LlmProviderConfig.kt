package top.naatsumeee.shua.next.contract

import kotlinx.serialization.Serializable

/**
 * 纯 Kotlin 模型提供方配置（供 :core-llm 与 :core-data 解耦共享，不暴露给第三方插件）。
 */
@Serializable
data class LlmProviderConfig(
    val id: Long = 0,
    val name: String,
    val baseUrl: String,
    val apiKey: String,
    val model: String,
    val enabled: Boolean = true,
    val isPrimary: Boolean = false,
    val temperature: Float = 0.2f,
    val openCodeHeaderEnabled: Boolean = false,
    val openCodeUserAgent: String? = null
)
