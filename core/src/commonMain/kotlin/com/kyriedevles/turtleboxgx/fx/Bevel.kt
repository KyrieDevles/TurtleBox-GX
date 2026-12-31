package com.kyriedevles.turtleboxgx.fx

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Bevel & Emboss: the letters' shape becomes a height map, the height map is lit from one side, and what is brighter
 * than a flat surface is the highlight, what is darker the shadow. An approximation of Photoshop's, with its settings.
 */
object Bevel {
    class Options(
        /** inner, outer, emboss, pillow, stroke */
        val style: String = "inner",
        /** smooth, hard (chisel hard), soft (chisel soft) */
        val technique: String = "smooth",
        val depth: Float = 1f,
        val up: Boolean = true,
        val size: Float = 5f,
        val soften: Float = 0f,
        val angle: Float = 120f,
        val altitude: Float = 30f,
        val gloss: IntArray? = null,
        val contour: IntArray? = null,
        /** How much of the bevel's width the contour covers, 0..1. */
        val contourRange: Float = 0.5f,
        /** Texture heights (0..1) over the same pixels, and how deep they press (-10..10, 1 = 100%). */
        val texture: FloatArray? = null,
        val textureDepth: Float = 1f,
    )

    /** Strength 0..255 of highlight and shadow for each pixel. */
    class Result(val highlight: IntArray, val shadow: IntArray)

    /**
     * [alpha] is the letters' coverage 0..255. For the "stroke" style pass the stroke's coverage as [band]: the bevel
     * then runs across the stroke only.
     */
    fun compute(alpha: IntArray, w: Int, h: Int, o: Options, band: IntArray? = null): Result {
        val shape = if (o.style == "stroke" && band != null) band else alpha
        val n = w * h
        val size = max(0.5f, o.size)
        val dIn = Fields.distanceTo(w, h) { shape[it] < 128 }
        val dOut = Fields.distanceTo(w, h) { shape[it] >= 128 }
        // Height 0..1.
        val hm = FloatArray(n) { i ->
            val inside = shape[i] >= 128
            // Signed distance from the edge, smoothed by the pixel's own coverage.
            val d = if (inside) dIn[i] - 0.5f else -(dOut[i] - 0.5f)
            when (o.style) {
                "outer" -> (1f + d / size).coerceIn(0f, 1f)
                "emboss" -> (0.5f + d / size).coerceIn(0f, 1f)
                "pillow" -> (abs(d) / (size / 2f)).coerceIn(0f, 1f)
                "stroke" -> (d / (size / 2f)).coerceIn(0f, 1f)
                else -> (d / size).coerceIn(0f, 1f)
            }
        }
        if (o.contour != null) {
            val range = o.contourRange.coerceIn(0.01f, 1f)
            for (i in 0 until n) hm[i] = o.contour[((hm[i] / range).coerceAtMost(1f) * 255f).toInt().coerceIn(0, 255)] / 255f
        }
        when (o.technique) {
            "hard" -> Fields.blur(hm, w, h, 1.5f)
            "soft" -> Fields.blur(hm, w, h, max(2f, size * 0.3f))
            else -> Fields.blur(hm, w, h, max(2f, size * 0.7f))
        }
        val tex = o.texture
        // Height in pixels: depth 100% makes the slope 45° on a straight bevel.
        for (i in 0 until n) {
            var v = hm[i] * size * o.depth
            if (tex != null) v += (tex[i] - 0.5f) * 4f * o.textureDepth
            hm[i] = if (o.up) v else -v
        }
        val az = o.angle * PI.toFloat() / 180f
        val alt = o.altitude.coerceIn(0f, 90f) * PI.toFloat() / 180f
        val lx = cos(az) * cos(alt)
        val ly = -sin(az) * cos(alt)
        val lz = sin(alt)
        val shade = FloatArray(n)
        for (y in 0 until h) {
            for (x in 0 until w) {
                val i = y * w + x
                val gx = (hm[y * w + min(w - 1, x + 1)] - hm[y * w + max(0, x - 1)]) / 2f
                val gy = (hm[min(h - 1, y + 1) * w + x] - hm[max(0, y - 1) * w + x]) / 2f
                val len = sqrt(gx * gx + gy * gy + 1f)
                val dot = (-gx * lx - gy * ly + lz) / len
                shade[i] = dot - lz
            }
        }
        if (o.soften > 0.5f) Fields.blur(shade, w, h, o.soften)
        val hi = IntArray(n)
        val lo = IntArray(n)
        val upRange = max(0.05f, 1f - lz)
        val downRange = max(0.05f, lz)
        for (i in 0 until n) {
            var a = (shade[i] / upRange).coerceIn(0f, 1f)
            var b = (-shade[i] / downRange).coerceIn(0f, 1f)
            // Where the bevel is: inside the letters, outside them, or both.
            val cover = alpha[i] / 255f
            val where = when (o.style) {
                "outer" -> 1f - cover
                "emboss", "pillow" -> if (cover >= 0.5f || dOut[i] <= size) 1f else 0f
                "stroke" -> (band?.get(i) ?: alpha[i]) / 255f
                else -> cover
            }
            var ia = (a * 255f).toInt()
            var ib = (b * 255f).toInt()
            if (o.gloss != null) {
                if (ia > 0) ia = o.gloss[ia]
                if (ib > 0) ib = o.gloss[ib]
            }
            hi[i] = (ia * where).toInt().coerceIn(0, 255)
            lo[i] = (ib * where).toInt().coerceIn(0, 255)
        }
        return Result(hi, lo)
    }
}
