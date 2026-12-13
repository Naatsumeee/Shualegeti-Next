package top.naatsumeee.shua.next.contract.sync

import kotlinx.serialization.Serializable
import java.security.SecureRandom
import java.util.UUID

/**
 * 全局同步与软删除元数据。
 * 所有核心业务表从 Next v1 起统一内嵌此结构，为后续多端增量同步铺路。
 */
@Serializable
data class SyncMeta(
    val uuid: String,
    val createdAt: Long,
    val updatedAt: Long,
    val deletedAt: Long? = null,
    val syncRev: Long = 0L,
    val deviceId: String? = null
)

/**
 * RFC 9562 UUIDv7 生成器（48-bit 毫秒时间戳 + 随机位，时间单调有序）。
 */
object UuidV7 {
    private val rng = SecureRandom()

    fun next(timestampMs: Long = System.currentTimeMillis()): String {
        val randomBytes = ByteArray(10)
        rng.nextBytes(randomBytes)

        var msb = (timestampMs and 0xFFFF_FFFF_FFFFL) shl 16
        msb = msb or (0x7L shl 12) // version 7
        val randA = ((randomBytes[0].toInt() and 0x0F) shl 8) or (randomBytes[1].toInt() and 0xFF)
        msb = msb or randA.toLong()

        var lsb = 0L
        for (i in 2 until 10) {
            lsb = (lsb shl 8) or (randomBytes[i].toLong() and 0xFFL)
        }
        lsb = (lsb and 0x3FFF_FFFF_FFFF_FFFFL) or Long.MIN_VALUE // variant 2 (10xx)
        return UUID(msb, lsb).toString()
    }
}
