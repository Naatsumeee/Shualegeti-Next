package top.naatsumeee.shua.next.llm

import java.util.UUID

enum class AiUsageCategory {
    IMPORT_PARSE,
    ANSWER_GENERATE,
    ASK_AI,
    DEEP_SOLVE,
    MINIMAL_SOLVE,
    KNOWLEDGE_BUILD,
    AI_PRACTICE_GENERATE,
    CONNECTION_TEST,
    PLUGIN,
    OTHER
}

data class AiUsageContext(
    val category: AiUsageCategory = AiUsageCategory.OTHER,
    val taskId: String = UUID.randomUUID().toString(),
    val customCategoryName: String? = null
) {
    val categoryLabel: String
        get() = customCategoryName?.takeIf { it.isNotBlank() } ?: category.name
}
