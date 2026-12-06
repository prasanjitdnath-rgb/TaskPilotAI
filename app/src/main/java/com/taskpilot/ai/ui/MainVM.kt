package com.taskpilot.ai.ui

import android.app.Application
import android.widget.Toast
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.taskpilot.ai.data.*
import com.taskpilot.ai.engine.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString
import java.util.Calendar

class MainVM(app: Application) : AndroidViewModel(app) {
    private val dao = AppDb.get(app).dao()

    val macros = dao.macros().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val schedules = dao.schedules().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val logs = dao.logs().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private fun toast(s: String) = Toast.makeText(getApplication(), s, Toast.LENGTH_SHORT).show()

    fun stop() = MacroEngine.stop()
    fun saveMacro(m: MacroEntity, name: String, acts: List<MacroAction>) = viewModelScope.launch {
        dao.update(m.copy(name = name.ifBlank { m.name }, actionsJson = AppJson.encodeToString(acts)))
    }
    fun rename(m: MacroEntity, name: String) = viewModelScope.launch { dao.update(m.copy(name = name.ifBlank { m.name })) }
    fun toggleAdaptive(m: MacroEntity) = viewModelScope.launch { dao.update(m.copy(adaptive = !m.adaptive)) }
    fun duplicate(m: MacroEntity) = viewModelScope.launch { MacroOps.duplicate(getApplication(), m) }
    fun delete(m: MacroEntity) = viewModelScope.launch { MacroOps.delete(getApplication(), m) }

    fun addSchedule(macroId: Long, at: Long, repeat: String) = viewModelScope.launch {
        val s = ScheduleEntity(macroId = macroId, triggerAt = at, repeat = repeat)
        val id = dao.insertSchedule(s)
        Scheduler.schedule(getApplication(), s.copy(id = id))
    }
    fun toggleSchedule(s: ScheduleEntity) = viewModelScope.launch {
        var n = s.copy(enabled = !s.enabled)
        if (n.enabled && n.triggerAt <= System.currentTimeMillis()) n = Scheduler.advance(n)
        dao.updateSchedule(n); Scheduler.schedule(getApplication(), n)
    }
    fun deleteSchedule(s: ScheduleEntity) = viewModelScope.launch {
        Scheduler.cancel(getApplication(), s.id); dao.deleteSchedule(s.id)
    }
    fun scheduleDaily(macroId: Long, hour: Int) {
        val c = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, hour); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0)
            if (timeInMillis <= System.currentTimeMillis()) add(Calendar.DAY_OF_YEAR, 1)
        }
        addSchedule(macroId, c.timeInMillis, "DAILY"); toast("Scheduled daily at %02d:00".format(hour))
    }
}
