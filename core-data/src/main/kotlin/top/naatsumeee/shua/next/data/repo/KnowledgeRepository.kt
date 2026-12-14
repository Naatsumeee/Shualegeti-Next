package top.naatsumeee.shua.next.data.repo

import androidx.room.withTransaction
import top.naatsumeee.shua.next.contract.asset.AssetDto
import top.naatsumeee.shua.next.contract.asset.AssetKind
import top.naatsumeee.shua.next.contract.uri.ShuaUri
import top.naatsumeee.shua.next.data.db.AppDatabase
import top.naatsumeee.shua.next.data.db.KnowledgeBase
import top.naatsumeee.shua.next.data.db.KnowledgeLink
import top.naatsumeee.shua.next.data.db.KnowledgeNode
import top.naatsumeee.shua.next.data.db.KnowledgeStylePreset
import top.naatsumeee.shua.next.data.db.newSyncMeta
import top.naatsumeee.shua.next.data.export.KbkArchive
import top.naatsumeee.shua.next.data.knowledge.KnowledgeJsonParser
import top.naatsumeee.shua.next.data.knowledge.KnowledgeStyles
import top.naatsumeee.shua.next.data.model.JsonCodec
import top.naatsumeee.shua.next.data.storage.AssetStore
import kotlinx.coroutines.flow.Flow

/** 知识库仓库：树状多级大纲展平/级联筛选、掌握度聚合、节点与关联边编辑、Markdown 导出 */
class KnowledgeRepository(private val db: AppDatabase) {

    private val dao = db.knowledgeDao()

    data class TreeRow(
        val node: KnowledgeNode,
        val depth: Int,
        val hasChildren: Boolean,
        val childCount: Int,
        val subtreeCorrect: Int,
        val subtreeTotal: Int,
        /** 是否为同父级中的最后一个兄弟（用于画树状折线 └ 与 ├） */
        val isLastSibling: Boolean = false,
        /** 各祖先层级是否仍有后续兄弟（用于决定左侧是否画连续竖向引导线 │） */
        val ancestorGuides: List<Boolean> = emptyList(),
        /** 智能序号前缀（一级 `一、`，二级 `1. `，与正文自带编号互斥时留空） */
        val outlinePrefix: String = ""
    ) {
        val subtreeMasteryRate: Float?
            get() = if (subtreeTotal > 0) subtreeCorrect.toFloat() / subtreeTotal else null
    }

    data class SearchResult(
        val node: KnowledgeNode,
        val pathTitles: List<String>,
        val depth: Int,
        val score: Int,
        val matchedSnippet: String?
    )

    data class MasterySummary(
        val nodeCount: Int,
        val practicedNodes: Int,
        val correct: Int,
        val total: Int,
        val weakNodeIds: List<Long>
    ) {
        val accuracyPercent: Int?
            get() = if (total > 0) (correct * 100f / total).toInt() else null
    }

    fun observeAllBases(): Flow<List<KnowledgeBase>> = dao.observeAllBases()
    fun observeBySourceBank(bankId: Long): Flow<List<KnowledgeBase>> = dao.observeBySourceBank(bankId)
    fun observeBase(kbId: Long): Flow<KnowledgeBase?> = dao.observeBase(kbId)
    fun observeNodes(kbId: Long): Flow<List<KnowledgeNode>> = dao.observeNodes(kbId)
    fun observeLinks(kbId: Long): Flow<List<KnowledgeLink>> = dao.observeLinks(kbId)
    fun observeStylePresets(): Flow<List<KnowledgeStylePreset>> = dao.observeStylePresets()

    suspend fun getBase(kbId: Long): KnowledgeBase? = dao.getBase(kbId)
    suspend fun nodesOf(kbId: Long): List<KnowledgeNode> = dao.nodesOf(kbId)
    suspend fun linksOf(kbId: Long): List<KnowledgeLink> = dao.linksOf(kbId)

    suspend fun createBuildingBase(
        name: String,
        description: String,
        sourceBankId: Long?,
        sourceFileName: String?,
        styleKey: String,
        customStylePrompt: String?
    ): Long {
        val now = System.currentTimeMillis()
        return dao.insertBase(
            KnowledgeBase(
                name = name.trim().ifBlank { "未命名知识库" },
                description = description.trim(),
                sourceBankId = sourceBankId,
                sourceFileName = sourceFileName,
                styleKey = styleKey,
                customStylePrompt = customStylePrompt?.trim()?.takeIf { it.isNotEmpty() },
                status = "BUILDING",
                buildProgress = 0,
                buildTotal = 0,
                buildMessage = "准备提炼…",
                sync = newSyncMeta(now)
            )
        )
    }

    suspend fun updateBaseMeta(kb: KnowledgeBase) = dao.updateBase(kb.copy(sync = kb.sync.copy(updatedAt = System.currentTimeMillis(), syncRev = kb.sync.syncRev + 1)))

