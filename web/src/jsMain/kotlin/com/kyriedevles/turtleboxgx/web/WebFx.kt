package com.kyriedevles.turtleboxgx.web

import com.kyriedevles.turtleboxgx.Layout
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.round
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Layer Effects (name styles) on a canvas: the Android app's NameFx, effect for effect. Sizes are YGOcarder pixels
 * (an 813 px wide card) scaled to the layout. Effects are built on an offscreen canvas at the real pixel size.
 */
object WebFx {
    const val MAX_COPIES = 5

    private fun canvas(w: Int, h: Int): dynamic {
        val c = document.createElement("canvas")
        c.width = w.coerceAtLeast(1)
        c.height = h.coerceAtLeast(1)
        return c
    }

    private fun g2(cv: dynamic): dynamic = cv.getContext("2d")

    /** Android's colour string → CSS, with an alpha factor. */
    private fun col(s: String?, d: String): String = cssColor(s, d)

    private fun withAlpha(c: dynamic, a: Float, block: () -> Unit) {
        val old = c.globalAlpha
        c.globalAlpha = old * a.coerceIn(0f, 1f)
        block()
        c.globalAlpha = old
    }

    /** Android blur radius → CSS blur standard deviation (Skia: sigma = 0.57735 r + 0.5). */
    private fun sigma(r: Float) = 0.57735f * r + 0.5f

    /** [src]'s shape (alpha) painted in [color], optionally blurred by [blur] (Android radius), at ([dx], [dy]) on [dst]. */
    private fun tinted(dst: dynamic, src: dynamic, color: String, alpha: Float, dx: Float, dy: Float, blur: Float = 0f) {
        val t = canvas(src.width as Int, src.height as Int)
        val tc = g2(t)
        tc.drawImage(src, 0.0, 0.0)
        tc.globalCompositeOperation = "source-in".asDynamic()
        tc.fillStyle = color
        tc.fillRect(0.0, 0.0, (t.width as Int).toDouble(), (t.height as Int).toDouble())
        dst.save()
        dst.globalAlpha = alpha.coerceIn(0f, 1f).toDouble()
        if (blur > 0.5f) dst.filter = "blur(${sigma(blur)}px)"
        dst.drawImage(t, dx.toDouble(), dy.toDouble())
        dst.restore()
    }

    /** The shape of [mask] grown by [radius] and moved, stamped in [color]. */
    private fun stamp(dst: dynamic, mask: dynamic, radius: Float, dx: Float, dy: Float, color: String) {
        val t = canvas(mask.width as Int, mask.height as Int)
        val tc = g2(t)
        tc.drawImage(mask, dx.toDouble(), dy.toDouble())
        if (radius > 0.01f) {
            for (ring in 1..3) {
                val rr = radius * ring / 3f
                val n = min(48, max(8, round(rr * 4f).toInt()))
                for (i in 0 until n) {
                    val a = 2.0 * PI * i / n
                    tc.drawImage(mask, dx + rr * cos(a), dy + rr * sin(a))
                }
            }
        }
        tc.globalCompositeOperation = "source-in".asDynamic()
        tc.fillStyle = color
        tc.fillRect(0.0, 0.0, (t.width as Int).toDouble(), (t.height as Int).toDouble())
        dst.drawImage(t, 0.0, 0.0)
    }

    fun copies(m: Map<String, String>, countKey: String): List<String> {
        val n = (m[countKey]?.toIntOrNull() ?: 1).coerceIn(1, MAX_COPIES)
        return (1..n).map { if (it == 1) "" else it.toString() }
    }

    private fun effectReach(m: Map<String, String>, u: Float): Float {
        fun fl(key: String, d: Float) = m[key]?.toFloatOrNull() ?: d
        var r = 0f
        if (m["outline"] == "1") for (sf in copies(m, "olcount"))
            r = max(r, fl("olw$sf", 0f).coerceAtLeast(0f) / 2f * u + max(abs(fl("olx$sf", 0f)), abs(fl("oly$sf", 0f))) * u)
        var sh = 0f
        if (m["shadow"] == "1") for (sf in copies(m, "shcount"))
            sh = max(sh, (fl("shblur$sf", 0f).coerceAtLeast(0f) * 2f + fl("shspread$sf", 0f).coerceAtLeast(0f)) * u + max(abs(fl("shx$sf", 0f)), abs(fl("shy$sf", 0f))) * u)
        var gl = 0f
        if (m["glow"] == "1") gl = ((m["glblur"]?.toFloatOrNull() ?: 8f) * 2f + (m["glspread"]?.toFloatOrNull() ?: 0f)).coerceAtLeast(0f) * u
        return r + max(sh, gl)
    }

