package com.kyriedevles.turtleboxgx

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import com.kyriedevles.turtleboxgx.fx.Bevel
import com.kyriedevles.turtleboxgx.fx.Blend
import com.kyriedevles.turtleboxgx.fx.Blending
import com.kyriedevles.turtleboxgx.fx.Contour
import com.kyriedevles.turtleboxgx.fx.Fields
import com.kyriedevles.turtleboxgx.fx.Gradients
import kotlin.math.cos
import kotlin.math.sin

/**
 * The pixel work behind the Layer Effects settings Android has no paint for: blend modes, contours, noise, choke,
 * gradient strokes and glows, gradient styles and Bevel & Emboss. [NameFx] keeps the plain drawing for styles that
 * use none of them, so those look as they always did.
 */
internal class LayerFx(
    private val m: Map<String, String>,
    val w: Int,
    val h: Int,
    /** Layer pixels per style pixel. */
    private val u: Float,
    /** The box gradients and patterns stretch over, in layer pixels. */
    private val box: RectF,
    /** The whole layer's card area in layer pixels (for gradients not aligned with the layer). */
    private val whole: RectF,
    private val layout: Layout,
    private val assets: Assets,
) {
    private fun fl(key: String, d: Float) = m[key]?.toFloatOrNull() ?: d
    private fun on(key: String) = m[key] == "1"
    private fun color(key: String, d: Int): Int = try { Color.parseColor(m[key]) } catch (e: Exception) { d }
    private fun alphaOf(c: Int, opacityKey: String, d: Float) = Color.alpha(c) / 255f * fl(opacityKey, d).coerceIn(0f, 100f) / 100f

    fun mode(key: String, d: Blend = Blend.NORMAL) = Blend.of(m[key], d)

    /** True when any of [keys] is set to something that needs the pixel path. */
    fun any(vararg keys: String) = keys.any { k ->
        val v = m[k]
        !v.isNullOrBlank() && v != "0" && v != "normal" && v != "linear"
    }

    fun pixels(b: Bitmap) = IntArray(w * h).also { b.getPixels(it, 0, w, 0, 0, w, h) }
    fun bitmap(px: IntArray): Bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { it.setPixels(px, 0, w, 0, 0, w, h) }
    fun alpha(b: Bitmap): IntArray = pixels(b).also { p -> for (i in p.indices) p[i] = p[i] ushr 24 }

    /** An effect's picture from its strength [a] (0..255 per pixel): contour, range, noise, colour or gradient. */
    fun finish(
        a: IntArray, color: Int, opacity: Float, contour: String? = null, range: String? = null, noise: String? = null,
        ramp: IntArray? = null, jitter: Float = 0f,
    ): IntArray {
        val table = Contour.table(contour)
        val r = range?.toFloatOrNull()?.coerceIn(1f, 100f)?.div(100f)
        val n = (noise?.toFloatOrNull() ?: 0f).coerceIn(0f, 100f) / 100f
        val out = IntArray(a.size)
        for (i in a.indices) {
            var v = a[i]
            if (v <= 0 && table == null) continue
            if (r != null) v = (v / r).toInt().coerceAtMost(255)
            // A contour reshapes the falloff; where there was nothing at all, nothing appears.
            if (table != null) v = if (a[i] <= 0) 0 else table[v]
            if (n > 0f && v > 0) v = (v * (1f - n) + (if (Blending.rnd(i) * 255f < v) 255f else 0f) * n).toInt()
            var c = color
            var str = v / 255f
            if (ramp != null) {
                var t = 255 - v
                if (jitter > 0f) t += ((Blending.rnd(i + 7919) - 0.5f) * jitter * 2.55f).toInt()
                c = ramp[t.coerceIn(0, 255)]
                str = (v / 128f).coerceAtMost(1f) * (c ushr 24) / 255f
            }
            val al = (str * opacity * 255f + 0.5f).toInt().coerceIn(0, 255)
            out[i] = (al shl 24) or (c and 0xffffff)
        }
        return out
    }

    /** Where a shadow falls: its Angle and Distance (the light's angle if only Distance is set), else its X and Y. */
    fun offset(prefix: String, sf: String): Pair<Float, Float> = offsetOf(m, prefix, sf, u)

    /** [mask] blurred by [blur], moved by ([dx], [dy]), as strength 0..255 per pixel. */
    private fun blurred(mask: Bitmap, blur: Float, dx: Float, dy: Float): IntArray {
        val bp = Paint()
        if (blur > 0.5f) bp.maskFilter = BlurMaskFilter(blur, BlurMaskFilter.Blur.NORMAL)
        val off = IntArray(2)
        val a = mask.extractAlpha(bp, off)
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        Canvas(out).drawBitmap(a, off[0] + dx, off[1] + dy, Paint(Paint.FILTER_BITMAP_FLAG).apply { color = Color.BLACK })
        return alpha(out)
    }

    private fun spread(mask: Bitmap, radius: Float): Bitmap {
        if (radius <= 0.01f) return mask
        val t = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        NameFx.stamp(Canvas(t), mask, radius, 0f, 0f, Color.BLACK)
        return t.extractAlpha()
    }

    /** A drop shadow's or outer glow's strength, from the shape [cast] that throws it. */
    fun outerStrength(cast: Bitmap, blur: Float, spreadBy: Float, dx: Float, dy: Float, precise: Boolean): IntArray {
        if (precise) {
            val a = alpha(cast)
            val d = Fields.distanceTo(w, h) { a[it] >= 128 }
            return IntArray(w * h) { i -> ((1f - (d[i] - spreadBy) / blur.coerceAtLeast(1f)).coerceIn(0f, 1f) * 255f).toInt() }
        }
        return blurred(spread(cast.extractAlpha(), spreadBy), blur, dx, dy)
    }

    /** An inner shadow's or inner glow's strength: what is not letter, choked, blurred and moved. */
    fun innerStrength(body: Bitmap, size: Float, choke: Float, dx: Float, dy: Float, precise: Boolean): IntArray {
        if (precise) {
            val a = alpha(body)
            val d = Fields.distanceTo(w, h) { a[it] < 128 }
            val solid = size * choke
            return IntArray(w * h) { i -> ((1f - (d[i] - 0.5f - solid) / (size - solid).coerceAtLeast(1f)).coerceIn(0f, 1f) * 255f).toInt() }
        }
        val outside = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val oc = Canvas(outside)
        oc.drawColor(Color.BLACK)
        oc.drawBitmap(body, 0f, 0f, Paint().apply { xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.DST_OUT) })
        return blurred(spread(outside.extractAlpha(), size * choke), size * (1f - choke), dx, dy)
    }

    /** A named pattern (`namepatterns`) or a picture file. */
    fun pattern(name: String?): Pair<Bitmap, String>? {
        if (name.isNullOrBlank() || name == "none") return null
        val item = layout.datas["namepatterns"]?.items?.firstOrNull { it.first == name }
        val parts = (item?.second ?: name).split('|')
        val b = parts.getOrNull(0)?.let { assets.bitmap(it) } ?: return null
        return b to (parts.getOrNull(1) ?: "over")
    }

    private fun tiled(b: Bitmap, scale: Float, angle: Float, x: Float, y: Float): IntArray {
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val mx = Matrix()
        mx.setScale(scale * u, scale * u)
        mx.postRotate(angle)
        mx.postTranslate(x, y)
        val p = Paint(Paint.FILTER_BITMAP_FLAG)
        p.shader = BitmapShader(b, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT).apply { setLocalMatrix(mx) }
        Canvas(out).drawRect(0f, 0f, w.toFloat(), h.toFloat(), p)
        return pixels(out)
    }

    /** A gradient overlay copy's pixels; null when it has no gradient. */
    fun gradient(sf: String, stopsKey: String, pre: String): IntArray? {
        val stops = Gradients.stops(m["$stopsKey$sf"] ?: return null)
        if (stops.size < 2) return null
        fun key(k: String) = "$pre$k$sf"
        val ramp = Gradients.ramp(stops, on(key("rev")))
        val r = if (m[key("align")] == "0") whole else box
        val out = IntArray(w * h)
        Gradients.fill(
            out, w, h, r.left, r.top, r.right, r.bottom, m[key("style")] ?: "linear", fl(key("angle"), 0f),
            fl(key("scale"), 100f) / 100f, fl("${pre}ox$sf", 0f) * u, fl("${pre}oy$sf", 0f) * u, ramp, on(key("dither")),
        )
        return out
    }

    /** What a stroke is filled with besides a plain colour: a gradient, a pattern, or null. */
    fun strokeFill(sf: String, reach: Float): IntArray? {
        m["olgstops$sf"]?.let { s ->
            val stops = Gradients.stops(s)
            if (stops.size >= 2) {
                val out = IntArray(w * h)
                Gradients.fill(
                    out, w, h, box.left - reach, box.top - reach, box.right + reach, box.bottom + reach, m["olgstyle$sf"] ?: "linear",
                    fl("olgangle$sf", 0f), fl("olgscale$sf", 100f) / 100f, 0f, 0f, Gradients.ramp(stops, on("olgrev$sf")),
                )
                return out
            }
        }
        val pat = pattern(m["olpattern$sf"]) ?: return null
        return tiled(pat.first, fl("olpscale$sf", 100f).coerceIn(1f, 1000f) / 100f, 0f, box.left, box.top)
    }

    /** Puts [fill]'s colours on the stroke [shape] keeps. */
    fun paintStroke(shape: Bitmap, fill: IntArray) {
        val p = pixels(shape)
        for (i in p.indices) {
            val a = p[i] ushr 24
            if (a != 0) p[i] = ((a * (fill[i] ushr 24) / 255) shl 24) or (fill[i] and 0xffffff)
        }
        shape.setPixels(p, 0, w, 0, 0, w, h)
    }

    /** Highlight and shadow of Bevel & Emboss with their blend modes, shadow first. */
    fun bevel(body: Bitmap, band: Bitmap?): List<Pair<IntArray, Blend>> {
        var texture: FloatArray? = null
        pattern(m["bvtexture"])?.let { (b, _) ->
            val t = tiled(b, fl("bvtexscale", 100f).coerceIn(1f, 1000f) / 100f, 0f, box.left, box.top)
            val invert = on("bvtexinvert")
            texture = FloatArray(w * h) { i ->
                val c = t[i]
                val l = (0.3f * (c shr 16 and 255) + 0.59f * (c shr 8 and 255) + 0.11f * (c and 255)) / 255f
                if (invert) 1f - l else l
            }
        }
        val o = Bevel.Options(
            style = m["bvstyle"] ?: "inner",
            technique = m["bvtech"] ?: "smooth",
            depth = fl("bvdepth", 100f).coerceIn(1f, 1000f) / 100f,
            up = m["bvdir"] != "down",
            size = fl("bvsize", 5f).coerceAtLeast(0f) * u,
            soften = fl("bvsoft", 0f).coerceAtLeast(0f) * u,
            angle = fl("bvang", fl("light", 120f)),
            altitude = fl("bvalt", fl("lightalt", 30f)),
            gloss = Contour.table(m["bvgloss"]),
            contour = Contour.table(m["bvcontour"]),
            contourRange = fl("bvrange", 50f) / 100f,
            texture = texture,
            textureDepth = fl("bvtexdepth", 100f) / 100f,
        )
        val r = Bevel.compute(alpha(body), w, h, o, band?.let { alpha(it) })
        val shColor = color("bvshcolor", Color.BLACK)
        val hiColor = color("bvhicolor", Color.WHITE)
        return listOf(
            finish(r.shadow, shColor, alphaOf(shColor, "bvshopacity", 75f)) to mode("bvshblend", Blend.MULTIPLY),
            finish(r.highlight, hiColor, alphaOf(hiColor, "bvhiopacity", 75f)) to mode("bvhiblend", Blend.SCREEN),
        )
    }

    companion object {
        /** A shadow's offset in layer pixels ([u] layer pixels per style pixel). */
        fun offsetOf(m: Map<String, String>, prefix: String, sf: String, u: Float): Pair<Float, Float> {
            val ang = m["${prefix}ang$sf"]?.toFloatOrNull()
            val dist = m["${prefix}dist$sf"]?.toFloatOrNull()
            if (ang == null && dist == null) {
                return (m["${prefix}x$sf"]?.toFloatOrNull() ?: 0f) * u to (m["${prefix}y$sf"]?.toFloatOrNull() ?: 0f) * u
            }
            val a = Math.toRadians((ang ?: m["light"]?.toFloatOrNull() ?: 120f).toDouble())
            val d = (dist ?: 5f) * u
            // Photoshop's angle points at the light; the shadow falls the other way (screen y runs down).
            return (-d * cos(a)).toFloat() to (d * sin(a)).toFloat()
        }
    }
}
