package com.taskpilot.ai.service

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.view.Display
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

    fun currentPackage(): String? = rootInActiveWindow?.packageName?.toString()

    /** Runs one step. With [MacroAction.verify] on, risky steps are checked first so a wrong screen never gets a click. */
    suspend fun perform(a: MacroAction): Boolean {
        if (a.verify && (a.type == ActionType.TAP || a.type == ActionType.LONG_PRESS || a.type == ActionType.SWIPE)) {
            if (!verifyForeground(a)) return false
            if (!verifyAnchor(a)) return false
        }
        return when (a.type) {
            ActionType.TAP -> gesture(Path().apply { moveTo(a.x, a.y) }, a.durationMs.coerceAtLeast(40))
            ActionType.LONG_PRESS -> gesture(Path().apply { moveTo(a.x, a.y) }, a.durationMs.coerceAtLeast(600))
            ActionType.SWIPE -> gesture(
                Path().apply { moveTo(a.x, a.y); lineTo(a.x2, a.y2) }, a.durationMs.coerceAtLeast(120))
            ActionType.DELAY -> true
            ActionType.CLICK_TEXT -> clickText(a.text, a.timeoutMs, a.verify)
            ActionType.IMAGE_CLICK -> imageClick(a)
            ActionType.TYPE_TEXT -> typeText(a.text, a.verify)
            ActionType.BACK -> performGlobalAction(GLOBAL_ACTION_BACK)
            ActionType.HOME -> performGlobalAction(GLOBAL_ACTION_HOME)
            ActionType.OPEN_APP -> packageManager.getLaunchIntentForPackage(a.text)?.let {
                it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK); startActivity(it); true
            } ?: false
        }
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

    // ───────── Smart verification ─────────

    /** Packages of every visible window (so the keyboard counts too). */
    private fun visiblePackages(): Set<String> {
        val s = mutableSetOf<String>()
        rootInActiveWindow?.packageName?.let { s += it.toString() }
        runCatching { windows.forEach { w -> w.root?.packageName?.let { s += it.toString() } } }
        return s
    }

    /** The app that was on screen when the step was recorded must be on screen now. */
    private suspend fun verifyForeground(a: MacroAction): Boolean {
        if (a.pkg.isBlank()) return true
        val deadline = System.currentTimeMillis() + minOf(a.timeoutMs, 4000)
        do {
            val pk = visiblePackages()
            if (pk.isEmpty() || a.pkg in pk) return true      // can't read the screen → don't block
            delay(300)
        } while (System.currentTimeMillis() < deadline)
        return false
    }

    /** The small area around the tap must still look the way it did when recorded (Android 11+). */
    private suspend fun verifyAnchor(a: MacroAction): Boolean {
        if (a.anchor.isBlank() || Build.VERSION.SDK_INT < 30) return true
        val tpl = TemplateStore.load(this, a.anchor) ?: return true
        val area = Rect(a.x.toInt() - 140, a.y.toInt() - 140, a.x.toInt() + 140, a.y.toInt() + 140)
        val deadline = System.currentTimeMillis() + minOf(a.timeoutMs, 4000)
        do {
            val shot = screenshot()
            if (shot != null) {
                val m = withContext(Dispatchers.Default) { ImageMatcher.find(shot, tpl, a.threshold, area) }
                shot.recycle()
                if (m != null) return true
            }
            delay(900)
        } while (System.currentTimeMillis() < deadline)
        return false
    }

    // ───────── Text click ─────────

    private suspend fun clickText(text: String, timeoutMs: Long, verify: Boolean): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            val nodes = rootInActiveWindow?.findAccessibilityNodeInfosByText(text).orEmpty()
            val ok = if (verify) nodes.filter { it.isVisibleToUser && it.isEnabled } else nodes
            val node = ok.firstOrNull {
                it.text?.toString().equals(text, true) || it.contentDescription?.toString().equals(text, true)
            } ?: ok.firstOrNull()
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

    /**
     * Searches the whole screen for the saved image (needs ≥ threshold % match). With verify on, the match must
     * still be at the same spot a second later before it is tapped, so animations and look-alikes don't cause false clicks.
     */
    private suspend fun imageClick(a: MacroAction): Boolean {
        val tpl = TemplateStore.load(this, a.template) ?: return false
        val deadline = System.currentTimeMillis() + a.timeoutMs
        do {
            val shot = screenshot()
            if (shot != null) {
                val m = withContext(Dispatchers.Default) { ImageMatcher.find(shot, tpl, a.threshold) }
                shot.recycle()
                if (m != null) {
                    var hit = m
                    if (a.verify) {
                        delay(1100)    // screenshots are rate-limited to ~1/s
                        val shot2 = screenshot()
                        val area = Rect(m.x - 30, m.y - 30, m.x + m.w + 30, m.y + m.h + 30)
                        val m2 = if (shot2 == null) null
                        else withContext(Dispatchers.Default) { ImageMatcher.find(shot2, tpl, a.threshold, area) }
                        shot2?.recycle()
                        if (m2 == null) { delay(300); continue }       // moved / vanished → keep searching
                        hit = m2
                    }
                    val ok = gesture(Path().apply { moveTo(hit.cx.toFloat(), hit.cy.toFloat()) }, 50)
                    if (ok && a.text.isNotEmpty()) { delay(600); return typeText(a.text, a.verify) }
                    return ok
                }
            }
            delay(1000)
        } while (System.currentTimeMillis() < deadline)
        return false
    }

    /** Replaces the text of the focused input (first editable field as fallback); read-back check when verify is on. */
    private suspend fun typeText(text: String, verify: Boolean): Boolean {
        repeat(6) {
            val root = rootInActiveWindow
            val target = root?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: root?.let { firstEditable(it) }
            if (target != null) {
                val args = Bundle().apply {
                    putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text) }
                if (target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) {
                    if (!verify || target.isPassword) return true
                    delay(150); target.refresh()
                    if (target.text?.toString() == text) return true
                }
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
