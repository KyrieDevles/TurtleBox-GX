package com.kyriedevles.turtleboxgx

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Matrix
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import com.kyriedevles.turtleboxgx.fx.Blend
import com.kyriedevles.turtleboxgx.fx.Blending
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * A card name style, ported from lauqerm's YGOcarder (Name Style). A card set stores it in one value:
 * "auto", "predefined|<preset name>" or "custom|key=value;key=value".
 *
 * Keys: fill, font, shadow (0/1), shcolor, shx, shy, shblur, outline (0/1), olcolor, olw, olx, oly (copies 2..5 of
 * shadows, outlines and inner shadows add a suffix, with shcount / olcount / iscount), ishadow + isx isy isblur iscolor
 * isopacity, iglow + igblur igcolor igopacity, glow + glblur glspread glopacity glcolor,
 * grad (0/1), gangle, gstops ("0.000|#eef10b,1.000|#7e20cf"), emboss (0/1), epitch, eyaw, ethick, pattern.
 * All sizes are in YGOcarder pixels (a 813 px wide card) and are scaled to the layout.
 */
class NameStyle(var mode: String = "auto", var preset: String = "", var v: LinkedHashMap<String, String> = LinkedHashMap()) {
    fun serialize(): String = when (mode) {
        "predefined" -> "predefined|$preset"
        "custom" -> "custom|" + v.entries.joinToString(";") { it.key + "=" + it.value }
        else -> "auto"
    }

    companion object {
        fun parse(raw: String): NameStyle {
            val s = raw.trim()
            if (s.startsWith("predefined|")) return NameStyle("predefined", s.substringAfter('|'))
            if (s.startsWith("custom")) return NameStyle("custom", "", kv(s.substringAfter('|', "")))
            return NameStyle()
        }

        fun kv(s: String): LinkedHashMap<String, String> {
            val m = LinkedHashMap<String, String>()
            for (part in s.split(';')) {
                val i = part.indexOf('=')
                if (i > 0) m[part.substring(0, i).trim()] = part.substring(i + 1).trim()
            }
            return m
        }

        /** The values to draw with, or null for "auto" (plain text in the layout's own colour and font). */
        fun resolve(raw: String, layout: Layout, user: String = ""): Map<String, String>? {
            val st = parse(raw)
            return when (st.mode) {
                "custom" -> st.v
                "predefined" -> user.split('\n').firstOrNull { it.substringBefore('\t') == st.preset && it.contains('\t') }?.let { kv(it.substringAfter('\t')) }
                    ?: layout.datas["namepresets"]?.items?.firstOrNull { it.first == st.preset }?.let { kv(it.second) }
                else -> null
            }
        }
    }
}

object NameFx {
    private fun col(s: String?, d: Int): Int = try {
        Color.parseColor(s)
    } catch (e: Exception) {
        d
    }

    /** One row/column of the exact squared distance transform (Felzenszwalb and Huttenlocher). */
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

    /** Squared distance from every pixel to the nearest empty pixel (0 for empty pixels). */
    private fun distance(fg: BooleanArray, w: Int, h: Int): FloatArray {
        val big = 1e20f
        val g = FloatArray(w * h)
        val n = max(w, h)
        val f = FloatArray(n)
        val o = FloatArray(n)
        val v = IntArray(n + 1)
        val z = FloatArray(n + 2)
        for (x in 0 until w) {
            for (y in 0 until h) f[y] = if (fg[y * w + x]) big else 0f
            dt1(f, h, o, v, z)
            for (y in 0 until h) g[y * w + x] = o[y]
        }
        for (y in 0 until h) {
            for (x in 0 until w) f[x] = g[y * w + x]
            dt1(f, w, o, v, z)
            for (x in 0 until w) g[y * w + x] = o[x]
        }
        return g
    }

