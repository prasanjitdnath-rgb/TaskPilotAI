package com.taskpilot.ai.data

import android.content.Context
import androidx.room.*
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json

@Serializable
enum class ActionType { TAP, LONG_PRESS, SWIPE, DELAY, CLICK_TEXT, BACK, HOME, OPEN_APP, IMAGE_CLICK, TYPE_TEXT }

/** One step. [delayMs] is the wait BEFORE the step runs (learned/tuned automatically). */
@Serializable
data class MacroAction(
    val type: ActionType,
    val x: Float = 0f, val y: Float = 0f,
    val x2: Float = 0f, val y2: Float = 0f,
    val durationMs: Long = 60,
    val delayMs: Long = 400,
    val text: String = "",         // CLICK_TEXT: label · OPEN_APP: package · TYPE_TEXT / IMAGE_CLICK: text to enter
    val template: String = "",     // IMAGE_CLICK: saved template file name
    val threshold: Float = 0.75f,  // IMAGE_CLICK match % · also the "screen looks the same" check for taps with an anchor
    val timeoutMs: Long = 5000,    // how long to keep searching / waiting for the verification to pass
    val stopOnFail: Boolean = false, // abort the macro if this step fails
    val verify: Boolean = true,    // smart verification (right app on screen, target looks right, text read-back)
    val anchor: String = "",       // small screenshot of the area around a tap, captured while recording
    val pkg: String = ""           // app that was on screen when the step was recorded
)

val AppJson = Json { ignoreUnknownKeys = true; encodeDefaults = true; isLenient = true }

@Entity(tableName = "macros")
data class MacroEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val actionsJson: String,
    val loops: Int = 1,                 // 0 = infinite
    val loopDelayMs: Long = 1000,
    val createdAt: Long = System.currentTimeMillis(),
    val runs: Int = 0,
    val adaptive: Boolean = true        // allow the learner to tune delays
)

fun MacroEntity.actions(): List<MacroAction> =
    runCatching { AppJson.decodeFromString<List<MacroAction>>(actionsJson) }.getOrDefault(emptyList())

@Entity(tableName = "schedules")
data class ScheduleEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val macroId: Long,
    val triggerAt: Long,
    val repeat: String = "NONE",        // NONE | DAILY | WEEKLY
    val enabled: Boolean = true
)

@Entity(tableName = "run_logs")
data class RunLog(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val macroId: Long,
    val startedAt: Long,
    val durationMs: Long,
    val success: Boolean,
    val failedSteps: Int
)

@Dao
interface AppDao {
    @Query("SELECT * FROM macros ORDER BY createdAt DESC") fun macros(): Flow<List<MacroEntity>>
    @Query("SELECT * FROM macros WHERE id=:id") suspend fun macro(id: Long): MacroEntity?
    @Insert suspend fun insert(m: MacroEntity): Long
    @Update suspend fun update(m: MacroEntity)
    @Query("DELETE FROM macros WHERE id=:id") suspend fun deleteMacro(id: Long)
    @Query("DELETE FROM schedules WHERE macroId=:id") suspend fun deleteSchedulesOf(id: Long)

    @Query("SELECT * FROM schedules ORDER BY triggerAt") fun schedules(): Flow<List<ScheduleEntity>>
    @Query("SELECT * FROM schedules") suspend fun allSchedules(): List<ScheduleEntity>
    @Query("SELECT * FROM schedules WHERE id=:id") suspend fun schedule(id: Long): ScheduleEntity?
    @Insert suspend fun insertSchedule(s: ScheduleEntity): Long
    @Update suspend fun updateSchedule(s: ScheduleEntity)
    @Query("DELETE FROM schedules WHERE id=:id") suspend fun deleteSchedule(id: Long)

    @Insert suspend fun insertLog(l: RunLog)
    @Query("DELETE FROM run_logs WHERE macroId=:id") suspend fun deleteLogsOf(id: Long)
    @Query("SELECT * FROM run_logs ORDER BY startedAt DESC LIMIT 500") fun logs(): Flow<List<RunLog>>
    @Query("SELECT * FROM run_logs WHERE macroId=:id ORDER BY startedAt DESC LIMIT :n")
    suspend fun recentLogs(id: Long, n: Int): List<RunLog>
}

@Database(entities = [MacroEntity::class, ScheduleEntity::class, RunLog::class], version = 1, exportSchema = false)
abstract class AppDb : RoomDatabase() {
    abstract fun dao(): AppDao
    companion object {
        @Volatile private var inst: AppDb? = null
        fun get(ctx: Context): AppDb = inst ?: synchronized(this) {
            inst ?: Room.databaseBuilder(ctx.applicationContext, AppDb::class.java, "taskpilot.db")
                .build().also { inst = it }
        }
    }
}
