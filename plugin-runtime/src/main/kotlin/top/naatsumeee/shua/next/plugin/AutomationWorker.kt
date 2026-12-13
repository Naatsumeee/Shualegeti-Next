package top.naatsumeee.shua.next.plugin

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import top.naatsumeee.shua.next.contract.DomainEvent
import top.naatsumeee.shua.next.contract.ScriptEngine
import top.naatsumeee.shua.next.data.NextHost
import java.util.concurrent.TimeUnit

/**
 * 声明式自动化任务调度器（WorkManager 周期触发 + 预留 ScriptEngine 注入点）。
 */
class AutomationWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        if (!NextHost.isInitialized) return Result.success()
        val container = NextHost.container
        val automationDao = container.database.automationDao()
        val rules = automationDao.getEnabled()
        val now = System.currentTimeMillis()
        val json = Json { ignoreUnknownKeys = true }

        for (rule in rules) {
            val status = runCatching {
                val actionObj = json.parseToJsonElement(rule.actionJson).jsonObject
                val actionType = actionObj["type"]?.jsonPrimitive?.content.orEmpty()
                when (actionType) {
                    "publish_daily_tick" -> {
                        container.domainEventBus.publish(
                            DomainEvent.DailyTick(dayKey = java.time.LocalDate.now().toString(), timestamp = now)
                        )
                        "OK"
                    }
                    "script" -> {
                        val engine = optionalScriptEngine
                        if (engine != null) {
                            val code = actionObj["code"]?.jsonPrimitive?.content.orEmpty()
                            engine.eval(rule.pluginId, code, "{}", 5000L).getOrThrow()
                            "OK"
                        } else {
                            "SKIPPED_NO_SCRIPT_ENGINE"
                        }
                    }
                    else -> "NOOP"
                }
            }.getOrElse { err -> "ERROR:${err.message}" }
            automationDao.updateRunStatus(rule.uuid, status, now)
        }
        return Result.success()
    }

    companion object {
        private const val PERIODIC_WORK_NAME = "shua_next_automation_periodic"

        @Volatile
        var optionalScriptEngine: ScriptEngine? = null

        fun schedulePeriodic(context: Context) {
            val req = PeriodicWorkRequestBuilder<AutomationWorker>(6, TimeUnit.HOURS).build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                PERIODIC_WORK_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                req
            )
        }
    }
}
