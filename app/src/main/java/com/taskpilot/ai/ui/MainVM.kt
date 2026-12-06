package com.taskpilot.ai.ui

import android.app.Application
import android.widget.Toast
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.taskpilot.ai.data.*
import com.taskpilot.ai.engine.*
import com.taskpilot.ai.service.AutoAccessibilityService
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString
import java.util.Calendar

class MainVM(app: Application) : AndroidViewModel(app) {
    private val dao = AppDb.get(app).dao()
    private val prefs = app.getSharedPreferences("taskpilot", 0)

    val macros = dao.macros().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val schedules = dao.schedules().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val logs = dao.logs().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val aiBusy = MutableStateFlow(false)
    val aiMsg = MutableStateFlow("")

    var apiKey: String
        get() = prefs.getString("key", "") ?: ""
        set(v) { prefs.edit().putString("key", v.trim()).apply() }
    var model: String
        get() = prefs.getString("model", "claude-sonnet-5-5") ?: "claude-sonnet-5-5"
        set(v) { prefs.edit().putString("model", v.trim()).apply() }

    private fun toast(s: String) = Toast.makeText(getApplication(), s, Toast.LENGTH_SHORT).show()

    fun run(id: Long) { AutoAccessibilityService.instance?.runMacro(id) ?: toast("Enable the accessibility service first") }
    fun stop() = MacroEngine.stop()

    fun setLoops(m: MacroEntity, loops: Int) = viewModelScope.launch { dao.update(m.copy(loops = loops.coerceAtLeast(0))) }
    fun saveActions(m: MacroEntity, acts: List<MacroAction>) = viewModelScope.launch {
        dao.update(m.copy(actionsJson = AppJson.encodeToString(acts)))
    }
    fun toggleAdaptive(m: MacroEntity) = viewModelScope.launch { dao.update(m.copy(adaptive = !m.adaptive)) }
    fun duplicate(m: MacroEntity) = viewModelScope.launch {
        dao.insert(m.copy(id = 0, name = m.name + " copy", createdAt = System.currentTimeMillis(), runs = 0))
    }
    fun delete(m: MacroEntity) = viewModelScope.launch {
        schedules.value.filter { it.macroId == m.id }.forEach { Scheduler.cancel(getApplication(), it.id) }
        dao.deleteSchedulesOf(m.id); dao.deleteMacro(m.id)
    }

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

    fun generate(prompt: String) = viewModelScope.launch {
        aiBusy.value = true; aiMsg.value = ""
        val dm = getApplication<Application>().resources.displayMetrics
        AiAssistant.generate(apiKey, model, prompt, dm.widthPixels, dm.heightPixels)
            .onSuccess {
                dao.insert(MacroEntity(name = "AI · " + prompt.take(26), actionsJson = AppJson.encodeToString(it)))
                aiMsg.value = "Created a macro with ${it.size} steps. Find it in Macros."
            }
            .onFailure { aiMsg.value = it.message ?: "Something went wrong" }
        aiBusy.value = false
    }
}
