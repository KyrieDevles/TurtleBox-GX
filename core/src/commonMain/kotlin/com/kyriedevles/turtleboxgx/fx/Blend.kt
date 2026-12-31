package com.kyriedevles.turtleboxgx.fx

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Photoshop's blend modes on plain ARGB pixels (not premultiplied). The app's own code, so every mode works on every
 * Android version and in the browser. [NORMAL] is plain "source over".
 */
enum class Blend(val id: String, val label: String) {
    NORMAL("normal", "Normal"), DISSOLVE("dissolve", "Dissolve"),
    DARKEN("darken", "Darken"), MULTIPLY("multiply", "Multiply"), COLOR_BURN("colorburn", "Color Burn"),
    LINEAR_BURN("linearburn", "Linear Burn"), DARKER_COLOR("darkercolor", "Darker Color"),
    LIGHTEN("lighten", "Lighten"), SCREEN("screen", "Screen"), COLOR_DODGE("colordodge", "Color Dodge"),
    LINEAR_DODGE("lineardodge", "Linear Dodge (Add)"), LIGHTER_COLOR("lightercolor", "Lighter Color"),
    OVERLAY("overlay", "Overlay"), SOFT_LIGHT("softlight", "Soft Light"), HARD_LIGHT("hardlight", "Hard Light"),
    VIVID_LIGHT("vividlight", "Vivid Light"), LINEAR_LIGHT("linearlight", "Linear Light"),
    PIN_LIGHT("pinlight", "Pin Light"), HARD_MIX("hardmix", "Hard Mix"),
    DIFFERENCE("difference", "Difference"), EXCLUSION("exclusion", "Exclusion"),
    SUBTRACT("subtract", "Subtract"), DIVIDE("divide", "Divide"),
    HUE("hue", "Hue"), SATURATION("saturation", "Saturation"), COLOR("color", "Color"), LUMINOSITY("luminosity", "Luminosity");

    companion object {
        /** The mode a name means ("Linear Burn", "linear-burn", "linearburn"); [fallback] for none or unknown. */
        fun of(name: String?, fallback: Blend = NORMAL): Blend {
            val n = name?.lowercase()?.filter { it.isLetter() } ?: return fallback
            if (n == "add" || n == "lineardodgeadd") return LINEAR_DODGE
            if (n == "colour") return COLOR
            return entries.firstOrNull { it.id == n } ?: fallback
        }
    }
}

object Blending {
    private fun ch(mode: Blend, b: Float, s: Float): Float = when (mode) {
        Blend.DARKEN -> min(b, s)
        Blend.MULTIPLY -> b * s
        Blend.COLOR_BURN -> burn(b, s)
        Blend.LINEAR_BURN -> b + s - 1f
        Blend.LIGHTEN -> max(b, s)
        Blend.SCREEN -> b + s - b * s
        Blend.COLOR_DODGE -> dodge(b, s)
        Blend.LINEAR_DODGE -> b + s
        Blend.OVERLAY -> hard(s, b)
        Blend.HARD_LIGHT -> hard(b, s)
        Blend.SOFT_LIGHT -> if (s <= 0.5f) b - (1f - 2f * s) * b * (1f - b) else {
            val d = if (b <= 0.25f) ((16f * b - 12f) * b + 4f) * b else sqrt(b)
            b + (2f * s - 1f) * (d - b)
        }
        Blend.VIVID_LIGHT -> if (s <= 0.5f) burn(b, 2f * s) else dodge(b, 2f * s - 1f)
        Blend.LINEAR_LIGHT -> b + 2f * s - 1f
        Blend.PIN_LIGHT -> if (s <= 0.5f) min(b, 2f * s) else max(b, 2f * s - 1f)
        Blend.HARD_MIX -> if (b + s >= 1f) 1f else 0f
        Blend.DIFFERENCE -> abs(b - s)
        Blend.EXCLUSION -> b + s - 2f * b * s
        Blend.SUBTRACT -> b - s
        Blend.DIVIDE -> if (s <= 0f) 1f else b / s
        else -> s
    }.coerceIn(0f, 1f)

    private fun burn(b: Float, s: Float) = if (b >= 1f) 1f else if (s <= 0f) 0f else 1f - min(1f, (1f - b) / s)
    private fun dodge(b: Float, s: Float) = if (b <= 0f) 0f else if (s >= 1f) 1f else min(1f, b / (1f - s))
    private fun hard(b: Float, s: Float) = if (s <= 0.5f) b * 2f * s else b + (2f * s - 1f) - b * (2f * s - 1f)

    private fun lum(r: Float, g: Float, b: Float) = 0.3f * r + 0.59f * g + 0.11f * b
    private fun sat(c: FloatArray) = max(c[0], max(c[1], c[2])) - min(c[0], min(c[1], c[2]))

    private fun setLum(c: FloatArray, l: Float) {
        val d = l - lum(c[0], c[1], c[2])
        for (i in 0..2) c[i] += d
        val x = lum(c[0], c[1], c[2])
        val lo = min(c[0], min(c[1], c[2]))
        val hi = max(c[0], max(c[1], c[2]))
        if (lo < 0f) for (i in 0..2) c[i] = x + (c[i] - x) * x / (x - lo)
        if (hi > 1f) for (i in 0..2) c[i] = x + (c[i] - x) * (1f - x) / (hi - x)
    }

    private fun setSat(c: FloatArray, s: Float) {
        var lo = 0
        var hi = 0
        for (i in 1..2) { if (c[i] < c[lo]) lo = i; if (c[i] > c[hi]) hi = i }
        if (lo == hi) { c.fill(0f); return }
        val mid = 3 - lo - hi
        c[mid] = (c[mid] - c[lo]) * s / (c[hi] - c[lo])
        c[hi] = s
        c[lo] = 0f
    }

