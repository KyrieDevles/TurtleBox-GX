package com.kyriedevles.turtleboxgx

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.util.LruCache
import kotlin.math.hypot

/**
 * Smooth pictures at any size, the way Photoshop's cache levels work: a big picture gets a ladder of half, quarter,
 * eighth… size copies, each made from the one above it so every source pixel counts. A draw uses the smallest step that
 * is still at least as big as it will show (zoom, export or a small part from a big file), so the last shrink is
 * under half and plain bilinear filtering stays smooth. Steps are made on first use and kept, within a memory budget.
 */
object Mip {
    private val budget = (Runtime.getRuntime().maxMemory() / 6).coerceAtMost(128L shl 20).toInt()
    private val cache = object : LruCache<String, Bitmap>(budget) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }

    /** Drops every step (they are made again when needed), e.g. when the phone is low on memory. */
    fun clear() = cache.evictAll()

    /** The canvas's scale from drawing units to its pixels. */
    fun scaleOf(c: Canvas): Float {
        val m = FloatArray(9)
        @Suppress("DEPRECATION") c.matrix.getValues(m)
        return hypot(m[0], m[3]).takeIf { it > 0f } ?: 1f
    }

    /** Draws [crop] of [bmp] (all of it if null) into [dest], from the right step of its ladder. */
    fun draw(c: Canvas, key: String, bmp: Bitmap, crop: Rect?, dest: RectF, paint: Paint) {
        val srcW = (crop?.width() ?: bmp.width).toFloat()
        val srcH = (crop?.height() ?: bmp.height).toFloat()
        val s = scaleOf(c)
        val ratio = minOf(srcW / (dest.width() * s), srcH / (dest.height() * s))
        var level = 0
        while (level < 8 && ratio >= (2 shl level)) level++
        if (level == 0) { c.drawBitmap(bmp, crop, dest, paint); return }
        val step = level(key, bmp, level)
        val kx = step.width.toFloat() / bmp.width
        val ky = step.height.toFloat() / bmp.height
        val r = crop?.let {
            Rect((it.left * kx).toInt(), (it.top * ky).toInt(),
                maxOf((it.left * kx).toInt() + 1, kotlin.math.ceil(it.right * kx).toInt()),
                maxOf((it.top * ky).toInt() + 1, kotlin.math.ceil(it.bottom * ky).toInt()))
        }
        c.drawBitmap(step, r, dest, paint)
    }

    /** [bmp] at 1/2^[n] size (n ≥ 1). */
    private fun level(key: String, bmp: Bitmap, n: Int): Bitmap {
        val k = "${idOf(key, bmp)}#$n"
        cache.get(k)?.let { return it }
        val above = if (n == 1) bmp else level(key, bmp, n - 1)
        val out = Bitmap.createScaledBitmap(above, maxOf(1, above.width / 2), maxOf(1, above.height / 2), true)
        cache.put(k, out)
        return out
    }

    /** The picture's name, size and a few of its pixels, so a replaced or tinted file gets its own ladder. */
    private fun idOf(key: String, bmp: Bitmap): String {
        var h = 17
        for (i in 1..4) for (j in 1..4) h = h * 31 + bmp.getPixel(bmp.width * i / 5, bmp.height * j / 5)
        return "$key|${bmp.width}x${bmp.height}|$h"
    }
}