    /**
     * Emboss, after YGOcarder: distance to the edge becomes a height map, the height map a normal map (Sobel),
     * the normals are smoothed with a bilateral filter, then lit by one white light. Works in place.
     * [pitch] and [yaw] are used in the same order as YGOcarder uses them (pitch is the horizontal angle).
     */
    private fun emboss(bm: Bitmap, pitch: Float, yaw: Float) {
        val w = bm.width
        val h = bm.height
        val px = IntArray(w * h)
        bm.getPixels(px, 0, w, 0, 0, w, h)
        val fg = BooleanArray(w * h) { px[it] != 0 }
        val d2 = distance(fg, w, h)
        val hm = FloatArray(w * h) { min(d2[it] * 31f, 255f) / 255f }

        // Normal map, encoded 0..255 like the original image would be.
        val enc = Array(3) { IntArray(w * h) }
        fun hh(x: Int, y: Int): Float = hm[y.coerceIn(0, h - 1) * w + x.coerceIn(0, w - 1)]
        for (y in 0 until h) {
            for (x in 0 until w) {
                val dx = (hh(x + 1, y - 1) + 2f * hh(x + 1, y) + hh(x + 1, y + 1)) - (hh(x - 1, y - 1) + 2f * hh(x - 1, y) + hh(x - 1, y + 1))
                val dy = (hh(x - 1, y + 1) + 2f * hh(x, y + 1) + hh(x + 1, y + 1)) - (hh(x - 1, y - 1) + 2f * hh(x, y - 1) + hh(x + 1, y - 1))
                val nx = -255f * dx
                val ny = -255f * dy
                val nz = 205.2f
                val len = sqrt(nx * nx + ny * ny + nz * nz)
                val i = y * w + x
                enc[0][i] = ((nx / len * 0.5f + 0.5f) * 255f).toInt().coerceIn(0, 255)
                enc[1][i] = ((ny / len * 0.5f + 0.5f) * 255f).toInt().coerceIn(0, 255)
                enc[2][i] = ((nz / len * 0.5f + 0.5f) * 255f).toInt().coerceIn(0, 255)
            }
        }

        // Bilateral filter (window 9, colour sigma 70, space sigma 20), only where there is text.
        val r = 4
        val sw = FloatArray(81)
        for (j in -r..r) for (i in -r..r) sw[(j + r) * 9 + (i + r)] = Math.exp(-((i * i + j * j).toDouble()) / (2.0 * 20.0 * 20.0)).toFloat()
        val cw = FloatArray(256) { Math.exp(-(it.toDouble() * it) / (2.0 * 70.0 * 70.0)).toFloat() }

        // Light direction, as in YGOcarder: horizontal angle from the "pitch" value, height from "yaw".
        val ha = Math.toRadians((pitch + 90f).toDouble())
        val va = Math.toRadians((yaw + 90f).toDouble())
        var lx = Math.round(cos(ha) * cos(va) * 100.0) / 100.0
        var ly = Math.round(sin(ha) * cos(va) * 100.0) / 100.0
        var lz = Math.round(sin(va) * 100.0) / 100.0
        val mag = sqrt(lx * lx + ly * ly + lz * lz)
        if (mag < 1e-6) {
            lx = 1.0; ly = 0.0; lz = 0.0
        } else {
            lx /= mag; ly /= mag; lz /= mag
        }

        for (y in 0 until h) {
            for (x in 0 until w) {
                val i = y * w + x
                if (!fg[i]) continue
                val r0 = enc[0][i]
                val g0 = enc[1][i]
                val b0 = enc[2][i]
                var rs = 0f
                var gs = 0f
                var bs = 0f
                var ws = 0f
                for (j in -r..r) {
                    val yy = y + j
                    if (yy < 0 || yy >= h) continue
                    for (k in -r..r) {
                        val xx = x + k
                        if (xx < 0 || xx >= w) continue
                        val n = yy * w + xx
                        val a = enc[0][n]
                        val b = enc[1][n]
                        val c = enc[2][n]
                        val wt = sw[(j + r) * 9 + (k + r)] * cw[abs(a - r0)] * cw[abs(b - g0)] * cw[abs(c - b0)]
                        rs += a * wt
                        gs += b * wt
                        bs += c * wt
                        ws += wt
                    }
                }
                if (ws <= 0f) continue
                val nx = rs / ws / 127.5f - 1f
                val ny = gs / ws / 127.5f - 1f
                val nz = bs / ws / 127.5f - 1f
                val base = nx * lx + ny * ly + nz * lz
                val intensity = (base / 2.0 * 1.8).coerceIn(-0.9, 0.9).toFloat()
                val p = px[i]
                val a = p ushr 24
                val rr = ((p shr 16) and 255) + Math.round(255f * intensity)
                val gg = ((p shr 8) and 255) + Math.round(255f * intensity)
                val bb = (p and 255) + Math.round(255f * intensity)
                px[i] = (a shl 24) or (rr.coerceIn(0, 255) shl 16) or (gg.coerceIn(0, 255) shl 8) or bb.coerceIn(0, 255)
            }
        }
        bm.setPixels(px, 0, w, 0, 0, w, h)
    }

    private fun parseStops(stops: String): List<Pair<Float, Int>> {
        val list = ArrayList<Pair<Float, Int>>()
        for (part in stops.split(',')) {
            val p = part.split('|')
            if (p.size == 2) {
                val off = p[0].trim().toFloatOrNull() ?: continue
                list.add(off.coerceIn(0f, 1f) to col(p[1].trim(), Color.BLACK))
            }
        }
        list.sortBy { it.first }
        return list
    }

    /** Radial gradient overlay: the first stop in the middle, the last at the corners. */
    private fun radialShader(stops: String, r: RectF): Shader? {
        val list = parseStops(stops)
        if (list.size < 2) return null
        val rad = (Math.hypot(r.width().toDouble(), r.height().toDouble()) / 2.0).toFloat().coerceAtLeast(1f)
        return RadialGradient(r.centerX(), r.centerY(), rad, IntArray(list.size) { list[it].second }, FloatArray(list.size) { list[it].first }, Shader.TileMode.CLAMP)
    }

    private fun gradientShader(stops: String, angle: Float, left: Float, top: Float, right: Float, bottom: Float): Shader? {
        val list = parseStops(stops)
        if (list.size < 2) return null
        val a = Math.toRadians(angle.toDouble())
        val w = right - left
        val h = bottom - top
        val half = (w / 2f * abs(sin(a)) + h / 2f * abs(cos(a))).toFloat()
        val cx = (left + right) / 2f
        val cy = (top + bottom) / 2f
        // Angle 0 runs top to bottom, 90 right to left, 180 bottom to top, as in YGOcarder.
        val sx = cx + half * sin(a).toFloat()
        val sy = cy - half * cos(a).toFloat()
        val ex = cx - half * sin(a).toFloat()
        val ey = cy + half * cos(a).toFloat()
        if (abs(ex - sx) < 0.01f && abs(ey - sy) < 0.01f) return null
        return LinearGradient(sx, sy, ex, ey, IntArray(list.size) { list[it].second }, FloatArray(list.size) { list[it].first }, Shader.TileMode.CLAMP)
    }

