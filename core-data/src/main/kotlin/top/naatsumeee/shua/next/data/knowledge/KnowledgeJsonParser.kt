package top.naatsumeee.shua.next.data.knowledge

import top.naatsumeee.shua.next.data.model.JsonCodec
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

/** 容错解析大模型返回的知识点树与关联边 JSON */
object KnowledgeJsonParser {

    data class NodeDraft(
        val tempId: String,
        val parentTempId: String?,
        val title: String,
        val summary: String?,
        val contentMarkdown: String,
        val keywords: List<String>,
        val sourceQuestionIds: List<Long>
    )

    data class LinkDraft(
        val fromTempId: String,
        val toTempId: String,
        val relationLabel: String,
        val weight: Float = 1f
    )

    data class ParsedKnowledgeBatch(
        val nodes: List<NodeDraft>,
        val links: List<LinkDraft>
    )

    @Serializable
    data class CrossLinkDraft(
        val fromNodeId: Long,
        val toNodeId: Long,
        val relationLabel: String = "相关",
        val weight: Float = 1f
    )

    /** 从响应文本中提取最外层 JSON 对象或数组文本（自动去除 ```json 围栏） */
    fun extractJsonObjectText(raw: String): String {
        val trimmed = raw.trim()
        val fence = Regex("```(?:json)?\\s*([\\s\\S]*?)```", RegexOption.IGNORE_CASE).find(trimmed)
        val cleaned = (fence?.groupValues?.get(1) ?: trimmed)
            .removePrefix("```json")
            .removePrefix("```JSON")
            .removePrefix("```")
            .removeSuffix("```")
            .trim()
        val startObj = cleaned.indexOf('{')
        val startArr = cleaned.indexOf('[')
        val start = when {
            startObj >= 0 && (startArr < 0 || startObj < startArr) -> startObj
            startArr >= 0 -> startArr
            else -> -1
        }
        val end = maxOf(cleaned.lastIndexOf('}'), cleaned.lastIndexOf(']'))
        return if (start >= 0 && end > start) cleaned.substring(start, end + 1) else cleaned
    }

    /**
     * 修复大模型常见 JSON 格式瑕疵：
     * 1) 字符串内未转义的 LaTeX 反斜杠（如 `\alpha`、`\frac`、`\text`、`\sqrt`、`\sum`、`\{`）；
     * 2) 字符串内裸换行/制表符；
     * 3) 对象或数组末尾多余逗号。
     */
    internal fun repairJsonText(text: String): String {
        val sb = StringBuilder(text.length + 64)
        var inStr = false
        var i = 0
        val len = text.length
        val latexWordAfterEsc = setOf("frac", "text", "times", "theta", "to", "rightarrow", "rho", "beta", "binom", "nabla", "neq", "nu", "bar", "bf", "big")
        while (i < len) {
            val ch = text[i]
            if (!inStr) {
                if (ch == '"') {
                    inStr = true
                    sb.append(ch)
                } else if (ch == ',') {
                    // Skip trailing comma before } or ]
                    var j = i + 1
                    while (j < len && text[j].isWhitespace()) j++
                    if (j < len && (text[j] == '}' || text[j] == ']')) {
                        // drop trailing comma
                    } else {
                        sb.append(ch)
                    }
                } else {
                    sb.append(ch)
                }
                i++
            } else {
                when (ch) {
                    '"' -> {
                        inStr = false
                        sb.append(ch)
                        i++
                    }
                    '\n' -> { sb.append("\\n"); i++ }
                    '\r' -> { sb.append("\\r"); i++ }
                    '\t' -> { sb.append("\\t"); i++ }
                    '\\' -> {
                        if (i + 1 >= len) {
                            sb.append("\\\\")
                            i++
                        } else {
                            val next = text[i + 1]
                            val isUnicode = next == 'u' && i + 5 < len &&
                                (2..5).all { k -> text[i + k].lowercaseChar() in '0'..'9' || text[i + k].lowercaseChar() in 'a'..'f' }
                            val isBasicValid = next in charArrayOf('"', '\\', '/', 'b', 'f', 'n', 'r', 't')
                            var isLatexConflict = false
                            if (next in charArrayOf('f', 't', 'r', 'b', 'n')) {
                                val word = StringBuilder().apply {
                                    var k = i + 1
                                    while (k < len && text[k] in 'a'..'z') {
                                        append(text[k])
                                        k++
                                    }
                                }.toString()
                                if (word in latexWordAfterEsc) isLatexConflict = true
                            }
                            if ((isBasicValid && !isLatexConflict) || isUnicode) {
                                sb.append('\\').append(next)
                                i += 2
                            } else {
                                sb.append("\\\\")
                                i++
                            }
                        }
                    }
                    else -> {
                        if (ch.code < 0x20) sb.append(' ') else sb.append(ch)
                        i++
                    }
                }
            }
        }
        return sb.toString()
    }

