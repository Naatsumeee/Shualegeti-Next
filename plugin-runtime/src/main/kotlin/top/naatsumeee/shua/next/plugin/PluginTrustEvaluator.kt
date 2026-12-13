package top.naatsumeee.shua.next.plugin

import top.naatsumeee.shua.next.contract.plugin.PluginManifest
import top.naatsumeee.shua.next.contract.plugin.PluginTrustLevel
import top.naatsumeee.shua.next.data.db.InstalledPluginEntity

data class TrustEvaluationResult(
    val trustLevel: PluginTrustLevel,
    val pinnedPublicKey: String?
)

/**
 * 3 级信任模型 + TOFU 首次信任锁定 + 官方命名空间保护。
 */
object PluginTrustEvaluator {
    private const val OFFICIAL_NAMESPACE_PREFIX = "top.naatsumeee."

    fun evaluate(
        manifest: PluginManifest,
        manifestShaBytes: ByteArray,
        signatureBase64: String?,
        existingInstall: InstalledPluginEntity?,
        allowThirdParty: Boolean,
        revokedPluginIds: Set<String> = emptySet(),
        fromOfficialIndex: Boolean = false
    ): TrustEvaluationResult {
        if (manifest.id in revokedPluginIds) {
            throw SecurityException("插件 ${manifest.id} 已被安全吊销，禁止安装")
        }

        val sig = signatureBase64?.trim()?.takeIf { it.isNotEmpty() }
        val officialValid = sig != null && Ed25519Verifier.verifyOfficial(manifestShaBytes, sig)
        if (officialValid) {
            val level = if (manifest.id.startsWith(OFFICIAL_NAMESPACE_PREFIX) || !fromOfficialIndex) {
                PluginTrustLevel.OFFICIAL
            } else {
                PluginTrustLevel.COMMUNITY_VERIFIED
            }
            return TrustEvaluationResult(level, Ed25519Verifier.OFFICIAL_PUBLIC_KEY_BASE64)
        }

        if (manifest.id.startsWith(OFFICIAL_NAMESPACE_PREFIX)) {
            throw SecurityException("保留命名空间 ${OFFICIAL_NAMESPACE_PREFIX}* 必须通过官方 Ed25519 签名校验")
        }

        if (!allowThirdParty) {
            throw SecurityException("当前未开启「允许安装第三方来源插件」，请先在设置页开启")
        }

        val authorPub = manifest.authorPublicKey?.trim()?.takeIf { it.isNotEmpty() }
        if (sig != null && authorPub != null) {
            if (!Ed25519Verifier.verify(authorPub, manifestShaBytes, sig)) {
                throw SecurityException("第三方插件 Ed25519 自签名校验失败，包可能被篡改")
            }
            val prevKey = existingInstall?.pinnedPublicKey
            if (prevKey != null && prevKey != authorPub) {
                throw SecurityException("TOFU 公钥冲突：已安装版本的公钥与新包不一致，拒绝覆盖升级")
            }
            return TrustEvaluationResult(PluginTrustLevel.THIRD_PARTY_SIGNED, authorPub)
        }

        if (existingInstall?.pinnedPublicKey != null) {
            throw SecurityException("已锁定签名公钥的插件不允许降级为未签名包")
        }
        return TrustEvaluationResult(PluginTrustLevel.THIRD_PARTY_UNSIGNED, null)
    }
}
