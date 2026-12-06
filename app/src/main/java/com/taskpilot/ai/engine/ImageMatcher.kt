package com.taskpilot.ai.engine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Rect
import java.io.File
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** Stores cropped template images on-device. */
object TemplateStore {
    private fun dir(ctx: Context) = File(ctx.filesDir, "templates").apply { mkdirs() }
    fun save(ctx: Context, bmp: Bitmap): String {
        val name = "tpl_${System.nanoTime()}.png"
        File(dir(ctx), name).outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return name
    }
    fun delete(ctx: Context, name: String) { if (name.isNotBlank()) File(dir(ctx), name).delete() }
    fun copy(ctx: Context, name: String): String {
        val n = "tpl_${System.nanoTime()}.png"
        runCatching { File(dir(ctx), name).copyTo(File(dir(ctx), n)) }
        return n
    }
    fun load(ctx: Context, name: String): Bitmap? =
        if (name.isBlank()) null else BitmapFactory.decodeFile(File(dir(ctx), name).path)
}

/**
 * Pure-Kotlin template matcher using zero-mean normalised cross-correlation (ZNCC, same idea as
 * OpenCV TM_CCOEFF_NORMED). The score is a real "% match": unrelated areas score ~0–30 %,
 * the same picture scores 90 %+, and it ignores overall brightness/contrast changes.
 * Coarse search on a downscaled copy, then pixel-accurate refinement.
 */
object ImageMatcher {
    data class Match(val x: Int, val y: Int, val w: Int, val h: Int, val score: Float) {
        val cx get() = x + w / 2
        val cy get() = y + h / 2
    }

    private class Gray(val w: Int, val h: Int, val px: IntArray)

    private fun gray(b: Bitmap): Gray {
        val w = b.width; val h = b.height
        val px = IntArray(w * h); b.getPixels(px, 0, w, 0, 0, w, h)
        for (i in px.indices) {
            val c = px[i]
            px[i] = (((c shr 16) and 255) * 77 + ((c shr 8) and 255) * 150 + (c and 255) * 29) shr 8
        }
        return Gray(w, h, px)
    }

    private fun down(g: Gray, s: Int): Gray {
        if (s == 1) return g
        val w = g.w / s; val h = g.h / s
        val out = IntArray(w * h)
        for (y in 0 until h) for (x in 0 until w) {
            var sum = 0
            for (dy in 0 until s) for (dx in 0 until s) sum += g.px[(y * s + dy) * g.w + x * s + dx]
            out[y * w + x] = sum / (s * s)
        }
        return Gray(w, h, out)
    }

    /** How much detail a picture has (grey-level std-dev). Plain areas (<12) can't be matched reliably. */
    fun contrast(b: Bitmap): Float {
        val g = gray(b); val n = g.px.size
        if (n == 0) return 0f
        var m = 0.0; for (v in g.px) m += v; m /= n
        var q = 0.0; for (v in g.px) q += (v - m) * (v - m)
        return sqrt(q / n).toFloat()
    }

    private class Best(val x: Int, val y: Int, val score: Float)

    private fun search(s: Gray, t: Gray, x0: Int, y0: Int, x1: Int, y1: Int, stride: Int): Best? {
        if (t.w > s.w || t.h > s.h) return null
        val n = ((t.h + stride - 1) / stride) * ((t.w + stride - 1) / stride)
        val off = IntArray(n); val tv = DoubleArray(n)
        var k = 0; var sumT = 0.0; var ty = 0
        while (ty < t.h) {
            var tx = 0
            while (tx < t.w) { off[k] = ty * s.w + tx; val v = t.px[ty * t.w + tx]; tv[k] = v.toDouble(); sumT += v; k++; tx += stride }
            ty += stride
        }
        val meanT = sumT / n
        var varT = 0.0
        for (i in 0 until n) { tv[i] -= meanT; varT += tv[i] * tv[i] }
        if (varT < 1e-3) return null                       // flat template → unusable
        val maxX = min(x1, s.w - t.w); val maxY = min(y1, s.h - t.h)
        var best = -2.0; var bx = -1; var by = -1
        for (y in max(0, y0)..maxY) for (x in max(0, x0)..maxX) {
            val base = y * s.w + x
            var sumS = 0.0; var sumSS = 0.0; var dot = 0.0
            for (i in 0 until n) {
                val v = s.px[base + off[i]].toDouble()
                sumS += v; sumSS += v * v; dot += v * tv[i]
            }
            val varS = sumSS - sumS * sumS / n
            if (varS < 1.0) continue                       // flat screen area → no evidence
            val ncc = dot / sqrt(varS * varT)
            if (ncc > best) { best = ncc; bx = x; by = y }
        }
        return if (bx < 0) null else Best(bx, by, best.toFloat())
    }

    /**
     * Finds [template] in [screen]. [area] limits where the template box may lie (null = full screen).
     * Returns null unless the match is at least [threshold] (0–1).
     */
    fun find(screen: Bitmap, template: Bitmap, threshold: Float, area: Rect? = null): Match? {
        val sg = gray(screen); val tg = gray(template)
        if (tg.w > sg.w || tg.h > sg.h) return null
        var s = ceil(sqrt(tg.w * tg.h / 300.0)).toInt().coerceIn(1, 16)
        while (s > 1 && (tg.w / s < 4 || tg.h / s < 4)) s--
        val cs = down(sg, s); val ct = down(tg, s)

        val ax0 = max(0, area?.left ?: 0); val ay0 = max(0, area?.top ?: 0)
        val ax1 = max(ax0, (area?.right ?: sg.w) - tg.w); val ay1 = max(ay0, (area?.bottom ?: sg.h) - tg.h)

        val coarse = search(cs, ct, ax0 / s, ay0 / s, ax1 / s + 1, ay1 / s + 1, 1) ?: return null
        if (coarse.score < max(0.3f, threshold - 0.2f)) return null

        val fx = coarse.x * s; val fy = coarse.y * s
        val stride = max(1, sqrt(tg.w * tg.h / 2500.0).toInt())
        val fine = search(sg, tg, max(ax0, fx - s - 1), max(ay0, fy - s - 1),
            min(ax1, fx + s + 1), min(ay1, fy + s + 1), stride) ?: return null
        return if (fine.score >= threshold) Match(fine.x, fine.y, tg.w, tg.h, fine.score) else null
    }
}