    suspend fun deleteBase(kbId: Long) {
        db.withTransaction {
            dao.deleteLinksByKb(kbId)
            dao.deleteNodesByKb(kbId)
            dao.deleteBase(kbId)
        }
    }

    suspend fun saveStylePreset(name: String, prompt: String): Long? {
        val cleanName = name.trim()
        val cleanPrompt = prompt.trim()
        if (cleanName.isEmpty() || cleanPrompt.isEmpty()) return null
        return dao.insertStylePreset(KnowledgeStylePreset(name = cleanName, prompt = cleanPrompt))
    }

    suspend fun deleteStylePreset(id: Long) = dao.deleteStylePreset(id)

    /** 批量写入 AI 解析出的节点树和局部连线，返回 tempId -> 真实 DB nodeId 映射 */
    suspend fun insertBatch(
        kbId: Long,
        parentOverride: Long?,
        batch: KnowledgeJsonParser.ParsedKnowledgeBatch,
        rootOrderBase: Int? = null
    ): Map<String, Long> = db.withTransaction {
        val existingCount = dao.countNodes(kbId)
        val tempToDb = LinkedHashMap<String, Long>(batch.nodes.size)
        val childrenOf = batch.nodes.groupBy { it.parentTempId }
        val queue = ArrayDeque<Triple<KnowledgeJsonParser.NodeDraft, Long?, Int>>()

        // 先入队根级（parentTempId == null）或断连到 parentOverride 的节点
        val roots = batch.nodes.filter { it.parentTempId == null || !batch.nodes.any { p -> p.tempId == it.parentTempId } }
        val baseIdx = rootOrderBase ?: existingCount
        roots.forEachIndexed { idx, draft ->
            queue.addLast(Triple(draft, parentOverride, baseIdx + idx))
        }

        while (queue.isNotEmpty()) {
            val (draft, realParentId, orderIdx) = queue.removeFirst()
            val nodeId = dao.insertNode(
                KnowledgeNode(
                    kbId = kbId,
                    parentId = realParentId,
                    orderIndex = orderIdx,
                    title = draft.title,
                    summary = draft.summary,
                    contentMarkdown = draft.contentMarkdown,
                    keywordsJson = JsonCodec.encodeStringList(draft.keywords),
                    sourceQuestionIdsJson = if (draft.sourceQuestionIds.isEmpty()) null else JsonCodec.encodeIdList(draft.sourceQuestionIds),
                    sync = newSyncMeta(System.currentTimeMillis())
                )
            )
            tempToDb[draft.tempId] = nodeId
            childrenOf[draft.tempId].orEmpty().forEachIndexed { idx, child ->
                queue.addLast(Triple(child, nodeId, idx))
            }
        }

        val linksToInsert = batch.links.mapNotNull { link ->
            val from = tempToDb[link.fromTempId] ?: return@mapNotNull null
            val to = tempToDb[link.toTempId] ?: return@mapNotNull null
            if (from == to) return@mapNotNull null
            KnowledgeLink(
                kbId = kbId,
                fromNodeId = from,
                toNodeId = to,
                relationLabel = link.relationLabel,
                weight = link.weight
            )
        }
        if (linksToInsert.isNotEmpty()) dao.insertLinks(linksToInsert)
        dao.updateNodeCount(kbId, dao.countNodes(kbId))
        tempToDb
    }

    suspend fun replaceCrossLinks(kbId: Long, drafts: List<KnowledgeJsonParser.CrossLinkDraft>) {
        if (drafts.isEmpty()) return
        db.withTransaction {
            val existing = dao.linksOf(kbId)
                .map { if (it.fromNodeId < it.toNodeId) it.fromNodeId to it.toNodeId else it.toNodeId to it.fromNodeId }
                .toSet()
            val added = drafts.mapNotNull { d ->
                val pair = if (d.fromNodeId < d.toNodeId) d.fromNodeId to d.toNodeId else d.toNodeId to d.fromNodeId
                if (pair in existing) null
                else KnowledgeLink(
                    kbId = kbId,
                    fromNodeId = d.fromNodeId,
                    toNodeId = d.toNodeId,
                    relationLabel = d.relationLabel,
                    weight = d.weight
                )
            }
            if (added.isNotEmpty()) dao.insertLinks(added)
        }
    }

    suspend fun clearContentForRebuild(kbId: Long) = db.withTransaction {
        dao.deleteLinksByKb(kbId)
        dao.deleteNodesByKb(kbId)
        dao.updateNodeCount(kbId, 0)
    }