    /** One line of text at ([x], [y]) (baseline) with the style [m]. */
    fun drawLine(c: dynamic, text: String, x: Float, y: Float, base: TPaint, rect: Rect, drawW: Float, m: Map<String, String>, k: Float, layout: Layout, assets: WebAssets) {
        fun fl(key: String, d: Float) = m[key]?.toFloatOrNull() ?: d
        val lu = layout.width / 813f
        val u = k * lu
        val thick = if (m["emboss"] == "1") fl("ethick", 0f).coerceAtLeast(0f) * lu else 0f
        val pad = ceil(thick * k / 2f + effectReach(m, u) + 12f).toInt()
        val lw = ceil(rect.width * k).toInt() + 2 * pad
        val lh = ceil(rect.height * k).toInt() + 2 * pad
        val fp = base.copy()
        fp.color = col(m["fill"], base.color)
        if (lw <= 0 || lh <= 0 || lw.toLong() * lh > 9_000_000L) { drawTextRun(c, fp, text, x, y); return }
        val (inkTop, inkBottom) = Measure.inkBounds(base, text)
        val layer = canvas(lw, lh)
        val lc = g2(layer)
        lc.translate(pad.toDouble(), pad.toDouble()); lc.scale(k.toDouble(), k.toDouble()); lc.translate(-rect.left.toDouble(), -rect.top.toDouble())
        if (thick > 0f) fp.strokeWidth = thick
        drawTextRun(lc, fp, text, x, y)
        compose(c, layer, lw, lh, pad, k, rect, m, layout, assets, Rect(x, y + inkTop - 1f, x + drawW, y + inkBottom + 1f), u)
    }

    /** Effects around whatever [drawContent] draws inside [rect] (card coordinates). */
    fun drawBlock(
        c: dynamic, rect: Rect, m: Map<String, String>, k: Float, layout: Layout, assets: WebAssets,
        recolor: Boolean = true, patRect: Rect? = null, drawContent: (dynamic) -> Unit,
    ) {
        val lu = layout.width / 813f
        val u = k * lu
        val pad = ceil(effectReach(m, u) + 12f).toInt()
        val lw = ceil(rect.width * k).toInt() + 2 * pad
        val lh = ceil(rect.height * k).toInt() + 2 * pad
        if (lw <= 0 || lh <= 0 || lw.toLong() * lh > 9_000_000L) return drawContent(c)
        val layer = canvas(lw, lh)
        val lc = g2(layer)
        lc.translate(pad.toDouble(), pad.toDouble()); lc.scale(k.toDouble(), k.toDouble()); lc.translate(-rect.left.toDouble(), -rect.top.toDouble())
        drawContent(lc)
        val fill = m["fill"]?.takeIf { it.isNotBlank() && recolor }
        if (fill != null) {
            lc.save()
            lc.setTransform(1.0, 0.0, 0.0, 1.0, 0.0, 0.0)
            lc.globalCompositeOperation = "source-in".asDynamic()
            lc.fillStyle = col(fill, "#000000")
            lc.fillRect(0.0, 0.0, lw.toDouble(), lh.toDouble())
            lc.restore()
        }
        compose(c, layer, lw, lh, pad, k, rect, m, layout, assets, patRect ?: rect, u)
    }

    private fun parseStops(stops: String): List<Pair<Float, String>> {
        val list = ArrayList<Pair<Float, String>>()
        for (part in stops.split(',')) {
            val p = part.split('|')
            if (p.size == 2) {
                val off = p[0].trim().toFloatOrNull() ?: continue
                list.add(off.coerceIn(0f, 1f) to col(p[1].trim(), "#000000"))
            }
        }
        list.sortBy { it.first }
        return list
    }

