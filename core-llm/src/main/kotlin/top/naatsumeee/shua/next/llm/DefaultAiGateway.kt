package top.naatsumeee.shua.next.llm

import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.launch
import top.naatsumeee.shua.next.contract.AiGateway
import top.naatsumeee.shua.next.contract.AiMessage
import top.naatsumeee.shua.next.contract.AiStreamChunk
import top.naatsumeee.shua.next.contract.AiTaskRole
import top.naatsumeee.shua.next.contract.AiUsage
import top.naatsumeee.shua.next.contract.LlmProviderConfig
import top.naatsumeee.shua.next.contract.ReasoningEffort
import top.naatsumeee.shua.next.contract.rpc.RpcErrorCodes
import java.util.UUID

/**
 * 宿主统一 AI 网关实现：
 * - 插件通过 callerId = "plugin:<pluginId>" 调用时，自动走宿主配置的可用模型，绝不暴露明文 apiKey；
 * - 统一记入 AiUsageRecord，category 记为 "PLUGIN:<pluginId>"；
 * - 暂未接入的多模态（VISION/AUDIO_STT/AUDIO_TTS/EMBEDDING）明确返回 CAPABILITY_MISSING。
 */
class DefaultAiGateway(
    private val llmClient: LlmClient,
    private val resolveProvider: suspend (AiTaskRole) -> LlmProviderConfig?
) : AiGateway {

    override fun streamChat(
        callerId: String,
        role: AiTaskRole,
        messages: List<AiMessage>,
        maxTokens: Int,
        temperature: Float?,
        jsonMode: Boolean
    ): Flow<AiStreamChunk> = callbackFlow {
        if (role != AiTaskRole.TEXT_DEFAULT && role != AiTaskRole.DEEP_REASONING) {
            trySend(
                AiStreamChunk.Failed(
                    code = RpcErrorCodes.CAPABILITY_MISSING,
                    message = "Current host does not have capability for role $role"
                )
            )
            close()
            return@callbackFlow
        }

        val job = launch {
            val provider = resolveProvider(role)
            if (provider == null) {
                trySend(
                    AiStreamChunk.Failed(
                        code = RpcErrorCodes.AI_NOT_CONFIGURED,
                        message = "尚未配置可用的 AI 模型，请先在设置页添加"
                    )
                )
                close()
                return@launch
            }

            val mappedMessages = messages.map { ChatMessage(role = it.role, content = it.content) }
            val effort = when {
                role == AiTaskRole.DEEP_REASONING -> ReasoningEffort.HIGH
                jsonMode -> ReasoningEffort.NONE
                else -> null
            }
            val categoryName = if (callerId.startsWith("plugin:")) {
                "PLUGIN:${callerId.removePrefix("plugin:")}"
            } else {
                null
            }
            val usageCtx = AiUsageContext(
                category = if (categoryName != null) AiUsageCategory.PLUGIN else AiUsageCategory.ASK_AI,
                taskId = UUID.randomUUID().toString(),
                customCategoryName = categoryName
            )

            runCatching {
                llmClient.chatStreamMessages(
                    provider = provider,
                    messages = mappedMessages,
                    jsonMode = jsonMode,
                    temperature = temperature?.toDouble() ?: provider.temperature.toDouble(),
                    maxTokens = maxTokens,
                    reasoningEffort = effort,
                    usageContext = usageCtx,
                    onDelta = { delta ->
                        if (delta.isNotEmpty()) {
                            trySend(AiStreamChunk.Delta(delta))
                        }
                    }
                )
            }.onSuccess { result ->
                val hit = result.usage.normalizedCacheHit().toLong()
                val miss = if (result.usage.cacheMissTokens > 0) result.usage.cacheMissTokens.toLong()
                else (result.usage.promptTokens - hit).coerceAtLeast(0).toLong()
                trySend(
                    AiStreamChunk.Completed(
                        fullText = result.content,
                        usage = AiUsage(
                            cacheHitTokens = hit,
                            cacheMissTokens = miss,
                            outputTokens = result.usage.completionTokens.toLong()
                        )
                    )
                )
            }.onFailure { err ->
                trySend(
                    AiStreamChunk.Failed(
                        code = RpcErrorCodes.INTERNAL_ERROR,
                        message = err.message ?: "AI request failed"
                    )
                )
            }
            close()
        }

        awaitClose { job.cancel() }
    }

    override suspend fun embed(callerId: String, texts: List<String>): Result<List<FloatArray>> =
        Result.failure(
            IllegalStateException("Embedding capability is not yet configured (${RpcErrorCodes.CAPABILITY_MISSING})")
        )
}