    suspend fun addManualNode(
        kbId: Long,
        parentId: Long?,
        title: String,
        summary: String?,
        contentMarkdown: String,
        keywords: List<String>
    ): Long = db.withTransaction {
        val siblings = dao.nodesOf(kbId).count { it.parentId == parentId }
        val id = dao.insertNode(
            KnowledgeNode(
                kbId = kbId,
                parentId = parentId,
                orderIndex = siblings,
                title = title.trim().ifBlank { "未命名知识点" },
                summary = summary?.trim()?.takeIf { it.isNotEmpty() },
                contentMarkdown = contentMarkdown.trim(),
                keywordsJson = JsonCodec.encodeStringList(keywords.map { it.trim() }.filter { it.isNotEmpty() }),
                sync = newSyncMeta(System.currentTimeMillis())
            )
        )
        dao.updateNodeCount(kbId, dao.countNodes(kbId))
        id
    }

    suspend fun updateNode(node: KnowledgeNode) = db.withTransaction {
        dao.updateNode(node.copy(sync = node.sync.copy(updatedAt = System.currentTimeMillis(), syncRev = node.sync.syncRev + 1)))
        dao.updateNodeCount(node.kbId, dao.countNodes(node.kbId))
    }

    /** 删除节点及其全部后代节点和关联边 */
    suspend fun deleteNodeSubtree(kbId: Long, rootNodeId: Long) = db.withTransaction {
        val all = dao.nodesOf(kbId)
        val toDelete = collectSubtreeIds(all, setOf(rootNodeId)).toList()
        if (toDelete.isNotEmpty()) {
            dao.deleteLinksTouchingNodes(toDelete)
            dao.deleteNodesByIds(toDelete)
            dao.updateNodeCount(kbId, dao.countNodes(kbId))
        }
    }

    suspend fun addLink(kbId: Long, fromNodeId: Long, toNodeId: Long, relationLabel: String) {
        if (fromNodeId == toNodeId) return
        val existing = dao.linksOf(kbId).any {
            (it.fromNodeId == fromNodeId && it.toNodeId == toNodeId) ||
                (it.fromNodeId == toNodeId && it.toNodeId == fromNodeId)
        }
        if (!existing) {
            dao.insertLink(
                KnowledgeLink(
                    kbId = kbId,
                    fromNodeId = fromNodeId,
                    toNodeId = toNodeId,
                    relationLabel = relationLabel.trim().ifBlank { "相关" }.take(12)
                )
            )
        }
    }

    suspend fun deleteLink(linkId: Long) = dao.deleteLink(linkId)

