package com.taskpilot.ai.service

import android.content.Context
import android.graphics.*
import android.view.MotionEvent
import android.view.View

/** Transparent full-screen layer with a crosshair: drag to choose an exact screen coordinate. */
class PickView(ctx: Context) : View(ctx) {
    var rx = -1f; var ry = -1f           // raw screen coordinates of the chosen point
    private var px = -1f; private var py = -1f
    private val d = ctx.resources.displayMetrics.density
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF7CF7C4.toInt(); strokeWidth = 2f * d }
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF7CF7C4.toInt(); style = Paint.Style.STROKE; strokeWidth = 3f * d }
    private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = 15f * d; typeface = Typeface.DEFAULT_BOLD }
    private val chip = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xE6101A2D.toInt() }

    override fun onDraw(c: Canvas) {
        c.drawColor(0x33000000)
        if (px < 0) return
        c.drawLine(0f, py, width.toFloat(), py, line)
        c.drawLine(px, 0f, px, height.toFloat(), line)
        c.drawCircle(px, py, 16f * d, ring)
        val t = "${rx.toInt()}, ${ry.toInt()}"
        val w = label.measureText(t) + 20f * d
        val lx = (px + 24f * d).coerceAtMost(width - w - 8f * d)
        val ly = (py - 48f * d).coerceAtLeast(80f * d)
        c.drawRoundRect(lx, ly, lx + w, ly + 30f * d, 10f * d, 10f * d, chip)
        c.drawText(t, lx + 10f * d, ly + 21f * d, label)
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        px = e.x; py = e.y; rx = e.rawX; ry = e.rawY
        invalidate(); return true
    }
}
