package com.kyriedevles.turtleboxgx.fx

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/** Photoshop's preset contours: how an effect's strength changes from its edge. Input and output are 0..1. */
object Contour {
    val names = listOf(
        "linear" to "Linear", "cone" to "Cone", "coneinverted" to "Cone Inverted", "covedeep" to "Cove Deep",
        "coveshallow" to "Cove Shallow", "gaussian" to "Gaussian", "halfround" to "Half Round", "ring" to "Ring",
        "ringdouble" to "Ring Double", "roundedsteps" to "Rounded Steps", "sawtooth" to "Sawtooth",
    )

    fun isSet(name: String?) = !name.isNullOrBlank() && name != "linear"

    /** A 256-step table. [name] is a preset, or points "0:0,128:255,255:0" (in:out). Null for linear. */
    fun table(name: String?): IntArray? {
        if (!isSet(name)) return null
        val n = name!!.lowercase()
        val pts: List<Pair<Int, Int>> = when (n.filter { it.isLetter() }) {
            "cone" -> listOf(0 to 0, 128 to 255, 255 to 0)
            "coneinverted" -> listOf(0 to 255, 128 to 0, 255 to 255)
            "covedeep" -> listOf(0 to 0, 64 to 8, 128 to 32, 192 to 96, 232 to 176, 255 to 255)
            "coveshallow" -> listOf(0 to 0, 64 to 32, 128 to 80, 192 to 144, 255 to 255)
            "gaussian" -> listOf(0 to 0, 48 to 10, 96 to 64, 128 to 128, 160 to 192, 208 to 245, 255 to 255)
            "halfround" -> listOf(0 to 0, 32 to 123, 64 to 169, 128 to 221, 192 to 247, 255 to 255)
            "ring" -> listOf(0 to 0, 64 to 190, 128 to 255, 192 to 190, 255 to 0)
            "ringdouble" -> listOf(0 to 0, 40 to 220, 76 to 255, 128 to 40, 180 to 255, 216 to 220, 255 to 0)
            "roundedsteps" -> listOf(0 to 0, 32 to 72, 72 to 85, 104 to 160, 152 to 170, 184 to 240, 255 to 255)
            "sawtooth" -> listOf(0 to 0, 51 to 255, 52 to 0, 102 to 255, 103 to 0, 153 to 255, 154 to 0, 204 to 255, 205 to 0, 255 to 255)
            else -> name.split(',').mapNotNull { p ->
                val a = p.split(':')
                val x = a.getOrNull(0)?.trim()?.toIntOrNull()
                val y = a.getOrNull(1)?.trim()?.toIntOrNull()
                if (x == null || y == null) null else x.coerceIn(0, 255) to y.coerceIn(0, 255)
            }.sortedBy { it.first }
        }
        if (pts.size < 2) return null
        return IntArray(256) { x ->
            val j = pts.indexOfFirst { it.first >= x }
            when {
                j < 0 -> pts.last().second
                j == 0 -> pts[0].second
                else -> {
                    val (x0, y0) = pts[j - 1]
                    val (x1, y1) = pts[j]
                    if (x1 == x0) y1 else (y0 + (y1 - y0) * (x - x0).toFloat() / (x1 - x0)).roundToInt()
                }
            }
        }
    }
}

/** Distances and blurs on a mask of floats (0..1), for glows, choke and Bevel & Emboss. */
object Fields {
    private fun dt1(f: FloatArray, n: Int, out: FloatArray, v: IntArray, z: FloatArray) {
        var k = 0
        v[0] = 0
        z[0] = -1e20f
        z[1] = 1e20f
        for (q in 1 until n) {
            var s = ((f[q] + q.toFloat() * q) - (f[v[k]] + v[k].toFloat() * v[k])) / (2f * q - 2f * v[k])
            while (s <= z[k]) {
                k--
                s = ((f[q] + q.toFloat() * q) - (f[v[k]] + v[k].toFloat() * v[k])) / (2f * q - 2f * v[k])
            }
            k++
            v[k] = q
            z[k] = s
            z[k + 1] = 1e20f
        }
        k = 0
        for (q in 0 until n) {
            while (z[k + 1] < q) k++
            val d = (q - v[k]).toFloat()
            out[q] = d * d + f[v[k]]
        }
    }

    /** Distance in pixels from each pixel to the nearest one where [target] is true (0 on those). */
    fun distanceTo(w: Int, h: Int, target: (Int) -> Boolean): FloatArray {
        val big = 1e12f
        val g = FloatArray(w * h)
        val n = max(w, h)
        val f = FloatArray(n)
        val o = FloatArray(n)
        val v = IntArray(n + 1)
        val z = FloatArray(n + 2)
        for (x in 0 until w) {
            for (y in 0 until h) f[y] = if (target(y * w + x)) 0f else big
            dt1(f, h, o, v, z)
            for (y in 0 until h) g[y * w + x] = o[y]
        }
        for (y in 0 until h) {
            for (x in 0 until w) f[x] = g[y * w + x]
            dt1(f, w, o, v, z)
            for (x in 0 until w) g[y * w + x] = sqrt(o[x])
        }
        return g
    }

