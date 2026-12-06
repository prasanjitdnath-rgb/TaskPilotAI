package com.taskpilot.ai.service

import android.content.Context
import android.graphics.*
import android.view.MotionEvent
import android.view.View
import kotlin.math.max
import kotlin.math.min

/** Shows the screenshot dimmed; the user drags a rectangle around the image to search for. */
class CropView(ctx: Context, private val bmp: Bitmap) : View(ctx) {
    private var ax = 0f; private var ay = 0f; private var bx = 0f; private var by = 0f
    private var has = false
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 4f; color = 0xFF7CF7C4.toInt() }

    private fun rect() = RectF(min(ax, bx), min(ay, by), max(ax, bx), max(ay, by))

    override fun onDraw(c: Canvas) {
        val dst = Rect(0, 0, width, height)
        c.drawBitmap(bmp, null, dst, null)
        c.drawColor(0x99000000.toInt())
        if (has) {
            val r = rect()
            c.save(); c.clipRect(r); c.drawBitmap(bmp, null, dst, null); c.restore()
            c.drawRect(r, stroke)
        }
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.action) {
            MotionEvent.ACTION_DOWN -> { ax = e.x; ay = e.y; bx = e.x; by = e.y; has = true }
            MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP -> { bx = e.x; by = e.y }
        }
        invalidate(); return true
    }

    /** Selected area in screenshot pixels, or null if too small. */
    fun selection(): Rect? {
        if (!has || width == 0) return null
        val k = bmp.width / width.toFloat(); val r = rect()
        val out = Rect((r.left * k).toInt().coerceIn(0, bmp.width - 1), (r.top * k).toInt().coerceIn(0, bmp.height - 1),
            (r.right * k).toInt().coerceIn(1, bmp.width), (r.bottom * k).toInt().coerceIn(1, bmp.height))
        return if (out.width() < 12 || out.height() < 12) null else out
    }
}
