package top.naatsumeee.shua.next.contract.plugin

import kotlinx.serialization.Serializable

@Serializable
enum class PluginType {
    ASSET_PACK,
    MINIAPP,
    AUTOMATION,
    DISCIPLINE,
    RESOURCE_PACK
}

object OfficialPluginIds {
    const val KNOWLEDGE_STUDIO = "top.naatsumeee.plugin.knowledge-studio"
}

/**
 * 三级信任模型 + 未签名隔离：
 * - OFFICIAL: L1 官方 Ed25519 私钥签名（top.naatsumeee.* 强制要求此级）
 * - COMMUNITY_VERIFIED: L2 社区精选（PR 审核后由官方/社区精选公钥代签）
 * - THIRD_PARTY_SIGNED: L3 第三方开发者自签（TOFU 首次信任锁定 authorPublicKey）
 * - THIRD_PARTY_UNSIGNED: L3 未签名本地包（需开启「允许安装第三方来源插件」并强提示）
 */
@Serializable
enum class PluginTrustLevel {
    OFFICIAL,
    COMMUNITY_VERIFIED,
    THIRD_PARTY_SIGNED,
    THIRD_PARTY_UNSIGNED
}

@Serializable
enum class PermissionScope(val id: String) {
    BANK_READ("bank.read"),
    BANK_WRITE("bank.write"),
    KNOWLEDGE_READ("knowledge.read"),
    KNOWLEDGE_WRITE("knowledge.write"),
    NOTE_WRITE("note.write"),
    ATTACHMENT_WRITE("attachment.write"),
    AI_CHAT("ai.chat"),
    AI_VISION("ai.vision"),
    AI_AUDIO("ai.audio"),
    STORAGE_PRIVATE("storage.private"),
    AUTOMATION_SCHEDULE("automation.schedule"),
    NETWORK_DOMAIN("network.domain");

    companion object {
        fun fromId(id: String): PermissionScope? = entries.firstOrNull { it.id == id }
    }
}

@Serializable
data class ExtensionPoint(
    val slot: String,
    val title: String,
    val subtitle: String? = null,
    val icon: String? = null,
    val route: String
)

@Serializable
data class BackupPolicy(
    val includeKv: Boolean = true,
    val includeFiles: Boolean = true
)

@Serializable
data class PluginManifest(
    val schemaVersion: Int = 1,
    val id: String,
    val name: String,
    val version: String,
    val versionCode: Int = 1,
    val type: PluginType,
    val description: String = "",
    val author: String = "",
    val authorPublicKey: String? = null,
    val minHostApi: Int = 1,
    val capabilitiesRequired: List<String> = emptyList(),
    val permissions: List<String> = emptyList(),
    val networkAllowlist: List<String> = emptyList(),
    val entry: String? = null,
    val extensionPoints: List<ExtensionPoint> = emptyList(),
    val backupPolicy: BackupPolicy = BackupPolicy(),
    val sha256: String? = null
)

@Serializable
data class AssetPackManifest(
    val schemaVersion: Int = 1,
    val id: String,
    val name: String,
    val version: String,
    val versionCode: Int = 1,
    val provides: List<String> = emptyList(),
    val files: List<String> = emptyList(),
    val description: String = "",
    val minHostApi: Int = 1,
    val sha256: String? = null
)

@Serializable
data class PluginIndexEntry(
    val id: String,
    val name: String,
    val version: String,
    val versionCode: Int,
    val type: PluginType,
    val description: String = "",
    val trustLevel: PluginTrustLevel = PluginTrustLevel.OFFICIAL,
    val provides: List<String> = emptyList(),
    val permissions: List<String> = emptyList(),
    val minHostApi: Int = 1,
    val sizeBytes: Long = 0L,
    val sha256: String,
    val signature: String? = null,
    val downloads: List<String> = emptyList()
)

@Serializable
data class PluginsIndex(
    val schemaVersion: Int = 1,
    val updatedAt: String = "",
    val plugins: List<PluginIndexEntry> = emptyList(),
    val revokedPluginIds: List<String> = emptyList()
)

@Serializable
enum class PreferredMirrorSource(val id: String, val label: String) {
    GITEE("gitee", "Gitee"),
    GITHUB("github", "GitHub");

    companion object {
        fun fromId(raw: String?): PreferredMirrorSource =
            entries.firstOrNull { it.id.equals(raw, ignoreCase = true) } ?: GITEE
    }
}

/**
 * 下载镜像优先级策略：按用户首选源（Gitee / GitHub）排序，不可用时自动按顺序回退其他镜像。
 */
object DownloadMirrorPolicy {
    fun prioritize(
        urls: List<String>,
        preferred: PreferredMirrorSource = PreferredMirrorSource.GITEE
    ): List<String> =
        urls.asSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .sortedBy { priorityTier(it, preferred) }
            .toList()

    fun sourceLabel(url: String): String {
        val lower = url.lowercase()
        return when {
            lower.contains("gitee.com") -> "Gitee"
            lower.contains("jsdelivr.net") -> "jsDelivr"
            lower.contains("github.com") || lower.contains("githubusercontent.com") -> "GitHub"
            else -> "镜像"
        }
    }

    private fun priorityTier(url: String, preferred: PreferredMirrorSource): Int {
        val lower = url.lowercase()
        val isGitee = lower.contains("gitee.com")
        val isGithub = lower.contains("github.com") || lower.contains("githubusercontent.com")
        val isRelay = lower.contains("jsdelivr.net") || lower.contains("ghproxy") || lower.contains("mirror")
        return when (preferred) {
            PreferredMirrorSource.GITEE -> when {
                isGitee -> 0
                isRelay -> 1
                else -> 2
            }
            PreferredMirrorSource.GITHUB -> when {
                isGithub -> 0
                isRelay -> 1
                isGitee -> 2
                else -> 3
            }
        }
    }
}
