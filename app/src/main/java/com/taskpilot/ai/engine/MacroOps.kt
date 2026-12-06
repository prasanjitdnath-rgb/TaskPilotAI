package com.taskpilot.ai.engine

import android.content.Context
import com.taskpilot.ai.data.*
import kotlinx.serialization.encodeToString

/** Delete / duplicate that also clean up schedules, run history and image templates. */
object MacroOps {
    suspend fun delete(ctx: Context, m: MacroEntity) {
        val dao = AppDb.get(ctx).dao()
        if (MacroEngine.state.value.macroId == m.id) MacroEngine.stop()
        dao.allSchedules().filter { it.macroId == m.id }.forEach { Scheduler.cancel(ctx, it.id) }
        dao.deleteSchedulesOf(m.id)
        dao.deleteLogsOf(m.id)
        m.actions().filter { it.template.isNotEmpty() }.forEach { TemplateStore.delete(ctx, it.template) }
        dao.deleteMacro(m.id)
    }

    suspend fun duplicate(ctx: Context, m: MacroEntity) {
        val acts = m.actions().map {
            if (it.template.isNotEmpty()) it.copy(template = TemplateStore.copy(ctx, it.template)) else it
        }
        AppDb.get(ctx).dao().insert(m.copy(id = 0, name = m.name + " copy", runs = 0,
            createdAt = System.currentTimeMillis(), actionsJson = AppJson.encodeToString(acts)))
    }
}
