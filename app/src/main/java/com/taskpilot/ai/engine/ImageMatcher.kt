package com.taskpilot.ai.engine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.File
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt

/** Stores cropped template images on-device. */
object TemplateStore {
    private fun dir(ctx: Context) = File(ctx.filesDir, "templates").apply { mkdirs() }
    fun save(ctx: Context, bmp: Bitmap): String {
        val name = "tpl_${System.currentTimeMillis()}.png"
        File(dir(ctx), name).outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return name
    }
    fun delete(ctx: Context, name: String) { File(dir(ctx), name).delete() }
    fun copy(ctx: Context, name: String): String {
        val n = "tpl_${System.nanoTime()}.png"
        runCatching { File(dir(ctx), name).copyTo(File(dir(ctx), n)) }
        return n
    }
    fun load(ctx: Context, name: String): Bitmap? =
        if (name.isBlank()) null else BitmapFactory.decodeFile(File(dir(ctx), name).path)
}

/**
 * Pure-Kotlin template matcher (no OpenCV): coarse search on a downscaled grayscale image,
 * then pixel-accurate refinement. Score = 1 − mean absolute difference / 255.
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

    private class Best(val x: Int, val y: Int, val sad: Long, val samples: Int) {
        val score get() = 1f - sad.toFloat() / (255f * samples)
    }

    private fun search(s: Gray, t: Gray, x0: Int, y0: Int, x1: Int, y1: Int, maxSamples: Int): Best? {
        if (t.w > s.w || t.h > s.h) return null
        val st = max(1, sqrt(t.w * t.h / maxSamples.toDouble()).toInt())
        val offs = ArrayList<Int>(); val tv = ArrayList<Int>()
        var ty = 0
        while (ty < t.h) { var tx = 0
            while (tx < t.w) { offs += ty * s.w + tx; tv += t.px[ty * t.w + tx]; tx += st }
            ty += st }
        val n = offs.size
        val o = offs.toIntArray(); val v = tv.toIntArray()
        var bestSad = Long.MAX_VALUE; var bx = -1; var by = -1
        val maxX = minOf(x1, s.w - t.w); val maxY = minOf(y1, s.h - t.h)
        for (y in max(0, y0)..maxY) for (x in max(0, x0)..maxX) {
            val base = y * s.w + x
            var sum = 0L; var i = 0
            while (i < n) {
                sum += abs(s.px[base + o[i]] - v[i])
                if (sum >= bestSad) break
                i++
            }
            if (i == n && sum < bestSad) { bestSad = sum; bx = x; by = y }
        }
        return if (bx < 0) null else Best(bx, by, bestSad, n)
    }

    fun find(screen: Bitmap, template: Bitmap, threshold: Float): Match? {
        val sg = gray(screen); val tg = gray(template)
        if (tg.w > sg.w || tg.h > sg.h) return null
        val s = when { minOf(tg.w, tg.h) >= 48 -> 4; minOf(tg.w, tg.h) >= 24 -> 2; else -> 1 }
        val cs = down(sg, s); val ct = down(tg, s)
        val coarse = search(cs, ct, 0, 0, cs.w, cs.h, 500) ?: return null
        if (coarse.score < threshold - 0.15f) return null
        val fx = coarse.x * s; val fy = coarse.y * s
        val fine = search(sg, tg, fx - s - 1, fy - s - 1, fx + s + 1, fy + s + 1, 1500) ?: return null
        return if (fine.score >= threshold) Match(fine.x, fine.y, tg.w, tg.h, fine.score) else null
    }
}
