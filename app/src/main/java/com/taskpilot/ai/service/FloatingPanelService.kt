package com.taskpilot.ai.service

import android.app.*
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.IBinder
import android.view.*
import android.graphics.Bitmap
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.taskpilot.ai.data.*
import com.taskpilot.ai.engine.MacroEngine
import com.taskpilot.ai.engine.TemplateStore
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collect
import kotlinx.serialization.encodeToString
import java.text.SimpleDateFormat
import java.util.*
import kotlin.math.hypot

/** Floating control panel: ● record · ■ stop/save · ▶ play · ✕ close. Touches are captured, saved, then replayed live. */
class FloatingPanelService : Service() {

    private lateinit var wm: WindowManager
    private var panel: View? = null
    private var capture: View? = null
    private lateinit var status: TextView
    private val recorded = mutableListOf<MacroAction>()
    private var lastEnd = 0L
    private var recording = false
    private var targetMacro = -1L
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    override fun onBind(i: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val ch = "taskpilot_panel"
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel(ch, "Floating panel", NotificationManager.IMPORTANCE_LOW))
        val n = NotificationCompat.Builder(this, ch)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle("TaskPilot AI").setContentText("Floating recorder is active")
            .setOngoing(true).build()
        ServiceCompat.startForeground(this, 1, n,
            if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0)
        buildPanel()
        scope.launch {
            MacroEngine.state.collect {
                status.text = when {
                    it.macroId != null -> "Loop ${it.loop} · ${it.step}/${it.total}"
                    recording -> "REC · ${recorded.size}"
                    else -> "Ready"
                }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        intent?.getLongExtra("macroId", -1)?.takeIf { it > 0 }?.let { targetMacro = it }
        return START_STICKY
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun btn(label: String, color: Int, onClick: () -> Unit) = TextView(this).apply {
        text = label; setTextColor(Color.WHITE); textSize = 18f; gravity = Gravity.CENTER
        setPadding(dp(12), dp(8), dp(12), dp(8))
        background = GradientDrawable().apply { cornerRadius = dp(14).toFloat(); setColor(color) }
        setOnClickListener { onClick() }
    }

    private fun buildPanel() {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(8), dp(10), dp(8))
            background = GradientDrawable().apply { cornerRadius = dp(22).toFloat(); setColor(0xEE111B2E.toInt()); setStroke(dp(1), 0xFF2B3D63.toInt()) }
        }
        val handle = TextView(this).apply { text = "⋮⋮"; setTextColor(0xFF8FA3C8.toInt()); textSize = 16f; setPadding(0, 0, dp(8), 0) }
        status = TextView(this).apply { text = "Ready"; setTextColor(0xFF7CF7C4.toInt()); textSize = 12f; setPadding(dp(8), 0, dp(8), 0) }
        val gap = { View(this).apply { layoutParams = LinearLayout.LayoutParams(dp(6), 1) } }
        row.addView(handle)
        row.addView(btn("●", 0xFFE5484D.toInt()) { startRecording() }); row.addView(gap())
        row.addView(btn("📷", 0xFF7C3AED.toInt()) { addImageStep() }); row.addView(gap())
        row.addView(btn("■", 0xFF3B4C73.toInt()) { stopAction() }); row.addView(gap())
        row.addView(btn("▶", 0xFF2563EB.toInt()) { play() }); row.addView(gap())
        row.addView(status); row.addView(btn("✕", 0xFF3B4C73.toInt()) { stopSelf() })

        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT).apply { gravity = Gravity.TOP or Gravity.START; x = dp(16); y = dp(120) }