    /** The blended colour (RGB only, alpha 0) of source [s] over backdrop [b], as if both were opaque. */
    fun mix(mode: Blend, b: Int, s: Int): Int {
        val br = (b shr 16 and 255) / 255f
        val bg = (b shr 8 and 255) / 255f
        val bb = (b and 255) / 255f
        val sr = (s shr 16 and 255) / 255f
        val sg = (s shr 8 and 255) / 255f
        val sb = (s and 255) / 255f
        val r: Float
        val g: Float
        val bl: Float
        when (mode) {
            Blend.NORMAL, Blend.DISSOLVE -> return s and 0xffffff
            Blend.DARKER_COLOR -> return (if (lum(sr, sg, sb) < lum(br, bg, bb)) s else b) and 0xffffff
            Blend.LIGHTER_COLOR -> return (if (lum(sr, sg, sb) > lum(br, bg, bb)) s else b) and 0xffffff
            Blend.HUE, Blend.SATURATION, Blend.COLOR, Blend.LUMINOSITY -> {
                val c: FloatArray
                when (mode) {
                    Blend.HUE -> { c = floatArrayOf(sr, sg, sb); setSat(c, sat(floatArrayOf(br, bg, bb))); setLum(c, lum(br, bg, bb)) }
                    Blend.SATURATION -> { c = floatArrayOf(br, bg, bb); setSat(c, sat(floatArrayOf(sr, sg, sb))); setLum(c, lum(br, bg, bb)) }
                    Blend.COLOR -> { c = floatArrayOf(sr, sg, sb); setLum(c, lum(br, bg, bb)) }
                    else -> { c = floatArrayOf(br, bg, bb); setLum(c, lum(sr, sg, sb)) }
                }
                r = c[0]; g = c[1]; bl = c[2]
            }
            else -> { r = ch(mode, br, sr); g = ch(mode, bg, sg); bl = ch(mode, bb, sb) }
        }
        fun q(v: Float) = (v.coerceIn(0f, 1f) * 255f + 0.5f).toInt()
        return (q(r) shl 16) or (q(g) shl 8) or q(bl)
    }

    private fun lerp(a: Int, b: Int, t: Float): Int {
        fun c(sh: Int) = ((a shr sh and 255) + ((b shr sh and 255) - (a shr sh and 255)) * t + 0.5f).toInt().coerceIn(0, 255)
        return (c(16) shl 16) or (c(8) shl 8) or c(0)
    }

    /** A fixed "random" number 0..1 for a pixel, so Dissolve and Noise look the same on every redraw. */
    fun rnd(i: Int): Float {
        var x = i * -0x61c88647
        x = (x xor (x ushr 16)) * -0x7a143595
        x = (x xor (x ushr 13)) * -0x3d4d51cb
        x = x xor (x ushr 16)
        return (x ushr 8) / 16777216f
    }

    /**
     * Paints [src] onto [dst] with [mode], inside [dst]'s own shape only (the alpha stays): an effect inside the letters.
     * [mask], when given, supplies the shape instead (letters faded by Fill keep their full shape for effects).
     */
    fun inside(dst: IntArray, src: IntArray, mode: Blend, mask: IntArray? = null) {
        for (i in dst.indices) {
            val s = src[i]
            var sa = (s ushr 24) / 255f
            if (sa <= 0f) continue
            if (mode == Blend.DISSOLVE) { if (rnd(i) >= sa) continue; sa = 1f }
            val d = dst[i]
            val da = (d ushr 24) / 255f
            if (mask == null) {
                if (da <= 0f) continue
                dst[i] = (d and -0x1000000) or lerp(d, mix(mode, d, s), sa)
            } else {
                val shape = (mask[i] ushr 24) / 255f
                if (shape <= 0f) continue
                // The paint is confined to the full shape, then laid over the faded letters.
                val pa = sa * shape
                val oa = pa + da * (1f - pa)
                val col = if (da > 0f) lerp(s, mix(mode, d, s), da) else s and 0xffffff
                val t = if (oa > 0f) pa / oa else 0f
                dst[i] = ((oa * 255f + 0.5f).toInt() shl 24) or lerp(if (da > 0f) d else col, col, t)
            }
        }
    }

    /**
     * Turns an effect behind or around the letters into the pixels that, drawn normally over [backdrop], give the
     * blended result. Changes [src] in place.
     */
    fun against(backdrop: IntArray, src: IntArray, mode: Blend) {
        if (mode == Blend.NORMAL) return
        for (i in src.indices) {
            val s = src[i]
            val sa = s ushr 24
            if (sa == 0) continue
            if (mode == Blend.DISSOLVE) {
                src[i] = if (rnd(i) * 255f < sa) s or -0x1000000 else 0
                continue
            }
            val b = backdrop[i]
            val ba = (b ushr 24) / 255f
            if (ba <= 0f) continue
            src[i] = (sa shl 24) or lerp(s, mix(mode, b, s), ba)
        }
    }

    /** Normal "source over" of [src] onto [dst], in place. */
    fun over(dst: IntArray, src: IntArray) {
        for (i in dst.indices) {
            val s = src[i]
            val sa = (s ushr 24) / 255f
            if (sa <= 0f) continue
            val d = dst[i]
            val da = (d ushr 24) / 255f
            val oa = sa + da * (1f - sa)
            dst[i] = ((oa * 255f + 0.5f).toInt() shl 24) or lerp(d, s, sa / oa)
        }
    }
}