    /** Three box blurs, close to a Gaussian of about [radius] pixels. Edge pixels repeat. */
    fun blur(a: FloatArray, w: Int, h: Int, radius: Float) {
        val r = (radius / 2f).roundToInt()
        if (r < 1) return
        val t = FloatArray(max(w, h))
        fun line(start: Int, step: Int, n: Int) {
            for (i in 0 until n) t[i] = a[start + i * step]
            var sum = 0f
            for (i in -r..r) sum += t[i.coerceIn(0, n - 1)]
            for (i in 0 until n) {
                a[start + i * step] = sum / (2 * r + 1)
                sum += t[min(n - 1, i + r + 1)] - t[max(0, i - r)]
            }
        }
        repeat(3) {
            for (y in 0 until h) line(y * w, 1, w)
            for (x in 0 until w) line(x, w, h)
        }
    }
}

/** Gradient positions and colours for the styles Android's shaders don't cover. */
object Gradients {
    /** "0.000|#eef10b,1.000|#7e20cf" (colours may be #rrggbb or #aarrggbb) as sorted stops. */
    fun stops(s: String): List<Pair<Float, Int>> = s.split(',').mapNotNull { part ->
        val p = part.split('|')
        val off = p.getOrNull(0)?.trim()?.toFloatOrNull()
        val hex = p.getOrNull(1)?.trim()?.removePrefix("#")
        val v = hex?.toLongOrNull(16)
        val c = when {
            v == null -> null
            hex.length == 6 -> (v or 0xff000000L).toInt()
            hex.length == 8 -> v.toInt()
            hex.length == 3 -> {
                val x = v.toInt()
                -0x1000000 or ((x shr 8 and 15) * 17 shl 16) or ((x shr 4 and 15) * 17 shl 8) or ((x and 15) * 17)
            }
            else -> null
        }
        if (off == null || c == null) null else off.coerceIn(0f, 1f) to c
    }.sortedBy { it.first }

    /** A 256-colour ramp of [stops]. */
    fun ramp(stops: List<Pair<Float, Int>>, reverse: Boolean = false): IntArray = IntArray(256) { i ->
        val t = (if (reverse) 255 - i else i) / 255f
        val j = stops.indexOfFirst { it.first >= t }
        when {
            stops.isEmpty() -> 0
            j < 0 -> stops.last().second
            j == 0 -> stops[0].second
            else -> {
                val (x0, c0) = stops[j - 1]
                val (x1, c1) = stops[j]
                val f = if (x1 <= x0) 1f else (t - x0) / (x1 - x0)
                fun ch(sh: Int) = ((c0 ushr sh and 255) + ((c1 ushr sh and 255) - (c0 ushr sh and 255)) * f).roundToInt().coerceIn(0, 255)
                (ch(24) shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
            }
        }
    }

    /**
     * Fills [out] (w × h) with a gradient over the box ([left], [top], [right], [bottom]) in the same pixels.
     * [style]: linear, radial, angle, reflected, diamond. Angle 0 runs top to bottom, 90 right to left, as the app's
     * linear gradient always has. [scale] is 1 for 100%; [dx], [dy] move the centre.
     */
    fun fill(
        out: IntArray, w: Int, h: Int, left: Float, top: Float, right: Float, bottom: Float,
        style: String, angle: Float, scale: Float, dx: Float, dy: Float, ramp: IntArray, dither: Boolean = false,
    ) {
        val a = angle * PI.toFloat() / 180f
        val bw = max(1f, right - left)
        val bh = max(1f, bottom - top)
        val cx = (left + right) / 2f + dx
        val cy = (top + bottom) / 2f + dy
        val ux = -sin(a)
        val uy = cos(a)
        val sc = max(0.01f, scale)
        val half = max(0.5f, (bw / 2f * abs(ux) + bh / 2f * abs(uy)) * sc)
        val rad = max(0.5f, sqrt(bw * bw + bh * bh) / 2f * sc)
        for (y in 0 until h) {
            for (x in 0 until w) {
                val px = x + 0.5f - cx
                val py = y + 0.5f - cy
                val along = px * ux + py * uy
                var t = when (style) {
                    "radial" -> sqrt(px * px + py * py) / rad
                    "angle" -> {
                        var d = (atan2(py, px) - atan2(uy, ux)) / (2f * PI.toFloat())
                        while (d < 0f) d += 1f
                        d % 1f
                    }
                    "reflected" -> abs(along) / half
                    "diamond" -> (abs(along) + abs(px * uy - py * ux)) / half
                    else -> (along + half) / (2f * half)
                }
                val i = y * w + x
                if (dither) t += (Blending.rnd(i) - 0.5f) / 255f
                out[i] = ramp[(t * 255f + 0.5f).toInt().coerceIn(0, 255)]
            }
        }
    }
}