    /**
     * 将整份知识库打包为 `.kbk` 字节：
     * - 收集节点附件（`assetStore.listByOwner(ShuaUri.kbNode(uuid))`）与 Markdown 中
     *   `shua://asset/<uuid>` 引用的资产，读取物理字节写入 `assets/<relativePath>`；
     * - 资产元数据（含 SVG / HTML 原理图的 `metaJson`）原样写入 [KbkArchive.KbkAssetDto]；
     * - 缺失物理文件的资产只在 `assets` 列表里记录元数据、不写空条目，避免导入端覆盖正常文件。
     */
    suspend fun exportKbkBytes(kbId: Long, assetStore: AssetStore): ByteArray {
        val kb = dao.getBase(kbId) ?: throw IllegalArgumentException("知识库不存在：$kbId")
        val nodes = dao.nodesOf(kbId)
        val links = dao.linksOf(kbId)

        val assetEntries = LinkedHashMap<String, KbkArchive.KbkAssetDto>()
        val attachments = ArrayList<KbkArchive.KbkAttachmentDto>()
        val assetsByEntryPath = LinkedHashMap<String, ByteArray>()
        val uuidById = HashMap<Long, String>(nodes.size)
        nodes.forEach { uuidById[it.id] = it.uuid }

        fun register(asset: AssetDto?, uuid: String) {
            if (uuid.isBlank() || uuid in assetEntries) return
            val rel = asset?.relativePath?.trim().orEmpty()
            val entryPath = rel.takeIf { it.isNotEmpty() }
                ?.let { runCatching { KbkArchive.normalizeAssetEntryPath(it) }.getOrNull() }
                ?: "$uuid.${extensionOf(asset?.metaJson, asset?.mimeType)}"
            assetEntries[uuid] = KbkArchive.KbkAssetDto(
                uuid = uuid,
                kind = (asset?.kind ?: AssetKind.CUSTOM).name,
                mimeType = asset?.mimeType ?: "application/octet-stream",
                entryPath = entryPath,
                sha256 = asset?.sha256 ?: "",
                metaJson = asset?.metaJson
            )
            val bytes = rel.takeIf { it.isNotEmpty() }?.let { assetStore.readAssetBytes(it) }
            if (bytes != null && bytes.isNotEmpty()) assetsByEntryPath[entryPath] = bytes
        }

        /** 正文引用的资产可能没有附件行，需回查资产表 */
        suspend fun registerFromDb(uuid: String) {
            if (uuid.isBlank() || uuid in assetEntries) return
            val entity = db.assetDao().getAsset(uuid) ?: return
            val dto = runCatching { AssetKind.valueOf(entity.kind) }.getOrDefault(AssetKind.CUSTOM)
            register(
                AssetDto(
                    uuid = entity.uuid,
                    kind = dto,
                    mimeType = entity.mimeType,
                    relativePath = entity.relativePath,
                    byteSize = entity.byteSize,
                    sha256 = entity.sha256,
                    metaJson = entity.metaJson
                ),
                uuid
            )
        }

        nodes.forEach { node ->
            val owner = ShuaUri.kbNode(node.uuid)
            assetStore.listByOwner(owner).forEach { att ->
                register(att.asset, att.assetUuid)
                attachments += KbkArchive.KbkAttachmentDto(
                    ownerNodeUuid = node.uuid,
                    assetUuid = att.assetUuid,
                    role = att.role,
                    sortOrder = att.sortOrder,
                    caption = att.caption,
                    extraJson = att.extraJson
                )
            }
            // 正文里引用的资产可能没有显式附件行（例如 AI 直接写入的图片 / 矢量原理图）
            KbkArchive.extractAssetUuidsFromMarkdown(node.contentMarkdown).forEach { uuid ->
                registerFromDb(uuid)
            }
        }

        val file = KbkArchive.KbkFileDto(
            schemaVersion = KbkArchive.SCHEMA_VERSION,
            exportedAt = System.currentTimeMillis(),
            base = KbkArchive.KbkBaseDto(
                uuid = kb.uuid,
                name = kb.name,
                description = kb.description,
                sourceFileName = kb.sourceFileName,
                styleKey = kb.styleKey,
                customStylePrompt = kb.customStylePrompt
            ),
            nodes = nodes.map { n ->
                val parentUuid = n.parentId?.let { pid -> uuidById[pid] }?.takeIf { it != n.uuid }
                KbkArchive.KbkNodeDto(
                    uuid = n.uuid,
                    parentUuid = parentUuid,
                    orderIndex = n.orderIndex,
                    title = n.title,
                    summary = n.summary,
                    contentMarkdown = n.contentMarkdown,
                    keywords = JsonCodec.decodeStringList(n.keywordsJson),
                    masteryCorrect = n.masteryCorrect,
                    masteryTotal = n.masteryTotal,
                    lastPracticedAt = n.lastPracticedAt
                )
            },
            links = links.mapNotNull { l ->
                val from = uuidById[l.fromNodeId] ?: return@mapNotNull null
                val to = uuidById[l.toNodeId] ?: return@mapNotNull null
                if (from == to) return@mapNotNull null
                KbkArchive.KbkLinkDto(
                    fromNodeUuid = from,
                    toNodeUuid = to,
                    relationLabel = l.relationLabel,
                    weight = l.weight
                )
            },
            assets = assetEntries.values.toList(),
            attachments = attachments
        )
        return KbkArchive.build(file, assetsByEntryPath)
    }

