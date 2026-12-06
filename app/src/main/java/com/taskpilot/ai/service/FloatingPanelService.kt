package com.taskpilot.ai.service

import android.app.*
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.IBinder
import android.text.TextUtils
import android.view.*
import android.widget.*
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.taskpilot.ai.R
import com.taskpilot.ai.data.*
import com.taskpilot.ai.engine.ImageMatcher
import com.taskpilot.ai.engine.MacroEngine
import com.taskpilot.ai.engine.PickBus
import com.taskpilot.ai.engine.PickResult
import com.taskpilot.ai.ui.MainActivity
import com.taskpilot.ai.engine.MacroOps
import com.taskpilot.ai.engine.TemplateStore
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.encodeToString
import java.text.SimpleDateFormat
import java.util.*
import kotlin.math.abs
import kotlin.math.hypot

/**
 * Professional floating window.
 *  • PLAYER – opens for a saved macro: choose repeat count, Run / Stop, delete
 *  • LIST   – saved macros (open or delete)
 *  • RECORD – record taps/swipes, add image steps, save
 * Minimises to a draggable bubble (and auto-minimises while a macro runs so it never blocks taps).
 */
class FloatingPanelService : Service() {

    companion object {
        const val EXTRA_MACRO_ID = "macroId"
        const val EXTRA_MODE = "mode"                       // "record" | "list" | "capture"
        const val EXTRA_PICK = "pick"                       // 1 = point, 2 = swipe end
        const val ACTION_STOP_MACRO = "com.taskpilot.ai.STOP_MACRO"
        private val CARD = 0xF2101A2D.toInt()
        private val LINE = 0xFF2B3D63.toInt()
        private val SLATE = 0xFF1D2B47.toInt()
        private val ACCENT = 0xFF2563EB.toInt()
        private val MINT = 0xFF7CF7C4.toInt()
        private val MUTED = 0xFF8FA3C8.toInt()
        private val DANGER = 0xFFE5484D.toInt()
        private val VIOLET = 0xFF7C3AED.toInt()
    }

    private enum class Mode { RECORD, PLAYER, LIST, CAPTURE }

    private lateinit var wm: WindowManager
    private lateinit var dao: AppDao
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val shown = mutableSetOf<View>()

    private lateinit var win: LinearLayout
    private lateinit var winLp: WindowManager.LayoutParams
    private lateinit var bubble: FrameLayout
    private lateinit var bubbleLp: WindowManager.LayoutParams
    private lateinit var titleTv: TextView
    private lateinit var subTv: TextView
    private lateinit var body: LinearLayout

    private var minimized = false
    private var mode = Mode.RECORD
    private var macro: MacroEntity? = null
    private var cache: List<MacroEntity> = emptyList()
    private var loops = 1
    private var pendingDelete = -1L
    private var note = ""

    private var capture: View? = null
    private var cropRoot: View? = null
    private val recorded = mutableListOf<MacroAction>()
    private var lastEnd = 0L
    private var recording = false
    private var pickRoot: View? = null
    private val replayLock = Mutex()
    private var replayUntil = 0L
    private var replayX = 0f
    private var replayY = 0f
    private var lastAnchorAt = 0L

    override fun onBind(i: Intent?): IBinder? = null