    /**
     * Draws [text] at ([x], [y]) (the baseline) with the style [m]. [k] is the canvas scale the card is rendered at,
     * [layoutW] the layout width; effects are built on an offscreen layer at the real pixel size.
     */
    fun draw(
        c: Canvas,
        text: String,
        x: Float,
        y: Float,
        base: Paint,
        rect: RectF,
        drawW: Float,
        m: Map<String, String>,
        k: Float,
        layoutW: Float,
        layout: Layout,
        assets: Assets,
        /** Fill opacity: fades the letters themselves and leaves their effects at full strength. */
        fillAlpha: Float = 1f,
        /** The picture [c] draws on, so blend modes can see what is under the effects; null = draw them Normal. */
        backdrop: Bitmap? = null,
    ) {
        fun fl(key: String, d: Float) = m[key]?.toFloatOrNull() ?: d
        fun on(key: String) = m[key] == "1"
        val lu = layoutW / 813f // layout px per style pixel
        val u = k * lu // layer px per style pixel
        val thick = if (on("emboss")) fl("ethick", 0f).coerceAtLeast(0f) * lu else 0f
        val pad = Math.ceil((thick * k / 2f + effectReach(m, u) + 12f).toDouble()).toInt()
        val lw = Math.ceil((rect.width() * k).toDouble()).toInt() + 2 * pad
        val lh = Math.ceil((rect.height() * k).toDouble()).toInt() + 2 * pad
        val fillColor = col(m["fill"], base.color)
        if (lw <= 0 || lh <= 0 || lw.toLong() * lh > 9_000_000L) {
            val p = Paint(base)
            p.color = fillColor
            p.alpha = (p.alpha * fillAlpha).toInt()
            c.drawText(text, x, y, p)
            return
        }

        val bounds = Rect()
        base.getTextBounds(text, 0, text.length, bounds)
        val top = y + bounds.top
        val bottom = y + bounds.bottom

        fun place(cv: Canvas) {
            cv.translate(pad.toFloat(), pad.toFloat())
            cv.scale(k, k)
            cv.translate(-rect.left, -rect.top)
        }

        var layer = Bitmap.createBitmap(lw, lh, Bitmap.Config.ARGB_8888)
        val lc = Canvas(layer)
        place(lc)
        val fp = Paint(base)
        fp.color = fillColor
        if (thick > 0f) {
            fp.style = Paint.Style.FILL_AND_STROKE
            fp.strokeWidth = thick
            fp.strokeJoin = Paint.Join.ROUND
        }
        lc.drawText(text, x, y, fp)
        compose(c, layer, lw, lh, pad, k, rect, m, layout, assets, RectF(x, top - 1f, x + drawW, bottom + 1f), u, fillAlpha, backdrop)
    }

