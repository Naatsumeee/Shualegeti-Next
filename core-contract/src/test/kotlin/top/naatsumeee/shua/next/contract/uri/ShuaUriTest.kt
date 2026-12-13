package top.naatsumeee.shua.next.contract.uri

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class ShuaUriTest {
    @Test
    fun roundTripWithSubPathAndQuery() {
        val uri = ShuaUri.plugin(
            pluginId = "top.naatsumeee.mindmap",
            path = "/from-question",
            query = mapOf("owner" to "shua://question/0193f8a1", "mode" to "edit")
        )
        val raw = uri.toString()
        val parsed = ShuaUri.parse(raw)
        assertNotNull(parsed)
        assertEquals("plugin", parsed.kind)
        assertEquals("top.naatsumeee.mindmap", parsed.id)
        assertEquals("from-question", parsed.subPath)
        assertEquals("shua://question/0193f8a1", parsed.query["owner"])
        assertEquals("edit", parsed.query["mode"])
    }

    @Test
    fun rejectsInvalidSchemeOrMissingId() {
        assertNull(ShuaUri.parse("https://example.com/bank/1"))
        assertNull(ShuaUri.parse("shua://bank"))
        assertNull(ShuaUri.parse(""))
    }
}
