package com.taskpilot.ai.engine

import android.content.Context
import com.taskpilot.ai.data.*
import com.taskpilot.ai.service.AutoAccessibilityService
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.encodeToString
import java.util.Calendar

data class RunState(val macroId: Long? = null, val loop: Int = 0, val step: Int = 0, val total: Int = 0)

object MacroEngine {
    val state = MutableStateFlow(RunState())
    private var job: Job? = null

    fun isRunning() = job?.isActive == true

    fun start(scope: CoroutineScope, ctx: Context, macroId: Long) {
        if (isRunning()) return
        job = scope.launch { run(ctx.applicationContext, macroId) }
    }

    fun stop() { job?.cancel(); state.value = RunState() }

    private suspend fun run(ctx: Context, id: Long) {
        val dao = AppDb.get(ctx).dao()
        val m = dao.macro(id) ?: return
        val svc = AutoAccessibilityService.instance ?: return
        val acts = m.actions()
        val t0 = System.currentTimeMillis()
        var failed = 0
        var completed = false
        try {
            val loops = if (m.loops <= 0) Int.MAX_VALUE else m.loops
            outer@ for (l in 1..loops) {
                for ((i, a) in acts.withIndex()) {
                    state.value = RunState(id, l, i + 1, acts.size)
                    delay(a.delayMs)
                    if (!svc.perform(a)) {
                        failed++
                        if (a.stopOnFail) break@outer
                    }
                }
                if (l < loops) delay(m.loopDelayMs)
            }
            completed = true
        } finally {
            state.value = RunState()
            withContext(NonCancellable) {
                val ok = completed && failed == 0
                dao.insertLog(RunLog(macroId = id, startedAt = t0,
                    durationMs = System.currentTimeMillis() - t0, success = ok, failedSteps = failed))
                dao.macro(id)?.let { fresh ->
                    val bumped = fresh.copy(runs = fresh.runs + 1)
                    dao.update(bumped)
                    if (completed) Learner.adapt(dao, bumped, ok)
                }
            }
        }
    }
}

/** On-device "learning": tunes step delays from real run outcomes. No data leaves the phone. */
object Learner {
    private const val MIN_DELAY = 150L
    private const val MAX_DELAY = 8000L

    suspend fun adapt(dao: AppDao, macro: MacroEntity, success: Boolean) {
        if (!macro.adaptive) return
        val recent = dao.recentLogs(macro.id, 3)
        val factor = when {
            !success -> 1.15f                                            // flaky → slow down
            recent.size >= 3 && recent.all { it.success } -> 0.92f       // stable → speed up
            else -> return
        }
        val tuned = macro.actions().map {
            it.copy(delayMs = (it.delayMs * factor).toLong().coerceIn(minOf(it.delayMs, MIN_DELAY), MAX_DELAY))
        }
        dao.update(macro.copy(actionsJson = AppJson.encodeToString(tuned)))
    }
}

data class Insight(val title: String, val detail: String, val macroId: Long?, val hour: Int?)

fun buildInsights(macros: List<MacroEntity>, logs: List<RunLog>): List<Insight> {
    val out = mutableListOf<Insight>()
    for (m in macros) {
        val ml = logs.filter { it.macroId == m.id }
        if (ml.isEmpty()) continue
        val rate = ml.count { it.success } * 100 / ml.size
        if (ml.size >= 3 && rate < 70)
            out += Insight("${m.name} is unreliable",
                "Only $rate% of runs succeeded. Delays are being increased automatically. Try replacing coordinate taps with image or text steps in Edit steps.",
                m.id, null)
        val byHour = ml.groupingBy {
            Calendar.getInstance().apply { timeInMillis = it.startedAt }.get(Calendar.HOUR_OF_DAY)
        }.eachCount()
        val top = byHour.maxByOrNull { it.value }
        if (top != null && top.value >= 3)
            out += Insight("Routine detected: ${m.name}",
                "You usually run it around %02d:00. Schedule it daily?".format(top.key), m.id, top.key)
    }
    return out
}
