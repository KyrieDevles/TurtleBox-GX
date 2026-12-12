package com.kyriedevles.turtleboxgx.web

import kotlin.math.hypot

/**
 * Smooth pictures at any size, like the Android app (and Photoshop's cache levels): a big picture gets half, quarter,
 * eighth… size copies, each made from the one above; a draw uses the smallest copy still at least as big as it shows,
 * so the last shrink is under half. Copies are made on first use and kept (a few dozen at most).
 */
object WebMip {
    private val cache = LinkedHashMap<String, dynamic>()
    private const val MAX = 48

    /** Draws [bmp] (the [sx], [sy], [sw], [sh] part of it, or all when [sw] is 0) into the box on [c]. */
    fun draw(c: dynamic, key: String, bmp: dynamic, sx: Double, sy: Double, sw: Double, sh: Double, dx: Double, dy: Double, dw: Double, dh: Double) {
        val bw = (bmp.width as Number).toDouble()
        val bh = (bmp.height as Number).toDouble()
        val cw = if (sw > 0.0) sw else bw
        val ch = if (sh > 0.0) sh else bh
        val m: dynamic = c.getTransform()
        val s = hypot((m.a as Number).toDouble(), (m.b as Number).toDouble()).takeIf { it > 0.0 } ?: 1.0
        val ratio = minOf(cw / (kotlin.math.abs(dw) * s), ch / (kotlin.math.abs(dh) * s))
        var level = 0
        while (level < 8 && ratio >= (2 shl level).toDouble()) level++
        if (level == 0 || bw < 4.0 || bh < 4.0) {
            if (sw > 0.0) c.drawImage(bmp, sx, sy, sw, sh, dx, dy, dw, dh) else c.drawImage(bmp, dx, dy, dw, dh)
            return
        }
        val step: dynamic = levelOf(key, bmp, level, bw, bh)
        val k = (step.width as Number).toDouble() / bw
        if (sw > 0.0) c.drawImage(step, sx * k, sy * k, maxOf(1.0, sw * k), maxOf(1.0, sh * k), dx, dy, dw, dh)
        else c.drawImage(step, dx, dy, dw, dh)
    }

    private fun levelOf(key: String, bmp: dynamic, n: Int, bw: Double, bh: Double): dynamic {
        val k = "$key|${bw.toInt()}x${bh.toInt()}#$n"
        val hit: dynamic = cache[k]
        if (hit != null) return hit
        val above: dynamic = if (n == 1) bmp else levelOf(key, bmp, n - 1, bw, bh)
        val aw = (above.width as Number).toInt()
        val ah = (above.height as Number).toInt()
        val out = document.createElement("canvas")
        out.width = maxOf(1, aw / 2)
        out.height = maxOf(1, ah / 2)
        val g = out.getContext("2d")
        g.imageSmoothingQuality = "high"
        g.drawImage(above, 0, 0, out.width, out.height)
        if (cache.size >= MAX) cache.remove(cache.keys.first())
        cache[k] = out
        return out
    }

    /** Forgets copies of a picture whose file changed. */
    fun forget(key: String) {
        cache.keys.filter { it.startsWith("$key|") }.toList().forEach { cache.remove(it) }
    }
}
