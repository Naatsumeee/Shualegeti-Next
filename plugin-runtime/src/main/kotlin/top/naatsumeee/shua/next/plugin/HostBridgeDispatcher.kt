package top.naatsumeee.shua.next.plugin

import android.content.Context
import android.util.Base64
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import top.naatsumeee.shua.next.contract.AiGateway
import top.naatsumeee.shua.next.contract.AiMessage
import top.naatsumeee.shua.next.contract.AiStreamChunk
import top.naatsumeee.shua.next.contract.AiTaskRole
import top.naatsumeee.shua.next.contract.AssetPackManager
import top.naatsumeee.shua.next.contract.GraphSettings
import top.naatsumeee.shua.next.contract.asset.AssetKind
import top.naatsumeee.shua.next.contract.plugin.PermissionScope
import top.naatsumeee.shua.next.contract.rpc.JsonRpcNotification
import top.naatsumeee.shua.next.contract.rpc.JsonRpcRequest
import top.naatsumeee.shua.next.contract.rpc.JsonRpcResponse
import top.naatsumeee.shua.next.contract.rpc.RpcErrorCodes
import top.naatsumeee.shua.next.contract.sync.UuidV7
import top.naatsumeee.shua.next.contract.uri.ShuaUri
import top.naatsumeee.shua.next.data.DataBuildConfig
import top.naatsumeee.shua.next.data.db.AppDatabase
import top.naatsumeee.shua.next.data.db.AutomationRuleEntity
import top.naatsumeee.shua.next.data.db.KnowledgeBase
import top.naatsumeee.shua.next.data.db.KnowledgeLink
import top.naatsumeee.shua.next.data.db.KnowledgeNode
import top.naatsumeee.shua.next.data.db.PluginKvEntity
import top.naatsumeee.shua.next.data.db.Question
import top.naatsumeee.shua.next.data.db.QuestionBank
import top.naatsumeee.shua.next.data.db.QuestionType
import top.naatsumeee.shua.next.data.db.newSyncMeta
import top.naatsumeee.shua.next.data.model.JsonCodec
import top.naatsumeee.shua.next.data.model.QuestionNote
import top.naatsumeee.shua.next.data.repo.KnowledgeRepository
import top.naatsumeee.shua.next.data.settings.SettingsStore
import top.naatsumeee.shua.next.data.storage.AppStorage
import top.naatsumeee.shua.next.data.storage.AssetStore
import top.naatsumeee.shua.next.ui.sound.Haptics
import top.naatsumeee.shua.next.ui.theme.exportThemeTokens
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

interface PluginHostUiBridge {
    suspend fun pickFileText(): Pair<String, String>?
    suspend fun pickFileBase64(): Pair<String, String>?
    suspend fun exportBinaryFile(suggestedName: String, mimeType: String, bytes: ByteArray): Boolean
    fun closePlugin()
}

/**
 * 统一 JSON-RPC 2.0 HostBridge 分发器：
 * 同时服务 Android WebView、未来 QuickJS 及局域网 PC 浏览器伴侣。
 */
