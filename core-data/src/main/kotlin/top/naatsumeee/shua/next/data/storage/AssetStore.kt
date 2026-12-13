package top.naatsumeee.shua.next.data.storage

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import top.naatsumeee.shua.next.contract.asset.AssetDto
import top.naatsumeee.shua.next.contract.asset.AssetKind
import top.naatsumeee.shua.next.contract.asset.EntityAttachmentDto
import top.naatsumeee.shua.next.contract.sync.UuidV7
import top.naatsumeee.shua.next.contract.uri.ShuaUri
import top.naatsumeee.shua.next.data.db.AssetDao
import top.naatsumeee.shua.next.data.db.AssetEntity
import top.naatsumeee.shua.next.data.db.EntityAttachmentEntity
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest

/**
 * 通用富媒体资产与附件中心：
 * - 所有图片 / SVG / 思维导图 / 音频 / 遮挡数据统一存储在 `filesDir/assets/`，按 SHA-256 去重；
 * - 通过 `entity_attachments` 挂载到任意 `ShuaUri`（如 `shua://question/{uuid}`）；
 * - 完全替代旧版 `QuestionImageStore` + `questions.imagesJson`。
 */
class AssetStore(
    private val context: Context,
    private val assetDao: AssetDao
) {
    companion object {
        const val ROLE_QUESTION_IMAGE = "question_image"
        private const val MAX_IMAGE_LONG_SIDE = 2048
    }

    suspend fun saveAsset(
        kind: AssetKind,
        mimeType: String,
        bytes: ByteArray,
        ext: String? = null,
        metaJson: String? = null
    ): AssetDto = withContext(Dispatchers.IO) {
        val hash = sha256(bytes)
        val existing = assetDao.findBySha256(hash)
        if (existing != null) {
            val file = resolveAssetFile(existing.relativePath)
            if (file.isFile) {
                return@withContext existing.toDto()
            }
        }
        val uuid = UuidV7.next()
        val safeExt = (ext ?: extFromMime(mimeType)).lowercase().trimStart('.').ifBlank { "bin" }
        val relPath = "$uuid.$safeExt"
        val target = resolveAssetFile(relPath)
        target.parentFile?.mkdirs()
        target.writeBytes(bytes)

        val now = System.currentTimeMillis()
        val entity = AssetEntity(
            uuid = uuid,
            kind = kind.name,
            mimeType = mimeType,
            relativePath = relPath,
            byteSize = bytes.size.toLong(),
            sha256 = hash,
            metaJson = metaJson,
            createdAt = now,
            updatedAt = now
        )
        assetDao.upsertAsset(entity)
        entity.toDto()
    }

    suspend fun attach(
        ownerUri: ShuaUri,
        assetUuid: String,
        role: String,
        sortOrder: Int = 0,
        caption: String? = null,
        extraJson: String? = null
    ): EntityAttachmentDto = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val entity = EntityAttachmentEntity(
            uuid = UuidV7.next(now),
            ownerUri = ownerUri.toString(),
            assetUuid = assetUuid,
            role = role,
            sortOrder = sortOrder,
            caption = caption,
            extraJson = extraJson,
            createdAt = now,
            updatedAt = now
        )
        assetDao.upsertAttachment(entity)
        val asset = assetDao.getAsset(assetUuid)?.toDto()
        entity.toDto(asset)
    }

    suspend fun detach(ownerUri: ShuaUri, assetUuid: String) = withContext(Dispatchers.IO) {
        assetDao.softDeleteAttachmentByOwnerAsset(ownerUri.toString(), assetUuid)
    }

    suspend fun detachAll(ownerUri: ShuaUri) = withContext(Dispatchers.IO) {
        assetDao.softDeleteAttachmentsForOwner(ownerUri.toString())
    }

    suspend fun listByOwner(ownerUri: ShuaUri, role: String? = null): List<EntityAttachmentDto> =
        withContext(Dispatchers.IO) {
            val rows = if (role == null) {
                assetDao.listAttachments(ownerUri.toString())
            } else {
                assetDao.listAttachmentsByRole(ownerUri.toString(), role)
            }
            rows.map { att ->
                att.toDto(assetDao.getAsset(att.assetUuid)?.toDto())
            }
        }

    suspend fun getQuestionImageFiles(questionUuid: String): List<File> =
        listByOwner(ShuaUri.question(questionUuid), ROLE_QUESTION_IMAGE)
            .mapNotNull { it.asset?.relativePath }
            .map { resolveAssetFile(it) }
            .filter { it.isFile }

    suspend fun getQuestionAssets(questionUuid: String): List<AssetDto> =
        listByOwner(ShuaUri.question(questionUuid), ROLE_QUESTION_IMAGE)
            .mapNotNull { it.asset }

    suspend fun saveQuestionImageBytes(
        questionUuid: String,
        bytes: ByteArray,
        ext: String = "jpg",
        sortOrder: Int = 0
    ): AssetDto {
        val mime = when (ext.lowercase()) {
            "png" -> "image/png"
            "webp" -> "image/webp"
            "svg" -> "image/svg+xml"
            else -> "image/jpeg"
        }
        val kind = if (ext.equals("svg", ignoreCase = true)) AssetKind.SVG else AssetKind.IMAGE
        val asset = saveAsset(kind, mime, bytes, ext)
        attach(ShuaUri.question(questionUuid), asset.uuid, ROLE_QUESTION_IMAGE, sortOrder)
        return asset
    }

    suspend fun saveQuestionImageFromUri(
        questionUuid: String,
        uri: Uri,
        sortOrder: Int = 0
    ): AssetDto = withContext(Dispatchers.IO) {
        val raw = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            ?: throw IllegalArgumentException("无法读取所选图片")
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(raw, 0, raw.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            throw IllegalArgumentException("所选文件不是有效图片")
        }
        val maxSide = maxOf(bounds.outWidth, bounds.outHeight)
        val (finalBytes, ext) = if (maxSide <= MAX_IMAGE_LONG_SIDE && raw.size <= 2 * 1024 * 1024) {
            val mime = context.contentResolver.getType(uri).orEmpty().lowercase()
            val e = when {
                "png" in mime -> "png"
                "webp" in mime -> "webp"
                else -> "jpg"
            }
            raw to e
        } else {
            val bmp = BitmapFactory.decodeByteArray(raw, 0, raw.size)
                ?: throw IllegalArgumentException("图片解码失败")
            val scale = MAX_IMAGE_LONG_SIDE.toFloat() / maxSide
            val w = (bmp.width * scale).toInt().coerceAtLeast(1)
            val h = (bmp.height * scale).toInt().coerceAtLeast(1)
            val scaled = Bitmap.createScaledBitmap(bmp, w, h, true)
            if (scaled !== bmp) bmp.recycle()
            val out = ByteArrayOutputStream()
            scaled.compress(Bitmap.CompressFormat.JPEG, 88, out)
            scaled.recycle()
            out.toByteArray() to "jpg"
        }
        saveQuestionImageBytes(questionUuid, finalBytes, ext, sortOrder)
    }

    suspend fun moveQuestionAttachments(
        fromQuestionUuid: String,
        toQuestionUuid: String,
        assetUuids: Set<String>
    ) = withContext(Dispatchers.IO) {
        val srcOwner = ShuaUri.question(fromQuestionUuid)
        val dstOwner = ShuaUri.question(toQuestionUuid)
        val existingDst = assetDao.listAttachments(dstOwner.toString())
        var nextOrder = (existingDst.maxOfOrNull { it.sortOrder } ?: -1) + 1
        val srcAtts = assetDao.listAttachments(srcOwner.toString())
        srcAtts.filter { it.assetUuid in assetUuids }.forEach { att ->
            assetDao.softDeleteAttachment(att.uuid)
            attach(dstOwner, att.assetUuid, att.role, nextOrder++, att.caption, att.extraJson)
        }
    }

    suspend fun pruneOrphans(): Int = withContext(Dispatchers.IO) {
        val activeBefore = assetDao.allActiveAssets()
        val deletedRows = assetDao.deleteOrphanAssets()
        val referenced = assetDao.allReferencedAssetUuids().toSet()
        activeBefore.filter { it.uuid !in referenced }.forEach { orphan ->
            resolveAssetFile(orphan.relativePath).delete()
        }
        deletedRows
    }

    fun resolveAssetFile(relativePath: String): File {
        val clean = relativePath.replace('\\', '/').trimStart('/')
        require(!clean.contains("..")) { "Invalid relativePath: $relativePath" }
        return File(AppStorage.assetsDir(context), clean)
    }

    fun readAssetBytes(relativePath: String): ByteArray? {
        val f = resolveAssetFile(relativePath)
        return if (f.isFile) f.readBytes() else null
    }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256")
            .digest(bytes)
            .joinToString("") { "%02x".format(it) }

    private fun extFromMime(mime: String): String = when (mime.lowercase()) {
        "image/png" -> "png"
        "image/jpeg", "image/jpg" -> "jpg"
        "image/webp" -> "webp"
        "image/svg+xml" -> "svg"
        "application/vnd.shua.mindmap+json", "application/json" -> "json"
        "audio/mpeg" -> "mp3"
        "audio/wav" -> "wav"
        else -> "bin"
    }

    private fun AssetEntity.toDto(): AssetDto = AssetDto(
        uuid = uuid,
        kind = runCatching { AssetKind.valueOf(kind) }.getOrDefault(AssetKind.CUSTOM),
        mimeType = mimeType,
        relativePath = relativePath,
        byteSize = byteSize,
        sha256 = sha256,
        metaJson = metaJson
    )

    private fun EntityAttachmentEntity.toDto(asset: AssetDto?): EntityAttachmentDto = EntityAttachmentDto(
        uuid = uuid,
        ownerUri = ownerUri,
        assetUuid = assetUuid,
        role = role,
        sortOrder = sortOrder,
        caption = caption,
        extraJson = extraJson,
        asset = asset
    )
}