        var sx = 0; var sy = 0; var tx = 0f; var ty = 0f
        handle.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> { sx = lp.x; sy = lp.y; tx = e.rawX; ty = e.rawY }
                MotionEvent.ACTION_MOVE -> { lp.x = sx + (e.rawX - tx).toInt(); lp.y = sy + (e.rawY - ty).toInt(); wm.updateViewLayout(row, lp) }
            }; true
        }
        panel = row; wm.addView(row, lp)
    }

    private fun startRecording() {
        if (recording || MacroEngine.isRunning()) return
        recorded.clear(); lastEnd = 0; recording = true; status.text = "REC · 0"
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT)
        val v = object : View(this) {
            var dx = 0f; var dy = 0f; var t0 = 0L
            override fun onTouchEvent(e: MotionEvent): Boolean {
                when (e.action) {
                    MotionEvent.ACTION_DOWN -> { dx = e.rawX; dy = e.rawY; t0 = System.currentTimeMillis() }
                    MotionEvent.ACTION_UP -> {
                        val t1 = System.currentTimeMillis(); val held = t1 - t0
                        val moved = hypot(e.rawX - dx, e.rawY - dy) > dp(16)
                        val wait = if (lastEnd == 0L) 500 else (t0 - lastEnd).coerceAtLeast(50)
                        val a = when {
                            moved -> MacroAction(ActionType.SWIPE, dx, dy, e.rawX, e.rawY, held.coerceIn(120, 1500), wait)
                            held > 500 -> MacroAction(ActionType.LONG_PRESS, dx, dy, durationMs = held, delayMs = wait)
                            else -> MacroAction(ActionType.TAP, dx, dy, durationMs = 60, delayMs = wait)
                        }
                        recorded += a; lastEnd = t1; status.text = "REC · ${recorded.size}"
                        replayThrough(this, a)
                    }
                }; return true
            }
        }.apply { setBackgroundColor(0x142563EB) }
        capture = v; wm.addView(v, lp)
    }

    /** Let the real gesture reach the app underneath so recording doesn't break the workflow. */
    private fun replayThrough(v: View, a: MacroAction) = scope.launch {
        val lp = v.layoutParams as WindowManager.LayoutParams
        lp.flags = lp.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        wm.updateViewLayout(v, lp)
        AutoAccessibilityService.instance?.perform(a.copy(delayMs = 0))
        delay(120)
        if (capture === v) {
            lp.flags = lp.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
            wm.updateViewLayout(v, lp)
        }
    }


    // ───────── Image step: screenshot → drag to select → saved as IMAGE_CLICK ─────────
    private var cropRoot: View? = null

    private fun addImageStep() {
        if (!recording) { Toast.makeText(this, "Press ● first, then 📷 to add an image step", Toast.LENGTH_SHORT).show(); return }
        if (Build.VERSION.SDK_INT < 30) { Toast.makeText(this, "Image detection needs Android 11+", Toast.LENGTH_LONG).show(); return }
        val svc = AutoAccessibilityService.instance ?: return
        scope.launch {
            panel?.visibility = View.INVISIBLE; capture?.visibility = View.INVISIBLE
            delay(350)
            val shot = svc.screenshot()
            panel?.visibility = View.VISIBLE; capture?.visibility = View.VISIBLE
            if (shot == null) { Toast.makeText(this@FloatingPanelService, "Screenshot failed — try again in a second", Toast.LENGTH_SHORT).show(); return@launch }
            showCrop(shot, svc)
        }
    }

    private fun showCrop(shot: Bitmap, svc: AutoAccessibilityService) {
        val crop = CropView(this, shot)
        val hint = TextView(this).apply {
            text = "Drag a box around the image to find"; setTextColor(Color.WHITE); textSize = 15f
            setPadding(dp(16), dp(48), dp(16), dp(8)); gravity = Gravity.CENTER_HORIZONTAL }
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER; setPadding(0, 0, 0, dp(56))
            addView(btn("Cancel", 0xFF3B4C73.toInt()) { closeCrop() })
            addView(View(context).apply { layoutParams = LinearLayout.LayoutParams(dp(16), 1) })
            addView(btn("Use image", 0xFF2563EB.toInt()) {
                val r = crop.selection()
                if (r == null) { Toast.makeText(context, "Select a larger area", Toast.LENGTH_SHORT).show() }
                else {
                    val part = Bitmap.createBitmap(shot, r.left, r.top, r.width(), r.height())
                    val a = MacroAction(ActionType.IMAGE_CLICK, r.exactCenterX(), r.exactCenterY(),
                        delayMs = 500, template = TemplateStore.save(this@FloatingPanelService, part))
                    recorded += a; lastEnd = System.currentTimeMillis(); status.text = "REC · ${recorded.size}"
                    closeCrop()
                    scope.launch { svc.perform(a.copy(delayMs = 0, timeoutMs = 2500)) }  // keep the app moving as you record
                    Toast.makeText(context, "Image step added. Open the macro to set text to type.", Toast.LENGTH_LONG).show()
                }
            })
        }
        val root = FrameLayout(this).apply {
            addView(crop, FrameLayout.LayoutParams(-1, -1))
            addView(hint, FrameLayout.LayoutParams(-1, -2, Gravity.TOP))
            addView(bar, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
        }
        val lp = WindowManager.LayoutParams(-1, -1, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS, PixelFormat.TRANSLUCENT)
        lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        cropRoot = root; wm.addView(root, lp)
    }

    private fun closeCrop() { cropRoot?.let { runCatching { wm.removeView(it) } }; cropRoot = null }

    private fun stopAction() {
        if (MacroEngine.isRunning()) { MacroEngine.stop(); return }
        if (!recording) return
        recording = false
        capture?.let { runCatching { wm.removeView(it) } }; capture = null
        if (recorded.isEmpty()) { status.text = "Ready"; return }
        val name = "Recording " + SimpleDateFormat("MMM d, HH:mm", Locale.getDefault()).format(Date())
        val acts = recorded.toList()
        scope.launch {
            targetMacro = withContext(Dispatchers.IO) {
                AppDb.get(this@FloatingPanelService).dao()
                    .insert(MacroEntity(name = name, actionsJson = AppJson.encodeToString(acts)))
            }
            status.text = "Saved ✓"
            Toast.makeText(this@FloatingPanelService, "Saved “$name” (${acts.size} steps)", Toast.LENGTH_SHORT).show()
        }
    }

    private fun play() {
        if (recording) return
        if (targetMacro <= 0) { Toast.makeText(this, "Record or pick a macro first", Toast.LENGTH_SHORT).show(); return }
        AutoAccessibilityService.instance?.runMacro(targetMacro)
            ?: Toast.makeText(this, "Enable the accessibility service", Toast.LENGTH_SHORT).show()
    }

    override fun onDestroy() {
        scope.cancel()
        closeCrop()
        capture?.let { runCatching { wm.removeView(it) } }
        panel?.let { runCatching { wm.removeView(it) } }
        super.onDestroy()
    }
}