    /**
     * The same effects for a whole block of text that draws itself (a box of wrapped lines, with its own colours per
     * word): [drawContent] draws it in card coordinates; the effects go around everything it draws inside [rect].
     * A style's fill colour or gradient replaces the text's colours, as it does for one line.
     */
    fun drawBlock(
        c: Canvas,
        rect: RectF,
        m: Map<String, String>,
        k: Float,
        layoutW: Float,
        layout: Layout,
        assets: Assets,
        /** False for pictures (image layers): the style's text colour does not paint over them. */
        recolor: Boolean = true,
        /** Where gradients and patterns are stretched (default [rect]); one line of text passes its letters' bounds. */
        patRect: RectF? = null,
        /** Fill opacity: fades what [drawContent] draws and leaves the effects at full strength. */
        fillAlpha: Float = 1f,
        /** The picture [c] draws on (see [draw]). */
        backdrop: Bitmap? = null,
        drawContent: (Canvas) -> Unit,
    ) {
        fun fl(key: String, d: Float) = m[key]?.toFloatOrNull() ?: d
        fun on(key: String) = m[key] == "1"
        val lu = layoutW / 813f
        val u = k * lu
        val pad = Math.ceil((effectReach(m, u) + 12f).toDouble()).toInt()
        val lw = Math.ceil((rect.width() * k).toDouble()).toInt() + 2 * pad
        val lh = Math.ceil((rect.height() * k).toDouble()).toInt() + 2 * pad
        if (lw <= 0 || lh <= 0 || lw.toLong() * lh > 9_000_000L) {
            val s = c.save()
            if (fillAlpha < 1f) c.saveLayerAlpha(null, (255 * fillAlpha).toInt())
            drawContent(c)
            c.restoreToCount(s)
            return
        }
        val layer = Bitmap.createBitmap(lw, lh, Bitmap.Config.ARGB_8888)
        val lc = Canvas(layer)
        lc.translate(pad.toFloat(), pad.toFloat())
        lc.scale(k, k)
        lc.translate(-rect.left, -rect.top)
        drawContent(lc)
        // The style's text colour over the letters only.
        val fill = m["fill"]?.takeIf { it.isNotBlank() && recolor }
        if (fill != null) {
            val fp = Paint(Paint.ANTI_ALIAS_FLAG)
            fp.color = col(fill, Color.BLACK)
            fp.xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_IN)
            lc.drawRect(RectF(rect.left - pad / k, rect.top - pad / k, rect.right + pad / k, rect.bottom + pad / k), fp)
        }
        compose(c, layer, lw, lh, pad, k, rect, m, layout, assets, patRect ?: rect, u, fillAlpha, backdrop)
    }

    /** Copy suffixes of an effect that can be added several times ("" is the first, then "2".."5"), top first. */
    fun copies(m: Map<String, String>, countKey: String): List<String> {
        val n = (m[countKey]?.toIntOrNull() ?: 1).coerceIn(1, MAX_COPIES)
        return (1..n).map { if (it == 1) "" else it.toString() }
    }

    const val MAX_COPIES = 5

    /** How far the effects reach past the letters, in layer px (the offscreen layer's margin). */
    private fun effectReach(m: Map<String, String>, u: Float): Float {
        fun fl(key: String, d: Float) = m[key]?.toFloatOrNull() ?: d
        var r = 0f
        if (m["outline"] == "1") for (sf in copies(m, "olcount"))
            r = max(r, fl("olw$sf", 0f).coerceAtLeast(0f) / 2f * u + max(abs(fl("olx$sf", 0f)), abs(fl("oly$sf", 0f))) * u)
        var sh = 0f
        if (m["shadow"] == "1") for (sf in copies(m, "shcount")) {
            val (dx, dy) = LayerFx.offsetOf(m, "sh", sf, u)
            sh = max(sh, (fl("shblur$sf", 0f).coerceAtLeast(0f) * 2f + fl("shspread$sf", 0f).coerceAtLeast(0f)) * u + max(abs(dx), abs(dy)))
        }
        var gl = 0f
        if (m["glow"] == "1") gl = ((m["glblur"]?.toFloatOrNull() ?: 8f) * 2f + (m["glspread"]?.toFloatOrNull() ?: 0f)).coerceAtLeast(0f) * u
        var bv = 0f
        if (m["bevel"] == "1" && m["bvstyle"] != null && m["bvstyle"] != "inner") bv = (fl("bvsize", 5f) + fl("bvsoft", 0f)).coerceAtLeast(0f) * u
        return r + max(max(sh, gl), bv)
    }

    /** The letters' shape [mask] grown by [radius] and moved by ([dx], [dy]), stamped in [color] onto [cv]. */
    internal fun stamp(cv: Canvas, mask: Bitmap, radius: Float, dx: Float, dy: Float, color: Int) {
        val op = Paint(Paint.FILTER_BITMAP_FLAG)
        op.color = color
        cv.drawBitmap(mask, dx, dy, op)
        if (radius <= 0.01f) return
        for (ring in 1..3) {
            val rr = radius * ring / 3f
            val n = min(48, max(8, Math.round(rr * 4f)))
            for (i in 0 until n) {
                val a = 2.0 * Math.PI * i / n
                cv.drawBitmap(mask, dx + (rr * cos(a)).toFloat(), dy + (rr * sin(a)).toFloat(), op)
            }
        }
    }

    /**
     * Satin (Photoshop's): the letters' shape moved both ways along an angle, where the two copies differ, blurred,
     * painted inside the letters. Gives the silky inner shading of metallic text.
     */
    private fun satin(layer: Bitmap, lw: Int, lh: Int, u: Float, m: Map<String, String>, solid: Bitmap?) {
        fun fl(key: String, d: Float) = m[key]?.toFloatOrNull() ?: d
        val mask = (solid ?: layer).extractAlpha()
        val d = fl("satdist", 11f) * u
        val a = Math.toRadians(fl("satangle", 19f).toDouble())
        val dx = (d * cos(a)).toFloat()
        val dy = (d * sin(a)).toFloat()
        val t = Bitmap.createBitmap(lw, lh, Bitmap.Config.ARGB_8888)
        val tc = Canvas(t)
        val p = Paint(Paint.FILTER_BITMAP_FLAG)
        p.color = Color.BLACK
        tc.drawBitmap(mask, dx, dy, p)
        tc.drawBitmap(mask, -dx, -dy, Paint(p).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.XOR) })
        var src = t
        if (m["satinvert"] == "1") {
            val inv = Bitmap.createBitmap(lw, lh, Bitmap.Config.ARGB_8888)
            val ic = Canvas(inv)
            ic.drawColor(Color.BLACK)
            ic.drawBitmap(t, 0f, 0f, Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_OUT) })
            src = inv
        }
        val bp = Paint()
        val size = fl("satsize", 14f).coerceAtLeast(0f) * u
        if (size > 0.5f) bp.maskFilter = BlurMaskFilter(size, BlurMaskFilter.Blur.NORMAL)
        val off = IntArray(2)
        val am = src.extractAlpha(bp, off)
        val cc = col(m["satcolor"], Color.BLACK)
        val sp = Paint(Paint.FILTER_BITMAP_FLAG)
        sp.color = cc
        sp.alpha = (Color.alpha(cc) * fl("satopacity", 50f).coerceIn(0f, 100f) / 100f).toInt()
        inside(layer, solid, sp) { cv, pt -> cv.drawBitmap(am, off[0].toFloat(), off[1].toFloat(), pt) }
    }

    /**
     * Inner shadow / inner glow (Photoshop's): the outside of the letters, blurred (and moved for a shadow), painted
     * only inside the letters, on top of their fill.
     */
    private fun inner(layer: Bitmap, lw: Int, lh: Int, blur: Float, dx: Float, dy: Float, color: Int, opacity: Float, solid: Bitmap?) {
        // Everything that is not letter, as a mask.
        val outside = Bitmap.createBitmap(lw, lh, Bitmap.Config.ARGB_8888)
        val oc = Canvas(outside)
        oc.drawColor(Color.BLACK)
        val cut = Paint()
        cut.xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_OUT)
        oc.drawBitmap(solid ?: layer, 0f, 0f, cut)
        val bp = Paint()
        if (blur > 0.5f) bp.maskFilter = BlurMaskFilter(blur, BlurMaskFilter.Blur.NORMAL)
        val off = IntArray(2)
        val a = outside.extractAlpha(bp, off)
        val p = Paint(Paint.FILTER_BITMAP_FLAG)
        p.color = color
        p.alpha = (Color.alpha(color) * opacity.coerceIn(0f, 100f) / 100f).toInt()
        inside(layer, solid, p) { cv, pt -> cv.drawBitmap(a, off[0] + dx, off[1] + dy, pt) }
    }

    /**
     * Paints [draw] only inside the letters on [layer]. With [solid] (a faded fill) the letters' full shape comes from
     * it, so the paint stays at full strength where the letters themselves are faint or gone.
     */
    private fun inside(layer: Bitmap, solid: Bitmap?, p: Paint, draw: (Canvas, Paint) -> Unit) {
        if (solid == null) {
            p.xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_ATOP)
            draw(Canvas(layer), p)
            return
        }
        val tmp = Bitmap.createBitmap(layer.width, layer.height, Bitmap.Config.ARGB_8888)
        draw(Canvas(tmp), p)
        Canvas(tmp).drawBitmap(solid, 0f, 0f, Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN) })
        Canvas(layer).drawBitmap(tmp, 0f, 0f, null)
    }

    /** Pattern, emboss, outline and shadow around the letters drawn on [layer0], then the result onto [c]. */
    private fun compose(
        c: Canvas, layer0: Bitmap, lw: Int, lh: Int, pad: Int, k: Float, rect: RectF, m: Map<String, String>,
        layout: Layout, assets: Assets, patRect: RectF,
        u: Float,
        fillAlpha: Float,
        backdrop: Bitmap?,
    ) {
        fun fl(key: String, d: Float) = m[key]?.toFloatOrNull() ?: d
        fun on(key: String) = m[key] == "1"
        fun place(cv: Canvas) {
            cv.translate(pad.toFloat(), pad.toFloat())
            cv.scale(k, k)
            cv.translate(-rect.left, -rect.top)
        }
        var layer = layer0
        // Below 100% fill the letters are faded first; [solid] keeps their full shape for the effects to work from.
        val solid = if (fillAlpha < 1f) layer0 else null
        if (solid != null) {
            layer = Bitmap.createBitmap(lw, lh, Bitmap.Config.ARGB_8888)
            Canvas(layer).drawBitmap(solid, 0f, 0f, Paint().apply { alpha = (255 * fillAlpha.coerceAtLeast(0f)).toInt() })
        }

        // Layer pixels of a card rectangle.
        fun px(r: RectF) = RectF((r.left - rect.left) * k + pad, (r.top - rect.top) * k + pad, (r.right - rect.left) * k + pad, (r.bottom - rect.top) * k + pad)
        val fx = LayerFx(m, lw, lh, u, px(patRect), px(rect), layout, assets)
        /** Paints [src] inside the letters of [target] with a blend mode. */
        fun blendInside(target: Bitmap, src: IntArray, mode: Blend) {
            val t = fx.pixels(target)
            Blending.inside(t, src, mode, solid?.let { fx.pixels(it) })
            target.setPixels(t, 0, lw, 0, 0, lw, lh)
        }

        // Pattern: an image from the asset zip laid over the text with a blend mode, kept inside the letters.
        // With its own opacity or blend mode, the pattern goes through the pixel path.
        val ownPattern = !m["popacity"].isNullOrBlank() || !m["pblend"].isNullOrBlank()
        val pn = m["pattern"].orEmpty()
        if (pn.isNotEmpty() && pn != "none") {
            // A namepatterns label, else a picture file (one imported into the card, "path|mode").
            val item = layout.datas["namepatterns"]?.items?.firstOrNull { it.first == pn }
            val parts = (item?.second ?: pn).split('|')
            val pbmp = parts.getOrNull(0)?.let { assets.bitmap(it) }
            if (pbmp != null) {
                val mode = when (parts.getOrNull(1)) {
                    "multiply" -> PorterDuff.Mode.MULTIPLY
                    "add" -> PorterDuff.Mode.ADD
                    else -> PorterDuff.Mode.SRC_ATOP
                }
                val tmp = if (solid == null) layer.copy(Bitmap.Config.ARGB_8888, true) else Bitmap.createBitmap(lw, lh, Bitmap.Config.ARGB_8888)
                val tc = Canvas(tmp)
                place(tc)
                val pp = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
                if (ownPattern) tc.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
                if (solid == null && !ownPattern) pp.xfermode = PorterDuffXfermode(mode)
                // Placement (Photoshop's Pattern Overlay): Stretch over the letters (the original look) or Tile at the
                // picture's own size; Scale %, Angle and an offset in style px (dragged on the preview) for both.
                val su = u / k // card px per style px
                val ps = (m["pscale"]?.toFloatOrNull() ?: 100f).coerceIn(1f, 1000f) / 100f
                val pa = m["pangle"]?.toFloatOrNull() ?: 0f
                val ox = (m["pox"]?.toFloatOrNull() ?: 0f) * su
                val oy = (m["poy"]?.toFloatOrNull() ?: 0f) * su
                if (m["pfit"] == "tile") {
                    val mx = Matrix()
                    mx.setScale(ps * su, ps * su)
                    mx.postRotate(pa)
                    mx.postTranslate(patRect.left + ox, patRect.top + oy)
                    pp.shader = BitmapShader(pbmp, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT).apply { setLocalMatrix(mx) }
                    tc.drawRect(RectF(rect.left - pad / k, rect.top - pad / k, rect.right + pad / k, rect.bottom + pad / k), pp)
                } else {
                    tc.save()
                    tc.translate(ox, oy)
                    tc.rotate(pa, patRect.centerX(), patRect.centerY())
                    tc.scale(ps, ps, patRect.centerX(), patRect.centerY())
                    tc.drawBitmap(pbmp, null, patRect, pp)
                    tc.restore()
                }
                if (ownPattern) {
                    val src = fx.pixels(tmp)
                    val op = fl("popacity", 100f).coerceIn(0f, 100f) / 100f
                    for (i in src.indices) src[i] = (((src[i] ushr 24) * op).toInt() shl 24) or (src[i] and 0xffffff)
                    val named = when (parts.getOrNull(1)) { "multiply" -> Blend.MULTIPLY; "add" -> Blend.LINEAR_DODGE; else -> Blend.NORMAL }
                    blendInside(layer, src, fx.mode("pblend", named))
                } else {
                    val mp = Paint()
                    mp.xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
                    Canvas(tmp).drawBitmap(solid ?: layer, 0f, 0f, mp)
                    if (solid == null) layer = tmp else Canvas(layer).drawBitmap(tmp, 0f, 0f, null)
                }
            }
        }

        // Overlays inside the letters (Photoshop's order, bottom up): gradient, colour, satin.
        val all = RectF(rect.left - pad / k, rect.top - pad / k, rect.right + pad / k, rect.bottom + pad / k)
        fun overlay(p: Paint) = inside(layer, solid, p) { cv, pt ->
            place(cv)
            cv.drawRect(all, pt)
        }
        if (on("grad")) for (sf in copies(m, "gcount").reversed()) {
            val style = m["gstyle$sf"] ?: "linear"
            val plain = sf.isEmpty() && (style == "linear" || style == "radial") &&
                !fx.any("gblend", "grev", "gox", "goy", "gdither") && m["galign"] != "0" && (m["gscale"] ?: "100") == "100"
            val opacity = fl("gopacity$sf", 100f).coerceIn(0f, 100f) / 100f
            if (plain) {
                val sh = if (style == "radial") radialShader(m["gstops"] ?: "", patRect)
                else gradientShader(m["gstops"] ?: "", fl("gangle", 0f), patRect.left, patRect.top, patRect.right, patRect.bottom)
                if (sh != null) overlay(Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = sh; alpha = (255 * opacity).toInt() })
            } else {
                val src = fx.gradient(sf, "gstops", "g") ?: continue
                for (i in src.indices) src[i] = (((src[i] ushr 24) * opacity).toInt() shl 24) or (src[i] and 0xffffff)
                blendInside(layer, src, fx.mode("gblend$sf"))
            }
        }
        if (on("coverlay")) for (sf in copies(m, "cocount").reversed()) {
            val cc = col(m["cocolor$sf"], Color.RED)
            val a = (Color.alpha(cc) * fl("coopacity$sf", 100f).coerceIn(0f, 100f) / 100f).toInt()
            val mode = fx.mode("coblend$sf")
            if (mode == Blend.NORMAL) overlay(Paint(Paint.ANTI_ALIAS_FLAG).apply { color = cc; alpha = a })
            else blendInside(layer, IntArray(lw * lh) { (a shl 24) or (cc and 0xffffff) }, mode)
        }
        if (on("satin")) {
            if (fx.any("satblend", "satcontour")) {
                // The satin alone, as black on white letters, then coloured and blended here.
                val shape = fx.alpha(solid ?: layer)
                val alone = Bitmap.createBitmap(lw, lh, Bitmap.Config.ARGB_8888)
                Canvas(alone).drawBitmap((solid ?: layer).extractAlpha(), 0f, 0f, Paint().apply { color = Color.WHITE })
                val black = HashMap(m).apply { put("satcolor", "#000000"); put("satopacity", "100") }
                satin(alone, lw, lh, u, black, null)
                val a = fx.pixels(alone)
                for (i in a.indices) a[i] = if (shape[i] == 0) 0 else 255 - (a[i] shr 16 and 255)
                val cc = col(m["satcolor"], Color.BLACK)
                val op = Color.alpha(cc) / 255f * fl("satopacity", 50f).coerceIn(0f, 100f) / 100f
                blendInside(layer, fx.finish(a, cc, op, m["satcontour"]), fx.mode("satblend"))
            } else satin(layer, lw, lh, u, m, solid)
        }

        if (on("emboss")) emboss(layer, fl("epitch", 90f), fl("eyaw", 90f))

        // Inner shadows and inner glow, inside the letters on top of their fill.
        if (on("ishadow")) for (sf in copies(m, "iscount").reversed()) {
            val (dx, dy) = fx.offset("is", sf)
            val blur = fl("isblur$sf", 4f).coerceAtLeast(0f) * u
            val color = col(m["iscolor$sf"], Color.BLACK)
            if (fx.any("isblend$sf", "iscontour$sf", "isnoise$sf", "ischoke$sf")) {
                val a = fx.innerStrength(solid ?: layer, blur, fl("ischoke$sf", 0f).coerceIn(0f, 100f) / 100f, dx, dy, false)
                val op = Color.alpha(color) / 255f * fl("isopacity$sf", 75f).coerceIn(0f, 100f) / 100f
                blendInside(layer, fx.finish(a, color, op, m["iscontour$sf"], noise = m["isnoise$sf"]), fx.mode("isblend$sf"))
            } else inner(layer, lw, lh, blur, dx, dy, color, fl("isopacity$sf", 75f), solid)
        }
        if (on("iglow")) {
            val blur = fl("igblur", 6f).coerceAtLeast(0f) * u
            val color = col(m["igcolor"], Color.WHITE)
            val centre = m["igsource"] == "center"
            val precise = m["igtech"] == "precise"
            if (centre || precise || fx.any("igblend", "igcontour", "ignoise", "igchoke", "igrange", "igstops")) {
                val a = fx.innerStrength(solid ?: layer, blur, fl("igchoke", 0f).coerceIn(0f, 100f) / 100f, 0f, 0f, precise)
                if (centre) for (i in a.indices) a[i] = 255 - a[i]
                val ramp = m["igstops"]?.let { com.kyriedevles.turtleboxgx.fx.Gradients.stops(it) }?.takeIf { it.size >= 2 }
                    ?.let { com.kyriedevles.turtleboxgx.fx.Gradients.ramp(it) }
                val op = Color.alpha(color) / 255f * fl("igopacity", 75f).coerceIn(0f, 100f) / 100f
                blendInside(layer, fx.finish(a, color, op, m["igcontour"], m["igrange"], m["ignoise"], ramp, fl("igjitter", 0f)), fx.mode("igblend"))
            } else inner(layer, lw, lh, blur, 0f, 0f, color, fl("igopacity", 75f), solid)
        }

        // Bevel & Emboss: inside the letters here; what falls outside them is drawn with the effects behind.
        val outerBevel = ArrayList<Pair<IntArray, Blend>>()
        val strokeBevel = m["bvstyle"] == "stroke"
        fun bevel(target: Bitmap, band: Bitmap?) {
            val body = solid ?: layer0
            val cover = fx.alpha(body)
            for ((src, mode) in fx.bevel(body, band)) {
                blendInside(target, src, mode)
                if ((m["bvstyle"] ?: "inner") == "inner") continue
                outerBevel.add(IntArray(src.size) { (((src[it] ushr 24) * (255 - cover[it]) / 255) shl 24) or (src[it] and 0xffffff) } to mode)
            }
        }
        if (on("bevel") && !strokeBevel) bevel(layer, null)

        // Outlines (Photoshop's strokes, outside): each is the letters' shape grown by its width; the first is on top.
        // Strokes: outside (behind the letters), inside (over them, within their edge) or centre (half of each).
        /** An effect behind or around the letters: its picture and blend mode. */
        class Behind(val bm: Bitmap, val mode: Blend)
        val strokesBehind = ArrayList<Behind>()
        var shape = layer
        var cast = solid ?: layer // what throws the shadows and glow
        var strokeBand: Bitmap? = null
        if (on("outline")) {
            val body = solid ?: layer
            val mask = body.extractAlpha()
            val outsideMask: Bitmap by lazy {
                val o = Bitmap.createBitmap(lw, lh, Bitmap.Config.ARGB_8888)
                val oc = Canvas(o)
                oc.drawColor(Color.BLACK)
                oc.drawBitmap(body, 0f, 0f, Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_OUT) })
                o.extractAlpha()
            }
            val sfs = copies(m, "olcount").reversed()
            // With a blend mode, outside strokes are kept apart so each can see the card under it.
            val apart = sfs.any { fx.mode("olblend$it") != Blend.NORMAL && m["olpos$it"] != "in" }
            val behind = Bitmap.createBitmap(lw, lh, Bitmap.Config.ARGB_8888)
            val bc = Canvas(behind)
            val above = Bitmap.createBitmap(lw, lh, Bitmap.Config.ARGB_8888)
            val ac = Canvas(above)
            val middle = if (sfs.any { fx.mode("olblend$it") != Blend.NORMAL && (m["olpos$it"] == "in" || m["olpos$it"] == "center") })
                layer.copy(Bitmap.Config.ARGB_8888, true) else null
            for (sf in sfs) {
                // How far the stroke reaches from the edge (the same as the outside outline always was).
                val full = fl("olw$sf", 0f).coerceAtLeast(0f) / 2f * u
                if (full <= 0.02f) continue
                val pos = m["olpos$sf"] ?: "out"
                val color = col(m["olcolor$sf"], Color.BLACK)
                val alpha = (255 * fl("olopacity$sf", 100f).coerceIn(0f, 100f) / 100f).toInt()
                val dx = fl("olx$sf", 0f) * u
                val dy = fl("oly$sf", 0f) * u
                val outW = when (pos) { "in" -> 0f; "center" -> full / 2f; else -> full }
                val inW = when (pos) { "in" -> full; "center" -> full / 2f; else -> 0f }
                val mode = fx.mode("olblend$sf")
                val fill = fx.strokeFill(sf, outW)
                if (pos != "in") {
                    val t = Bitmap.createBitmap(lw, lh, Bitmap.Config.ARGB_8888)
                    stamp(Canvas(t), mask, outW, dx, dy, color)
                    if (fill != null) fx.paintStroke(t, fill)
                    if (apart) {
                        val one = Bitmap.createBitmap(lw, lh, Bitmap.Config.ARGB_8888)
                        Canvas(one).drawBitmap(t, 0f, 0f, Paint().apply { this.alpha = alpha })
                        if (solid != null) Canvas(one).drawBitmap(solid, 0f, 0f, Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_OUT) })
                        strokesBehind.add(Behind(one, mode))
                    }
                    bc.drawBitmap(t, 0f, 0f, Paint().apply { this.alpha = alpha })
                }
                if (inW > 0.01f) {
                    // The outside grown inwards by the width, kept inside the letters.
                    val t = Bitmap.createBitmap(lw, lh, Bitmap.Config.ARGB_8888)
                    val tc = Canvas(t)
                    stamp(tc, outsideMask, inW, dx, dy, color)
                    tc.drawBitmap(body, 0f, 0f, Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN) })
                    if (fill != null) fx.paintStroke(t, fill)
                    if (middle != null) {
                        val src = fx.pixels(t)
                        for (i in src.indices) src[i] = (((src[i] ushr 24) * alpha / 255) shl 24) or (src[i] and 0xffffff)
                        blendInside(middle, src, mode)
                    } else ac.drawBitmap(t, 0f, 0f, Paint().apply { this.alpha = alpha })
                }
            }
            // A faded fill must not show the outside stroke's colour through the letters.
            if (solid != null) bc.drawBitmap(solid, 0f, 0f, Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_OUT) })
            fun stack(mid: Bitmap, withBehind: Boolean): Bitmap {
                val s = Bitmap.createBitmap(lw, lh, Bitmap.Config.ARGB_8888)
                val sc = Canvas(s)
                if (withBehind) sc.drawBitmap(behind, 0f, 0f, null)
                sc.drawBitmap(mid, 0f, 0f, null)
                sc.drawBitmap(above, 0f, 0f, null)
                return s
            }
            shape = stack(middle ?: layer, !apart)
            cast = stack(solid ?: middle ?: layer, true)
            if (strokeBevel) strokeBand = Bitmap.createBitmap(lw, lh, Bitmap.Config.ARGB_8888).also {
                val sc = Canvas(it)
                sc.drawBitmap(behind, 0f, 0f, null)
                sc.drawBitmap(body, 0f, 0f, Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_OUT) })
                sc.drawBitmap(above, 0f, 0f, null)
            }
        }
        if (on("bevel") && strokeBevel) strokeBand?.let { if (shape === layer) shape = layer.copy(Bitmap.Config.ARGB_8888, true); bevel(shape, it) }

        // Bottom to top: drop shadows, outer glow, outside strokes kept apart, the outer side of a bevel.
        val behindAll = ArrayList<Behind>()
        // Drop shadows, bottom one first; the first is on top.
        if (on("shadow")) for (sf in copies(m, "shcount").reversed()) {
            val blur = fl("shblur$sf", 0f).coerceAtLeast(0f) * u
            val spread = fl("shspread$sf", 0f).coerceAtLeast(0f) * u
            val (dx, dy) = fx.offset("sh", sf)
            val sc0 = col(m["shcolor$sf"], Color.BLACK)
            val op = Color.alpha(sc0) * fl("shopacity$sf", 100f).coerceIn(0f, 100f) / 100f
            if (fx.any("shcontour$sf", "shnoise$sf")) {
                val a = fx.outerStrength(cast, blur, spread, dx, dy, false)
                behindAll.add(Behind(fx.bitmap(fx.finish(a, sc0, op / 255f, m["shcontour$sf"], noise = m["shnoise$sf"])), fx.mode("shblend$sf")))
                continue
            }
            var src = cast
            if (spread > 0.01f) {
                src = Bitmap.createBitmap(lw, lh, Bitmap.Config.ARGB_8888)
                stamp(Canvas(src), cast.extractAlpha(), spread, 0f, 0f, Color.BLACK)
            }
            val bp = Paint()
            if (blur > 0.5f) bp.maskFilter = BlurMaskFilter(blur, BlurMaskFilter.Blur.NORMAL)
            val off = IntArray(2)
            val a = src.extractAlpha(bp, off)
            val sp = Paint(Paint.FILTER_BITMAP_FLAG)
            sp.color = sc0
            sp.alpha = op.toInt()
            val one = Bitmap.createBitmap(lw, lh, Bitmap.Config.ARGB_8888)
            Canvas(one).drawBitmap(a, off[0] + dx, off[1] + dy, sp)
            behindAll.add(Behind(one, fx.mode("shblend$sf")))
        }
        // Outer glow (Photoshop's): the letters' shape spread by [glspread], blurred by [glblur], in [glcolor], behind them.
        if (on("glow")) {
            val gBlur = fl("glblur", 8f).coerceAtLeast(0f) * u
            val gSpread = fl("glspread", 0f).coerceAtLeast(0f) * u
            val color = col(m["glcolor"], Color.WHITE)
            val op = Color.alpha(color) * fl("glopacity", 100f).coerceIn(0f, 100f) / 100f
            val precise = m["gltech"] == "precise"
            val one: Bitmap
            if (precise || fx.any("glcontour", "glnoise", "glrange", "glstops")) {
                val a = fx.outerStrength(cast, gBlur, gSpread, 0f, 0f, precise)
                val ramp = m["glstops"]?.let { com.kyriedevles.turtleboxgx.fx.Gradients.stops(it) }?.takeIf { it.size >= 2 }
                    ?.let { com.kyriedevles.turtleboxgx.fx.Gradients.ramp(it) }
                one = fx.bitmap(fx.finish(a, color, op / 255f, m["glcontour"], m["glrange"], m["glnoise"], ramp, fl("gljitter", 0f)))
            } else {
                var src = cast
                if (gSpread > 0.01f) {
                    val sp = Bitmap.createBitmap(lw, lh, Bitmap.Config.ARGB_8888)
                    val scv = Canvas(sp)
                    val mask = cast.extractAlpha()
                    val mp = Paint(Paint.FILTER_BITMAP_FLAG)
                    scv.drawBitmap(mask, 0f, 0f, mp)
                    for (ring in 1..3) {
                        val rr = gSpread * ring / 3f
                        val n = min(48, max(8, Math.round(rr * 4f)))
                        for (i in 0 until n) {
                            val a = 2.0 * Math.PI * i / n
                            scv.drawBitmap(mask, (rr * cos(a)).toFloat(), (rr * sin(a)).toFloat(), mp)
                        }
                    }
                    src = sp
                }
                val bp = Paint()
                if (gBlur > 0.5f) bp.maskFilter = BlurMaskFilter(gBlur, BlurMaskFilter.Blur.NORMAL)
                val off = IntArray(2)
                val a = src.extractAlpha(bp, off)
                val gp = Paint(Paint.FILTER_BITMAP_FLAG)
                gp.color = color
                gp.alpha = op.toInt()
                one = Bitmap.createBitmap(lw, lh, Bitmap.Config.ARGB_8888)
                Canvas(one).drawBitmap(a, off[0].toFloat(), off[1].toFloat(), gp)
            }
            behindAll.add(Behind(one, fx.mode("glblend")))
        }
        // Shadows and glow stay out from under the letters, so a faded fill shows what is behind the layer.
        if (solid != null) for (b in behindAll) Canvas(b.bm).drawBitmap(solid, 0f, 0f, Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_OUT) })
        behindAll.addAll(strokesBehind)
        for ((src, mode) in outerBevel) behindAll.add(Behind(fx.bitmap(src), mode))

        fun onCard(bm: Bitmap) {
            c.save()
            c.translate(rect.left - pad / k, rect.top - pad / k)
            c.scale(1f / k, 1f / k)
            c.drawBitmap(bm, 0f, 0f, null)
            c.restore()
        }
        /** What is on the card under this layer, in the layer's own pixels. */
        fun under(): IntArray? {
            if (backdrop == null) return null
            @Suppress("DEPRECATION")
            val at = Matrix(c.matrix)
            at.preTranslate(rect.left - pad / k, rect.top - pad / k)
            at.preScale(1f / k, 1f / k)
            val back = Matrix()
            if (!at.invert(back)) return null
            val t = Bitmap.createBitmap(lw, lh, Bitmap.Config.ARGB_8888)
            Canvas(t).drawBitmap(backdrop, back, Paint(Paint.FILTER_BITMAP_FLAG))
            return fx.pixels(t)
        }
        val fin = Bitmap.createBitmap(lw, lh, Bitmap.Config.ARGB_8888)
        val fc = Canvas(fin)
        if (backdrop == null || behindAll.all { it.mode == Blend.NORMAL }) {
            for (b in behindAll) fc.drawBitmap(b.bm, 0f, 0f, null)
        } else {
            for (b in behindAll) {
                if (b.mode == Blend.NORMAL) onCard(b.bm) else {
                    val src = fx.pixels(b.bm)
                    under()?.let { Blending.against(it, src, b.mode) }
                    onCard(fx.bitmap(src))
                }
            }
        }
        fc.drawBitmap(shape, 0f, 0f, null)
        onCard(fin)
    }
}