    private fun gradient(g: dynamic, m: Map<String, String>, r: Rect): dynamic {
        val list = parseStops(m["gstops"] ?: "")
        if (list.size < 2) return null
        val gr: dynamic
        if (m["gstyle"] == "radial") {
            val rad = (hypot(r.width.toDouble(), r.height.toDouble()) / 2.0).coerceAtLeast(1.0)
            gr = g.createRadialGradient(r.centerX.toDouble(), r.centerY.toDouble(), 0.0, r.centerX.toDouble(), r.centerY.toDouble(), rad)
        } else {
            val a = (m["gangle"]?.toFloatOrNull() ?: 0f) * PI / 180.0
            val half = (r.width / 2f * abs(sin(a)) + r.height / 2f * abs(cos(a)))
            val cx = r.centerX; val cy = r.centerY
            val sx = cx + half * sin(a); val sy = cy - half * cos(a)
            val ex = cx - half * sin(a); val ey = cy + half * cos(a)
            if (abs(ex - sx) < 0.01 && abs(ey - sy) < 0.01) return null
            gr = g.createLinearGradient(sx, sy, ex, ey)
        }
        for ((o, cc) in list) gr.addColorStop(o, cc)
        return gr
    }

    private fun compose(
        c: dynamic, layer0: dynamic, lw: Int, lh: Int, pad: Int, k: Float, rect: Rect,
        m: Map<String, String>, layout: Layout, assets: WebAssets, patRect: Rect, u: Float,
    ) {
        fun fl(key: String, d: Float) = m[key]?.toFloatOrNull() ?: d
        fun on(key: String) = m[key] == "1"
        fun place(cv: dynamic) {
            cv.translate(pad.toDouble(), pad.toDouble()); cv.scale(k.toDouble(), k.toDouble()); cv.translate(-rect.left.toDouble(), -rect.top.toDouble())
        }
        var layer = layer0

        // Pattern laid over the letters with its blend mode, kept inside them.
        val pn = m["pattern"].orEmpty()
        if (pn.isNotEmpty() && pn != "none") {
            val item = layout.datas["namepatterns"]?.items?.firstOrNull { it.first == pn }
            val parts = (item?.second ?: pn).split('|')
            val pbmp = parts.getOrNull(0)?.let { assets.image(it) }
            if (pbmp != null) {
                val mode = when (parts.getOrNull(1)) { "multiply" -> "multiply"; "add" -> "lighter"; else -> "source-atop" }
                val tmp = canvas(lw, lh)
                val tc = g2(tmp)
                tc.drawImage(layer, 0.0, 0.0)
                tc.save()
                place(tc)
                tc.globalCompositeOperation = mode.asDynamic()
                val su = u / k
                val ps = (m["pscale"]?.toFloatOrNull() ?: 100f).coerceIn(1f, 1000f) / 100f
                val pa = (m["pangle"]?.toFloatOrNull() ?: 0f)
                val ox = (m["pox"]?.toFloatOrNull() ?: 0f) * su
                val oy = (m["poy"]?.toFloatOrNull() ?: 0f) * su
                if (m["pfit"] == "tile") {
                    val pat: dynamic = tc.createPattern(pbmp, "repeat")
                    val mx: dynamic = js("new DOMMatrix()")
                    pat.setTransform(mx.translate(patRect.left + ox, patRect.top + oy).rotate(pa).scale(ps * su, ps * su))
                    tc.fillStyle = pat
                    tc.fillRect((rect.left - pad / k).toDouble(), (rect.top - pad / k).toDouble(), (rect.width + 2 * pad / k).toDouble(), (rect.height + 2 * pad / k).toDouble())
                } else {
                    tc.translate(ox.toDouble(), oy.toDouble())
                    tc.translate(patRect.centerX.toDouble(), patRect.centerY.toDouble())
                    tc.rotate(pa * PI / 180.0)
                    tc.scale(ps.toDouble(), ps.toDouble())
                    tc.translate(-patRect.centerX.toDouble(), -patRect.centerY.toDouble())
                    tc.drawImage(pbmp, patRect.left.toDouble(), patRect.top.toDouble(), patRect.width.toDouble(), patRect.height.toDouble())
                }
                tc.restore()
                tc.globalCompositeOperation = "destination-in".asDynamic()
                tc.drawImage(layer, 0.0, 0.0)
                layer = tmp
            }
        }

        val all = Rect(rect.left - pad / k, rect.top - pad / k, rect.right + pad / k, rect.bottom + pad / k)
        fun overlay(style: dynamic, alpha: Float) {
            val g = g2(layer)
            g.save()
            place(g)
            g.globalCompositeOperation = "source-atop".asDynamic()
            g.globalAlpha = alpha.coerceIn(0f, 1f).toDouble()
            g.fillStyle = style
            g.fillRect(all.left.toDouble(), all.top.toDouble(), all.width.toDouble(), all.height.toDouble())
            g.restore()
        }
        if (on("grad")) {
            val gr = gradient(g2(layer), m, patRect)
            if (gr != null) overlay(gr, fl("gopacity", 100f) / 100f)
        }
        if (on("coverlay")) overlay(col(m["cocolor"], "#ff0000"), fl("coopacity", 100f) / 100f)
        if (on("satin")) satin(layer, lw, lh, u, m)
        if (on("emboss")) emboss(layer, fl("epitch", 90f), fl("eyaw", 90f))
        if (on("ishadow")) for (sf in copies(m, "iscount").reversed()) {
            inner(layer, lw, lh, fl("isblur$sf", 4f).coerceAtLeast(0f) * u, fl("isx$sf", 0f) * u, fl("isy$sf", 0f) * u, col(m["iscolor$sf"], "#000000"), fl("isopacity$sf", 75f))
        }
        if (on("iglow")) inner(layer, lw, lh, fl("igblur", 6f).coerceAtLeast(0f) * u, 0f, 0f, col(m["igcolor"], "#ffffff"), fl("igopacity", 75f))

        var shape = layer
        if (on("outline")) {
            val outsideMask: dynamic by lazy {
                val o = canvas(lw, lh)
                val oc = g2(o)
                oc.fillStyle = "#000"; oc.fillRect(0.0, 0.0, lw.toDouble(), lh.toDouble())
                oc.globalCompositeOperation = "destination-out".asDynamic()
                oc.drawImage(layer, 0.0, 0.0)
                o
            }
            val behind = canvas(lw, lh); val bc = g2(behind)
            val above = canvas(lw, lh); val ac = g2(above)
            for (sf in copies(m, "olcount").reversed()) {
                val full = fl("olw$sf", 0f).coerceAtLeast(0f) / 2f * u
                if (full <= 0.02f) continue
                val pos = m["olpos$sf"] ?: "out"
                val color = col(m["olcolor$sf"], "#000000")
                val alpha = fl("olopacity$sf", 100f) / 100f
                val dx = fl("olx$sf", 0f) * u
                val dy = fl("oly$sf", 0f) * u
                val outW = when (pos) { "in" -> 0f; "center" -> full / 2f; else -> full }
                val inW = when (pos) { "in" -> full; "center" -> full / 2f; else -> 0f }
                if (pos != "in") {
                    val t = canvas(lw, lh)
                    stamp(g2(t), layer, outW, dx, dy, color)
                    withAlpha(bc, alpha) { bc.drawImage(t, 0.0, 0.0) }
                }
                if (inW > 0.01f) {
                    val t = canvas(lw, lh)
                    val tc = g2(t)
                    stamp(tc, outsideMask, inW, dx, dy, color)
                    tc.globalCompositeOperation = "destination-in".asDynamic()
                    tc.drawImage(layer, 0.0, 0.0)
                    withAlpha(ac, alpha) { ac.drawImage(t, 0.0, 0.0) }
                }
            }
            val s = canvas(lw, lh)
            val sc = g2(s)
            sc.drawImage(behind, 0.0, 0.0); sc.drawImage(layer, 0.0, 0.0); sc.drawImage(above, 0.0, 0.0)
            shape = s
        }

        val fin = canvas(lw, lh)
        val fc = g2(fin)
        if (on("shadow")) for (sf in copies(m, "shcount").reversed()) {
            val blur = fl("shblur$sf", 0f).coerceAtLeast(0f) * u
            val spread = fl("shspread$sf", 0f).coerceAtLeast(0f) * u
            var src = shape
            if (spread > 0.01f) {
                src = canvas(lw, lh)
                stamp(g2(src), shape, spread, 0f, 0f, "#000")
            }
            tinted(fc, src, col(m["shcolor$sf"], "#000000"), fl("shopacity$sf", 100f) / 100f, fl("shx$sf", 0f) * u, fl("shy$sf", 0f) * u, blur)
        }
        if (on("glow")) {
            val gBlur = fl("glblur", 8f).coerceAtLeast(0f) * u
            val gSpread = fl("glspread", 0f).coerceAtLeast(0f) * u
            var src = shape
            if (gSpread > 0.01f) {
                src = canvas(lw, lh)
                stamp(g2(src), shape, gSpread, 0f, 0f, "#000")
            }
            tinted(fc, src, col(m["glcolor"], "#ffffff"), fl("glopacity", 100f) / 100f, 0f, 0f, gBlur)
        }
        fc.drawImage(shape, 0.0, 0.0)

        c.save()
        c.translate((rect.left - pad / k).toDouble(), (rect.top - pad / k).toDouble())
        c.scale((1f / k).toDouble(), (1f / k).toDouble())
        c.drawImage(fin, 0.0, 0.0)
        c.restore()
    }