class HostBridgeDispatcher(
    private val context: Context,
    private val db: AppDatabase,
    private val settingsStore: SettingsStore,
    private val assetStore: AssetStore,
    private val assetPackManager: AssetPackManager,
    private val aiGateway: AiGateway,
    private val scope: CoroutineScope,
    private val onOpenUri: (ShuaUri) -> Unit = {},
    private val onToast: (String) -> Unit = {},
    private val dailyAiQuotaPerPlugin: Int = 100
) {
    @Volatile
    var uiBridge: PluginHostUiBridge? = null
    private val knowledgeRepo = KnowledgeRepository(db)
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val activeStreams = ConcurrentHashMap<String, Job>()
    private val subscribedTopics = ConcurrentHashMap<String, MutableSet<String>>()
    private val dailyAiCalls = ConcurrentHashMap<String, Pair<String, Int>>() // pluginId -> (dayKey, count)

    suspend fun dispatchRaw(
        pluginId: String,
        grantedPermissions: Set<String>,
        rawJson: String,
        onNotify: (JsonRpcNotification) -> Unit = {}
    ): String {
        val req = runCatching {
            json.decodeFromString(JsonRpcRequest.serializer(), rawJson)
        }.getOrElse {
            return json.encodeToString(
                JsonRpcResponse.err(null, RpcErrorCodes.PARSE_ERROR, "Invalid JSON-RPC request")
            )
        }
        val resp = dispatch(pluginId, grantedPermissions, req, onNotify)
        return json.encodeToString(resp)
    }

    suspend fun dispatch(
        pluginId: String,
        grantedPermissions: Set<String>,
        req: JsonRpcRequest,
        onNotify: (JsonRpcNotification) -> Unit = {}
    ): JsonRpcResponse {
        val id = req.id
        val params = req.params ?: JsonObject(emptyMap())

        fun requirePerm(perm: PermissionScope): JsonRpcResponse? {
            if (perm.id !in grantedPermissions) {
                return JsonRpcResponse.err(id, RpcErrorCodes.PERMISSION_DENIED, "Missing permission: ${perm.id}")
            }
            return null
        }

        return try {
            when (req.method) {
                /* ---------- host.* ---------- */
                "host.getInfo" -> JsonRpcResponse.ok(id, buildJsonObject {
                    put("hostVersion", DataBuildConfig.versionName)
                    put("hostApiVersion", PluginManager.HOST_API_VERSION)
                    put("platform", "android")
                    put("appId", context.packageName)
                })

                "host.getCapabilities" -> {
                    val caps = mutableListOf("webview.bridge", "ai.text.stream", "ocr.mlkit")
                    if (assetPackManager.isCapabilityReady("pdf.fonts.cn")) caps += "pdf.fonts.cn"
                    JsonRpcResponse.ok(id, buildJsonArray { caps.forEach { add(it) } })
                }

                "host.getThemeTokens" -> {
                    val s = settingsStore.settings.first()
                    val dark = s.darkMode ?: false
                    val dto = exportThemeTokens(s.uiStyle, dark)
                    JsonRpcResponse.ok(id, json.encodeToJsonElement(
                        top.naatsumeee.shua.next.contract.theme.ThemeTokensDto.serializer(), dto
                    ))
                }

                "host.haptic" -> {
                    when (params["type"]?.jsonPrimitive?.contentOrNull) {
                        "ok" -> Haptics.ok()
                        "ng" -> Haptics.ng()
                        else -> Haptics.tick()
                    }
                    JsonRpcResponse.ok(id, JsonPrimitive(true))
                }

                "host.toast" -> {
                    val msg = params["message"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    if (msg.isNotBlank()) onToast(msg)
                    JsonRpcResponse.ok(id, JsonPrimitive(true))
                }

                "host.openUri" -> {
                    val raw = params["uri"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    val uri = ShuaUri.parse(raw)
                        ?: return JsonRpcResponse.err(id, RpcErrorCodes.INVALID_PARAMS, "Invalid shua:// URI")
                    onOpenUri(uri)
                    JsonRpcResponse.ok(id, JsonPrimitive(true))
                }

                "host.pickFile", "host.exportFile" -> {
                    JsonRpcResponse.err(id, RpcErrorCodes.CAPABILITY_MISSING, "SAF file dialog requires UI host binding")
                }

                "host.close" -> {
                    uiBridge?.closePlugin()
                    JsonRpcResponse.ok(id, JsonPrimitive(true))
                }

                "host.pickFileText" -> {
                    val ui = uiBridge ?: return JsonRpcResponse.err(id, RpcErrorCodes.CAPABILITY_MISSING, "UI host not attached")
                    val picked = ui.pickFileText()
                    if (picked == null) {
                        JsonRpcResponse.ok(id, kotlinx.serialization.json.JsonNull)
                    } else {
                        JsonRpcResponse.ok(id, buildJsonObject {
                            put("fileName", picked.first)
                            put("text", picked.second)
                        })
                    }
                }

                "host.pickFileBase64" -> {
                    val ui = uiBridge ?: return JsonRpcResponse.err(id, RpcErrorCodes.CAPABILITY_MISSING, "UI host not attached")
                    val picked = ui.pickFileBase64()
                    if (picked == null) {
                        JsonRpcResponse.ok(id, kotlinx.serialization.json.JsonNull)
                    } else {
                        JsonRpcResponse.ok(id, buildJsonObject {
                            put("fileName", picked.first)
                            put("dataBase64", picked.second)
                        })
                    }
                }

                "host.exportBinaryFile" -> {
                    val ui = uiBridge ?: return JsonRpcResponse.err(id, RpcErrorCodes.CAPABILITY_MISSING, "UI host not attached")
                    val name = params["fileName"]?.jsonPrimitive?.contentOrNull?.ifBlank { null } ?: "export.bin"
                    val mime = params["mimeType"]?.jsonPrimitive?.contentOrNull?.ifBlank { null } ?: "application/octet-stream"
                    val b64 = params["dataBase64"]?.jsonPrimitive?.contentOrNull
                    val utf8 = params["textUtf8"]?.jsonPrimitive?.contentOrNull
                    val bytes = when {
                        b64 != null -> Base64.decode(b64, Base64.DEFAULT)
                        utf8 != null -> utf8.toByteArray(Charsets.UTF_8)
                        else -> return JsonRpcResponse.err(id, RpcErrorCodes.INVALID_PARAMS, "Missing dataBase64 or textUtf8")
                    }
                    val ok = ui.exportBinaryFile(name, mime, bytes)
                    JsonRpcResponse.ok(id, JsonPrimitive(ok))
                }

                /* ---------- bank.* ---------- */
                "bank.list" -> {
                    requirePerm(PermissionScope.BANK_READ)?.let { return it }
                    val banks = db.bankDao().observeAll().first().filter { !it.archived && !it.isGroup }
                    JsonRpcResponse.ok(id, buildJsonArray {
                        banks.forEach { b ->
                            add(buildJsonObject {
                                put("id", b.id)
                                put("uri", ShuaUri.bank(b.uuid).toString())
                                put("uuid", b.uuid)
                                put("name", b.name)
                                put("questionCount", b.questionCount)
                                put("sourceFileName", b.sourceFileName)
                                put("aiCategory", b.aiCategory)
                                put("aiKbId", b.aiKbId)
                            })
                        }
                    })
                }

                "bank.getQuestionsFull" -> {
                    requirePerm(PermissionScope.BANK_READ)?.let { return it }
                    val bankId = params["bankId"]?.jsonPrimitive?.contentOrNull?.toLongOrNull()
                        ?: return JsonRpcResponse.err(id, RpcErrorCodes.INVALID_PARAMS, "Invalid bankId")
                    val offset = (params["offset"]?.jsonPrimitive?.intOrNull ?: 0).coerceAtLeast(0)
                    val limit = (params["limit"]?.jsonPrimitive?.intOrNull ?: 200).coerceIn(1, 500)
                    val list = db.questionDao().getByBank(bankId).drop(offset).take(limit)
                    JsonRpcResponse.ok(id, buildJsonArray {
                        list.forEach { q ->
                            add(buildJsonObject {
                                put("id", q.id)
                                put("uuid", q.uuid)
                                put("chapter", q.chapter)
                                put("type", q.type.name)
                                put("stem", q.stem)
                                put("optionsJson", q.optionsJson)
                                put("answer", q.answer)
                                put("analysis", q.analysis)
                            })
                        }
                    })
                }

                "bank.createAiBank" -> {
                    requirePerm(PermissionScope.BANK_WRITE)?.let { return it }
                    val name = params["name"]?.jsonPrimitive?.contentOrNull?.trim()?.ifBlank { null }
                        ?: return JsonRpcResponse.err(id, RpcErrorCodes.INVALID_PARAMS, "Missing name")
                    val aiCategory = params["aiCategory"]?.jsonPrimitive?.contentOrNull?.trim()?.ifBlank { null } ?: "AI出题"
                    val aiKbId = params["aiKbId"]?.jsonPrimitive?.contentOrNull?.toLongOrNull()
                    val qArr = params["questions"]?.jsonArray
                        ?: return JsonRpcResponse.err(id, RpcErrorCodes.INVALID_PARAMS, "Missing questions")
                    val now = System.currentTimeMillis()
                    val bankMeta = newSyncMeta(now)
                    val bankId = db.bankDao().insert(
                        QuestionBank(
                            name = name,
                            sourceFileName = params["sourceFileName"]?.jsonPrimitive?.contentOrNull,
                            questionCount = qArr.size,
                            aiCategory = aiCategory,
                            aiKbId = aiKbId,
                            showOnHome = false,
                            sync = bankMeta
                        )
                    )
                    val entities = qArr.mapIndexed { idx, el ->
                        val o = el.jsonObject
                        val qType = runCatching {
                            QuestionType.valueOf(o["type"]?.jsonPrimitive?.contentOrNull?.uppercase() ?: "SINGLE")
                        }.getOrDefault(QuestionType.SINGLE)
                        val nodeIds = o["knowledgeNodeIds"]?.jsonArray?.mapNotNull { it.jsonPrimitive.contentOrNull?.toLongOrNull() }.orEmpty()
                        val tags = o["knowledgeTags"]?.jsonArray?.mapNotNull { it.jsonPrimitive.contentOrNull }.orEmpty()
                        Question(
                            bankId = bankId,
                            orderInBank = idx,
                            type = qType,
                            stem = o["stem"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                            optionsJson = o["optionsJson"]?.jsonPrimitive?.contentOrNull ?: o["options"]?.toString(),
                            answer = o["answer"]?.jsonPrimitive?.contentOrNull,
                            analysis = o["analysis"]?.jsonPrimitive?.contentOrNull,
                            chapter = o["chapter"]?.jsonPrimitive?.contentOrNull,
                            aiGenerated = true,
                            knowledgeNodeIdsJson = nodeIds.takeIf { it.isNotEmpty() }?.let { JsonCodec.encodeIdList(it) },
                            knowledgeTagsJson = tags.takeIf { it.isNotEmpty() }?.let { JsonCodec.encodeStringList(it) },
                            sync = newSyncMeta(now)
                        )
                    }
                    if (entities.isNotEmpty()) db.questionDao().insertAll(entities)
                    JsonRpcResponse.ok(id, buildJsonObject {
                        put("bankId", bankId)
                        put("bankUuid", bankMeta.uuid)
                        put("bankUri", ShuaUri.bank(bankMeta.uuid).toString())
                        put("questionCount", entities.size)
                    })
                }

                "bank.listAiBanks" -> {
                    requirePerm(PermissionScope.BANK_READ)?.let { return it }
                    val filterKbId = params["kbId"]?.jsonPrimitive?.contentOrNull?.toLongOrNull()
                    val filterBankId = params["bankId"]?.jsonPrimitive?.contentOrNull?.toLongOrNull()
                    val banks = db.bankDao().observeAll().first().filter { b ->
                        b.aiCategory != null && !b.archived &&
                            (filterKbId == null || b.aiKbId == filterKbId) &&
                            (filterBankId == null || b.id == filterBankId)
                    }
                    JsonRpcResponse.ok(id, buildJsonArray {
                        banks.forEach { b ->
                            val qs = db.questionDao().getByBank(b.id)
                            val attempts = db.recordDao().attemptsByBank(b.id)
                            val latestByQ = attempts.groupBy { it.questionId }.mapValues { (_, list) -> list.maxByOrNull { it.answeredAt } }
                            val answered = latestByQ.size
                            val correct = latestByQ.values.count { it != null && it.correctKnown && it.correct }
                            add(buildJsonObject {
                                put("bankId", b.id)
                                put("bankUri", ShuaUri.bank(b.uuid).toString())
                                put("name", b.name)
                                put("aiCategory", b.aiCategory)
                                put("aiKbId", b.aiKbId)
                                put("questionCount", qs.size)
                                put("answeredCount", answered)
                                put("correctCount", correct)
                                put("createdAt", b.createdAt)
                            })
                        }
                    })
                }

                /* ---------- knowledge.* ---------- */
                "knowledge.listBases" -> {
                    requirePerm(PermissionScope.KNOWLEDGE_READ)?.let { return it }
                    val bases = db.knowledgeDao().allBases()
                    JsonRpcResponse.ok(id, buildJsonArray {
                        bases.forEach { kb ->
                            add(buildJsonObject {
                                put("id", kb.id)
                                put("uuid", kb.uuid)
                                put("uri", ShuaUri.kb(kb.uuid).toString())
                                put("name", kb.name)
                                put("description", kb.description)
                                put("sourceBankId", kb.sourceBankId)
                                put("sourceFileName", kb.sourceFileName)
                                put("styleKey", kb.styleKey)
                                put("customStylePrompt", kb.customStylePrompt)
                                put("nodeCount", kb.nodeCount)
                                put("status", kb.status)
                                put("buildProgress", kb.buildProgress)
                                put("buildTotal", kb.buildTotal)
                                put("buildMessage", kb.buildMessage)
                                put("updatedAt", kb.updatedAt)
                            })
                        }
                    })
                }

                "knowledge.createBase" -> {
                    requirePerm(PermissionScope.KNOWLEDGE_WRITE)?.let { return it }
                    val name = params["name"]?.jsonPrimitive?.contentOrNull?.trim()?.ifBlank { null } ?: "未命名知识库"
                    val desc = params["description"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    val sourceBankId = params["sourceBankId"]?.jsonPrimitive?.contentOrNull?.toLongOrNull()
                    val sourceFileName = params["sourceFileName"]?.jsonPrimitive?.contentOrNull
                    val styleKey = params["styleKey"]?.jsonPrimitive?.contentOrNull?.ifBlank { null } ?: "EXAM_CRAM"
                    val customPrompt = params["customStylePrompt"]?.jsonPrimitive?.contentOrNull
                    val status = params["status"]?.jsonPrimitive?.contentOrNull?.ifBlank { null } ?: "READY"
                    val now = System.currentTimeMillis()
                    val meta = newSyncMeta(now)
                    val kbId = db.knowledgeDao().insertBase(
                        KnowledgeBase(
                            name = name,
                            description = desc,
                            sourceBankId = sourceBankId,
                            sourceFileName = sourceFileName,
                            styleKey = styleKey,
                            customStylePrompt = customPrompt,
                            status = status,
                            sync = meta
                        )
                    )
                    JsonRpcResponse.ok(id, buildJsonObject {
                        put("id", kbId)
                        put("uuid", meta.uuid)
                    })
                }

                "knowledge.updateBase" -> {
                    requirePerm(PermissionScope.KNOWLEDGE_WRITE)?.let { return it }
                    val kbId = params["kbId"]?.jsonPrimitive?.contentOrNull?.toLongOrNull()
                        ?: return JsonRpcResponse.err(id, RpcErrorCodes.INVALID_PARAMS, "Invalid kbId")
                    val cur = db.knowledgeDao().getBase(kbId)
                        ?: return JsonRpcResponse.err(id, RpcErrorCodes.NOT_FOUND, "KnowledgeBase not found")
                    val next = cur.copy(
                        name = params["name"]?.jsonPrimitive?.contentOrNull?.trim()?.ifBlank { null } ?: cur.name,
                        description = params["description"]?.jsonPrimitive?.contentOrNull ?: cur.description,
                        styleKey = params["styleKey"]?.jsonPrimitive?.contentOrNull ?: cur.styleKey,
                        customStylePrompt = if (params.containsKey("customStylePrompt")) params["customStylePrompt"]?.jsonPrimitive?.contentOrNull else cur.customStylePrompt,
                        status = params["status"]?.jsonPrimitive?.contentOrNull ?: cur.status
                    )
                    knowledgeRepo.updateBaseMeta(next)
                    JsonRpcResponse.ok(id, JsonPrimitive(true))
                }

                "knowledge.deleteBase" -> {
                    requirePerm(PermissionScope.KNOWLEDGE_WRITE)?.let { return it }
                    val kbId = params["kbId"]?.jsonPrimitive?.contentOrNull?.toLongOrNull()
                        ?: return JsonRpcResponse.err(id, RpcErrorCodes.INVALID_PARAMS, "Invalid kbId")
                    knowledgeRepo.deleteBase(kbId)
                    JsonRpcResponse.ok(id, JsonPrimitive(true))
                }

                "knowledge.getNodes" -> {
                    requirePerm(PermissionScope.KNOWLEDGE_READ)?.let { return it }
                    val kbId = params["kbId"]?.jsonPrimitive?.contentOrNull?.toLongOrNull()
                        ?: return JsonRpcResponse.err(id, RpcErrorCodes.INVALID_PARAMS, "Invalid kbId")
                    val nodes = db.knowledgeDao().nodesOf(kbId)
                    JsonRpcResponse.ok(id, buildJsonArray {
                        nodes.forEach { n ->
                            add(buildJsonObject {
                                put("id", n.id)
                                put("uuid", n.uuid)
                                put("uri", ShuaUri.kbNode(n.uuid).toString())
                                put("kbId", n.kbId)
                                put("parentId", n.parentId)
                                put("orderIndex", n.orderIndex)
                                put("title", n.title)
                                put("summary", n.summary)
                                put("contentMarkdown", n.contentMarkdown)
                                put("keywords", buildJsonArray {
                                    JsonCodec.decodeStringList(n.keywordsJson).forEach { add(it) }
                                })
                                put("masteryCorrect", n.masteryCorrect)
                                put("masteryTotal", n.masteryTotal)
                            })
                        }
                    })
                }

                "knowledge.getLinks" -> {
                    requirePerm(PermissionScope.KNOWLEDGE_READ)?.let { return it }
                    val kbId = params["kbId"]?.jsonPrimitive?.contentOrNull?.toLongOrNull()
                        ?: return JsonRpcResponse.err(id, RpcErrorCodes.INVALID_PARAMS, "Invalid kbId")
                    val links = db.knowledgeDao().linksOf(kbId)
                    JsonRpcResponse.ok(id, buildJsonArray {
                        links.forEach { l ->
                            add(buildJsonObject {
                                put("id", l.id)
                                put("kbId", l.kbId)
                                put("fromNodeId", l.fromNodeId)
                                put("toNodeId", l.toNodeId)
                                put("relationLabel", l.relationLabel)
                                put("weight", l.weight)
                            })
                        }
                    })
                }

                "knowledge.addNode" -> {
                    requirePerm(PermissionScope.KNOWLEDGE_WRITE)?.let { return it }
                    val kbId = params["kbId"]?.jsonPrimitive?.contentOrNull?.toLongOrNull()
                        ?: return JsonRpcResponse.err(id, RpcErrorCodes.INVALID_PARAMS, "Invalid kbId")
                    val parentId = params["parentId"]?.jsonPrimitive?.contentOrNull?.toLongOrNull()
                    val title = params["title"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    val summary = params["summary"]?.jsonPrimitive?.contentOrNull
                    val md = params["contentMarkdown"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    val kws = params["keywords"]?.jsonArray?.mapNotNull { it.jsonPrimitive.contentOrNull }.orEmpty()
                    val nodeId = knowledgeRepo.addManualNode(kbId, parentId, title, summary, md, kws)
                    val node = db.knowledgeDao().getNode(nodeId)
                    JsonRpcResponse.ok(id, buildJsonObject {
                        put("id", nodeId)
                        put("uuid", node?.uuid)
                    })
                }

                "knowledge.updateNode" -> {
                    requirePerm(PermissionScope.KNOWLEDGE_WRITE)?.let { return it }
                    val nodeId = params["nodeId"]?.jsonPrimitive?.contentOrNull?.toLongOrNull()
                        ?: return JsonRpcResponse.err(id, RpcErrorCodes.INVALID_PARAMS, "Invalid nodeId")
                    val cur = db.knowledgeDao().getNode(nodeId)
                        ?: return JsonRpcResponse.err(id, RpcErrorCodes.NOT_FOUND, "Node not found")
                    val kws = params["keywords"]?.jsonArray?.mapNotNull { it.jsonPrimitive.contentOrNull }
                    val updated = cur.copy(
                        title = params["title"]?.jsonPrimitive?.contentOrNull?.trim()?.ifBlank { null } ?: cur.title,
                        summary = if (params.containsKey("summary")) params["summary"]?.jsonPrimitive?.contentOrNull?.trim()?.ifBlank { null } else cur.summary,
                        contentMarkdown = params["contentMarkdown"]?.jsonPrimitive?.contentOrNull ?: cur.contentMarkdown,
                        keywordsJson = if (kws != null) JsonCodec.encodeStringList(kws) else cur.keywordsJson,
                        parentId = if (params.containsKey("parentId")) params["parentId"]?.jsonPrimitive?.contentOrNull?.toLongOrNull()?.takeIf { it != nodeId } else cur.parentId
                    )
                    knowledgeRepo.updateNode(updated)
                    JsonRpcResponse.ok(id, JsonPrimitive(true))
                }

                "knowledge.deleteNode" -> {
                    requirePerm(PermissionScope.KNOWLEDGE_WRITE)?.let { return it }
                    val kbId = params["kbId"]?.jsonPrimitive?.contentOrNull?.toLongOrNull()
                        ?: return JsonRpcResponse.err(id, RpcErrorCodes.INVALID_PARAMS, "Invalid kbId")
                    val nodeId = params["nodeId"]?.jsonPrimitive?.contentOrNull?.toLongOrNull()
                        ?: return JsonRpcResponse.err(id, RpcErrorCodes.INVALID_PARAMS, "Invalid nodeId")
                    knowledgeRepo.deleteNodeSubtree(kbId, nodeId)
                    JsonRpcResponse.ok(id, JsonPrimitive(true))
                }

                "knowledge.replaceTree" -> {
                    requirePerm(PermissionScope.KNOWLEDGE_WRITE)?.let { return it }
                    val kbId = params["kbId"]?.jsonPrimitive?.contentOrNull?.toLongOrNull()
                        ?: return JsonRpcResponse.err(id, RpcErrorCodes.INVALID_PARAMS, "Invalid kbId")
                    val nodesArr = params["nodes"]?.jsonArray
                        ?: return JsonRpcResponse.err(id, RpcErrorCodes.INVALID_PARAMS, "Missing nodes")
                    val linksArr = params["links"]?.jsonArray
                    val drafts = nodesArr.map { el ->
                        val o = el.jsonObject
                        top.naatsumeee.shua.next.data.knowledge.KnowledgeJsonParser.NodeDraft(
                            tempId = o["tempId"]?.jsonPrimitive?.contentOrNull ?: UUID.randomUUID().toString(),
                            parentTempId = o["parentTempId"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() },
                            title = o["title"]?.jsonPrimitive?.contentOrNull?.ifBlank { null } ?: "未命名知识点",
                            summary = o["summary"]?.jsonPrimitive?.contentOrNull,
                            contentMarkdown = o["contentMarkdown"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                            keywords = o["keywords"]?.jsonArray?.mapNotNull { it.jsonPrimitive.contentOrNull }.orEmpty(),
                            sourceQuestionIds = o["sourceQuestionIds"]?.jsonArray?.mapNotNull { it.jsonPrimitive.contentOrNull?.toLongOrNull() }.orEmpty()
                        )
                    }
                    val linkDrafts = linksArr.orEmpty().mapNotNull { el ->
                        val o = el.jsonObject
                        val from = o["fromTempId"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                        val to = o["toTempId"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                        top.naatsumeee.shua.next.data.knowledge.KnowledgeJsonParser.LinkDraft(
                            fromTempId = from,
                            toTempId = to,
                            relationLabel = o["relationLabel"]?.jsonPrimitive?.contentOrNull ?: "相关",
                            weight = o["weight"]?.jsonPrimitive?.floatOrNull ?: 1f
                        )
                    }
                    knowledgeRepo.clearContentForRebuild(kbId)
                    val idMap = knowledgeRepo.insertBatch(
                        kbId = kbId,
                        parentOverride = null,
                        batch = top.naatsumeee.shua.next.data.knowledge.KnowledgeJsonParser.ParsedKnowledgeBatch(
                            nodes = drafts,
                            links = linkDrafts
                        )
                    )
                    db.knowledgeDao().getBase(kbId)?.let { cur ->
                        knowledgeRepo.updateBaseMeta(cur.copy(status = "READY", nodeCount = idMap.size))
                    }
                    JsonRpcResponse.ok(id, buildJsonObject { put("insertedCount", idMap.size) })
                }

                "knowledge.addLink" -> {
                    requirePerm(PermissionScope.KNOWLEDGE_WRITE)?.let { return it }
                    val kbId = params["kbId"]?.jsonPrimitive?.contentOrNull?.toLongOrNull()
                        ?: return JsonRpcResponse.err(id, RpcErrorCodes.INVALID_PARAMS, "Invalid kbId")
                    val fromId = params["fromNodeId"]?.jsonPrimitive?.contentOrNull?.toLongOrNull()
                        ?: return JsonRpcResponse.err(id, RpcErrorCodes.INVALID_PARAMS, "Invalid fromNodeId")
                    val toId = params["toNodeId"]?.jsonPrimitive?.contentOrNull?.toLongOrNull()
                        ?: return JsonRpcResponse.err(id, RpcErrorCodes.INVALID_PARAMS, "Invalid toNodeId")
                    val label = params["relationLabel"]?.jsonPrimitive?.contentOrNull ?: "相关"
                    knowledgeRepo.addLink(kbId, fromId, toId, label)
                    JsonRpcResponse.ok(id, JsonPrimitive(true))
                }

                "knowledge.deleteLink" -> {
                    requirePerm(PermissionScope.KNOWLEDGE_WRITE)?.let { return it }
                    val linkId = params["linkId"]?.jsonPrimitive?.contentOrNull?.toLongOrNull()
                        ?: return JsonRpcResponse.err(id, RpcErrorCodes.INVALID_PARAMS, "Invalid linkId")
                    knowledgeRepo.deleteLink(linkId)
                    JsonRpcResponse.ok(id, JsonPrimitive(true))
                }

                "knowledge.listStylePresets" -> {
                    requirePerm(PermissionScope.KNOWLEDGE_READ)?.let { return it }
                    val presets = db.knowledgeDao().allStylePresets()
                    JsonRpcResponse.ok(id, buildJsonArray {
                        presets.forEach { p ->
                            add(buildJsonObject {
                                put("id", p.id)
                                put("name", p.name)
                                put("prompt", p.prompt)
                            })
                        }
                    })
                }

                "knowledge.saveStylePreset" -> {
                    requirePerm(PermissionScope.KNOWLEDGE_WRITE)?.let { return it }
                    val name = params["name"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    val prompt = params["prompt"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    val pid = knowledgeRepo.saveStylePreset(name, prompt)
                    JsonRpcResponse.ok(id, buildJsonObject { put("id", pid) })
                }

                "knowledge.deleteStylePreset" -> {
                    requirePerm(PermissionScope.KNOWLEDGE_WRITE)?.let { return it }
                    val pid = params["presetId"]?.jsonPrimitive?.contentOrNull?.toLongOrNull()
                        ?: return JsonRpcResponse.err(id, RpcErrorCodes.INVALID_PARAMS, "Invalid presetId")
                    knowledgeRepo.deleteStylePreset(pid)
                    JsonRpcResponse.ok(id, JsonPrimitive(true))
                }

                "knowledge.exportKbkBase64" -> {
                    requirePerm(PermissionScope.KNOWLEDGE_READ)?.let { return it }
                    val kbId = params["kbId"]?.jsonPrimitive?.contentOrNull?.toLongOrNull()
                        ?: return JsonRpcResponse.err(id, RpcErrorCodes.INVALID_PARAMS, "Invalid kbId")
                    val bytes = knowledgeRepo.exportKbkBytes(kbId, assetStore)
                    JsonRpcResponse.ok(id, JsonPrimitive(Base64.encodeToString(bytes, Base64.NO_WRAP)))
                }

                "knowledge.importKbkBase64" -> {
                    requirePerm(PermissionScope.KNOWLEDGE_WRITE)?.let { return it }
                    val b64 = params["dataBase64"]?.jsonPrimitive?.contentOrNull
                        ?: return JsonRpcResponse.err(id, RpcErrorCodes.INVALID_PARAMS, "Missing dataBase64")
                    val fallbackName = params["fileName"]?.jsonPrimitive?.contentOrNull
                    val newKbId = knowledgeRepo.importKbkBytes(Base64.decode(b64, Base64.DEFAULT), assetStore, fallbackName)
                    JsonRpcResponse.ok(id, buildJsonObject { put("kbId", newKbId) })
                }

                "knowledge.getGraphSettings" -> {
                    requirePerm(PermissionScope.KNOWLEDGE_READ)?.let { return it }
                    val gs = settingsStore.settings.first().graphSettings
                    JsonRpcResponse.ok(id, json.encodeToJsonElement(GraphSettings.serializer(), gs))
                }

                "knowledge.setGraphSettings" -> {
                    requirePerm(PermissionScope.KNOWLEDGE_WRITE)?.let { return it }
                    val gs = json.decodeFromJsonElement(GraphSettings.serializer(), params)
                    settingsStore.setGraphSettings(gs)
                    JsonRpcResponse.ok(id, JsonPrimitive(true))
                }

                /* ---------- data.* ---------- */
                "data.listBanks" -> {
                    requirePerm(PermissionScope.BANK_READ)?.let { return it }
                    val includeArchived = params["includeArchived"]?.jsonPrimitive?.booleanOrNull ?: false
                    val banks = db.bankDao().observeAll().first()
                        .filter { includeArchived || !it.archived }
                    JsonRpcResponse.ok(id, buildJsonArray {
                        banks.forEach { b ->
                            add(buildJsonObject {
                                put("uri", ShuaUri.bank(b.uuid).toString())
                                put("uuid", b.uuid)
                                put("name", b.name)
                                put("questionCount", b.questionCount)
                                put("isGroup", b.isGroup)
                                put("archived", b.archived)
                            })
                        }
                    })
                }

                "data.getQuestion" -> {
                    requirePerm(PermissionScope.BANK_READ)?.let { return it }
                    val qUuid = extractUuid(params["uri"]?.jsonPrimitive?.contentOrNull, "question")
                        ?: return JsonRpcResponse.err(id, RpcErrorCodes.INVALID_PARAMS, "Invalid question URI")
                    val q = db.questionDao().getByUuid(qUuid)
                        ?: return JsonRpcResponse.err(id, RpcErrorCodes.NOT_FOUND, "Question not found")
                    val atts = assetStore.listByOwner(ShuaUri.question(q.uuid))
                    JsonRpcResponse.ok(id, buildJsonObject {
                        put("uri", ShuaUri.question(q.uuid).toString())
                        put("uuid", q.uuid)
                        put("type", q.type.name)
                        put("chapter", q.chapter)
                        put("stem", q.stem)
                        put("optionsJson", q.optionsJson)
                        put("answer", q.answer)
                        put("analysis", q.analysis)
                        put("attachments", buildJsonArray {
                            atts.forEach { a ->
                                add(buildJsonObject {
                                    put("assetUri", ShuaUri.asset(a.assetUuid).toString())
                                    put("role", a.role)
                                    put("caption", a.caption)
                                })
                            }
                        })
                    })
                }

                "data.queryQuestions" -> {
                    requirePerm(PermissionScope.BANK_READ)?.let { return it }
                    val bankUuid = extractUuid(params["bankUri"]?.jsonPrimitive?.contentOrNull, "bank")
                        ?: return JsonRpcResponse.err(id, RpcErrorCodes.INVALID_PARAMS, "Invalid bankUri")
                    val bank = db.bankDao().getByUuid(bankUuid)
                        ?: return JsonRpcResponse.err(id, RpcErrorCodes.NOT_FOUND, "Bank not found")
                    val chapter = params["chapter"]?.jsonPrimitive?.contentOrNull
                    val keyword = params["keyword"]?.jsonPrimitive?.contentOrNull
                    val limit = (params["limit"]?.jsonPrimitive?.intOrNull ?: 50).coerceIn(1, 200)
                    val offset = (params["offset"]?.jsonPrimitive?.intOrNull ?: 0).coerceAtLeast(0)
                    val list = db.questionDao().getByBank(bank.id)
                        .filter { chapter == null || it.chapter == chapter }
                        .filter { keyword == null || it.stem.contains(keyword, ignoreCase = true) }
                        .drop(offset)
                        .take(limit)
                    JsonRpcResponse.ok(id, buildJsonArray {
                        list.forEach { q ->
                            add(buildJsonObject {
                                put("uri", ShuaUri.question(q.uuid).toString())
                                put("uuid", q.uuid)
                                put("type", q.type.name)
                                put("chapter", q.chapter)
                                put("stem", q.stem)
                            })
                        }
                    })
                }

                "data.listWrongQuestions" -> {
                    requirePerm(PermissionScope.BANK_READ)?.let { return it }
                    val onlyUnmastered = params["onlyUnmastered"]?.jsonPrimitive?.booleanOrNull ?: true
                    val limit = (params["limit"]?.jsonPrimitive?.intOrNull ?: 50).coerceIn(1, 200)
                    val wrongs = db.recordDao().allWrong()
                        .filter { !onlyUnmastered || !it.mastered }
                        .take(limit)
                    val qs = db.questionDao().getByIds(wrongs.map { it.questionId }).associateBy { it.id }
                    JsonRpcResponse.ok(id, buildJsonArray {
                        wrongs.forEach { w ->
                            val q = qs[w.questionId] ?: return@forEach
                            add(buildJsonObject {
                                put("uri", ShuaUri.question(q.uuid).toString())
                                put("stem", q.stem)
                                put("wrongCount", w.wrongCount)
                                put("mastered", w.mastered)
                            })
                        }
                    })
                }

                "data.appendQuestionNote" -> {
                    requirePerm(PermissionScope.NOTE_WRITE)?.let { return it }
                    val qUuid = extractUuid(params["questionUri"]?.jsonPrimitive?.contentOrNull, "question")
                        ?: return JsonRpcResponse.err(id, RpcErrorCodes.INVALID_PARAMS, "Invalid questionUri")
                    val content = params["content"]?.jsonPrimitive?.contentOrNull?.trim()
                        ?.takeIf { it.isNotEmpty() }
                        ?: return JsonRpcResponse.err(id, RpcErrorCodes.INVALID_PARAMS, "Note content empty")
                    val q = db.questionDao().getByUuid(qUuid)
                        ?: return JsonRpcResponse.err(id, RpcErrorCodes.NOT_FOUND, "Question not found")
                    val notes = JsonCodec.decodeNotes(q.notesJson).toMutableList()
                    val note = QuestionNote(
                        id = UUID.randomUUID().toString(),
                        content = content,
                        createdAt = System.currentTimeMillis()
                    )
                    notes += note
                    db.questionDao().update(q.copy(notesJson = JsonCodec.encodeNotes(notes)))
                    JsonRpcResponse.ok(id, buildJsonObject { put("noteId", note.id) })
                }

                "data.getKnowledgeTree" -> {
                    requirePerm(PermissionScope.KNOWLEDGE_READ)?.let { return it }
                    val kbUuid = extractUuid(params["kbUri"]?.jsonPrimitive?.contentOrNull, "kb")
                        ?: return JsonRpcResponse.err(id, RpcErrorCodes.INVALID_PARAMS, "Invalid kbUri")
                    val kb = db.knowledgeDao().getBaseByUuid(kbUuid)
                        ?: return JsonRpcResponse.err(id, RpcErrorCodes.NOT_FOUND, "Knowledge base not found")
                    val nodes = db.knowledgeDao().nodesOf(kb.id)
                    JsonRpcResponse.ok(id, buildJsonObject {
                        put("kbUri", ShuaUri.kb(kb.uuid).toString())
                        put("name", kb.name)
                        put("nodes", buildJsonArray {
                            nodes.forEach { n ->
                                add(buildJsonObject {
                                    put("uri", ShuaUri.kbNode(n.uuid).toString())
                                    put("uuid", n.uuid)
                                    put("title", n.title)
                                    put("summary", n.summary)
                                })
                            }
                        })
                    })
                }

                "data.getKnowledgeNode" -> {
                    requirePerm(PermissionScope.KNOWLEDGE_READ)?.let { return it }
                    val nodeUuid = extractUuid(params["nodeUri"]?.jsonPrimitive?.contentOrNull, "kb-node")
                        ?: return JsonRpcResponse.err(id, RpcErrorCodes.INVALID_PARAMS, "Invalid nodeUri")
                    val node = db.knowledgeDao().getNodeByUuid(nodeUuid)
                        ?: return JsonRpcResponse.err(id, RpcErrorCodes.NOT_FOUND, "Node not found")
                    JsonRpcResponse.ok(id, buildJsonObject {
                        put("uri", ShuaUri.kbNode(node.uuid).toString())
                        put("title", node.title)
                        put("summary", node.summary)
                        put("contentMarkdown", node.contentMarkdown)
                        put("masteryCorrect", node.masteryCorrect)
                        put("masteryTotal", node.masteryTotal)
                    })
                }

                /* ---------- asset.* ---------- */
                "asset.save" -> {
                    requirePerm(PermissionScope.ATTACHMENT_WRITE)?.let { return it }
                    val kindStr = params["kind"]?.jsonPrimitive?.contentOrNull ?: "CUSTOM"
                    val kind = runCatching { AssetKind.valueOf(kindStr.uppercase()) }.getOrDefault(AssetKind.CUSTOM)
                    val mime = params["mimeType"]?.jsonPrimitive?.contentOrNull ?: "application/octet-stream"
                    val b64 = params["dataBase64"]?.jsonPrimitive?.contentOrNull
                    val utf8 = params["textUtf8"]?.jsonPrimitive?.contentOrNull
                    val bytes = when {
                        b64 != null -> Base64.decode(b64, Base64.DEFAULT)
                        utf8 != null -> utf8.toByteArray(Charsets.UTF_8)
                        else -> return JsonRpcResponse.err(id, RpcErrorCodes.INVALID_PARAMS, "Missing dataBase64 or textUtf8")
                    }
                    val saved = assetStore.saveAsset(kind, mime, bytes, metaJson = params["meta"]?.toString())
                    JsonRpcResponse.ok(id, buildJsonObject {
                        put("assetUri", ShuaUri.asset(saved.uuid).toString())
                        put("uuid", saved.uuid)
                        put("sha256", saved.sha256)
                    })
                }

                "asset.getMeta" -> {
                    val assetUuid = extractUuid(params["assetUri"]?.jsonPrimitive?.contentOrNull, "asset")
                        ?: return JsonRpcResponse.err(id, RpcErrorCodes.INVALID_PARAMS, "Invalid assetUri")
                    val a = db.assetDao().getAsset(assetUuid)
                        ?: return JsonRpcResponse.err(id, RpcErrorCodes.NOT_FOUND, "Asset not found")
                    JsonRpcResponse.ok(id, buildJsonObject {
                        put("uuid", a.uuid)
                        put("kind", a.kind)
                        put("mimeType", a.mimeType)
                        put("byteSize", a.byteSize)
                        put("sha256", a.sha256)
                    })
                }

                "asset.getLocalUrl" -> {
                    val assetUuid = extractUuid(params["assetUri"]?.jsonPrimitive?.contentOrNull, "asset")
                        ?: return JsonRpcResponse.err(id, RpcErrorCodes.INVALID_PARAMS, "Invalid assetUri")
                    val a = db.assetDao().getAsset(assetUuid)
                        ?: return JsonRpcResponse.err(id, RpcErrorCodes.NOT_FOUND, "Asset not found")
                    JsonRpcResponse.ok(id, JsonPrimitive("https://plugin.shua.local/host-assets/${a.relativePath}"))
                }

                "asset.attach" -> {
                    requirePerm(PermissionScope.ATTACHMENT_WRITE)?.let { return it }
                    val ownerUri = params["ownerUri"]?.jsonPrimitive?.contentOrNull?.let(ShuaUri::parse)
                        ?: return JsonRpcResponse.err(id, RpcErrorCodes.INVALID_PARAMS, "Invalid ownerUri")
                    val assetUuid = extractUuid(params["assetUri"]?.jsonPrimitive?.contentOrNull, "asset")
                        ?: return JsonRpcResponse.err(id, RpcErrorCodes.INVALID_PARAMS, "Invalid assetUri")
                    val role = params["role"]?.jsonPrimitive?.contentOrNull ?: "attachment"
                    val caption = params["caption"]?.jsonPrimitive?.contentOrNull
                    val att = assetStore.attach(ownerUri, assetUuid, role, caption = caption)
                    JsonRpcResponse.ok(id, buildJsonObject { put("attachmentUuid", att.uuid) })
                }

                "asset.detach" -> {
                    requirePerm(PermissionScope.ATTACHMENT_WRITE)?.let { return it }
                    val ownerUri = params["ownerUri"]?.jsonPrimitive?.contentOrNull?.let(ShuaUri::parse)
                        ?: return JsonRpcResponse.err(id, RpcErrorCodes.INVALID_PARAMS, "Invalid ownerUri")
                    val assetUuid = extractUuid(params["assetUri"]?.jsonPrimitive?.contentOrNull, "asset")
                        ?: return JsonRpcResponse.err(id, RpcErrorCodes.INVALID_PARAMS, "Invalid assetUri")
                    assetStore.detach(ownerUri, assetUuid)
                    JsonRpcResponse.ok(id, JsonPrimitive(true))
                }

                "asset.listByOwner" -> {
                    requirePerm(PermissionScope.BANK_READ)?.let { return it }
                    val ownerUri = params["ownerUri"]?.jsonPrimitive?.contentOrNull?.let(ShuaUri::parse)
                        ?: return JsonRpcResponse.err(id, RpcErrorCodes.INVALID_PARAMS, "Invalid ownerUri")
                    val role = params["role"]?.jsonPrimitive?.contentOrNull
                    val list = assetStore.listByOwner(ownerUri, role)
                    JsonRpcResponse.ok(id, buildJsonArray {
                        list.forEach { a ->
                            add(buildJsonObject {
                                put("uuid", a.uuid)
                                put("assetUri", ShuaUri.asset(a.assetUuid).toString())
                                put("role", a.role)
                                put("caption", a.caption)
                            })
                        }
                    })
                }

                /* ---------- ai.* ---------- */
                "ai.chat", "ai.chatStream" -> {
                    requirePerm(PermissionScope.AI_CHAT)?.let { return it }
                    if (!consumeAiQuota(pluginId)) {
                        return JsonRpcResponse.err(id, RpcErrorCodes.QUOTA_EXCEEDED, "已达到该插件今日 AI 调用上限")
                    }
                    val roleStr = params["role"]?.jsonPrimitive?.contentOrNull ?: "TEXT_DEFAULT"
                    val role = runCatching { AiTaskRole.valueOf(roleStr) }.getOrDefault(AiTaskRole.TEXT_DEFAULT)
                    val msgs = params["messages"]?.jsonArray.orEmpty().map { el ->
                        val o = el.jsonObject
                        AiMessage(
                            role = o["role"]?.jsonPrimitive?.contentOrNull ?: "user",
                            content = o["content"]?.jsonPrimitive?.contentOrNull.orEmpty()
                        )
                    }
                    val maxTokens = params["maxTokens"]?.jsonPrimitive?.intOrNull ?: 2048
                    val temp = params["temperature"]?.jsonPrimitive?.floatOrNull
                    val streamId = "s-${UUID.randomUUID().toString().take(8)}"

                    if (req.method == "ai.chat") {
                        var fullText = ""
                        var errChunk: AiStreamChunk.Failed? = null
                        aiGateway.streamChat("plugin:$pluginId", role, msgs, maxTokens, temp).collect { chunk ->
                            when (chunk) {
                                is AiStreamChunk.Completed -> fullText = chunk.fullText
                                is AiStreamChunk.Failed -> errChunk = chunk
                                is AiStreamChunk.Delta -> Unit
                            }
                        }
                        errChunk?.let { return JsonRpcResponse.err(id, it.code, it.message) }
                        JsonRpcResponse.ok(id, buildJsonObject { put("content", fullText) })
                    } else {
                        val job = scope.launch(Dispatchers.IO) {
                            aiGateway.streamChat("plugin:$pluginId", role, msgs, maxTokens, temp).collect { chunk ->
                                when (chunk) {
                                    is AiStreamChunk.Delta -> onNotify(
                                        JsonRpcNotification(
                                            method = "stream.delta",
                                            params = buildJsonObject {
                                                put("streamId", streamId)
                                                put("delta", chunk.text)
                                            }
                                        )
                                    )
                                    is AiStreamChunk.Completed -> onNotify(
                                        JsonRpcNotification(
                                            method = "stream.done",
                                            params = buildJsonObject {
                                                put("streamId", streamId)
                                                put("usage", buildJsonObject {
                                                    put("hit", chunk.usage.cacheHitTokens)
                                                    put("miss", chunk.usage.cacheMissTokens)
                                                    put("out", chunk.usage.outputTokens)
                                                })
                                            }
                                        )
                                    )
                                    is AiStreamChunk.Failed -> onNotify(
                                        JsonRpcNotification(
                                            method = "stream.error",
                                            params = buildJsonObject {
                                                put("streamId", streamId)
                                                put("code", chunk.code)
                                                put("message", chunk.message)
                                            }
                                        )
                                    )
                                }
                            }
                            activeStreams.remove(streamId)
                        }
                        activeStreams[streamId] = job
                        JsonRpcResponse.ok(id, buildJsonObject { put("streamId", streamId) })
                    }
                }

                "ai.cancelStream" -> {
                    val streamId = params["streamId"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    val cancelled = activeStreams.remove(streamId)?.let { it.cancel(); true } ?: false
                    JsonRpcResponse.ok(id, JsonPrimitive(cancelled))
                }

                "ai.visionAnalyze" -> {
                    requirePerm(PermissionScope.AI_VISION)?.let { return it }
                    JsonRpcResponse.err(id, RpcErrorCodes.CAPABILITY_MISSING, "Vision model capability not configured")
                }

                "ai.audioTranscribe", "ai.audioSynthesize" -> {
                    requirePerm(PermissionScope.AI_AUDIO)?.let { return it }
                    JsonRpcResponse.err(id, RpcErrorCodes.CAPABILITY_MISSING, "Audio capability not configured")
                }

                "ai.embed" -> {
                    requirePerm(PermissionScope.AI_CHAT)?.let { return it }
                    JsonRpcResponse.err(id, RpcErrorCodes.CAPABILITY_MISSING, "Embedding capability not configured")
                }

                "ai.startBatchJob" -> {
                    requirePerm(PermissionScope.AI_CHAT)?.let { return it }
                    val title = params["title"]?.jsonPrimitive?.contentOrNull ?: "AI 批处理任务"
                    val concurrency = (params["concurrency"]?.jsonPrimitive?.intOrNull ?: 3).coerceIn(1, 6)
                    val existingJobId = params["jobId"]?.jsonPrimitive?.contentOrNull
                    val itemsArr = params["items"]?.jsonArray
                        ?: return JsonRpcResponse.err(id, RpcErrorCodes.INVALID_PARAMS, "Missing items")
                    val items = itemsArr.mapIndexed { idx, el ->
                        val o = el.jsonObject
                        val msgs = o["messages"]?.jsonArray.orEmpty().map { mEl ->
                            val mo = mEl.jsonObject
                            AiMessage(
                                role = mo["role"]?.jsonPrimitive?.contentOrNull ?: "user",
                                content = mo["content"]?.jsonPrimitive?.contentOrNull.orEmpty()
                            )
                        }
                        PluginAiBatchWorker.BatchItem(
                            id = o["id"]?.jsonPrimitive?.contentOrNull ?: "item_$idx",
                            messages = msgs,
                            maxTokens = o["maxTokens"]?.jsonPrimitive?.intOrNull ?: 2048,
                            temperature = o["temperature"]?.jsonPrimitive?.floatOrNull,
                            role = o["role"]?.jsonPrimitive?.contentOrNull ?: "TEXT_DEFAULT",
                            jsonMode = o["jsonMode"]?.jsonPrimitive?.booleanOrNull ?: false,
                            chapterGroup = o["chapterGroup"]?.jsonPrimitive?.contentOrNull,
                            chapterTotalQuestions = o["chapterTotalQuestions"]?.jsonPrimitive?.intOrNull ?: 0
                        )
                    }
                    val sinkObj = params["sink"]?.jsonObject
                    val sink = sinkObj?.let { s ->
                        PluginAiBatchWorker.BatchSink(
                            type = s["type"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                            kbId = s["kbId"]?.jsonPrimitive?.contentOrNull?.toLongOrNull(),
                            kbName = s["kbName"]?.jsonPrimitive?.contentOrNull,
                            bankName = s["bankName"]?.jsonPrimitive?.contentOrNull,
                            aiCategory = s["aiCategory"]?.jsonPrimitive?.contentOrNull,
                            defaultNodeIds = s["defaultNodeIds"]?.jsonArray
                                ?.mapNotNull { it.jsonPrimitive.contentOrNull?.toLongOrNull() }
                                .orEmpty()
                        )
                    }?.takeIf { it.type.isNotBlank() }
                    val jobId = PluginAiBatchWorker.enqueue(
                        context = context,
                        pluginId = pluginId,
                        title = title,
                        concurrency = concurrency,
                        items = items,
                        existingJobId = existingJobId,
                        sink = sink
                    )
                    JsonRpcResponse.ok(id, buildJsonObject { put("jobId", jobId) })
                }

                "ai.getBatchJob" -> {
                    requirePerm(PermissionScope.AI_CHAT)?.let { return it }
                    val jobId = params["jobId"]?.jsonPrimitive?.contentOrNull
                        ?: return JsonRpcResponse.err(id, RpcErrorCodes.INVALID_PARAMS, "Missing jobId")
                    val status = PluginAiBatchWorker.readStatus(context, jobId)
                        ?: return JsonRpcResponse.err(id, RpcErrorCodes.NOT_FOUND, "Batch job not found")
                    if (status.pluginId != pluginId) {
                        return JsonRpcResponse.err(id, RpcErrorCodes.PERMISSION_DENIED, "Job belongs to another plugin")
                    }
                    val includeResults = params["includeResults"]?.jsonPrimitive?.booleanOrNull ?: true
                    val results = if (includeResults) PluginAiBatchWorker.readResults(context, jobId) else emptyList()
                    JsonRpcResponse.ok(id, buildJsonObject {
                        put("jobId", status.jobId)
                        put("title", status.title)
                        put("status", status.status)
                        put("done", status.done)
                        put("total", status.total)
                        put("failedCount", status.failedCount)
                        put("message", status.message)
                        put("streamPreview", status.streamPreview)
                        put("stageLogs", buildJsonArray { status.stageLogs.forEach { add(it) } })
                        status.sinkType?.let { put("sinkType", it) }
                        status.kbId?.let { put("kbId", it) }
                        status.resultBankId?.let { put("resultBankId", it) }
                        status.resultBankUri?.let { put("resultBankUri", it) }
                        put("resultCount", status.resultCount)
                        put("updatedAt", status.updatedAt)
                        if (includeResults) {
                            put("results", buildJsonArray {
                                results.forEach { r ->
                                    add(buildJsonObject {
                                        put("id", r.id)
                                        put("ok", r.ok)
                                        put("content", r.content)
                                        put("error", r.error)
                                    })
                                }
                            })
                        }
                    })
                }

                "ai.cancelBatchJob" -> {
                    requirePerm(PermissionScope.AI_CHAT)?.let { return it }
                    val jobId = params["jobId"]?.jsonPrimitive?.contentOrNull
                        ?: return JsonRpcResponse.err(id, RpcErrorCodes.INVALID_PARAMS, "Missing jobId")
                    val status = PluginAiBatchWorker.readStatus(context, jobId)
                    if (status != null && status.pluginId != pluginId) {
                        return JsonRpcResponse.err(id, RpcErrorCodes.PERMISSION_DENIED, "Job belongs to another plugin")
                    }
                    PluginAiBatchWorker.cancel(context, jobId)
                    JsonRpcResponse.ok(id, JsonPrimitive(true))
                }

                "ai.listBatchJobs" -> {
                    requirePerm(PermissionScope.AI_CHAT)?.let { return it }
                    val list = PluginAiBatchWorker.listJobs(context, pluginId)
                    JsonRpcResponse.ok(id, buildJsonArray {
                        list.forEach { st ->
                            add(buildJsonObject {
                                put("jobId", st.jobId)
                                put("title", st.title)
                                put("status", st.status)
                                put("done", st.done)
                                put("total", st.total)
                                put("failedCount", st.failedCount)
                                put("message", st.message)
                                put("streamPreview", st.streamPreview)
                                put("stageLogs", buildJsonArray { st.stageLogs.forEach { add(it) } })
                                st.sinkType?.let { put("sinkType", it) }
                                st.kbId?.let { put("kbId", it) }
                                st.resultBankId?.let { put("resultBankId", it) }
                                st.resultBankUri?.let { put("resultBankUri", it) }
                                put("resultCount", st.resultCount)
                                put("updatedAt", st.updatedAt)
                            })
                        }
                    })
                }

                /* ---------- storage.* ---------- */
                "storage.kvGet" -> {
                    requirePerm(PermissionScope.STORAGE_PRIVATE)?.let { return it }
                    val key = params["key"]?.jsonPrimitive?.contentOrNull
                        ?: return JsonRpcResponse.err(id, RpcErrorCodes.INVALID_PARAMS, "Missing key")
                    val v = db.pluginDao().kvGet(pluginId, key)
                    JsonRpcResponse.ok(id, if (v != null) JsonPrimitive(v) else kotlinx.serialization.json.JsonNull)
                }

                "storage.kvSet" -> {
                    requirePerm(PermissionScope.STORAGE_PRIVATE)?.let { return it }
                    val key = params["key"]?.jsonPrimitive?.contentOrNull
                        ?: return JsonRpcResponse.err(id, RpcErrorCodes.INVALID_PARAMS, "Missing key")
                    val valueJson = params["valueJson"]?.jsonPrimitive?.contentOrNull ?: params["value"]?.toString() ?: "null"
                    db.pluginDao().kvSet(
                        PluginKvEntity(pluginId = pluginId, key = key, valueJson = valueJson)
                    )
                    JsonRpcResponse.ok(id, JsonPrimitive(true))
                }

                "storage.kvDelete" -> {
                    requirePerm(PermissionScope.STORAGE_PRIVATE)?.let { return it }
                    val key = params["key"]?.jsonPrimitive?.contentOrNull
                        ?: return JsonRpcResponse.err(id, RpcErrorCodes.INVALID_PARAMS, "Missing key")
                    db.pluginDao().kvDelete(pluginId, key)
                    JsonRpcResponse.ok(id, JsonPrimitive(true))
                }

                "storage.kvKeys" -> {
                    requirePerm(PermissionScope.STORAGE_PRIVATE)?.let { return it }
                    val keys = db.pluginDao().kvKeys(pluginId)
                    JsonRpcResponse.ok(id, buildJsonArray { keys.forEach { add(it) } })
                }

                "storage.fileRead", "storage.fileWrite", "storage.fileDelete" -> {
                    requirePerm(PermissionScope.STORAGE_PRIVATE)?.let { return it }
                    val rel = params["path"]?.jsonPrimitive?.contentOrNull?.replace('\\', '/')?.trimStart('/')
                        ?: return JsonRpcResponse.err(id, RpcErrorCodes.INVALID_PARAMS, "Missing path")
                    if (rel.contains("..")) {
                        return JsonRpcResponse.err(id, RpcErrorCodes.INVALID_PARAMS, "Invalid relative path")
                    }
                    val target = File(AppStorage.pluginPrivateDir(context, pluginId), rel)
                    when (req.method) {
                        "storage.fileRead" -> {
                            if (!target.isFile) return JsonRpcResponse.err(id, RpcErrorCodes.NOT_FOUND, "File not found")
                            val b64 = Base64.encodeToString(target.readBytes(), Base64.NO_WRAP)
                            JsonRpcResponse.ok(id, JsonPrimitive(b64))
                        }
                        "storage.fileWrite" -> {
                            val b64 = params["dataBase64"]?.jsonPrimitive?.contentOrNull
                                ?: return JsonRpcResponse.err(id, RpcErrorCodes.INVALID_PARAMS, "Missing dataBase64")
                            target.parentFile?.mkdirs()
                            target.writeBytes(Base64.decode(b64, Base64.DEFAULT))
                            JsonRpcResponse.ok(id, JsonPrimitive(true))
                        }
                        else -> {
                            val deleted = if (target.exists()) target.delete() else false
                            JsonRpcResponse.ok(id, JsonPrimitive(deleted))
                        }
                    }
                }

                /* ---------- event.* ---------- */
                "event.subscribe" -> {
                    val topics = params["topics"]?.jsonArray.orEmpty().mapNotNull { it.jsonPrimitive.contentOrNull }
                    subscribedTopics.getOrPut(pluginId) { mutableSetOf() }.addAll(topics)
                    JsonRpcResponse.ok(id, JsonPrimitive(true))
                }

                "event.unsubscribe" -> {
                    val topics = params["topics"]?.jsonArray.orEmpty().mapNotNull { it.jsonPrimitive.contentOrNull }
                    subscribedTopics[pluginId]?.removeAll(topics.toSet())
                    JsonRpcResponse.ok(id, JsonPrimitive(true))
                }

                /* ---------- automation.* ---------- */
                "automation.registerRule" -> {
                    requirePerm(PermissionScope.AUTOMATION_SCHEDULE)?.let { return it }
                    val uuid = params["ruleUuid"]?.jsonPrimitive?.contentOrNull ?: UuidV7.next()
                    val name = params["name"]?.jsonPrimitive?.contentOrNull ?: "未命名规则"
                    val trigger = params["trigger"]?.toString() ?: "{}"
                    val action = params["action"]?.toString() ?: "{}"
                    db.automationDao().upsert(
                        AutomationRuleEntity(
                            uuid = uuid,
                            pluginId = pluginId,
                            name = name,
                            enabled = true,
                            triggerJson = trigger,
                            actionJson = action
                        )
                    )
                    JsonRpcResponse.ok(id, buildJsonObject { put("ruleUuid", uuid) })
                }

                "automation.setEnabled" -> {
                    requirePerm(PermissionScope.AUTOMATION_SCHEDULE)?.let { return it }
                    val uuid = params["ruleUuid"]?.jsonPrimitive?.contentOrNull
                        ?: return JsonRpcResponse.err(id, RpcErrorCodes.INVALID_PARAMS, "Missing ruleUuid")
                    val enabled = params["enabled"]?.jsonPrimitive?.booleanOrNull ?: true
                    db.automationDao().setEnabled(uuid, enabled)
                    JsonRpcResponse.ok(id, JsonPrimitive(true))
                }

                "automation.triggerNow" -> {
                    requirePerm(PermissionScope.AUTOMATION_SCHEDULE)?.let { return it }
                    val uuid = params["ruleUuid"]?.jsonPrimitive?.contentOrNull
                        ?: return JsonRpcResponse.err(id, RpcErrorCodes.INVALID_PARAMS, "Missing ruleUuid")
                    val rule = db.automationDao().getByUuid(uuid)
                        ?: return JsonRpcResponse.err(id, RpcErrorCodes.NOT_FOUND, "Rule not found")
                    db.automationDao().updateRunStatus(rule.uuid, "MANUAL_TRIGGERED")
                    JsonRpcResponse.ok(id, JsonPrimitive(true))
                }

                "automation.listRuns" -> {
                    requirePerm(PermissionScope.AUTOMATION_SCHEDULE)?.let { return it }
                    val rules = db.automationDao().observeAll().first().filter { it.pluginId == pluginId }
                    JsonRpcResponse.ok(id, buildJsonArray {
                        rules.forEach { r ->
                            add(buildJsonObject {
                                put("ruleUuid", r.uuid)
                                put("name", r.name)
                                put("enabled", r.enabled)
                                put("lastRunAt", r.lastRunAt)
                                put("lastStatus", r.lastStatus)
                            })
                        }
                    })
                }

                else -> JsonRpcResponse.err(id, RpcErrorCodes.METHOD_NOT_FOUND, "Unknown method: ${req.method}")
            }
        } catch (t: Throwable) {
            JsonRpcResponse.err(id, RpcErrorCodes.INTERNAL_ERROR, t.message ?: "Internal bridge error")
        }
    }

    private fun extractUuid(rawUri: String?, expectedKind: String): String? {
        if (rawUri.isNullOrBlank()) return null
        val parsed = ShuaUri.parse(rawUri) ?: return rawUri.takeIf { !it.contains("://") }
        return if (parsed.kind == expectedKind) parsed.id else null
    }

    private fun consumeAiQuota(pluginId: String): Boolean {
        val dayKey = java.time.LocalDate.now().toString()
        val prev = dailyAiCalls[pluginId]
        val nextCount = if (prev != null && prev.first == dayKey) prev.second + 1 else 1
        if (nextCount > dailyAiQuotaPerPlugin) return false
        dailyAiCalls[pluginId] = dayKey to nextCount
        return true
    }
}
