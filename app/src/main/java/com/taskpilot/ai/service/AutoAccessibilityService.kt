package com.taskpilot.ai.service

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Path
import android.os.Build
import android.os.Bundle
import android.view.Display
import android.graphics.Rect
import android.os.PowerManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.taskpilot.ai.data.ActionType
import com.taskpilot.ai.data.MacroAction
import com.taskpilot.ai.engine.ImageMatcher
import com.taskpilot.ai.engine.MacroEngine
import com.taskpilot.ai.engine.TemplateStore
import kotlinx.coroutines.*
import kotlin.coroutines.resume

class AutoAccessibilityService : AccessibilityService() {

    companion object { @Volatile var instance: AutoAccessibilityService? = null }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    override fun onServiceConnected() { instance = this }
    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {}
    override fun onUnbind(intent: Intent?): Boolean { instance = null; return super.onUnbind(intent) }
    override fun onDestroy() { instance = null; scope.cancel(); super.onDestroy() }

    @Suppress("DEPRECATION")
    fun runMacro(id: Long) {
        // wake the screen for scheduled runs (device must not be behind a secure lock)
        getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP, "taskpilot:run")
            .acquire(15_000)
        MacroEngine.start(scope, applicationContext, id)
    }

    suspend fun perform(a: MacroAction): Boolean = when (a.type) {
        ActionType.TAP -> gesture(Path().apply { moveTo(a.x, a.y) }, a.durationMs.coerceAtLeast(40))
        ActionType.LONG_PRESS -> gesture(Path().apply { moveTo(a.x, a.y) }, a.durationMs.coerceAtLeast(600))
        ActionType.SWIPE -> gesture(
            Path().apply { moveTo(a.x, a.y); lineTo(a.x2, a.y2) }, a.durationMs.coerceAtLeast(120))
        ActionType.DELAY -> true
        ActionType.CLICK_TEXT -> clickText(a.text, a.timeoutMs)
        ActionType.IMAGE_CLICK -> imageClick(a)
        ActionType.TYPE_TEXT -> typeText(a.text)
        ActionType.BACK -> performGlobalAction(GLOBAL_ACTION_BACK)
        ActionType.HOME -> performGlobalAction(GLOBAL_ACTION_HOME)
        ActionType.OPEN_APP -> packageManager.getLaunchIntentForPackage(a.text)?.let {
            it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK); startActivity(it); true
        } ?: false
    }

    private suspend fun gesture(p: Path, dur: Long): Boolean = suspendCancellableCoroutine { cont ->
        val g = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(p, 0, dur)).build()
        val accepted = dispatchGesture(g, object : GestureResultCallback() {
            override fun onCompleted(d: GestureDescription?) { if (cont.isActive) cont.resume(true) }
            override fun onCancelled(d: GestureDescription?) { if (cont.isActive) cont.resume(false) }
        }, null)
        if (!accepted && cont.isActive) cont.resume(false)
    }

    /** Finds a visible label and clicks it (polls up to [timeoutMs]) — robust against layout changes. */
    private suspend fun clickText(text: String, timeoutMs: Long): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            val node = rootInActiveWindow?.findAccessibilityNodeInfosByText(text)?.firstOrNull()
            if (node != null) {
                var n: AccessibilityNodeInfo? = node
                while (n != null && !n.isClickable) n = n.parent
                if (n != null && n.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
                val r = Rect().also { node.getBoundsInScreen(it) }
                return gesture(Path().apply { moveTo(r.exactCenterX(), r.exactCenterY()) }, 50)
            }
            delay(350)
        }
        return false
    }

    // ───────── Image search + text entry ─────────

    /** Full-screen capture via the accessibility API (Android 11+). Returns null if unavailable. */
    suspend fun screenshot(): Bitmap? {
        if (Build.VERSION.SDK_INT < 30) return null
        return suspendCancellableCoroutine { cont ->
            takeScreenshot(Display.DEFAULT_DISPLAY, mainExecutor, object : TakeScreenshotCallback {
                override fun onSuccess(r: ScreenshotResult) {
                    val hb = r.hardwareBuffer
                    val bmp = Bitmap.wrapHardwareBuffer(hb, r.colorSpace)?.copy(Bitmap.Config.ARGB_8888, false)
                    hb.close()
                    if (cont.isActive) cont.resume(bmp)
                }
                override fun onFailure(errorCode: Int) { if (cont.isActive) cont.resume(null) }
            })
        }
    }

    /** Looks for the saved template on screen; taps its centre; optionally types text afterwards. */
    private suspend fun imageClick(a: MacroAction): Boolean {
        val tpl = TemplateStore.load(this, a.template) ?: return false
        val deadline = System.currentTimeMillis() + a.timeoutMs
        do {
            val shot = screenshot()
            if (shot != null) {
                val m = withContext(Dispatchers.Default) { ImageMatcher.find(shot, tpl, a.threshold) }
                shot.recycle()
                if (m != null) {
                    val ok = gesture(Path().apply { moveTo(m.cx.toFloat(), m.cy.toFloat()) }, 50)
                    if (ok && a.text.isNotEmpty()) { delay(600); return typeText(a.text) }
                    return ok
                }
            }
            delay(1000)   // the system limits screenshots to about one per second
        } while (System.currentTimeMillis() < deadline)
        return false
    }

    /** Replaces the text of the focused input field (falls back to the first editable field). */
    private suspend fun typeText(text: String): Boolean {
        repeat(6) {
            val root = rootInActiveWindow
            val target = root?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: root?.let { firstEditable(it) }
            if (target != null) {
                val args = Bundle().apply {
                    putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text) }
                if (target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) return true
            }
            delay(400)
        }
        return false
    }

    private fun firstEditable(n: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        if (n.isEditable) return n
        for (i in 0 until n.childCount) n.getChild(i)?.let { c -> firstEditable(c)?.let { return it } }
        return null
    }
}
