package com.kyriedevles.turtleboxgx.text

import android.graphics.Bitmap
import android.graphics.Canvas
import android.util.LruCache
import kotlin.math.ceil
import kotlin.math.hypot

/**
 * Small pictures drawn from big files (a 200 px icon shown at 20 px) look jagged with plain bilinear filtering, which
 * reads only a few source pixels. This shrinks them first by halving steps, so every source pixel counts, and caches
 * the result per picture and size.
 */
object Downscale {
    private val cache = LruCache<String, Bitmap>(24)

    /** The picture to draw into [w] × [h] canvas units on [c]: [bmp] itself unless it is over twice that size. */
    fun forCanvas(c: Canvas, key: String, bmp: Bitmap, w: Float, h: Float): Bitmap {
        val m = FloatArray(9)
        @Suppress("DEPRECATION") c.matrix.getValues(m)
        val s = hypot(m[0], m[3]).takeIf { it > 0f } ?: 1f
        return fit(key, bmp, ceil(w * s).toInt(), ceil(h * s).toInt())
    }

    fun fit(key: String, bmp: Bitmap, tw: Int, th: Int): Bitmap {
        if (tw <= 0 || th <= 0 || (bmp.width <= tw * 2 && bmp.height <= th * 2)) return bmp
        val k = "$key@${bmp.width}x${bmp.height}>${tw}x$th"
        cache.get(k)?.let { return it }
        var cur = bmp
        while (cur.width > tw * 2 || cur.height > th * 2) {
            val nw = maxOf(tw, cur.width / 2)
            val nh = maxOf(th, cur.height / 2)
            cur = Bitmap.createScaledBitmap(cur, nw, nh, true)
        }
        if (cur.width != tw || cur.height != th) cur = Bitmap.createScaledBitmap(cur, tw, th, true)
        cache.put(k, cur)
        return cur
    }
}