    /**
     * 从 `.kbk` 字节导入为新知识库，返回新 `kbId`：
     * 1. 先落盘资产并构建 `oldAssetUuid -> newAssetUuid` 映射（资产是文件 + 表记录，只能事务外写入；
     *    中途失败留下的孤儿文件交由 `AssetStore.pruneOrphans` 清理，不影响数据一致性）；
     * 2. 事务内插入新知识库（全新 `SyncMeta`、`status = READY`、`sourceBankId = null`）、
     *    按父子拓扑顺序插入节点并重写 Markdown 资产引用、插入连线、回写节点数；
     * 3. 事务提交后按新节点 UUID 恢复附件挂载，长耗时 IO 不占用写锁。
     */
    suspend fun importKbkBytes(
        bytes: ByteArray,
        assetStore: AssetStore,
        fallbackName: String? = null
    ): Long {
        val parsed = KbkArchive.read(bytes, fallbackName)
        val file = parsed.file

        // 1) 资产先行：失败时不会留下半截知识库
        val assetUuidMap = LinkedHashMap<String, String>()
        file.assets.forEach { a ->
            val entry = runCatching { KbkArchive.normalizeAssetEntryPath(a.entryPath) }.getOrNull()
            val data = (entry?.let { parsed.assets[it] } ?: parsed.assets[a.uuid]) ?: return@forEach
            if (data.isEmpty()) return@forEach
            val kind = runCatching { AssetKind.valueOf(a.kind.uppercase()) }.getOrDefault(AssetKind.CUSTOM)
            val ext = extensionOf(a.metaJson, a.mimeType, a.entryPath)
            val saved = assetStore.saveAsset(kind, a.mimeType, data, ext, a.metaJson)
            assetUuidMap[a.uuid] = saved.uuid
        }

        val orderedNodes = topologicallySorted(file.nodes)
        val now = System.currentTimeMillis()
        val importName = file.base.name.trim()
            .ifBlank { fallbackName?.trim().orEmpty() }
            .ifBlank { "导入的知识库" }

        // 2) 主表 + 节点树 + 连线
        val (kbId, newNodeUuidByOld) = db.withTransaction {
            val newKbId = dao.insertBase(
                KnowledgeBase(
                    name = importName,
                    description = file.base.description,
                    sourceBankId = null,
                    sourceFileName = file.base.sourceFileName,
                    styleKey = file.base.styleKey.ifBlank { "EXAM_CRAM" },
                    customStylePrompt = file.base.customStylePrompt,
                    status = "READY",
                    buildProgress = 0,
                    buildTotal = 0,
                    buildMessage = null,
                    sync = newSyncMeta(now)
                )
            )

            // 父子拓扑序保证插入子节点时父节点 id 已就绪
            val newNodeIdByOld = LinkedHashMap<String, Long>(orderedNodes.size)
            val newNodeUuidByOld = HashMap<String, String>(orderedNodes.size)
            orderedNodes.forEach { n ->
                val newParentId = n.parentUuid?.let { newNodeIdByOld[it] }
                val newSync = newSyncMeta(now)
                val newId = dao.insertNode(
                    KnowledgeNode(
                        kbId = newKbId,
                        parentId = newParentId,
                        orderIndex = n.orderIndex,
                        title = n.title.trim().ifBlank { "未命名知识点" },
                        summary = n.summary?.trim()?.takeIf { it.isNotEmpty() },
                        contentMarkdown = KbkArchive.rewriteAssetUuidsInMarkdown(n.contentMarkdown, assetUuidMap),
                        keywordsJson = JsonCodec.encodeStringList(n.keywords).takeIf { n.keywords.isNotEmpty() },
                        sourceQuestionIdsJson = null,
                        masteryCorrect = n.masteryCorrect.coerceAtLeast(0),
                        masteryTotal = n.masteryTotal.coerceAtLeast(0),
                        lastPracticedAt = n.lastPracticedAt,
                        sync = newSync
                    )
                )
                newNodeIdByOld[n.uuid] = newId
                newNodeUuidByOld[n.uuid] = newSync.uuid
            }

            val linksToInsert = file.links.mapNotNull { l ->
                val from = newNodeIdByOld[l.fromNodeUuid] ?: return@mapNotNull null
                val to = newNodeIdByOld[l.toNodeUuid] ?: return@mapNotNull null
                if (from == to) return@mapNotNull null
                KnowledgeLink(
                    kbId = newKbId,
                    fromNodeId = from,
                    toNodeId = to,
                    relationLabel = l.relationLabel.ifBlank { "相关" },
                    weight = l.weight,
                    sync = newSyncMeta(now)
                )
            }
            if (linksToInsert.isNotEmpty()) dao.insertLinks(linksToInsert)
            dao.updateNodeCount(newKbId, dao.countNodes(newKbId))
            newKbId to newNodeUuidByOld
        }

        // 3) 事务外恢复附件，owner 用新节点 UUID
        file.attachments.forEach { att ->
            val mappedAsset = assetUuidMap[att.assetUuid] ?: return@forEach
            val ownerUuid = newNodeUuidByOld[att.ownerNodeUuid] ?: return@forEach
            assetStore.attach(
                ownerUri = ShuaUri.kbNode(ownerUuid),
                assetUuid = mappedAsset,
                role = att.role,
                sortOrder = att.sortOrder,
                caption = att.caption,
                extraJson = att.extraJson
            )
        }
        return kbId
    }

    /** 按父子拓扑排序（父节点必在子节点之前）；循环引用 / 断链节点退化为 BFS 追加，保证不丢数据 */
    private fun topologicallySorted(nodes: List<KbkArchive.KbkNodeDto>): List<KbkArchive.KbkNodeDto> {
        if (nodes.isEmpty()) return emptyList()
        val byUuid = LinkedHashMap<String, KbkArchive.KbkNodeDto>()
        nodes.forEach { if (it.uuid.isNotBlank() && it.uuid !in byUuid) byUuid[it.uuid] = it }
        val children = HashMap<String?, MutableList<KbkArchive.KbkNodeDto>>()
        byUuid.values.forEach { n ->
            val parent = n.parentUuid?.takeIf { it != n.uuid && byUuid.containsKey(it) }
            children.getOrPut(parent) { mutableListOf() } += n
        }
        children.values.forEach { list -> list.sortWith(compareBy({ it.orderIndex }, { it.uuid })) }

        val out = ArrayList<KbkArchive.KbkNodeDto>(byUuid.size)
        val visited = HashSet<String>(byUuid.size)
        val queue = ArrayDeque<KbkArchive.KbkNodeDto>()
        children[null].orEmpty().forEach { queue.addLast(it) }
        while (queue.isNotEmpty()) {
            val cur = queue.removeFirst()
            if (!visited.add(cur.uuid)) continue
            out += cur
            children[cur.uuid].orEmpty().forEach { queue.addLast(it) }
        }
        // 环内节点无人入队，按原顺序补尾部
        byUuid.values.forEach { if (visited.add(it.uuid)) out += it }
        return out
    }

