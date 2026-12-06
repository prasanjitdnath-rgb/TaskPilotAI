package com.taskpilot.ai.engine

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import com.taskpilot.ai.data.AppDb
import com.taskpilot.ai.data.ScheduleEntity
import com.taskpilot.ai.service.AutoAccessibilityService
import kotlinx.coroutines.*
import java.util.Calendar

object Scheduler {
    private fun pi(ctx: Context, id: Long) = PendingIntent.getBroadcast(
        ctx, id.toInt(), Intent(ctx, ScheduleReceiver::class.java).putExtra("id", id),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

    fun schedule(ctx: Context, s: ScheduleEntity) {
        val am = ctx.getSystemService(AlarmManager::class.java)
        val p = pi(ctx, s.id)
        if (!s.enabled) { am.cancel(p); return }
        if (Build.VERSION.SDK_INT >= 31 && !am.canScheduleExactAlarms())
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, s.triggerAt, p)
        else am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, s.triggerAt, p)
    }

    fun cancel(ctx: Context, id: Long) = ctx.getSystemService(AlarmManager::class.java).cancel(pi(ctx, id))

    /** Moves a repeating schedule forward to its next future occurrence. */
    fun advance(s: ScheduleEntity): ScheduleEntity {
        if (s.repeat == "NONE") return s
        val step = if (s.repeat == "WEEKLY") 7 else 1
        val c = Calendar.getInstance().apply { timeInMillis = s.triggerAt }
        while (c.timeInMillis <= System.currentTimeMillis()) c.add(Calendar.DAY_OF_YEAR, step)
        return s.copy(triggerAt = c.timeInMillis)
    }

    suspend fun rescheduleAll(ctx: Context) {
        val dao = AppDb.get(ctx).dao()
        for (s in dao.allSchedules()) {
            if (!s.enabled) continue
            var n = s
            if (n.triggerAt <= System.currentTimeMillis()) {
                if (n.repeat == "NONE") { dao.updateSchedule(n.copy(enabled = false)); continue }
                n = advance(n); dao.updateSchedule(n)
            }
            schedule(ctx, n)
        }
    }
}

class ScheduleReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val id = intent.getLongExtra("id", -1)
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val dao = AppDb.get(ctx).dao()
                val s = dao.schedule(id) ?: return@launch
                if (!s.enabled) return@launch
                // if Android switched the accessibility service off, turn it back on (needs the one-time ADB grant)
                if (AutoAccessibilityService.instance == null && Privileges.hasSecureSettings(ctx)) {
                    Privileges.enableAccessibility(ctx)
                    var tries = 0
                    while (AutoAccessibilityService.instance == null && tries++ < 10) delay(500)
                }
                withContext(Dispatchers.Main) { AutoAccessibilityService.instance?.runMacro(s.macroId) }
                if (s.repeat == "NONE") dao.updateSchedule(s.copy(enabled = false))
                else Scheduler.advance(s).also { dao.updateSchedule(it); Scheduler.schedule(ctx, it) }
            } finally { pending.finish() }
        }
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try { Scheduler.rescheduleAll(ctx) } finally { pending.finish() }
        }
    }
}