    /** 截断 JSON 抢救：从未闭合的 `"nodes": [...]` 中逐个提取完整 `{...}` 节点对象 */
    private fun salvageTruncatedNodes(text: String): List<JsonObject> {
        val nodesKeyIdx = text.indexOf("\"nodes\"")
        val arrStart = if (nodesKeyIdx >= 0) text.indexOf('[', nodesKeyIdx) else text.indexOf('[')
        if (arrStart < 0) return emptyList()
        val out = mutableListOf<JsonObject>()
        var inStr = false
        var escaped = false
        var depth = 0
        var objStart = -1
        for (i in (arrStart + 1) until text.length) {
            val ch = text[i]
            if (inStr) {
                if (escaped) escaped = false
                else if (ch == '\\') escaped = true
                else if (ch == '"') inStr = false
                continue
            }
            when (ch) {
                '"' -> inStr = true
                '{' -> {
                    if (depth == 0) objStart = i
                    depth++
                }
                '}' -> {
                    if (depth > 0) {
                        depth--
                        if (depth == 0 && objStart >= 0) {
                            val slice = text.substring(objStart, i + 1)
                            runCatching { JsonCodec.json.parseToJsonElement(slice).jsonObject }.getOrNull()?.let {
                                out += it
                            }
                            objStart = -1
                        }
                    }
                }
                ']' -> if (depth == 0) break
            }
        }
        return out
    }

    fun parseBatch(raw: String): ParsedKnowledgeBatch {
        val text = extractJsonObjectText(raw)
        val parsedRoot: JsonElement? = runCatching { JsonCodec.json.parseToJsonElement(text) }.getOrNull()
            ?: runCatching { JsonCodec.json.parseToJsonElement(repairJsonText(text)) }.getOrNull()

        val rawNodeObjs: List<JsonObject>
        val rawLinksArr: JsonArray
        if (parsedRoot is JsonObject) {
            rawNodeObjs = parsedRoot["nodes"]?.jsonArray?.mapNotNull { runCatching { it.jsonObject }.getOrNull() }.orEmpty()
            rawLinksArr = parsedRoot["links"]?.jsonArray ?: JsonArray(emptyList())
        } else if (parsedRoot is JsonArray) {
            rawNodeObjs = parsedRoot.mapNotNull { runCatching { it.jsonObject }.getOrNull() }
            rawLinksArr = JsonArray(emptyList())
        } else {
            val repaired = repairJsonText(text)
            rawNodeObjs = salvageTruncatedNodes(repaired).ifEmpty { salvageTruncatedNodes(text) }
            rawLinksArr = JsonArray(emptyList())
        }

        val seenIds = linkedSetOf<String>()
        val preliminary = mutableListOf<NodeDraft>()

        rawNodeObjs.forEachIndexed { idx, obj ->
            val title = obj.str("title").orEmpty().trim()
            val content = obj.str("contentMarkdown")
                ?: obj.str("content")
                ?: obj.str("markdown")
                ?: obj.str("summary")
                ?: ""
            if (title.isBlank() && content.isBlank()) return@forEachIndexed

            var tempId = obj.str("tempId")?.trim().takeUnless { it.isNullOrBlank() } ?: "n_$idx"
            if (!seenIds.add(tempId)) {
                tempId = "${tempId}_$idx"
                seenIds.add(tempId)
            }
            val parentTempId = obj.str("parentTempId")?.trim()?.takeIf { it.isNotEmpty() && it != tempId }
            val resolvedTitle = title.ifBlank { content.lineSequence().firstOrNull()?.take(24) ?: "知识点 ${idx + 1}" }
            val summary = obj.str("summary")?.trim()?.takeIf { it.isNotEmpty() }
                ?: content.replace(Regex("[#*`>\\n]+"), " ").trim().take(80).takeIf { it.isNotEmpty() }
            val keywords = parseStringList(obj["keywords"])
            val qIds = parseLongList(obj["sourceQuestionIds"])

            preliminary += NodeDraft(
                tempId = tempId,
                parentTempId = parentTempId,
                title = resolvedTitle,
                summary = summary,
                contentMarkdown = content.ifBlank { resolvedTitle },
                keywords = keywords,
                sourceQuestionIds = qIds
            )
        }

        // 校验 parentTempId 存在且无环
        val validIds = preliminary.map { it.tempId }.toSet()
        val byId = preliminary.associateBy { it.tempId }
        val sanitizedNodes = preliminary.map { node ->
            val p = node.parentTempId?.takeIf { it in validIds }
            val safeParent = if (p != null && createsCycle(node.tempId, p, byId)) null else p
            node.copy(parentTempId = safeParent)
        }

        val linkDedup = linkedSetOf<Triple<String, String, String>>()
        val links = rawLinksArr.mapNotNull { el ->
            val obj = runCatching { el.jsonObject }.getOrNull() ?: return@mapNotNull null
            val from = obj.str("fromTempId")?.trim() ?: obj.str("from")?.trim() ?: return@mapNotNull null
            val to = obj.str("toTempId")?.trim() ?: obj.str("to")?.trim() ?: return@mapNotNull null
            if (from == to || from !in validIds || to !in validIds) return@mapNotNull null
            val label = (obj.str("relationLabel") ?: obj.str("label") ?: "相关").trim().ifBlank { "相关" }.take(12)
            val key = if (from < to) Triple(from, to, label) else Triple(to, from, label)
            if (!linkDedup.add(key)) return@mapNotNull null
            val weight = (obj["weight"] as? JsonPrimitive)?.floatOrNull?.coerceIn(0.3f, 2f) ?: 1f
            LinkDraft(from, to, label, weight)
        }

        return ParsedKnowledgeBatch(sanitizedNodes, links)
    }

