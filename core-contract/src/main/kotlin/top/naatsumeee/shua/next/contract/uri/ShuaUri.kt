package top.naatsumeee.shua.next.contract.uri

import kotlinx.serialization.Serializable
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

/**
 * 统一内部寻址协议：shua://<kind>/<id>[/<subPath>][?key=value]
 */
@Serializable
data class ShuaUri(
    val kind: String,
    val id: String,
    val subPath: String? = null,
    val query: Map<String, String> = emptyMap()
) {
    init {
        require(kind.isNotBlank()) { "ShuaUri kind must not be blank" }
        require(id.isNotBlank()) { "ShuaUri id must not be blank" }
    }

    override fun toString(): String = buildString {
        append(SCHEME).append("://").append(kind).append('/').append(id)
        if (!subPath.isNullOrBlank()) {
            append('/').append(subPath.trimStart('/'))
        }
        if (query.isNotEmpty()) {
            append('?')
            append(query.entries.joinToString("&") { (k, v) ->
                "${encode(k)}=${encode(v)}"
            })
        }
    }

    companion object {
        const val SCHEME = "shua"

        fun bank(uuid: String) = ShuaUri("bank", uuid)
        fun question(uuid: String) = ShuaUri("question", uuid)
        fun kb(uuid: String) = ShuaUri("kb", uuid)
        fun kbNode(uuid: String) = ShuaUri("kb-node", uuid)
        fun asset(uuid: String) = ShuaUri("asset", uuid)
        fun automation(uuid: String) = ShuaUri("automation", uuid)

        fun studyBank(bankUuid: String, mode: String? = null): ShuaUri =
            ShuaUri("study", "bank", bankUuid, if (mode != null) mapOf("mode" to mode) else emptyMap())

        fun plugin(pluginId: String, path: String = "", query: Map<String, String> = emptyMap()): ShuaUri =
            ShuaUri("plugin", pluginId, path.trimStart('/').ifBlank { null }, query)

        fun parse(raw: String): ShuaUri? {
            val trimmed = raw.trim()
            if (!trimmed.startsWith("$SCHEME://")) return null
            val rest = trimmed.removePrefix("$SCHEME://")
            val qIdx = rest.indexOf('?')
            val pathPart = if (qIdx >= 0) rest.substring(0, qIdx) else rest
            val queryPart = if (qIdx >= 0) rest.substring(qIdx + 1) else ""

            val segments = pathPart.split('/').filter { it.isNotEmpty() }
            if (segments.size < 2) return null
            val kind = segments[0]
            val id = segments[1]
            val subPath = if (segments.size > 2) segments.drop(2).joinToString("/") else null

            val query = if (queryPart.isBlank()) {
                emptyMap()
            } else {
                queryPart.split('&')
                    .filter { it.isNotEmpty() }
                    .associate { pair ->
                        val eq = pair.indexOf('=')
                        if (eq < 0) decode(pair) to ""
                        else decode(pair.substring(0, eq)) to decode(pair.substring(eq + 1))
                    }
            }
            return ShuaUri(kind = kind, id = id, subPath = subPath, query = query)
        }

        private fun encode(s: String): String = URLEncoder.encode(s, StandardCharsets.UTF_8.name())
        private fun decode(s: String): String = URLDecoder.decode(s, StandardCharsets.UTF_8.name())
    }
}
