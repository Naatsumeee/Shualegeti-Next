package top.naatsumeee.shua.next.contract.asset

import kotlinx.serialization.Serializable

@Serializable
enum class AssetKind {
    IMAGE,
    SVG,
    MINDMAP,
    AUDIO,
    OCCLUSION,
    PDF_PAGE,
    DOCUMENT,
    CUSTOM
}

@Serializable
data class AssetDto(
    val uuid: String,
    val kind: AssetKind,
    val mimeType: String,
    val relativePath: String,
    val byteSize: Long,
    val sha256: String,
    val metaJson: String? = null
)

@Serializable
data class EntityAttachmentDto(
    val uuid: String,
    val ownerUri: String,
    val assetUuid: String,
    val role: String,
    val sortOrder: Int = 0,
    val caption: String? = null,
    val extraJson: String? = null,
    val asset: AssetDto? = null
)
