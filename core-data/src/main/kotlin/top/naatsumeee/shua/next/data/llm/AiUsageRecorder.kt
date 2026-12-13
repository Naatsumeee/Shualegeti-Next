package top.naatsumeee.shua.next.data.llm

import top.naatsumeee.shua.next.data.db.AiUsageDao
import top.naatsumeee.shua.next.data.db.AiUsageRecord
import top.naatsumeee.shua.next.contract.LlmProviderConfig
import top.naatsumeee.shua.next.llm.AiUsageContext
import top.naatsumeee.shua.next.llm.ChatUsage
import java.util.UUID

class AiUsageRecorder(private val dao: AiUsageDao) {
    suspend fun record(provider: LlmProviderConfig, context: AiUsageContext, usage: ChatUsage) {
        val hit = usage.normalizedCacheHit().toLong()
        val miss = if (usage.cacheMissTokens > 0) usage.cacheMissTokens.toLong()
        else (usage.promptTokens - hit).coerceAtLeast(0).toLong()
        dao.insert(
            AiUsageRecord(
                callId = UUID.randomUUID().toString(),
                taskId = context.taskId,
                providerId = provider.id,
                providerName = provider.name,
                model = provider.model,
                category = context.categoryLabel,
                cacheHitTokens = hit,
                cacheMissTokens = miss,
                outputTokens = usage.completionTokens.toLong()
            )
        )
    }
}