    private fun satin(layer: dynamic, lw: Int, lh: Int, u: Float, m: Map<String, String>) {
        fun fl(key: String, d: Float) = m[key]?.toFloatOrNull() ?: d
        val d = fl("satdist", 11f) * u
        val a = fl("satangle", 19f) * PI / 180.0
        val dx = d * cos(a)
        val dy = d * sin(a)
        val t = canvas(lw, lh)
        val tc = g2(t)
        tc.drawImage(layer, dx, dy)
        tc.globalCompositeOperation = "xor".asDynamic()
        tc.drawImage(layer, -dx, -dy)
        var src = t
        if (m["satinvert"] == "1") {
            val inv = canvas(lw, lh)
            val ic = g2(inv)
            ic.fillStyle = "#000"; ic.fillRect(0.0, 0.0, lw.toDouble(), lh.toDouble())
            ic.globalCompositeOperation = "destination-out".asDynamic()
            ic.drawImage(t, 0.0, 0.0)
            src = inv
        }
        val size = fl("satsize", 14f).coerceAtLeast(0f) * u
        val g = g2(layer)
        g.save()
        g.globalCompositeOperation = "source-atop".asDynamic()
        tinted(g, src, col(m["satcolor"], "#000000"), fl("satopacity", 50f) / 100f, 0f, 0f, size)
        g.restore()
    }