    /** 由 mime / 元数据 / 路径推断扩展名，供 `saveAsset` 落盘使用 */
    private fun extensionOf(metaJson: String?, mimeType: String?, entryPath: String? = null): String {
        val fromPath = entryPath?.substringAfterLast('/')?.substringAfterLast('.')
            ?.takeIf { it.length in 1..8 && it.all { c -> c.isLetterOrDigit() } && it != "jpg2" }
        if (fromPath != null) return fromPath.lowercase()
        return when (mimeType?.lowercase()) {
            "image/png" -> "png"
            "image/jpeg", "image/jpg" -> "jpg"
            "image/webp" -> "webp"
            "image/svg+xml" -> "svg"
            "text/html", "application/xhtml+xml" -> "html"
            "application/vnd.shua.mindmap+json", "application/json" -> "json"
            "audio/mpeg" -> "mp3"
            "audio/wav", "audio/x-wav" -> "wav"
            "application/pdf" -> "pdf"
            else -> if (metaJson.isNullOrBlank()) "bin" else "json"
        }
    }

    companion object {
        /** 一级标题自带的中文序号：`一、` / `二.` / `十一．` 或 `第一章` / `第 3 讲` */
        private val TOP_LEVEL_NUMBERED_RE = Regex(
            """^([一二三四五六七八九十百]+[、.．]|第[一二三四五六七八九十百0-9]+[章节篇讲部])"""
        )

        /** 二级标题自带的阿拉伯序号：`1.` / `2、` / `3)` / `4）` / `(5)` / `（6）` / `7. ` */
        private val SECOND_LEVEL_NUMBERED_RE = Regex(
            """^(\d{1,3}[.、．)）]|[(（]\d{1,3}[)）])"""
        )

        private val CN_DIGITS = charArrayOf('零', '一', '二', '三', '四', '五', '六', '七', '八', '九')

        /**
         * 阿拉伯数字转中文小写数字：1→一，10→十，11→十一，20→二十，25→二十五，
         * 100→一百，105→一百零五，999→九百九十九。超出 1..999 时返回原数字。
         */
        fun toChineseNumeral(n: Int): String {
            if (n !in 1..999) return n.toString()
            if (n < 10) return CN_DIGITS[n].toString()
            // 三位数按位取整（hundreds / tens / ones），可选中间补「零」
            val hundreds = n / 100
            val tens = (n % 100) / 10
            val ones = n % 10
            val sb = StringBuilder(4)
            if (hundreds > 0) {
                sb.append(CN_DIGITS[hundreds]).append('百')
            }
            when {
                tens == 0 && ones == 0 -> Unit
                tens == 0 -> sb.append(CN_DIGITS[0]).append(CN_DIGITS[ones])
                else -> {
                    // 十位为 1 且前面没有百位时省略「一」：10→十，11→十一，15→十五
                    if (!(hundreds == 0 && tens == 1)) sb.append(CN_DIGITS[tens])
                    sb.append('十')
                    if (ones > 0) sb.append(CN_DIGITS[ones])
                }
            }
            return sb.toString()
        }

        /**
         * 计算大纲智能序号，避免与正文自带的编号重复：
         * - 一级（depth == 0）：标题已带「一、」「第一章」等中文序号时留空，否则生成「一、」；
         * - 二级（depth == 1）：标题已带「1.」「（2）」等阿拉伯序号时留空，否则生成「1. 」；
         * - 三级及以下（depth >= 2）：不生成序号，交给正文自带的细目编号。
         */
        fun computeOutlinePrefix(depth: Int, siblingIndexZeroBased: Int, rawTitle: String): String {
            val title = rawTitle.trim()
            return when {
                depth == 0 ->
                    if (TOP_LEVEL_NUMBERED_RE.containsMatchIn(title)) ""
                    else "${toChineseNumeral(siblingIndexZeroBased + 1)}、"
                depth == 1 ->
                    if (SECOND_LEVEL_NUMBERED_RE.containsMatchIn(title)) ""
                    else "${siblingIndexZeroBased + 1}. "
                else -> ""
            }
        }

        /**
         * 将节点列表按无限嵌套大纲树展平，供 LazyColumn 渲染与掌握度聚合。
         * 内置环路保护，防止异常数据时无限递归。
         */
        fun flattenTree(
            nodes: List<KnowledgeNode>,
            collapsedIds: Set<Long> = emptySet()
        ): List<TreeRow> {
            if (nodes.isEmpty()) return emptyList()
            val byId = nodes.associateBy { it.id }
            val childrenMap = LinkedHashMap<Long?, MutableList<KnowledgeNode>>()
            nodes.sortedWith(compareBy<KnowledgeNode> { it.orderIndex }.thenBy { it.id }).forEach { node ->
                val effectiveParent = node.parentId?.takeIf { it != node.id && byId.containsKey(it) }
                childrenMap.getOrPut(effectiveParent) { mutableListOf() }.add(node)
            }

            // 自底向上计算每个节点的子树掌握度（带 visited 防环）
            val subtreeStats = HashMap<Long, Pair<Int, Int>>(nodes.size)
            fun calcSubtree(node: KnowledgeNode, stack: HashSet<Long>): Pair<Int, Int> {
                subtreeStats[node.id]?.let { return it }
                if (!stack.add(node.id)) return node.masteryCorrect to node.masteryTotal
                var c = node.masteryCorrect
                var t = node.masteryTotal
                childrenMap[node.id].orEmpty().forEach { child ->
                    val (cc, ct) = calcSubtree(child, stack)
                    c += cc
                    t += ct
                }
                stack.remove(node.id)
                return (c to t).also { subtreeStats[node.id] = it }
            }
            nodes.forEach { calcSubtree(it, hashSetOf()) }

            val out = ArrayList<TreeRow>(nodes.size)
            val visited = HashSet<Long>(nodes.size)
            fun walk(parentId: Long?, depth: Int, guides: List<Boolean>) {
                val siblings = childrenMap[parentId].orEmpty()
                siblings.forEachIndexed { idx, node ->
                    if (!visited.add(node.id)) return@forEachIndexed
                    val isLast = idx == siblings.lastIndex
                    val children = childrenMap[node.id].orEmpty()
                    val (sc, st) = subtreeStats[node.id] ?: (node.masteryCorrect to node.masteryTotal)
                    out += TreeRow(
                        node = node,
                        depth = depth,
                        hasChildren = children.isNotEmpty(),
                        childCount = children.size,
                        subtreeCorrect = sc,
                        subtreeTotal = st,
                        isLastSibling = isLast,
                        ancestorGuides = guides,
                        outlinePrefix = computeOutlinePrefix(depth, idx, node.title)
                    )
                    if (children.isNotEmpty() && node.id !in collapsedIds) {
                        walk(node.id, depth + 1, guides + !isLast)
                    }
                }
            }
            walk(null, 0, emptyList())
            return out
        }

        /**
         * 知识库节点搜索：匹配标题、关键词、摘要与正文，返回所属层级路径，
         * 按关联度（标题精确 > 标题包含 > 关键词 > 摘要 > 正文）+ 层级浅优先排序。
         */
        fun searchNodes(nodes: List<KnowledgeNode>, rawQuery: String): List<SearchResult> {
            val q = rawQuery.trim().lowercase()
            if (q.isEmpty() || nodes.isEmpty()) return emptyList()
            val byId = nodes.associateBy { it.id }

            fun pathAndDepth(node: KnowledgeNode): Pair<List<String>, Int> {
                val chain = ArrayList<String>()
                var cur: KnowledgeNode? = node
                val seen = HashSet<Long>()
                while (cur != null && seen.add(cur.id)) {
                    chain.add(cur.title)
                    cur = cur.parentId?.let { byId[it] }
                }
                chain.reverse()
                return chain to (chain.size - 1).coerceAtLeast(0)
            }

            fun extractSnippet(text: String): String {
                val idx = text.lowercase().indexOf(q)
                if (idx < 0) return text.take(70)
                val start = (idx - 18).coerceAtLeast(0)
                val end = (idx + q.length + 42).coerceAtMost(text.length)
                val prefix = if (start > 0) "…" else ""
                val suffix = if (end < text.length) "…" else ""
                return prefix + text.substring(start, end).replace('\n', ' ').trim() + suffix
            }

            return nodes.mapNotNull { node ->
                val titleLower = node.title.lowercase()
                val keywords = JsonCodec.decodeStringList(node.keywordsJson)
                val summary = node.summary.orEmpty()
                val content = node.contentMarkdown

                var score = 0
                var snippet: String? = null
                when {
                    titleLower == q -> score += 200
                    titleLower.startsWith(q) -> score += 120
                    titleLower.contains(q) -> score += 90
                }
                if (keywords.any { it.lowercase() == q }) score += 50
                else if (keywords.any { it.lowercase().contains(q) }) score += 35

                if (summary.lowercase().contains(q)) {
                    score += 25
                    snippet = extractSnippet(summary)
                }
                if (content.lowercase().contains(q)) {
                    score += 15
                    if (snippet == null) snippet = extractSnippet(content)
                }

                if (score == 0) return@mapNotNull null
                val (path, depth) = pathAndDepth(node)
                // 浅层节点略微加权，同时最终排序以 score 降序为主、depth 升序为次
                SearchResult(
                    node = node,
                    pathTitles = path,
                    depth = depth,
                    score = score,
                    matchedSnippet = snippet ?: summary.takeIf { it.isNotBlank() }?.take(60)
                )
            }.sortedWith(
                compareByDescending<SearchResult> { it.score }
                    .thenBy { it.depth }
                    .thenBy { it.node.orderIndex }
            )
        }

        /** 计算默认折叠集合（用于大知识库默认仅展开前 maxExpandedDepth 层，保持阅读与渲染轻快） */
        fun defaultCollapsedIds(nodes: List<KnowledgeNode>, maxExpandedDepth: Int = 1): Set<Long> {
            val rows = flattenTree(nodes, emptySet())
            return rows.filter { it.hasChildren && it.depth >= maxExpandedDepth }
                .map { it.node.id }
                .toSet()
        }

        /** 给定任意选中节点 ID 集合，递归收集包含其自身及所有后代节点 ID */
        fun collectSubtreeIds(nodes: List<KnowledgeNode>, rootIds: Set<Long>): Set<Long> {
            if (rootIds.isEmpty() || nodes.isEmpty()) return emptySet()
            val childrenMap = nodes.groupBy { it.parentId }
            val result = LinkedHashSet<Long>()
            val queue = ArrayDeque<Long>()
            val valid = nodes.map { it.id }.toSet()
            rootIds.filter { it in valid }.forEach {
                if (result.add(it)) queue.add(it)
            }
            while (queue.isNotEmpty()) {
                val cur = queue.removeFirst()
                childrenMap[cur].orEmpty().forEach { child ->
                    if (result.add(child.id)) queue.add(child.id)
                }
            }
            return result
        }

        /** 计算整个知识库的总体掌握度与薄弱节点（正确率 < 70% 或有错题） */
        fun summarizeMastery(nodes: List<KnowledgeNode>): MasterySummary {
            var practiced = 0
            var correct = 0
            var total = 0
            val weak = mutableListOf<Long>()
            nodes.forEach { n ->
                if (n.masteryTotal > 0) {
                    practiced++
                    correct += n.masteryCorrect
                    total += n.masteryTotal
                    val rate = n.masteryCorrect.toFloat() / n.masteryTotal
                    if (rate < 0.7f) weak += n.id
                }
            }
            return MasterySummary(
                nodeCount = nodes.size,
                practicedNodes = practiced,
                correct = correct,
                total = total,
                weakNodeIds = weak
            )
        }

        /** 将知识库导出为完整可阅读的 Markdown 文档 */
        fun exportMarkdown(
            kb: KnowledgeBase,
            nodes: List<KnowledgeNode>,
            links: List<KnowledgeLink>
        ): String {
            val sb = StringBuilder()
            sb.appendLine("# ${kb.name}")
            sb.appendLine()
            sb.appendLine("> 风格：${KnowledgeStyles.displayLabel(kb.styleKey, kb.customStylePrompt)} · 共 ${nodes.size} 个知识点")
            if (kb.description.isNotBlank()) {
                sb.appendLine("> ${kb.description}")
            }
            sb.appendLine()

            val nodeById = nodes.associateBy { it.id }
            val linksByNode = HashMap<Long, MutableList<Pair<String, String>>>()
            links.forEach { l ->
                val fromTitle = nodeById[l.fromNodeId]?.title ?: return@forEach
                val toTitle = nodeById[l.toNodeId]?.title ?: return@forEach
                linksByNode.getOrPut(l.fromNodeId) { mutableListOf() }.add(l.relationLabel to toTitle)
                linksByNode.getOrPut(l.toNodeId) { mutableListOf() }.add(l.relationLabel to fromTitle)
            }

            val rows = flattenTree(nodes, emptySet())
            rows.forEach { row ->
                val n = row.node
                val hashes = "#".repeat((row.depth + 2).coerceAtMost(6))
                sb.appendLine("$hashes ${n.title}")
                sb.appendLine()
                val keywords = JsonCodec.decodeStringList(n.keywordsJson)
                if (keywords.isNotEmpty()) {
                    sb.appendLine("**关键词**：${keywords.joinToString(" · ") { "`$it`" }}")
                    sb.appendLine()
                }
                if (n.masteryTotal > 0) {
                    val pct = (n.masteryCorrect * 100f / n.masteryTotal).toInt()
                    sb.appendLine("**掌握度**：$pct%（${n.masteryCorrect}/${n.masteryTotal}）")
                    sb.appendLine()
                }
                if (n.contentMarkdown.isNotBlank()) {
                    sb.appendLine(n.contentMarkdown.trim())
                    sb.appendLine()
                }
                val rels = linksByNode[n.id].orEmpty()
                if (rels.isNotEmpty()) {
                    sb.appendLine("**关联知识点**：${rels.joinToString("；") { "${it.first} → ${it.second}" }}")
                    sb.appendLine()
                }
            }
            return sb.toString().trimEnd() + "\n"
        }
    }
}
