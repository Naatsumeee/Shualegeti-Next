package top.naatsumeee.shua.next.plugin

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import top.naatsumeee.shua.next.contract.AiMessage
import top.naatsumeee.shua.next.contract.AiStreamChunk
import top.naatsumeee.shua.next.contract.AiTaskRole
import top.naatsumeee.shua.next.contract.uri.ShuaUri
import top.naatsumeee.shua.next.data.NextHost
import top.naatsumeee.shua.next.data.db.Question
import top.naatsumeee.shua.next.data.db.QuestionBank
import top.naatsumeee.shua.next.data.db.QuestionType
import top.naatsumeee.shua.next.data.db.newSyncMeta
import top.naatsumeee.shua.next.data.knowledge.KnowledgeJsonParser
import top.naatsumeee.shua.next.data.model.JsonCodec
import top.naatsumeee.shua.next.data.model.JudgeOptions
import top.naatsumeee.shua.next.data.model.QuestionOption
import top.naatsumeee.shua.next.data.parse.OptionNormalizer
import top.naatsumeee.shua.next.data.repo.KnowledgeRepository
import top.naatsumeee.shua.next.data.storage.AppStorage
import java.io.File
import java.util.UUID

/**
 * 通用插件后台 AI 批处理 Worker（前台 dataSync 保活 + 断点续跑 + 实时流预览 + 直接落库）：
 * - 即使插件 WebView 被关闭、切 Tab 或锁屏，WorkManager 仍持续跑完并直接将结果写入 Room；
 * - 实时节流落盘 `streamPreview` 与 `stageLogs`，切回任何页面都可恢复完整工作流进度预览。
 */
class PluginAiBatchWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    @Serializable
    data class BatchItem(
        val id: String,
        val messages: List<AiMessage>,
        val maxTokens: Int = 2048,
        val temperature: Float? = null,
        val role: String = "TEXT_DEFAULT",
        val jsonMode: Boolean = false,
        val chapterGroup: String? = null,
        val chapterTotalQuestions: Int = 0
    )

    @Serializable
    data class BatchSink(
        val type: String, // "KB_BUILD" | "AI_PRACTICE"
        val kbId: Long? = null,
        val kbName: String? = null,
        val bankName: String? = null,
        val aiCategory: String? = null,
        val defaultNodeIds: List<Long> = emptyList()
    )

    @Serializable
    data class BatchRequest(
        val jobId: String,
        val pluginId: String,
        val title: String,
        val concurrency: Int = 3,
        val items: List<BatchItem>,
        val sink: BatchSink? = null
    )

    @Serializable
    data class BatchItemResult(
        val id: String,
        val ok: Boolean,
        val content: String = "",
        val error: String? = null
    )

    @Serializable
    data class BatchStatus(
        val jobId: String,
        val pluginId: String,
        val title: String,
        val status: String, // RUNNING / COMPLETED / FAILED / CANCELED
        val done: Int,
        val total: Int,
        val failedCount: Int = 0,
        val message: String = "",
        val streamPreview: String = "",
        val stageLogs: List<String> = emptyList(),
        val sinkType: String? = null,
        val kbId: Long? = null,
        val resultBankId: Long? = null,
        val resultBankUri: String? = null,
        val resultCount: Int = 0,
        val updatedAt: Long = System.currentTimeMillis()
    )

    override suspend fun doWork(): Result {
        if (!NextHost.isInitialized) return Result.failure()
        val jobId = inputData.getString(KEY_JOB_ID)?.takeIf { it.isNotBlank() } ?: return Result.failure()
        val dir = jobDir(applicationContext, jobId)
        val reqFile = File(dir, "request.json")
        if (!reqFile.isFile) return Result.failure()

        val req = runCatching {
            json.decodeFromString(BatchRequest.serializer(), reqFile.readText(Charsets.UTF_8))
        }.getOrElse { return Result.failure() }

        val db = NextHost.container.database
        val kbRepo = KnowledgeRepository(db)
        val sink = req.sink
        val total = req.items.size
        val resultsFile = File(dir, "results.jsonl")
        val existingResults = loadResultsMap(resultsFile)
        val pending = req.items.mapIndexedNotNull { idx, item ->
            if (item.id in existingResults) null else (idx to item)
        }

        var doneCount = existingResults.size
        var failedCount = existingResults.values.count { !it.ok }
        var totalCommittedCount = if (sink?.type == "KB_BUILD" && sink.kbId != null) {
            runCatching { db.knowledgeDao().countNodes(sink.kbId) }.getOrDefault(0)
        } else 0
        var latestStreamPreview = ""
        val stageLogs = ArrayDeque<String>()
        fun pushLog(line: String) {
            stageLogs.addLast(line)
            while (stageLogs.size > 16) stageLogs.removeFirst()
        }

        pushLog("已启动后台工作流（${req.concurrency.coerceIn(1, 6)} 路并发 · 共 $total 段）")
        runCatching { setForeground(buildForeground(req.title, doneCount, total)) }

        suspend fun syncKbProgress(statusStr: String, msg: String) {
            val kbId = sink?.takeIf { it.type == "KB_BUILD" }?.kbId ?: return
            runCatching {
                val cur = db.knowledgeDao().getBase(kbId) ?: return@runCatching
                val cnt = db.knowledgeDao().countNodes(kbId)
                totalCommittedCount = cnt
                kbRepo.updateBaseMeta(
                    cur.copy(
                        status = statusStr,
                        nodeCount = cnt,
                        buildProgress = doneCount,
                        buildTotal = total,
                        buildMessage = msg
                    )
                )
            }
        }

        val initMsg = if (sink?.type == "KB_BUILD") {
            "正在并发提炼（$doneCount/$total 段）…"
        } else {
            "正在处理 $doneCount/$total…"
        }
        syncKbProgress("BUILDING", initMsg)
        writeStatus(
            dir,
            BatchStatus(
                jobId = req.jobId,
                pluginId = req.pluginId,
                title = req.title,
                status = "RUNNING",
                done = doneCount,
                total = total,
                failedCount = failedCount,
                message = initMsg,
                streamPreview = "",
                stageLogs = stageLogs.toList(),
                sinkType = sink?.type,
                kbId = sink?.kbId,
                resultCount = totalCommittedCount
            )
        )

        val writeLock = Mutex()
        var lastPreviewWriteMs = 0L
        val chapterRootIds = LinkedHashMap<String, Long>()
        val chapterFirstIdx = LinkedHashMap<String, Int>()
        req.items.forEachIndexed { idx, it ->
            val cg = it.chapterGroup?.takeIf { s -> s.isNotBlank() }
            if (cg != null && cg !in chapterFirstIdx) {
                chapterFirstIdx[cg] = idx
            }
        }

        if (pending.isNotEmpty()) {
            val aiGateway = NextHost.container.aiGateway
            val sem = Semaphore(req.concurrency.coerceIn(1, 6))

            try {
                coroutineScope {
                    pending.map { (itemIdx, item) ->
                        async(Dispatchers.IO) {
                            if (isStopped) return@async
                            sem.withPermit {
                                if (isStopped) return@withPermit
                                val role = runCatching { AiTaskRole.valueOf(item.role) }.getOrDefault(AiTaskRole.TEXT_DEFAULT)
                                val useJsonMode = item.jsonMode || sink?.type == "KB_BUILD" || sink?.type == "AI_PRACTICE"
                                val retryDelays = if (useJsonMode) longArrayOf(0L, 1200L, 2600L) else longArrayOf(0L)

                                var fullText = ""
                                var errMsg: String? = null
                                var parsedKbBatch: KnowledgeJsonParser.ParsedKnowledgeBatch? = null
                                var parsedPracticeCount = 0

                                for ((attempt, waitMs) in retryDelays.withIndex()) {
                                    if (isStopped) return@withPermit
                                    if (waitMs > 0L) delay(waitMs)
                                    fullText = ""
                                    errMsg = null
                                    parsedKbBatch = null
                                    parsedPracticeCount = 0
                                    val liveBuf = StringBuilder()

                                    writeLock.withLock {
                                        val attemptTag = if (attempt > 0) "（第 ${attempt + 1} 次重试）" else ""
                                        pushLog("第 ${itemIdx + 1}/$total 段开始生成${attemptTag}…")
                                        writeStatus(
                                            dir,
                                            BatchStatus(
                                                jobId = req.jobId,
                                                pluginId = req.pluginId,
                                                title = req.title,
                                                status = "RUNNING",
                                                done = doneCount,
                                                total = total,
                                                failedCount = failedCount,
                                                message = "正在生成（已完成 $doneCount/$total 段）…",
                                                streamPreview = latestStreamPreview,
                                                stageLogs = stageLogs.toList(),
                                                sinkType = sink?.type,
                                                kbId = sink?.kbId,
                                                resultCount = totalCommittedCount
                                            )
                                        )
                                    }

                                    runCatching {
                                        aiGateway.streamChat(
                                            callerId = "plugin:${req.pluginId}",
                                            role = role,
                                            messages = item.messages,
                                            maxTokens = item.maxTokens,
                                            temperature = item.temperature,
                                            jsonMode = useJsonMode
                                        ).collect { chunk ->
                                            when (chunk) {
                                                is AiStreamChunk.Delta -> {
                                                    liveBuf.append(chunk.text)
                                                    val now = System.currentTimeMillis()
                                                    if (now - lastPreviewWriteMs >= 360L) {
                                                        val tail = liveBuf.toString().let {
                                                            if (it.length > 320) it.takeLast(320) else it
                                                        }
                                                        writeLock.withLock {
                                                            if (now - lastPreviewWriteMs >= 360L) {
                                                                lastPreviewWriteMs = now
                                                                latestStreamPreview = "[第 ${itemIdx + 1}/$total 段]\n$tail"
                                                                writeStatus(
                                                                    dir,
                                                                    BatchStatus(
                                                                        jobId = req.jobId,
                                                                        pluginId = req.pluginId,
                                                                        title = req.title,
                                                                        status = "RUNNING",
                                                                        done = doneCount,
                                                                        total = total,
                                                                        failedCount = failedCount,
                                                                        message = if (sink?.type == "KB_BUILD") {
                                                                            "提炼中 $doneCount/$total 段 · 已入库 $totalCommittedCount 节点"
                                                                        } else {
                                                                            "生成中 $doneCount/$total 批…"
                                                                        },
                                                                        streamPreview = latestStreamPreview,
                                                                        stageLogs = stageLogs.toList(),
                                                                        sinkType = sink?.type,
                                                                        kbId = sink?.kbId,
                                                                        resultCount = totalCommittedCount
                                                                    )
                                                                )
                                                            }
                                                        }
                                                    }
                                                }
                                                is AiStreamChunk.Completed -> fullText = chunk.fullText
                                                is AiStreamChunk.Failed -> errMsg = chunk.message
                                            }
                                        }
                                    }.onFailure { t ->
                                        errMsg = t.message ?: "请求异常"
                                    }

                                    if (fullText.isBlank() && liveBuf.isNotEmpty() && errMsg == null) {
                                        fullText = liveBuf.toString()
                                    }

                                    if (errMsg != null) {
                                        val m = errMsg.orEmpty()
                                        val nonRetryable = m.contains("尚未配置") ||
                                            listOf("400", "401", "403", "404").any { m.contains("HTTP $it") || m.contains("$it ") }
                                        if (nonRetryable) break
                                        continue
                                    }
                                    if (fullText.isBlank()) {
                                        errMsg = "模型返回空内容"
                                        continue
                                    }

                                    if (sink?.type == "KB_BUILD") {
                                        val parsed = runCatching { KnowledgeJsonParser.parseBatch(fullText) }.getOrNull()
                                        if (parsed != null && parsed.nodes.isNotEmpty()) {
                                            parsedKbBatch = parsed
                                            break
                                        }
                                        errMsg = "JSON 结构未能解析出有效知识点"
                                    } else if (sink?.type == "AI_PRACTICE") {
                                        val cnt = parsePracticeQuestions(fullText, sink.kbName ?: "AI出题", sink.defaultNodeIds).size
                                        if (cnt > 0) {
                                            parsedPracticeCount = cnt
                                            break
                                        }
                                        errMsg = "JSON 结构未能解析出有效题目"
                                    } else {
                                        break
                                    }
                                }

                                val ok = errMsg == null && fullText.isNotBlank()
                                val itemRes = BatchItemResult(
                                    id = item.id,
                                    ok = ok,
                                    content = if (ok) fullText else "",
                                    error = errMsg ?: if (!ok) "模型返回空内容" else null
                                )

                                writeLock.withLock {
                                    resultsFile.appendText(
                                        json.encodeToString(itemRes) + "\n",
                                        Charsets.UTF_8
                                    )
                                    doneCount++
                                    if (!ok) {
                                        failedCount++
                                        pushLog("第 ${itemIdx + 1}/$total 段失败：${itemRes.error ?: "未知错误"}")
                                    } else if (sink?.type == "KB_BUILD" && sink.kbId != null) {
                                        val parsed = parsedKbBatch ?: runCatching { KnowledgeJsonParser.parseBatch(fullText) }.getOrNull()
                                        if (parsed != null && parsed.nodes.isNotEmpty()) {
                                            var targetParentId: Long? = null
                                            val cg = item.chapterGroup?.takeIf { it.isNotBlank() }
                                            val (unwrappedRoot, effectiveBatch) = if (cg != null) {
                                                unwrapRedundantChapterRoot(cg, parsed)
                                            } else {
                                                null to parsed
                                            }
                                            if (cg != null) {
                                                val existingRoot = chapterRootIds[cg]
                                                if (existingRoot != null) {
                                                    targetParentId = existingRoot
                                                } else {
                                                    val chIdx = chapterFirstIdx[cg] ?: itemIdx
                                                    val rootBatch = KnowledgeJsonParser.ParsedKnowledgeBatch(
                                                        nodes = listOf(
                                                            KnowledgeJsonParser.NodeDraft(
                                                                tempId = "ch_${cg.hashCode()}",
                                                                parentTempId = null,
                                                                title = cg,
                                                                summary = unwrappedRoot?.summary?.takeIf { it.isNotBlank() }
                                                                    ?: "${cg}核心知识点汇总",
                                                                contentMarkdown = unwrappedRoot?.contentMarkdown?.takeIf { it.isNotBlank() }
                                                                    ?: if (item.chapterTotalQuestions > 0) {
                                                                        "本章节由源题库「$cg」共 ${item.chapterTotalQuestions} 道题目提炼汇总。"
                                                                    } else {
                                                                        "本节由原文档「$cg」提炼汇总。"
                                                                    },
                                                                keywords = unwrappedRoot?.keywords.orEmpty(),
                                                                sourceQuestionIds = emptyList()
                                                            )
                                                        ),
                                                        links = emptyList()
                                                    )
                                                    val insertedRoot = runCatching {
                                                        kbRepo.insertBatch(sink.kbId, null, rootBatch, rootOrderBase = chIdx * 1000)
                                                    }.getOrNull()
                                                    val rid = insertedRoot?.values?.firstOrNull()
                                                    if (rid != null) {
                                                        chapterRootIds[cg] = rid
                                                        targetParentId = rid
                                                    }
                                                }
                                            }
                                            val orderBase = if (targetParentId != null) itemIdx * 100 else itemIdx * 1000
                                            runCatching {
                                                kbRepo.insertBatch(sink.kbId, targetParentId, effectiveBatch, rootOrderBase = orderBase)
                                            }
                                            val curCnt = runCatching { db.knowledgeDao().countNodes(sink.kbId) }.getOrDefault(totalCommittedCount)
                                            totalCommittedCount = curCnt
                                            pushLog("第 ${itemIdx + 1}/$total 段完成：提炼 ${effectiveBatch.nodes.size} 个节点、${effectiveBatch.links.size} 条关联")
                                        } else {
                                            pushLog("第 ${itemIdx + 1}/$total 段完成：未解析到有效节点")
                                        }
                                    } else if (sink?.type == "AI_PRACTICE") {
                                        val qCnt = if (parsedPracticeCount > 0) parsedPracticeCount
                                        else parsePracticeQuestions(fullText, sink.kbName ?: "AI出题", sink.defaultNodeIds).size
                                        totalCommittedCount += qCnt
                                        pushLog("第 ${itemIdx + 1}/$total 批完成：生成 $qCnt 道题（累计 $totalCommittedCount 题）")
                                    } else {
                                        pushLog("第 ${itemIdx + 1}/$total 段已完成")
                                    }

                                    val stepMsg = when (sink?.type) {
                                        "KB_BUILD" -> "已完成 $doneCount/$total 段 · 累计 $totalCommittedCount 节点"
                                        "AI_PRACTICE" -> "已完成 $doneCount/$total 批 · 累计 $totalCommittedCount 题"
                                        else -> "已完成 $doneCount/$total"
                                    }
                                    syncKbProgress("BUILDING", stepMsg)
                                    writeStatus(
                                        dir,
                                        BatchStatus(
                                            jobId = req.jobId,
                                            pluginId = req.pluginId,
                                            title = req.title,
                                            status = "RUNNING",
                                            done = doneCount,
                                            total = total,
                                            failedCount = failedCount,
                                            message = stepMsg,
                                            streamPreview = latestStreamPreview,
                                            stageLogs = stageLogs.toList(),
                                            sinkType = sink?.type,
                                            kbId = sink?.kbId,
                                            resultCount = totalCommittedCount
                                        )
                                    )
                                    runCatching { setForeground(buildForeground(req.title, doneCount, total)) }
                                }
                            }
                        }
                    }.awaitAll()
                }
            } catch (t: Throwable) {
                val curStatus = if (isStopped) "CANCELED" else "FAILED"
                val errLine = if (isStopped) "已手动停止（保留 $doneCount/$total 段进度）" else (t.message ?: "后台任务中断")
                pushLog(errLine)
                syncKbProgress(curStatus, errLine)
                writeStatus(
                    dir,
                    BatchStatus(
                        jobId = req.jobId,
                        pluginId = req.pluginId,
                        title = req.title,
                        status = curStatus,
                        done = doneCount,
                        total = total,
                        failedCount = failedCount,
                        message = errLine,
                        streamPreview = latestStreamPreview,
                        stageLogs = stageLogs.toList(),
                        sinkType = sink?.type,
                        kbId = sink?.kbId,
                        resultCount = totalCommittedCount
                    )
                )
                return if (isStopped) Result.success() else Result.failure()
            }
        }

        // Finalize sink commit directly in WorkManager so WebView does NOT need to stay open
        var resultBankId: Long? = null
        var resultBankUri: String? = null
        var finalStatus = when {
            isStopped -> "CANCELED"
            doneCount >= total && failedCount < total -> "COMPLETED"
            total == 0 -> "COMPLETED"
            else -> "FAILED"
        }

        if (sink?.type == "KB_BUILD" && sink.kbId != null) {
            val curCnt = runCatching { db.knowledgeDao().countNodes(sink.kbId) }.getOrDefault(0)
            totalCommittedCount = curCnt
            if (finalStatus == "COMPLETED" && curCnt == 0) {
                finalStatus = "FAILED"
            }
            val kbFinalMsg = when (finalStatus) {
                "COMPLETED" -> "提炼完成（共 $curCnt 个知识点）"
                "CANCELED" -> "已停止（已完成 $doneCount/$total 段，保留 $curCnt 个知识点）"
                else -> "提炼失败（未能解析有效知识点）"
            }
            pushLog(kbFinalMsg)
            syncKbProgress(if (finalStatus == "COMPLETED") "READY" else finalStatus, kbFinalMsg)
        } else if (sink?.type == "AI_PRACTICE" && finalStatus == "COMPLETED") {
            val allResults = loadResultsMap(resultsFile).values.filter { it.ok && it.content.isNotBlank() }
            val allDrafts = mutableListOf<PracticeQuestionDraft>()
            allResults.forEach { r ->
                allDrafts += parsePracticeQuestions(r.content, sink.kbName ?: "AI出题", sink.defaultNodeIds)
            }
            if (allDrafts.isEmpty()) {
                finalStatus = "FAILED"
                pushLog("未能解析出有效题目，请检查模型配置或重试")
            } else {
                val now = System.currentTimeMillis()
                val bankMeta = newSyncMeta(now)
                val bankId = db.bankDao().insert(
                    QuestionBank(
                        name = sink.bankName?.takeIf { it.isNotBlank() } ?: "${sink.kbName ?: "AI"} · 专项练习",
                        sourceFileName = null,
                        questionCount = allDrafts.size,
                        aiCategory = sink.aiCategory?.takeIf { it.isNotBlank() } ?: (sink.kbName ?: "AI出题"),
                        aiKbId = sink.kbId,
                        showOnHome = false,
                        sync = bankMeta
                    )
                )
                val entities = allDrafts.mapIndexed { idx, q ->
                    Question(
                        bankId = bankId,
                        orderInBank = idx,
                        type = q.type,
                        subtype = q.subtype,
                        stem = q.stem,
                        optionsJson = q.optionsJson,
                        answer = q.answer,
                        analysis = q.analysis,
                        chapter = q.chapter,
                        aiGenerated = true,
                        deepSolved = !q.analysis.isNullOrBlank(),
                        knowledgeNodeIdsJson = q.knowledgeNodeIds.takeIf { it.isNotEmpty() }?.let { JsonCodec.encodeIdList(it) },
                        knowledgeTagsJson = q.knowledgeTags.takeIf { it.isNotEmpty() }?.let { JsonCodec.encodeStringList(it) },
                        sync = newSyncMeta(now)
                    )
                }
                db.questionDao().insertAll(entities)
                resultBankId = bankId
                resultBankUri = ShuaUri.bank(bankMeta.uuid).toString()
                totalCommittedCount = entities.size
                pushLog("已自动入库：共 ${entities.size} 道 AI 练习题")
            }
        }

        val finalMsg = when (finalStatus) {
            "COMPLETED" -> when (sink?.type) {
                "KB_BUILD" -> "提炼完成（共 $totalCommittedCount 个知识点）"
                "AI_PRACTICE" -> "出题完成（共 $totalCommittedCount 道题已入库）"
                else -> if (failedCount > 0) "已完成（$failedCount 段失败）" else "全部完成（$total/$total）"
            }
            "CANCELED" -> "已停止（保留 $doneCount/$total 进度）"
            else -> "任务失败，请检查模型配置后重试"
        }

        writeStatus(
            dir,
            BatchStatus(
                jobId = req.jobId,
                pluginId = req.pluginId,
                title = req.title,
                status = finalStatus,
                done = doneCount,
                total = total,
                failedCount = failedCount,
                message = finalMsg,
                streamPreview = latestStreamPreview,
                stageLogs = stageLogs.toList(),
                sinkType = sink?.type,
                kbId = sink?.kbId,
                resultBankId = resultBankId,
                resultBankUri = resultBankUri,
                resultCount = totalCommittedCount
            )
        )
        return Result.success()
    }

    private fun buildForeground(title: String, done: Int, total: Int): ForegroundInfo {
        val mgr = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && mgr.getNotificationChannel(CHANNEL_ID) == null) {
            mgr.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "插件后台 AI 任务", NotificationManager.IMPORTANCE_LOW)
            )
        }
        val notif = NotificationCompat.Builder(applicationContext, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(title.ifBlank { "AI 批处理中" })
            .setContentText("进度 $done / $total")
            .setProgress(total.coerceAtLeast(1), done.coerceIn(0, total.coerceAtLeast(1)), total <= 0)
            .setOngoing(true)
            .build()
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            ForegroundInfo(NOTIF_ID, notif)
        }
    }

    companion object {
        private const val KEY_JOB_ID = "job_id"
        private const val CHANNEL_ID = "shua_plugin_ai_batch"
        private const val NOTIF_ID = 4108
        private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

        private fun normalizeHeadingTitle(title: String): String {
            return title.trim()
                .replace(Regex("^#{1,6}\\s*"), "")
                .replace(Regex("^第[一二三四五六七八九十百千0-9]+[篇部编章节]\\s*"), "")
                .replace(Regex("^[一二三四五六七八九十百千]+[、.]\\s*"), "")
                .replace(Regex("[\\s\\p{Punct}：:，,。·]+"), "")
                .lowercase()
        }

        internal fun unwrapRedundantChapterRoot(
            chapterTitle: String,
            batch: KnowledgeJsonParser.ParsedKnowledgeBatch
        ): Pair<KnowledgeJsonParser.NodeDraft?, KnowledgeJsonParser.ParsedKnowledgeBatch> {
            val roots = batch.nodes.filter { it.parentTempId == null }
            if (roots.size != 1 || batch.nodes.size <= 1) return null to batch
            val r = roots[0]
            val normChap = normalizeHeadingTitle(chapterTitle)
            val normRoot = normalizeHeadingTitle(r.title)
            val matches = r.title.trim() == chapterTitle.trim() ||
                (normChap.isNotEmpty() && normRoot == normChap)
            if (!matches) return null to batch

            val promoted = batch.nodes
                .filter { it.tempId != r.tempId }
                .map { n ->
                    if (n.parentTempId == r.tempId) n.copy(parentTempId = null) else n
                }
            val filteredLinks = batch.links.filter { it.fromTempId != r.tempId && it.toTempId != r.tempId }
            return r to KnowledgeJsonParser.ParsedKnowledgeBatch(promoted, filteredLinks)
        }

        internal data class PracticeQuestionDraft(
            val type: QuestionType,
            val subtype: String? = null,
            val stem: String,
            val optionsJson: String?,
            val answer: String?,
            val analysis: String?,
            val chapter: String?,
            val knowledgeNodeIds: List<Long>,
            val knowledgeTags: List<String>
        )

        internal fun parsePracticeQuestions(
            raw: String,
            fallbackChapter: String,
            defaultNodeIds: List<Long>
        ): List<PracticeQuestionDraft> {
            var s = raw.trim()
            val fence = Regex("```(?:json)?\\s*([\\s\\S]*?)```", RegexOption.IGNORE_CASE).find(s)
            if (fence != null) s = fence.groupValues[1].trim()
            val firstObj = s.indexOf('{')
            val firstArr = s.indexOf('[')
            val start = when {
                firstArr >= 0 && (firstObj < 0 || firstArr < firstObj) -> firstArr
                firstObj >= 0 -> firstObj
                else -> -1
            }
            if (start > 0) s = s.substring(start)
            val end = maxOf(s.lastIndexOf(']'), s.lastIndexOf('}'))
            if (end >= 0 && end + 1 < s.length) s = s.substring(0, end + 1)

            val el = runCatching { JsonCodec.json.parseToJsonElement(s) }.getOrNull() ?: return emptyList()
            val arr: JsonArray = when {
                el is JsonArray -> el
                el is JsonObject && el["questions"] is JsonArray -> el["questions"]!!.jsonArray
                else -> return emptyList()
            }
            val out = mutableListOf<PracticeQuestionDraft>()
            arr.forEach { item ->
                val o = runCatching { item.jsonObject }.getOrNull() ?: return@forEach
                val stem = (o["stem"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
                if (stem.isBlank()) return@forEach

                val rawType = (o["type"] as? JsonPrimitive)?.contentOrNull?.trim()?.uppercase().orEmpty()
                val type = runCatching { QuestionType.valueOf(rawType) }.getOrElse {
                    when (rawType) {
                        "SINGLE_CHOICE" -> QuestionType.SINGLE
                        "MULTIPLE_CHOICE", "MULTI" -> QuestionType.MULTIPLE
                        "TRUE_FALSE", "TF" -> QuestionType.JUDGE
                        "FILL_IN_BLANK" -> QuestionType.FILL
                        "QA", "SHORT" -> QuestionType.SHORT_ANSWER
                        else -> QuestionType.SINGLE
                    }
                }

                val rawOptions = parsePracticeOptions(o["options"])
                var answer = parsePracticeAnswer(o["answer"])
                val finalOptions: List<QuestionOption>

                if (type == QuestionType.JUDGE) {
                    val (normOpts, normAns) = JudgeOptions.normalize(type, rawOptions, answer)
                    finalOptions = normOpts
                    answer = normAns.orEmpty().ifBlank { "A" }
                } else if (type == QuestionType.SINGLE || type == QuestionType.MULTIPLE) {
                    val (normOpts, normAns) = OptionNormalizer.normalize(rawOptions, answer)
                    if (normOpts.isEmpty()) return@forEach
                    finalOptions = normOpts
                    answer = normAns.orEmpty().ifBlank { normOpts.first().key }
                } else {
                    finalOptions = emptyList()
                }

                if (answer.isBlank()) return@forEach

                val nodeIds = (o["knowledgeNodeIds"] as? JsonArray)
                    ?.mapNotNull { elId ->
                        val p = elId as? JsonPrimitive ?: return@mapNotNull null
                        p.longOrNull ?: p.intOrNull?.toLong() ?: p.contentOrNull?.trim()?.toLongOrNull()
                    }
                    .orEmpty()
                    .ifEmpty { defaultNodeIds.take(3) }
                val tags = (o["knowledgeTags"] as? JsonArray)
                    ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf(String::isNotEmpty) }
                    .orEmpty()
                val subtype = (o["subtype"] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
                val analysis = (o["analysis"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
                val chapter = (o["chapter"] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
                    ?: tags.firstOrNull()
                    ?: fallbackChapter

                out += PracticeQuestionDraft(
                    type = type,
                    subtype = subtype,
                    stem = stem,
                    optionsJson = if (finalOptions.isEmpty()) null else JsonCodec.encodeOptions(finalOptions),
                    answer = answer,
                    analysis = analysis,
                    chapter = chapter,
                    knowledgeNodeIds = nodeIds,
                    knowledgeTags = tags
                )
            }
            return out
        }

        private fun parsePracticeOptions(el: JsonElement?): List<QuestionOption> {
            val arr = el as? JsonArray ?: return emptyList()
            return arr.mapIndexedNotNull { idx, item ->
                when (item) {
                    is JsonObject -> {
                        val k = ((item["key"] ?: item["label"]) as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
                        val t = ((item["text"] ?: item["content"]) as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
                        if (k.isNotEmpty() && t.isNotEmpty()) QuestionOption(k, t) else null
                    }
                    is JsonPrimitive -> {
                        val raw = item.contentOrNull?.trim().orEmpty()
                        if (raw.isEmpty()) return@mapIndexedNotNull null
                        val m = Regex("^([A-Za-z])[.、:：\\)\\s]+(.*)$").find(raw)
                        if (m != null) {
                            QuestionOption(m.groupValues[1].uppercase(), m.groupValues[2].trim())
                        } else {
                            val fallbackKey = ('A'.code + idx).toChar().toString()
                            QuestionOption(fallbackKey, raw)
                        }
                    }
                    else -> null
                }
            }
        }

        private fun parsePracticeAnswer(el: JsonElement?): String = when (el) {
            is JsonPrimitive -> el.contentOrNull?.trim().orEmpty()
            is JsonArray -> el.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim() }.joinToString("")
            else -> ""
        }

        fun jobDir(context: Context, jobId: String): File {
            val clean = jobId.replace(Regex("[^a-zA-Z0-9_-]"), "")
            require(clean.isNotEmpty()) { "Invalid jobId" }
            return File(AppStorage.pluginJobsDir(context), clean).apply { if (!exists()) mkdirs() }
        }

        suspend fun enqueue(
            context: Context,
            pluginId: String,
            title: String,
            concurrency: Int,
            items: List<BatchItem>,
            existingJobId: String? = null,
            sink: BatchSink? = null
        ): String = withContext(Dispatchers.IO) {
            val jobId = existingJobId?.takeIf { it.isNotBlank() } ?: "job_${UUID.randomUUID().toString().take(12)}"
            val dir = jobDir(context, jobId)
            val req = BatchRequest(
                jobId = jobId,
                pluginId = pluginId,
                title = title.ifBlank { "AI 后台任务" },
                concurrency = concurrency.coerceIn(1, 6),
                items = items,
                sink = sink
            )
            File(dir, "request.json").writeText(json.encodeToString(req), Charsets.UTF_8)
            val existingCount = loadResultsMap(File(dir, "results.jsonl")).size
            writeStatus(
                dir,
                BatchStatus(
                    jobId = jobId,
                    pluginId = pluginId,
                    title = req.title,
                    status = "RUNNING",
                    done = existingCount,
                    total = items.size,
                    message = "已提交后台任务，正在启动…",
                    stageLogs = listOf("已提交后台工作流（共 ${items.size} 段）"),
                    sinkType = sink?.type,
                    kbId = sink?.kbId
                )
            )
            val work = OneTimeWorkRequestBuilder<PluginAiBatchWorker>()
                .setInputData(Data.Builder().putString(KEY_JOB_ID, jobId).build())
                .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(
                "plugin_ai_$jobId",
                ExistingWorkPolicy.REPLACE,
                work
            )
            jobId
        }

        fun cancel(context: Context, jobId: String) {
            val clean = jobId.replace(Regex("[^a-zA-Z0-9_-]"), "")
            if (clean.isEmpty()) return
            WorkManager.getInstance(context).cancelUniqueWork("plugin_ai_$clean")
            val dir = File(AppStorage.pluginJobsDir(context), clean)
            readStatus(context, clean)?.let { cur ->
                if (cur.status == "RUNNING") {
                    writeStatus(
                        dir,
                        cur.copy(
                            status = "CANCELED",
                            message = "已手动停止（保留 ${cur.done}/${cur.total} 进度）",
                            updatedAt = System.currentTimeMillis()
                        )
                    )
                }
                val kbId = cur.kbId
                if (kbId != null && NextHost.isInitialized) {
                    runCatching {
                        runBlocking(Dispatchers.IO) {
                            val db = NextHost.container.database
                            val kb = db.knowledgeDao().getBase(kbId) ?: return@runBlocking
                            if (kb.status == "BUILDING") {
                                val cnt = db.knowledgeDao().countNodes(kbId)
                                KnowledgeRepository(db).updateBaseMeta(
                                    kb.copy(
                                        status = "CANCELED",
                                        nodeCount = cnt,
                                        buildMessage = "已手动停止（保留 $cnt 个知识点）"
                                    )
                                )
                            }
                        }
                    }
                }
            }
        }

        fun readStatus(context: Context, jobId: String): BatchStatus? {
            val clean = jobId.replace(Regex("[^a-zA-Z0-9_-]"), "")
            if (clean.isEmpty()) return null
            val f = File(File(AppStorage.pluginJobsDir(context), clean), "status.json")
            if (!f.isFile) return null
            return runCatching { json.decodeFromString(BatchStatus.serializer(), f.readText(Charsets.UTF_8)) }.getOrNull()
        }

        fun readResults(context: Context, jobId: String): List<BatchItemResult> {
            val clean = jobId.replace(Regex("[^a-zA-Z0-9_-]"), "")
            if (clean.isEmpty()) return emptyList()
            val f = File(File(AppStorage.pluginJobsDir(context), clean), "results.jsonl")
            return loadResultsMap(f).values.toList()
        }

        fun listJobs(context: Context, pluginId: String): List<BatchStatus> {
            val root = AppStorage.pluginJobsDir(context)
            return root.listFiles()?.mapNotNull { dir ->
                if (!dir.isDirectory) return@mapNotNull null
                val f = File(dir, "status.json")
                if (!f.isFile) return@mapNotNull null
                runCatching { json.decodeFromString(BatchStatus.serializer(), f.readText(Charsets.UTF_8)) }
                    .getOrNull()
                    ?.takeIf { it.pluginId == pluginId }
            }?.sortedByDescending { it.updatedAt }.orEmpty()
        }

        private fun loadResultsMap(file: File): LinkedHashMap<String, BatchItemResult> {
            val map = LinkedHashMap<String, BatchItemResult>()
            if (!file.isFile) return map
            file.forEachLine(Charsets.UTF_8) { line ->
                val t = line.trim()
                if (t.isNotEmpty()) {
                    runCatching { json.decodeFromString(BatchItemResult.serializer(), t) }.getOrNull()?.let {
                        map[it.id] = it
                    }
                }
            }
            return map
        }

        private fun writeStatus(dir: File, status: BatchStatus) {
            File(dir, "status.json").writeText(json.encodeToString(status), Charsets.UTF_8)
        }
    }
}