    // ───────────────────────── lifecycle ─────────────────────────
    override fun onCreate() {
        super.onCreate()
        wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        dao = AppDb.get(this).dao()
        startAsForeground()
        buildWindow(); buildBubble()
        show(win, winLp); render()

        scope.launch {
            var was = false
            MacroEngine.state.collect { st ->
                val running = st.macroId != null
                if (running) note = ""
                if (was && !running) {
                    macro = macro?.let { dao.macro(it.id) } ?: macro
                    note = "Finished ✓"
                    if (minimized) setMinimized(false)
                }
                was = running
                refreshBubble()
                if (!minimized) render()
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when {
            intent?.action == ACTION_STOP_MACRO -> MacroEngine.stop()
            intent?.hasExtra(EXTRA_MACRO_ID) == true -> openPlayer(intent.getLongExtra(EXTRA_MACRO_ID, -1))
            (intent?.getIntExtra(EXTRA_PICK, 0) ?: 0) > 0 -> startPicker(intent!!.getIntExtra(EXTRA_PICK, 1))
            intent?.getStringExtra(EXTRA_MODE) == "capture" -> { mode = Mode.CAPTURE; setMinimized(false); render() }
            intent?.getStringExtra(EXTRA_MODE) == "list" -> openList()
            intent?.getStringExtra(EXTRA_MODE) == "record" -> { mode = Mode.RECORD; setMinimized(false); render() }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        listOf<View?>(capture, cropRoot, pickRoot, win, bubble).forEach { hide(it) }
        super.onDestroy()
    }

    private fun startAsForeground() {
        val ch = "taskpilot_panel"
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel(ch, "Floating window", NotificationManager.IMPORTANCE_LOW))
        val stop = PendingIntent.getService(this, 2,
            Intent(this, FloatingPanelService::class.java).setAction(ACTION_STOP_MACRO),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n = NotificationCompat.Builder(this, ch)
            .setSmallIcon(R.drawable.ic_stat).setContentTitle("TaskPilot")
            .setContentText("Floating window is active").setOngoing(true)
            .addAction(0, "Stop macro", stop).build()
        ServiceCompat.startForeground(this, 1, n,
            if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0)
    }

    // ───────────────────────── UI helpers ─────────────────────────
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()
    private fun rounded(c: Int, r: Int, stroke: Int? = null) = GradientDrawable().apply {
        cornerRadius = dp(r).toFloat(); setColor(c); if (stroke != null) setStroke(dp(1), stroke) }
    private fun oval(c: Int) = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(c) }
    private fun space(w: Int, h: Int = 1) = View(this).apply { layoutParams = LinearLayout.LayoutParams(dp(w), dp(h)) }

    private fun tv(s: String, sp: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
        text = s; textSize = sp; setTextColor(color); if (bold) typeface = Typeface.DEFAULT_BOLD }

    private fun iconBtn(res: Int, bg: Int, size: Int = 40, icon: Int = 20, tint: Int = Color.WHITE, onClick: () -> Unit) =
        FrameLayout(this).apply {
            background = oval(bg); layoutParams = LinearLayout.LayoutParams(dp(size), dp(size))
            addView(ImageView(context).apply { setImageResource(res); setColorFilter(tint) },
                FrameLayout.LayoutParams(dp(icon), dp(icon), Gravity.CENTER))
            setOnClickListener { onClick() }
        }

    private fun pill(label: String, res: Int?, bg: Int, fg: Int = Color.WHITE, onClick: () -> Unit) = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER
        background = rounded(bg, 14); setPadding(dp(16), dp(11), dp(16), dp(11))
        if (res != null) addView(ImageView(context).apply { setImageResource(res); setColorFilter(fg) },
            LinearLayout.LayoutParams(dp(18), dp(18)).apply { rightMargin = dp(6) })
        addView(tv(label, 14f, fg, true))
        setOnClickListener { onClick() }
    }

    private fun chip(label: String, selected: Boolean, onClick: () -> Unit) =
        tv(label, 12f, if (selected) Color.WHITE else MUTED, true).apply {
            setPadding(dp(12), dp(6), dp(12), dp(6)); background = rounded(if (selected) ACCENT else SLATE, 14)
            setOnClickListener { onClick() } }

    private fun labeled(btn: View, label: String) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
        addView(btn); addView(tv(label, 10.5f, MUTED).apply { setPadding(0, dp(4), 0, 0) })
        layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
    }

    private fun lp(w: Int, h: Int) = WindowManager.LayoutParams(w, h, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
        PixelFormat.TRANSLUCENT).apply { gravity = Gravity.TOP or Gravity.START }

    private fun show(v: View, p: WindowManager.LayoutParams) { if (shown.add(v)) wm.addView(v, p) }
    private fun hide(v: View?) { if (v != null && shown.remove(v)) runCatching { wm.removeView(v) } }
    private fun front(v: View, p: WindowManager.LayoutParams) {
        if (v in shown) { runCatching { wm.removeView(v) }; wm.addView(v, p) } }
    private fun active(): View = if (minimized) bubble else win