    fun parseCrossLinks(raw: String, validNodeIds: Set<Long>): List<CrossLinkDraft> {
        val text = extractJsonObjectText(raw)
        val root = runCatching { JsonCodec.json.parseToJsonElement(text).jsonObject }.getOrNull() ?: return emptyList()
        val arr = root["links"]?.jsonArray ?: return emptyList()
        val dedup = linkedSetOf<Pair<Long, Long>>()
        return arr.mapNotNull { el ->
            val obj = runCatching { el.jsonObject }.getOrNull() ?: return@mapNotNull null
            val from = obj["fromNodeId"]?.jsonPrimitive?.longOrNull ?: return@mapNotNull null
            val to = obj["toNodeId"]?.jsonPrimitive?.longOrNull ?: return@mapNotNull null
            if (from == to || from !in validNodeIds || to !in validNodeIds) return@mapNotNull null
            val pair = if (from < to) from to to else to to from
            if (!dedup.add(pair)) return@mapNotNull null
            val label = (obj.str("relationLabel") ?: "相关").trim().ifBlank { "相关" }.take(12)
            val weight = (obj["weight"] as? JsonPrimitive)?.floatOrNull?.coerceIn(0.3f, 2f) ?: 1f
            CrossLinkDraft(from, to, label, weight)
        }
    }

    private fun createsCycle(startId: String, candidateParent: String, byId: Map<String, NodeDraft>): Boolean {
        var cur: String? = candidateParent
        val visited = hashSetOf(startId)
        while (cur != null) {
            if (!visited.add(cur)) return true
            cur = byId[cur]?.parentTempId
        }
        return false
    }

    private fun JsonObject.str(key: String): String? =
        (this[key] as? JsonPrimitive)?.contentOrNull

    private fun parseStringList(el: JsonElement?): List<String> {
        val arr = el as? JsonArray ?: return emptyList()
        return arr.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf(String::isNotEmpty) }.distinct()
    }

    private fun parseLongList(el: JsonElement?): List<Long> {
        val arr = el as? JsonArray ?: return emptyList()
        return arr.mapNotNull { item ->
            val p = item as? JsonPrimitive ?: return@mapNotNull null
            p.longOrNull ?: p.intOrNull?.toLong() ?: p.contentOrNull?.trim()?.toLongOrNull()
        }.distinct()
    }
}