    private fun inner(layer: dynamic, lw: Int, lh: Int, blur: Float, dx: Float, dy: Float, color: String, opacity: Float) {
        val outside = canvas(lw, lh)
        val oc = g2(outside)
        oc.fillStyle = "#000"; oc.fillRect(0.0, 0.0, lw.toDouble(), lh.toDouble())
        oc.globalCompositeOperation = "destination-out".asDynamic()
        oc.drawImage(layer, 0.0, 0.0)
        val g = g2(layer)
        g.save()
        g.globalCompositeOperation = "source-atop".asDynamic()
        tinted(g, outside, color, opacity / 100f, dx, dy, blur)
        g.restore()
    }

    // ---- Emboss (YGOcarder's): distance → height map → normals (Sobel) → bilateral filter → one light ----

    private fun dt1(f: FloatArray, n: Int, out: FloatArray, v: IntArray, z: FloatArray) {
        var k = 0
        v[0] = 0; z[0] = -1e20f; z[1] = 1e20f
        for (q in 1 until n) {
            var s = ((f[q] + q.toFloat() * q) - (f[v[k]] + v[k].toFloat() * v[k])) / (2f * q - 2f * v[k])
            while (s <= z[k]) {
                k--
                s = ((f[q] + q.toFloat() * q) - (f[v[k]] + v[k].toFloat() * v[k])) / (2f * q - 2f * v[k])
            }
            k++
            v[k] = q; z[k] = s; z[k + 1] = 1e20f
        }
        k = 0
        for (q in 0 until n) {
            while (z[k + 1] < q) k++
            val d = (q - v[k]).toFloat()
            out[q] = d * d + f[v[k]]
        }
    }