    private fun makeDraggable(handle: View, target: View, p: WindowManager.LayoutParams, onTap: (() -> Unit)? = null) {
        var sx = 0; var sy = 0; var tx = 0f; var ty = 0f; var moved = false
        handle.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> { sx = p.x; sy = p.y; tx = e.rawX; ty = e.rawY; moved = false }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - tx; val dy = e.rawY - ty
                    if (abs(dx) > dp(6) || abs(dy) > dp(6)) moved = true
                    if (moved) { p.x = sx + dx.toInt(); p.y = sy + dy.toInt(); if (target in shown) wm.updateViewLayout(target, p) }
                }
                MotionEvent.ACTION_UP -> if (!moved) onTap?.invoke()
            }; true
        }
    }

    // ───────────────────────── window + bubble ─────────────────────────
    private fun buildWindow() {
        win = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; background = rounded(CARD, 22, LINE)
            setPadding(dp(14), dp(12), dp(14), dp(14))
        }
        val brand = FrameLayout(this).apply {
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(ACCENT, 0xFF22D3EE.toInt()))
                .apply { cornerRadius = dp(10).toFloat() }
            clipToOutline = true
            addView(ImageView(context).apply { setImageResource(R.drawable.ic_launcher_foreground); scaleX = 1.8f; scaleY = 1.8f },
                FrameLayout.LayoutParams(-1, -1))
        }
        titleTv = tv("", 15f, Color.WHITE, true).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
        subTv = tv("", 11f, MINT)
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            addView(brand, LinearLayout.LayoutParams(dp(36), dp(36)))
            addView(space(10))
            addView(LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; addView(titleTv); addView(subTv) },
                LinearLayout.LayoutParams(0, -2, 1f))
            addView(iconBtn(R.drawable.ic_list, 0, 34, 18, MUTED) { openList() })
            addView(iconBtn(R.drawable.ic_remove, 0, 34, 18, MUTED) { setMinimized(true) })
            addView(iconBtn(R.drawable.ic_close, 0, 34, 18, MUTED) { stopSelf() })
        }
        win.addView(header)
        win.addView(View(this).apply { setBackgroundColor(0xFF223250.toInt()) },
            LinearLayout.LayoutParams(-1, dp(1)).apply { topMargin = dp(10); bottomMargin = dp(12) })
        body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        win.addView(body)

        winLp = lp(dp(300), WindowManager.LayoutParams.WRAP_CONTENT).apply { x = dp(16); y = dp(120) }
        makeDraggable(header, win, winLp)
    }

    private fun buildBubble() {
        bubble = FrameLayout(this).apply {
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(ACCENT, 0xFF22D3EE.toInt()))
                .apply { shape = GradientDrawable.OVAL; setStroke(dp(2), 0x44FFFFFF) }
            alpha = 0.92f
            addView(ImageView(context).apply { setImageResource(R.drawable.ic_launcher_foreground); scaleX = 1.7f; scaleY = 1.7f },
                FrameLayout.LayoutParams(-1, -1))
        }
        bubbleLp = lp(dp(52), dp(52))
        makeDraggable(bubble, bubble, bubbleLp) { setMinimized(false) }
    }

    private fun refreshBubble() {
        val c = when { recording -> DANGER; MacroEngine.state.value.macroId != null -> MINT; else -> 0x44FFFFFF }
        (bubble.background as GradientDrawable).setStroke(dp(3), c)
    }

    private fun setMinimized(m: Boolean) {
        if (m == minimized && ((m && bubble in shown) || (!m && win in shown))) { if (!m) render(); return }
        minimized = m
        if (m) { bubbleLp.x = winLp.x; bubbleLp.y = winLp.y; hide(win); show(bubble, bubbleLp); refreshBubble() }
        else { winLp.x = bubbleLp.x; winLp.y = bubbleLp.y; hide(bubble); show(win, winLp); render() }
    }

    // ───────────────────────── rendering ─────────────────────────
    private fun render() {
        body.removeAllViews()
        when (mode) { Mode.RECORD -> renderRecord(); Mode.PLAYER -> renderPlayer(); Mode.LIST -> renderList(); Mode.CAPTURE -> renderCapture() }
    }

    private fun renderRecord() {
        titleTv.text = "Recorder"
        subTv.text = if (recording) "● REC · ${recorded.size} steps" else "Ready to record"
        body.addView(tv(
            if (recording) "Minimise (—) and use your phone normally. Every tap, long-press and swipe is recorded."
            else "Press Record, perform your task once, then press Save.", 12f, MUTED))
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(14), 0, 0) }
        row.addView(labeled(iconBtn(R.drawable.ic_record, if (recording) 0xFF6B2A2F.toInt() else DANGER, 54, 24) { startRecording() }, "Record"))
        row.addView(labeled(iconBtn(R.drawable.ic_image, VIOLET, 54, 24) { addImageStep() }, "Image step"))
        row.addView(labeled(iconBtn(R.drawable.ic_stop, ACCENT, 54, 24) { stopAction() }, "Save"))
        body.addView(row)
    }

    private fun renderPlayer() {
        val m = macro ?: run { openList(); return }
        val rs = MacroEngine.state.value
        val running = rs.macroId == m.id
        titleTv.text = m.name; subTv.text = "Macro player"
        body.addView(tv("${m.actions().size} steps · ${m.runs} runs", 12f, MUTED))
        if (note.isNotEmpty() && !running) body.addView(tv(note, 12f, MINT, true).apply { setPadding(0, dp(4), 0, 0) })

        body.addView(tv("REPEAT", 10f, MUTED, true).apply { setPadding(0, dp(14), 0, dp(6)); letterSpacing = 0.12f })
        val stepper = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; alpha = if (running) 0.4f else 1f }
        stepper.addView(iconBtn(R.drawable.ic_remove, SLATE, 40, 18) { if (!running && loops > 1) { loops--; render() } }
            .also { it.setOnLongClickListener { if (!running && loops > 10) { loops -= 10; render() }; true } })
        stepper.addView(tv(if (loops == 0) "∞" else "$loops×", 26f, MINT, true).apply { gravity = Gravity.CENTER; minWidth = dp(84) })
        stepper.addView(iconBtn(R.drawable.ic_add, SLATE, 40, 18) { if (!running && loops != 0) { loops = (loops + 1).coerceAtMost(9999); render() } }
            .also { it.setOnLongClickListener { if (!running && loops != 0) { loops = (loops + 10).coerceAtMost(9999); render() }; true } })
        stepper.addView(space(12))
        stepper.addView(chip("∞ Forever", loops == 0) { if (!running) { loops = if (loops == 0) 1 else 0; render() } })
        body.addView(stepper)

        val quick = LinearLayout(this).apply { setPadding(0, dp(10), 0, 0); alpha = if (running) 0.4f else 1f }
        listOf(1, 5, 10, 50, 100).forEach { n ->
            quick.addView(chip("${n}×", loops == n) { if (!running) { loops = n; render() } })
            quick.addView(space(6))
        }
        body.addView(quick)

        if (running) {
            val total = rs.total.coerceAtLeast(1)
            body.addView(ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
                max = total; progress = rs.step
                progressTintList = ColorStateList.valueOf(MINT)
                progressBackgroundTintList = ColorStateList.valueOf(0xFF223250.toInt())
            }, LinearLayout.LayoutParams(-1, dp(6)).apply { topMargin = dp(14) })
            body.addView(tv("Loop ${rs.loop}" + (if (m.loops > 0) "/${m.loops}" else "") + " · Step ${rs.step}/${rs.total}",
                12f, MINT, true).apply { setPadding(0, dp(6), 0, 0) })
        }

        val actions = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(16), 0, 0) }
        val main = if (running) pill("Stop", R.drawable.ic_stop, DANGER) { MacroEngine.stop() }
        else pill("Run", R.drawable.ic_play, ACCENT) { runMacro() }
        actions.addView(main, LinearLayout.LayoutParams(0, -2, 1f))
        actions.addView(space(10))
        if (pendingDelete == m.id) {
            actions.addView(pill("Confirm delete", R.drawable.ic_delete, DANGER) { deleteMacro(m) })
        } else {
            actions.addView(iconBtn(R.drawable.ic_delete, 0xFF2E1D26.toInt(), 44, 20, DANGER) { pendingDelete = m.id; render() })
        }
        body.addView(actions)
        if (pendingDelete == m.id)
            body.addView(tv("Cancel", 12f, MUTED, true).apply {
                gravity = Gravity.CENTER; setPadding(0, dp(10), 0, 0); setOnClickListener { pendingDelete = -1; render() } })
    }

    private fun renderList() {
        titleTv.text = "Saved macros"; subTv.text = "${cache.size} total"
        if (cache.isEmpty()) body.addView(tv("No macros yet. Record your first one.", 13f, MUTED).apply { setPadding(0, 0, 0, dp(12)) })
        else {
            val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            cache.forEach { m ->
                val row = LinearLayout(this).apply {
                    gravity = Gravity.CENTER_VERTICAL; background = rounded(0xFF16233B.toInt(), 14)
                    setPadding(dp(12), dp(8), dp(8), dp(8))
                    setOnClickListener { openPlayer(m.id) }
                }
                row.addView(LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(tv(m.name, 14f, Color.WHITE, true).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
                    addView(tv("${m.actions().size} steps · ${m.runs} runs", 11f, MUTED))
                }, LinearLayout.LayoutParams(0, -2, 1f))
                if (pendingDelete == m.id) {
                    row.addView(pill("Delete", null, DANGER) { deleteMacro(m) }.apply { setPadding(dp(12), dp(8), dp(12), dp(8)) })
                } else row.addView(iconBtn(R.drawable.ic_delete, 0, 36, 18, DANGER) { pendingDelete = m.id; render() })
                list.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
            }
            body.addView(object : ScrollView(this) {
                override fun onMeasure(w: Int, h: Int) =
                    super.onMeasure(w, View.MeasureSpec.makeMeasureSpec(dp(250), View.MeasureSpec.AT_MOST))
            }.apply { addView(list) })
        }
        body.addView(pill("New recording", R.drawable.ic_record, ACCENT) { pendingDelete = -1; mode = Mode.RECORD; render() },
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })
    }

    // ───────────────────────── player actions ─────────────────────────
    private fun openList() {
        scope.launch {
            cache = dao.macros().first(); pendingDelete = -1; mode = Mode.LIST
            if (minimized) setMinimized(false) else render()
        }
    }

    private fun openPlayer(id: Long) {
        scope.launch {
            val m = dao.macro(id) ?: return@launch
            macro = m; loops = m.loops; pendingDelete = -1; note = ""; mode = Mode.PLAYER
            if (minimized) setMinimized(false) else render()
        }
    }

    private fun runMacro() {
        val m = macro ?: return
        val svc = AutoAccessibilityService.instance ?: run { toast("Enable the accessibility service first"); return }
        scope.launch {
            val updated = m.copy(loops = loops)
            dao.update(updated); macro = updated
            svc.runMacro(m.id)
            setMinimized(true)   // keep the window out of the way of the taps
        }
    }

    private fun deleteMacro(m: MacroEntity) {
        scope.launch {
            MacroOps.delete(this@FloatingPanelService, m)
            macro = null; pendingDelete = -1; toast("Deleted “${m.name}”")
            openList()
        }
    }

    // ───────────────────────── recording ─────────────────────────
    private fun startRecording() {
        if (recording || MacroEngine.isRunning()) return
        recorded.clear(); lastEnd = 0; recording = true
        val p = WindowManager.LayoutParams(-1, -1, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT)
        val v = object : View(this) {
            var dx = 0f; var dy = 0f; var t0 = 0L; var pkg = ""; var dup = false
            var shot: Deferred<Bitmap?>? = null
            override fun onTouchEvent(e: MotionEvent): Boolean {
                when (e.action) {
                    MotionEvent.ACTION_DOWN -> {
                        dx = e.rawX; dy = e.rawY; t0 = System.currentTimeMillis()
                        // a touch that lands on this layer right after we replayed a tap is our own injected tap → not a new action
                        dup = t0 < replayUntil && hypot(dx - replayX, dy - replayY) < dp(14)
                        pkg = AutoAccessibilityService.instance?.currentPackage() ?: ""
                        shot = null
                        if (!dup && Build.VERSION.SDK_INT >= 30 && t0 - lastAnchorAt > 1300) {
                            lastAnchorAt = t0
                            shot = scope.async { AutoAccessibilityService.instance?.screenshot() }
                        }
                    }
                    MotionEvent.ACTION_UP -> onCaptured(this, p, dup, pkg, dx, dy, e.rawX, e.rawY, t0, shot)
                }
                return true
            }
        }.apply { setBackgroundColor(0x0D2563EB) }
        capture = v; show(v, p)
        if (minimized) front(bubble, bubbleLp) else front(win, winLp)   // keep controls above the capture layer
        refreshBubble(); render()
    }

    private fun onCaptured(v: View, p: WindowManager.LayoutParams, dup: Boolean, pkg: String,
                           x0: Float, y0: Float, x1: Float, y1: Float, t0: Long, shot: Deferred<Bitmap?>?) {
        val t1 = System.currentTimeMillis(); val held = t1 - t0
        val moved = hypot(x1 - x0, y1 - y0) > dp(16)
        val wait = if (lastEnd == 0L) 500 else (t0 - lastEnd).coerceAtLeast(50)
        val a = when {
            moved -> MacroAction(ActionType.SWIPE, x0, y0, x1, y1, held.coerceIn(120, 1500), wait)
            held > 500 -> MacroAction(ActionType.LONG_PRESS, x0, y0, durationMs = held, delayMs = wait)
            else -> MacroAction(ActionType.TAP, x0, y0, durationMs = 60, delayMs = wait)
        }.copy(pkg = pkg)
        var idx = -1
        if (!dup) { recorded += a; idx = recorded.lastIndex; lastEnd = t1; if (!minimized) render() }
        scope.launch {
            // keep a picture of the area around the tap (taken BEFORE the tap reaches the app) for verification at playback
            val bmp = if (shot != null) withTimeoutOrNull(350) { shot.await() } else null
            if (bmp != null) {
                val size = 96
                if (idx in recorded.indices && recording && bmp.width >= size && bmp.height >= size) {
                    val l = (x0.toInt() - size / 2).coerceIn(0, bmp.width - size)
                    val tp = (y0.toInt() - size / 2).coerceIn(0, bmp.height - size)
                    val patch = Bitmap.createBitmap(bmp, l, tp, size, size)
                    if (ImageMatcher.contrast(patch) > 12f)
                        recorded[idx] = recorded[idx].copy(anchor = TemplateStore.save(this@FloatingPanelService, patch))
                }
                bmp.recycle()
            }
            replay(v, p, a)
        }
    }

    /** Lets the real gesture reach the app underneath so recording doesn't break the workflow. */
    private suspend fun replay(v: View, p: WindowManager.LayoutParams, a: MacroAction) = replayLock.withLock {
        replayX = a.x; replayY = a.y; replayUntil = System.currentTimeMillis() + 450
        p.flags = p.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        if (v in shown) wm.updateViewLayout(v, p)
        delay(110)     // give the window manager time to apply the flag, otherwise our own tap hits the capture layer
        AutoAccessibilityService.instance?.perform(a.copy(delayMs = 0, verify = false))
        delay(60)
        if (capture === v && v in shown) {
            p.flags = p.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
            wm.updateViewLayout(v, p)
        }
    }

    private fun stopAction() {
        if (MacroEngine.isRunning()) { MacroEngine.stop(); return }
        if (!recording) { toast("Nothing is being recorded"); return }
        recording = false; hide(capture); capture = null; refreshBubble()
        if (recorded.isEmpty()) { render(); return }
        val name = "Recording " + SimpleDateFormat("MMM d, HH:mm", Locale.getDefault()).format(Date())
        val acts = recorded.toList()
        scope.launch {
            val id = dao.insert(MacroEntity(name = name, actionsJson = AppJson.encodeToString(acts)))
            macro = dao.macro(id); loops = 1; note = "Saved ✓ — choose repeat and run"; mode = Mode.PLAYER
            if (minimized) setMinimized(false) else render()
        }
    }

    // ───────────────────────── image step / capture ─────────────────────────
    private fun renderCapture() {
        titleTv.text = "Capture image"; subTv.text = "For the step editor"
        body.addView(tv("Open the screen that shows the picture to look for, then press Capture and draw a box around it.", 12f, MUTED))
        val row = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(14), 0, 0) }
        row.addView(pill("Cancel", null, SLATE) { returnToApp(); mode = Mode.LIST; setMinimized(true) })
        row.addView(space(10))
        row.addView(pill("Capture", R.drawable.ic_image, VIOLET) { takeShotAndCrop(true) }, LinearLayout.LayoutParams(0, -2, 1f))
        body.addView(row)
    }

    private fun addImageStep() {
        if (!recording) { toast("Press Record first, then Image step"); return }
        takeShotAndCrop(false)
    }

    private fun takeShotAndCrop(forEditor: Boolean) {
        if (Build.VERSION.SDK_INT < 30) { toast("Image detection needs Android 11+"); return }
        val svc = AutoAccessibilityService.instance ?: run { toast("Enable the accessibility service first"); return }
        scope.launch {
            val a = active(); val c = capture
            a.visibility = View.INVISIBLE; c?.visibility = View.INVISIBLE
            delay(350)
            val shot = svc.screenshot()
            a.visibility = View.VISIBLE; c?.visibility = View.VISIBLE
            if (shot == null) { toast("Screenshot failed — try again in a second"); return@launch }
            showCrop(shot, svc, forEditor)
        }
    }

    private fun showCrop(shot: Bitmap, svc: AutoAccessibilityService, forEditor: Boolean) {
        val crop = CropView(this, shot)
        val hint = tv("Drag a box around the image to find", 15f, Color.WHITE).apply {
            setPadding(dp(16), dp(48), dp(16), dp(8)); gravity = Gravity.CENTER_HORIZONTAL }
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER; setPadding(0, 0, 0, dp(56))
            addView(pill("Cancel", null, SLATE) { closeCrop() })
            addView(space(16))
            addView(pill("Use image", R.drawable.ic_image, ACCENT) {
                val r = crop.selection()
                if (r == null) { toast("Select a larger area"); return@pill }
                val part = Bitmap.createBitmap(shot, r.left, r.top, r.width(), r.height())
                if (ImageMatcher.contrast(part) < 12f) { toast("That area is too plain to match reliably — include more detail"); return@pill }
                val name = TemplateStore.save(this@FloatingPanelService, part)
                closeCrop()
                if (forEditor) {
                    PickBus.result.value = PickResult.Image(name)
                    returnToApp(); mode = Mode.LIST; setMinimized(true)
                } else {
                    val a = MacroAction(ActionType.IMAGE_CLICK, r.exactCenterX(), r.exactCenterY(), delayMs = 500, template = name)
                    recorded += a; lastEnd = System.currentTimeMillis(); render()
                    scope.launch { svc.perform(a.copy(delayMs = 0, timeoutMs = 2500, verify = false)) }
                    toast("Image step added")
                }
            })
        }
        val root = FrameLayout(this).apply {
            addView(crop, FrameLayout.LayoutParams(-1, -1))
            addView(hint, FrameLayout.LayoutParams(-1, -2, Gravity.TOP))
            addView(bar, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
        }
        val p = fullScreenLp()
        cropRoot = root; show(root, p)
    }

    private fun closeCrop() { hide(cropRoot); cropRoot = null }

    private fun fullScreenLp() = WindowManager.LayoutParams(-1, -1, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS, PixelFormat.TRANSLUCENT).apply {
        layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES }

    // ───────────────────────── on-screen coordinate picker ─────────────────────────
    private fun startPicker(field: Int) {
        hide(win); hide(bubble); minimized = true
        val pv = PickView(this)
        val hint = tv(if (field == 2) "Drag to the END point of the swipe" else "Drag to the exact spot, then press Use point",
            15f, Color.WHITE).apply { setPadding(dp(16), dp(48), dp(16), dp(8)); gravity = Gravity.CENTER_HORIZONTAL }
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER; setPadding(0, 0, 0, dp(56))
            addView(pill("Cancel", null, SLATE) { closePick(); returnToApp() })
            addView(space(16))
            addView(pill("Use point", R.drawable.ic_add, ACCENT) {
                if (pv.rx < 0) toast("Touch the screen to choose a point")
                else { PickBus.result.value = PickResult.Point(field, pv.rx, pv.ry); closePick(); returnToApp() }
            })
        }
        val root = FrameLayout(this).apply {
            addView(pv, FrameLayout.LayoutParams(-1, -1))
            addView(hint, FrameLayout.LayoutParams(-1, -2, Gravity.TOP))
            addView(bar, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
        }
        pickRoot = root; show(root, fullScreenLp())
    }

    private fun closePick() {
        hide(pickRoot); pickRoot = null
        minimized = true; show(bubble, bubbleLp); refreshBubble()
    }

    /** Brings the app (step editor) back to the front. Allowed because an overlay window is visible. */
    private fun returnToApp() {
        startActivity(Intent(this, MainActivity::class.java).addFlags(
            Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP))
    }
}
