package top.naatsumeee.shua.next.contract.sync

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class UuidV7Test {
    @Test
    fun generatesValidVersion7AndTimeOrdered() {
        val u1 = UuidV7.next(1_700_000_000_000L)
        val u2 = UuidV7.next(1_700_000_000_010L)
        assertEquals(36, u1.length)
        assertEquals('7', u1[14])
        assertTrue(u1[19] in setOf('8', '9', 'a', 'b'))
        assertTrue(u1 < u2, "UUIDv7 should sort chronologically: $u1 vs $u2")
    }
}