    private fun distance(fg: BooleanArray, w: Int, h: Int): FloatArray {
        val big = 1e20f
        val g = FloatArray(w * h)
        val n = max(w, h)
        val f = FloatArray(n); val o = FloatArray(n); val v = IntArray(n + 1); val z = FloatArray(n + 2)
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

    private fun emboss(bm: dynamic, pitch: Float, yaw: Float) {
        val w = bm.width as Int
        val h = bm.height as Int
        val g = g2(bm)
        val img = g.getImageData(0.0, 0.0, w.toDouble(), h.toDouble())
        val d: dynamic = img.data
        fun px(i: Int): Int = d[i] as Int
        val fg = BooleanArray(w * h) { px(it * 4 + 3) != 0 }
        val d2 = distance(fg, w, h)
        val hm = FloatArray(w * h) { min(d2[it] * 31f, 255f) / 255f }
        val e0 = IntArray(w * h); val e1 = IntArray(w * h); val e2 = IntArray(w * h)
        fun hh(x: Int, y: Int): Float = hm[y.coerceIn(0, h - 1) * w + x.coerceIn(0, w - 1)]
        for (y in 0 until h) for (x in 0 until w) {
            val dx = (hh(x + 1, y - 1) + 2f * hh(x + 1, y) + hh(x + 1, y + 1)) - (hh(x - 1, y - 1) + 2f * hh(x - 1, y) + hh(x - 1, y + 1))
            val dy = (hh(x - 1, y + 1) + 2f * hh(x, y + 1) + hh(x + 1, y + 1)) - (hh(x - 1, y - 1) + 2f * hh(x, y - 1) + hh(x + 1, y - 1))
            val nx = -255f * dx; val ny = -255f * dy; val nz = 205.2f
            val len = sqrt(nx * nx + ny * ny + nz * nz)
            val i = y * w + x
            e0[i] = ((nx / len * 0.5f + 0.5f) * 255f).toInt().coerceIn(0, 255)
            e1[i] = ((ny / len * 0.5f + 0.5f) * 255f).toInt().coerceIn(0, 255)
            e2[i] = ((nz / len * 0.5f + 0.5f) * 255f).toInt().coerceIn(0, 255)
        }
        val r = 4
        val sw = FloatArray(81)
        for (j in -r..r) for (i in -r..r) sw[(j + r) * 9 + (i + r)] = exp(-((i * i + j * j).toDouble()) / (2.0 * 20.0 * 20.0)).toFloat()
        val cw = FloatArray(256) { exp(-(it.toDouble() * it) / (2.0 * 70.0 * 70.0)).toFloat() }
        val ha = (pitch + 90f) * PI / 180.0
        val va = (yaw + 90f) * PI / 180.0
        var lx = round(cos(ha) * cos(va) * 100.0) / 100.0
        var ly = round(sin(ha) * cos(va) * 100.0) / 100.0
        var lz = round(sin(va) * 100.0) / 100.0
        val mag = sqrt(lx * lx + ly * ly + lz * lz)
        if (mag < 1e-6) { lx = 1.0; ly = 0.0; lz = 0.0 } else { lx /= mag; ly /= mag; lz /= mag }
        for (y in 0 until h) for (x in 0 until w) {
            val i = y * w + x
            if (!fg[i]) continue
            val r0 = e0[i]; val g0 = e1[i]; val b0 = e2[i]
            var rs = 0f; var gs = 0f; var bs = 0f; var ws = 0f
            for (j in -r..r) {
                val yy = y + j
                if (yy < 0 || yy >= h) continue
                for (kk in -r..r) {
                    val xx = x + kk
                    if (xx < 0 || xx >= w) continue
                    val n = yy * w + xx
                    val a = e0[n]; val b = e1[n]; val cc = e2[n]
                    val wt = sw[(j + r) * 9 + (kk + r)] * cw[abs(a - r0)] * cw[abs(b - g0)] * cw[abs(cc - b0)]
                    rs += a * wt; gs += b * wt; bs += cc * wt; ws += wt
                }
            }
            if (ws <= 0f) continue
            val nx = rs / ws / 127.5f - 1f
            val ny = gs / ws / 127.5f - 1f
            val nz = bs / ws / 127.5f - 1f
            val base = nx * lx + ny * ly + nz * lz
            val intensity = (base / 2.0 * 1.8).coerceIn(-0.9, 0.9).toFloat()
            val add = round(255f * intensity).toInt()
            // getPixels gives straight (not premultiplied) colour, as the canvas does.
            for (ch in 0..2) d[i * 4 + ch] = (px(i * 4 + ch) + add).coerceIn(0, 255)
        }
        g.putImageData(img, 0.0, 0.0)
    }
}
