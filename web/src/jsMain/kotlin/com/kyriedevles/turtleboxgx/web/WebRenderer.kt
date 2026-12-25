package com.kyriedevles.turtleboxgx.web

import com.kyriedevles.turtleboxgx.BlendList
import com.kyriedevles.turtleboxgx.Cond
import com.kyriedevles.turtleboxgx.Ctx
import com.kyriedevles.turtleboxgx.Element
import com.kyriedevles.turtleboxgx.ElementOverrides
import com.kyriedevles.turtleboxgx.Expr
import com.kyriedevles.turtleboxgx.Layout
import com.kyriedevles.turtleboxgx.Rect4
import com.kyriedevles.turtleboxgx.TextOptions
import com.kyriedevles.turtleboxgx.text.FitPolicy
import com.kyriedevles.turtleboxgx.text.MAX_FIT_STEPS
import com.kyriedevles.turtleboxgx.text.parseFitStep
import com.kyriedevles.turtleboxgx.text.uppercaseOutsideTags
import kotlin.math.round

class Hit(val click: String, val rect: Rect)

/** What fit steps chose for one box, for the Fit section of its menu. */
class FitGroup(val size: String?, val leading: String?, val tracking: String?, val hscale: String?) {
    var on = false
    var auto = false
    var step = -1
    var steps = 0
    var squeeze = 1f
    val values = HashMap<String, Float>()
    fun names() = listOfNotNull(size, leading, tracking, hscale)
}

/** Draws a card on an HTML canvas: the same rules and order as the Android app's Renderer. */
class WebRenderer(private val layout: Layout, private val ctx: Ctx, private val assets: WebAssets, private val values: Map<String, String>) {
    companion object {
        const val ONE_LINE_MIN_SQUEEZE = 0.2f
    }

    var hideLayerId: String? = null
    val hits = ArrayList<Hit>()
    val boxes = HashMap<String, Rect>()
    val fitGroups = ArrayList<FitGroup>()
    val overset = ArrayList<String>()
    val textSizes = HashMap<String, Pair<Float, Float>>()
    var drawn = 0; private set

    var probeName: String? = null
    var probeRects: Array<Rect?>? = null; private set
    var probeText: String = ""; private set
    var probeBox: Rect? = null; private set
    var probeLayer: Layer? = null; private set
    private var drawingLayer: Layer? = null
    private var curScale = 1f

    private val userPresets: String get() = ctx.value("namepresets_user").takeIf { u -> !u.startsWith("{{") } ?: ""

    /** Draws the card at [scale] canvas px per card px into a new canvas. */
    fun render(scale: Float): dynamic {
        val cv = document.createElement("canvas")
        cv.width = round(layout.width * scale).toInt().coerceAtLeast(1)
        cv.height = round(layout.height * scale).toInt().coerceAtLeast(1)
        renderInto(cv, scale)
        return cv
    }

    fun renderInto(cv: dynamic, scale: Float) {
        curScale = scale
        val c = cv.getContext("2d")
        c.clearRect(0.0, 0.0, cv.width, cv.height)
        c.save()
        c.imageSmoothingQuality = "high"
        c.scale(scale.toDouble(), scale.toDouble())
        val ovr = ElementOverrides.read(values)
        curOvr = ovr
        inlineShapes.clear()
        fun idx(e: Element) = ovr[ElementOverrides.nameOf(e)]?.index ?: e.indexFor(ctx)
        val sorted = layout.elements.sortedWith(compareBy<Element> { idx(it) }.thenBy { it.order })
        val allLayers = ImageLayers.read(values)
        val layers = ImageLayers.topLevel(allLayers).filter { it.vis && it.id != hideLayerId }.sortedBy { it.z }
        fun drawLayer(c: dynamic, l: Layer) = if (l.isCanvas) drawCanvasGroup(c, l, allLayers) else this.drawLayer(c, l)
        var li = 0
        for (e in sorted) {
            while (li < layers.size && layers[li].z < idx(e)) drawLayer(c, layers[li++])
            val vis = e.visible
            if (vis != null && !Expr.eval(vis, ctx)) continue
            if (ovr[ElementOverrides.nameOf(e)]?.hidden == true) continue
            val op = ovr[ElementOverrides.nameOf(e)]?.opacity ?: cardOpacity(e)
            c.save()
            if (op != null && op < 1f) c.globalAlpha = op.coerceIn(0f, 1f).toDouble()
            try {
                if (e.kind == "image") drawImage(c, e) else drawText(c, e)
            } catch (ex: Throwable) {
                assets.missing.add("${e.kind} element failed: ${ex.message}")
                console.error(ex.asDynamic().stack)
            }
            c.restore()
        }
        while (li < layers.size) drawLayer(c, layers[li++])
        c.restore()
    }

    // ---- layers ----

    /** The canvas whose layers are being drawn (their positions are in its frame). */
    private var curParent: Layer? = null

    /** A canvas: its layers in its own frame, trimmed to its box, faded together by its opacity. */
    private fun drawCanvasGroup(c: dynamic, cv: Layer, all: List<Layer>) {
        val kids = ImageLayers.childrenOf(cv, all).filter { it.vis && it.id != hideLayerId }
        if (cv.id == hideLayerId || kids.isEmpty()) return
        c.save()
        cv.applyTo(c)
        c.beginPath()
        c.rect((-cv.w / 2f).toDouble(), (-cv.h / 2f).toDouble(), cv.w.toDouble(), cv.h.toDouble())
        c.clip()
        c.globalAlpha = (c.globalAlpha as Number).toDouble() * cv.opacity.coerceIn(0f, 1f)
        curParent = cv
        try {
            for (k in kids) if (k.isText) drawTextLayer(c, k) else drawLayer(c, k)
        } finally {
            curParent = null
        }
        c.restore()
        drawn++
    }

    private fun drawLayer(c: dynamic, l: Layer) {
        if (l.isText) return drawTextLayer(c, l)
        if (l.isCanvas) return
        val bmp = assets.image(l.file) ?: return
        val fx = values["style_il${l.id}"]?.let { NameStyle.resolve(it, layout, userPresets) }
        c.save()
        l.applyTo(c)
        c.globalAlpha = (c.globalAlpha as Number).toDouble() * l.opacity.coerceIn(0f, 1f)
        val dst = Rect(-l.w / 2f, -l.h / 2f, l.w / 2f, l.h / 2f)
        // An image frame: its picture follows its fit and is trimmed to the frame.
        val pic = if (l.isFrame) ImageLayers.picRect(l, bmp.width as Int, bmp.height as Int) else dst
        if (l.isFrame) {
            c.beginPath()
            c.rect(dst.left.toDouble(), dst.top.toDouble(), dst.width.toDouble(), dst.height.toDouble())
            c.clip()
        }
        if (fx != null) {
            WebFx.drawBlock(c, dst, fx, curScale, layout, assets, recolor = false) { cc -> WebMip.draw(cc, l.file, bmp, 0.0, 0.0, 0.0, 0.0, pic.left.toDouble(), pic.top.toDouble(), pic.width.toDouble(), pic.height.toDouble()) }
        } else {
            WebMip.draw(c, l.file, bmp, 0.0, 0.0, 0.0, 0.0, pic.left.toDouble(), pic.top.toDouble(), pic.width.toDouble(), pic.height.toDouble())
        }
        c.restore()
        hits.add(Hit("layer:${l.id}", layerBounds(l, 0f to 0f, l.w to l.h)))
        drawn++
    }

    /** Bounds on the card of a layer's box ([size] around [off] in its own frame). */
    fun layerBounds(l: Layer, off: Pair<Float, Float>, size: Pair<Float, Float>): Rect {
        val m: dynamic = js("new DOMMatrix()")
        val par = curParent
        var mm = if (par != null) m.translate(par.cx, par.cy).rotate(par.rot) else m
        mm = mm.translate(l.cx, l.cy).rotate(l.rot)
        if (l.skewed) mm = mm.multiply(skewMatrix(l.kx, l.ky))
        mm = mm.scale(if (l.mx) -1 else 1, if (l.fy) -1 else 1).translate(off.first, off.second)
        val xs = ArrayList<Float>(); val ys = ArrayList<Float>()
        for ((x, y) in listOf(-size.first / 2 to -size.second / 2, size.first / 2 to -size.second / 2, size.first / 2 to size.second / 2, -size.first / 2 to size.second / 2)) {
            val p: dynamic = mm.transformPoint(point(x, y))
            xs.add((p.x as Double).toFloat()); ys.add((p.y as Double).toFloat())
        }
        return Rect(xs.min(), ys.min(), xs.max(), ys.max())
    }

    private fun layerValue(key: String, l: Layer): String {
        val v = ctx.value("${key}_${TextLayers.tm(l.id)}")
        return if (v.startsWith("{{")) "" else v.trim()
    }

    private fun layerText(l: Layer): String {
        var t = ctx.value("text_${TextLayers.tm(l.id)}").let { if (it.startsWith("{{")) "" else it }
        if (layerValue("allcaps", l).equals("on", true)) t = uppercaseOutsideTags(t)
        return t
    }

    private fun pointPaint(l: Layer): TPaint {
        val p = TPaint()
        p.font = assets.font(TextLayers.fontFile(layout, values, l.id))
        p.size = layerValue("sizepx", l).toFloatOrNull()?.takeIf { it > 0f } ?: (TextLayers.DEFAULT_SIZE * layout.unit)
        p.color = cssColor(layerValue("color", l))
        if (layerValue("italic", l).equals("on", true)) p.skewX = -0.25f
        layerValue("tracking", l).toFloatOrNull()?.let { p.letterEm = it / 1000f }
        layerValue("hscale", l).toFloatOrNull()?.takeIf { it > 0f }?.let { p.scaleX = it / 100f }
        layerValue("weight", l).toFloatOrNull()?.takeIf { it > 0f }?.let { w -> p.strokeWidth = p.size * w / 1000f }
        return p
    }

    private fun pointLines(l: Layer): List<String> = layerText(l).replace(Regex("<br>", RegexOption.IGNORE_CASE), "\n").split('\n').map { it.trimEnd() }

    fun pointAnchor(l: Layer): Int = when (layerValue("halign", l).lowercase()) {
        "hcenter", "center", "justcenter" -> 1
        "right", "justright" -> 2
        else -> 0
    }

    private class PointLayout(val engine: WebTextEngine, val size: Pair<Float, Float>)
    private val pointLayouts = HashMap<String, PointLayout>()

    private fun fontLookup(fn: String): WebFont? = assets.font(layout.datas["namefonts"]?.items?.firstOrNull { it.first == fn }?.second ?: fn)

    /** Squeeze width of point text (Squeeze to width on); 0 = the layer's current width. Null when off. */
    private fun pointSqueeze(l: Layer): Float? {
        if (layerValue("squeeze", l) != "on") return null
        return layerValue("squeezew", l).toFloatOrNull()?.takeIf { it > 0f } ?: l.w.takeIf { it > 0f }
    }

    private fun pointLayout(l: Layer): PointLayout = pointLayouts.getOrPut(l.id + "|" + layerText(l) + "|" + pointSqueeze(l)) {
        val p = pointPaint(l)
        val tracking = p.letterEm
        val hscale = p.scaleX
        p.letterEm = 0f
        p.scaleX = 1f
        val vs = layerValue("vscale", l).toFloatOrNull()?.takeIf { it > 0f }?.div(100f) ?: 1f
        val lead = layerValue("leadingpx", l).toFloatOrNull()?.takeIf { it > 0f } ?: p.size * 1.2f
        val opt = TextOptions(fontScale = 100f, letterSpace = tracking, hScale = hscale * 100f, leadingPx = lead, justifyMode = 0, trackAfter = true)
        val body = layerText(l).replace(Regex("<br>", RegexOption.IGNORE_CASE), "\n")
        val tall = 100000f
        val probe = WebTextEngine(body, p, tall, tall, opt, ::fontLookup, imageLookup = inlineImage)
        probe.fit()
        var w = probe.naturalWidth.coerceAtLeast(p.size * 0.5f)
        var useOpt = opt
        val sw = pointSqueeze(l)
        if (sw != null && w > sw) {
            // Too long for its squeeze width: narrower sideways (tracking stays, so measure again once).
            var k = sw / w
            for (pass in 0 until 2) {
                val kk = k.coerceIn(ONE_LINE_MIN_SQUEEZE, 1f)
                useOpt = opt.copy(hScale = hscale * 100f * kk)
                val pr = WebTextEngine(body, p, tall, tall, useOpt, ::fontLookup, imageLookup = inlineImage)
                pr.fit()
                w = pr.naturalWidth.coerceAtLeast(p.size * 0.25f)
                if (w <= sw + 0.01f || kk <= ONE_LINE_MIN_SQUEEZE) break
                k = kk * sw / w
            }
        }
        val engine = WebTextEngine(body, p, w + 0.01f, tall, useOpt, ::fontLookup, imageLookup = inlineImage)
        engine.fit()
        val lines = body.split('\n').size
        val h = (p.descent - p.ascent) + (lines - 1) * lead
        PointLayout(engine, w to h * vs)
    }

    fun pointSize(l: Layer): Pair<Float, Float> = pointLayout(l).size

    private fun pointOffset(l: Layer, size: Pair<Float, Float>): Pair<Float, Float> {
        val dx = when (pointAnchor(l)) {
            1 -> 0f
            2 -> l.w / 2f - size.first / 2f
            else -> -l.w / 2f + size.first / 2f
        }
        return dx to (-l.h / 2f + size.second / 2f)
    }

    private fun drawTextLayerContent(c: dynamic, l: Layer): Pair<Float, Float> {
        if (!TextLayers.isPoint(values, l.id)) {
            drawText(c, TextLayers.boxElement(l, layout, values))
            return l.w to l.h
        }
        val pl = pointLayout(l)
        val (tw, th) = pl.size
        if (pointLines(l).all { it.isBlank() }) return tw to th
        val vs = layerValue("vscale", l).toFloatOrNull()?.takeIf { it > 0f }?.div(100f) ?: 1f
        val shift = layerValue("baseline", l).toFloatOrNull() ?: 0f
        val anchor = pointAnchor(l)
        val fx = NameStyle.resolve(layerValue("style", l), layout, userPresets)
        val engine = pl.engine
        c.save()
        c.translate(0.0, -shift.toDouble())
        c.scale(1.0, vs.toDouble())
        val top = -th / vs / 2f
        val left = -tw / 2f
        if (fx != null) {
            val glyphs = engine.glyphRects(left, top).filterNotNull()
            val block = Rect(left, top, left + tw, top + th / vs)
            val pat = if (glyphs.isEmpty()) null else Rect(glyphs.minOf { it.left }, top, glyphs.maxOf { it.right }, top + th / vs)
            WebFx.drawBlock(c, block, fx, curScale, layout, assets, patRect = pat) { cc -> engine.draw(cc, left, top, anchor) }
        } else {
            engine.draw(c, left, top, anchor)
        }
        c.restore()
        probeName?.let { pn ->
            if (pn == "text_${TextLayers.tm(l.id)}") {
                val off = pointOffset(l, pl.size)
                fun tf(r: Rect) = Rect(r.left + off.first, off.second - shift + r.top * vs, r.right + off.first, off.second - shift + r.bottom * vs)
                probeRects = engine.glyphRects(left, top).map { it?.let(::tf) }.toTypedArray()
                probeText = engine.engineText
                probeBox = Rect(-l.w / 2f, -l.h / 2f, l.w / 2f, l.h / 2f)
                probeLayer = drawingLayer?.let { d -> curParent?.let { ImageLayers.toWorld(d, it) } ?: d }
            }
        }
        return tw to th
    }

    private fun drawTextLayer(c: dynamic, l: Layer) {
        val point = TextLayers.isPoint(values, l.id)
        val off = if (point) pointOffset(l, pointSize(l)) else 0f to 0f
        c.save()
        l.applyTo(c)
        c.translate(off.first.toDouble(), off.second.toDouble())
        c.globalAlpha = (c.globalAlpha as Number).toDouble() * l.opacity.coerceIn(0f, 1f)
        drawingLayer = l
        val size = try { drawTextLayerContent(c, l) } catch (e: Throwable) { assets.missing.add("text layer failed: ${e.message}"); l.w to l.h }
        drawingLayer = null
        c.restore()
        textSizes[l.id] = size
        hits.add(Hit("layermenu_${TextLayers.tm(l.id)}", layerBounds(l, off, size)))
        drawn++
    }

    // ---- images ----

    private fun <T> pick(list: List<Cond<T>>): T? {
        for (cnd in list) {
            val w = cnd.whenExpr
            if (w == null || Expr.eval(w, ctx)) return cnd.value
        }
        return null
    }

    /** A blend name from `<blend>` (see BlendList) as a canvas composite operation; null = Normal. */
    private fun modeOf(v: String): String? = when (v) {
        "normal" -> "source-over"
        "multiply" -> "multiply"
        "screen" -> "screen"
        "overlay" -> "overlay"
        "darken" -> "darken"
        "lighten" -> "lighten"
        "colordodge" -> "color-dodge"
        "colorburn" -> "color-burn"
        "hardlight" -> "hard-light"
        "softlight" -> "soft-light"
        "difference" -> "difference"
        "exclusion" -> "exclusion"
        "hue" -> "hue"
        "saturation" -> "saturation"
        "color", "colour" -> "color"
        "luminosity" -> "luminosity"
        "lineardodge", "add" -> "lighter"
        else -> null
    }

    /** Inline pictures each text element drew in this render (see `<clipto>name:images</clipto>`). */
    private val inlineShapes = HashMap<Element, MutableList<Pair<dynamic, Rect>>>()

    /** The picture an `<img=path>` text tag asks for: a card file or a layout file. */
    private val inlineImage: (String) -> dynamic = { path -> assets.image(path.trim()) }

    private var curOvr: Map<String, ElementOverrides.Ovr> = emptyMap()

    /** The element `<clipto>` names: by its `id`, else by the comment above it ("artwork image" = `artwork-image`). */
    private fun elementNamed(name: String): Element? {
        val n = name.trim().lowercase()
        return layout.elements.firstOrNull { it.attrs["id"]?.lowercase() == n }
            ?: layout.elements.firstOrNull { it.label?.trim()?.lowercase()?.replace(Regex("\\s+"), "-") == n }
    }

    /** The elements a `<clipto>` value names: names separated by commas, or `prefix*` for every id starting with it. */
    private fun elementsNamed(value: String): List<Element> {
        val out = ArrayList<Element>()
        for (part in value.split(',')) {
            val n = part.trim().lowercase()
            if (n.isEmpty()) continue
            if (n.endsWith("*")) {
                val pre = n.dropLast(1)
                layout.elements.filterTo(out) { it.attrs["id"]?.lowercase()?.startsWith(pre) == true }
            } else elementNamed(n)?.let { out.add(it) }
        }
        return out.distinct()
    }

    /** Whether an element is drawn on this card (its `<visible>` holds and the Layers page does not hide it). */
    private fun shown(e: Element): Boolean {
        val vis = e.visible
        if (vis != null && !Expr.eval(vis, ctx)) return false
        return curOvr[ElementOverrides.nameOf(e)]?.hidden != true
    }

    private val tintCache = LinkedHashMap<String, dynamic>()

    /** `<tint>#rrggbb</tint>`: the picture dyed as ygocarder dyes foil (greyscale, colour with Overlay, its own shape). */
    private fun tinted(e: Element, key: String, bmp: dynamic): dynamic {
        val t = (e.resolve("tint", ctx, null) ?: "").trim().removePrefix("#")
        if (!Regex("[0-9a-fA-F]{6}").matches(t)) return bmp
        val hit: dynamic = tintCache["$key|$t"]
        if (hit != null) return hit
        val w = bmp.width as Int
        val h = bmp.height as Int
        val out = document.createElement("canvas")
        out.width = w
        out.height = h
        val cv = out.getContext("2d")
        cv.filter = "grayscale(1)"
        cv.drawImage(bmp, 0.0, 0.0)
        cv.filter = "none"
        cv.globalCompositeOperation = "overlay"
        cv.fillStyle = "#$t"
        cv.fillRect(0.0, 0.0, w.toDouble(), h.toDouble())
        cv.globalCompositeOperation = "destination-in"
        cv.drawImage(bmp, 0.0, 0.0)
        if (tintCache.size >= 6) tintCache.remove(tintCache.keys.first())
        tintCache["$key|$t"] = out
        return out
    }

    private fun cardOpacity(e: Element): Float? {
        e.resolve("opacity", ctx, null)?.let { v -> v.toFloatOrNull()?.let { return (it / 100f).coerceIn(0f, 1f) } }
        val key = when (e.attrs["id"]) {
            "extended-bg" -> "extopacity"
            "overframe-bg" -> "overopacity"
            else -> return null
        }
        return ctx.value(key).toFloatOrNull()?.div(100f)
    }

    private fun parseBox(v: String?): Rect4? {
        val p = v?.split(',')?.mapNotNull { it.trim().toFloatOrNull() } ?: return null
        return if (p.size == 4 && p[2] > 0f && p[3] > 0f) Rect4(p[0], p[1], p[2], p[3]) else null
    }

    /** Where and how an image element's picture goes on this card. */
    private class ImgGeo(val bmp: dynamic, val crop: Rect?, val rect: Rect, val dest: Rect, val clip: Boolean, val key: String = "")

    private fun imageGeo(e: Element, size: Rect4): ImgGeo {
        var rect = Rect(size.left, size.top, size.left + size.width, size.top + size.height)
        val src = pick(e.srcs) ?: return ImgGeo(null, null, rect, rect, false)
        val key = ctx.sub(src)
        val raw: dynamic = assets.image(key)
        if (raw == null) return ImgGeo(null, null, rect, rect, false)
        val bmp: dynamic = tinted(e, key, raw)
        val bw = (bmp.width as Int).toFloat()
        val bh = (bmp.height as Int).toFloat()
        var dest = rect
        val crop = parseBox(e.resolve("crop", ctx))?.let { b ->
            val l = b.left.toInt().coerceIn(0, bw.toInt() - 1)
            val t = b.top.toInt().coerceIn(0, bh.toInt() - 1)
            val r = (b.left + b.width).toInt().coerceIn(1, bw.toInt())
            val bo = (b.top + b.height).toInt().coerceIn(1, bh.toInt())
            if (r > l && bo > t) Rect(l.toFloat(), t.toFloat(), r.toFloat(), bo.toFloat()) else null
        }
        val sw = crop?.width ?: bw
        val sh = crop?.height ?: bh
        if (crop != null && (size.width <= 0f || size.height <= 0f)) {
            val k0 = layout.width / bw
            val w = when {
                size.width > 0f -> size.width
                size.height > 0f -> size.height * sw / sh
                else -> sw * k0
            }
            val h = if (size.height > 0f) size.height else w * sh / sw
            rect = Rect(size.left, size.top, size.left + w, size.top + h)
            dest = rect
        }
        val fit = e.resolve("scaleType", ctx).equals("FIT_CENTER", ignoreCase = true)
        if ((fit || crop != null) && sw > 0f && sh > 0f) {
            val k = if (fit) minOf(rect.width / sw, rect.height / sh) else maxOf(rect.width / sw, rect.height / sh)
            val w = sw * k
            val h = sh * k
            dest = Rect(rect.centerX - w / 2f, rect.centerY - h / 2f, rect.centerX + w / 2f, rect.centerY + h / 2f)
        }
        return ImgGeo(bmp, crop, rect, dest, crop != null && !fit, key + "|" + (e.resolve("tint", ctx, null) ?: ""))
    }

    private fun paintPicture(c: dynamic, g: ImgGeo) {
        val bmp: dynamic = g.bmp
        if (bmp == null) return
        if (g.clip) {
            c.save()
            c.beginPath()
            c.rect(g.rect.left.toDouble(), g.rect.top.toDouble(), g.rect.width.toDouble(), g.rect.height.toDouble())
            c.clip()
        }
        val cr = g.crop
        if (cr != null) WebMip.draw(c, g.key, bmp, cr.left.toDouble(), cr.top.toDouble(), cr.width.toDouble(), cr.height.toDouble(), g.dest.left.toDouble(), g.dest.top.toDouble(), g.dest.width.toDouble(), g.dest.height.toDouble())
        else WebMip.draw(c, g.key, bmp, 0.0, 0.0, 0.0, 0.0, g.dest.left.toDouble(), g.dest.top.toDouble(), g.dest.width.toDouble(), g.dest.height.toDouble())
        if (g.clip) c.restore()
    }

    /** Draws an element's background and picture plainly, as the shape another element is clipped to. */
    private fun drawShape(c: dynamic, e: Element) {
        val size = pick(e.sizes) ?: return
        val g = imageGeo(e, size)
        e.resolve("background", ctx)?.let { bg ->
            val css = cssColor(bg, "")
            if (css.isNotEmpty()) { c.fillStyle = css; c.fillRect(g.rect.left.toDouble(), g.rect.top.toDouble(), g.rect.width.toDouble(), g.rect.height.toDouble()) }
        }
        paintPicture(c, g)
    }

    private fun drawImage(c: dynamic, e: Element) {
        // <clipto>: drawn only where the named elements (or a text element's inline pictures, "name:images") are.
        val clipName = e.resolve("clipto", ctx, null)?.trim()?.takeIf { it.isNotEmpty() }
        val parts = clipName?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() } ?: emptyList()
        val imageClips = parts.filter { it.endsWith(":images", ignoreCase = true) }
            .flatMap { n -> elementsNamed(n.dropLast(7)).filter { it !== e && shown(it) }.flatMap { inlineShapes[it] ?: emptyList() } }
        val elementNames = parts.filterNot { it.endsWith(":images", ignoreCase = true) }.joinToString(",")
        val targets = if (elementNames.isEmpty()) emptyList() else elementsNamed(elementNames).filter { it !== e && shown(it) }
        if (clipName != null && targets.isEmpty() && imageClips.isEmpty()) return
        val target = targets.firstOrNull()
        var imageBox: Rect? = null
        for ((_, r) in imageClips) {
            val ib = imageBox
            imageBox = if (ib == null) Rect(r.left, r.top, r.right, r.bottom) else Rect(minOf(ib.left, r.left), minOf(ib.top, r.top), maxOf(ib.right, r.right), maxOf(ib.bottom, r.bottom))
        }
        val ibx = imageBox
        val size = pick(e.sizes) ?: target?.let { pick(it.sizes) } ?: ibx?.let { Rect4(it.left, it.top, it.width, it.height) } ?: return
        val g = imageGeo(e, size)
        val click = e.resolve("click", ctx)
        e.resolve("background", ctx)?.let { bg ->
            val css = cssColor(bg, "")
            if (css.isNotEmpty()) { c.fillStyle = css; c.fillRect(g.rect.left.toDouble(), g.rect.top.toDouble(), g.rect.width.toDouble(), g.rect.height.toDouble()) }
        }
        if (g.bmp == null) {
            click?.let { hits.add(Hit(it, g.rect)) }
            return
        }
        // <blend>: one mode, or a list drawn once per entry ("color-dodge 66, multiply 64").
        val steps = BlendList.parse(e.resolve("blend", ctx, null)).ifEmpty { listOf(BlendList.Step("normal", 1f)) }
        val baseAlpha = (c.globalAlpha as Number).toDouble()
        for (st in steps) {
            c.save()
            c.globalAlpha = baseAlpha * st.opacity
            modeOf(st.mode)?.let { c.globalCompositeOperation = it }
            if (target != null || imageClips.isNotEmpty()) {
                // The clip shape and the picture inside it, made on their own canvas, then put on the card with
                // this step's blend and opacity.
                val main = c.canvas
                val off = document.createElement("canvas")
                off.width = main.width
                off.height = main.height
                val oc = off.getContext("2d")
                oc.imageSmoothingQuality = "high"
                oc.setTransform(c.getTransform())
                for (t in targets) drawShape(oc, t)
                for ((b, r) in imageClips) oc.drawImage(b, r.left.toDouble(), r.top.toDouble(), r.width.toDouble(), r.height.toDouble())
                oc.globalCompositeOperation = "source-in"
                paintPicture(oc, g)
                c.setTransform(1.0, 0.0, 0.0, 1.0, 0.0, 0.0)
                c.drawImage(off, 0.0, 0.0)
            } else paintPicture(c, g)
            c.restore()
        }
        click?.let { hits.add(Hit(it, if (g.clip) g.rect else g.dest)) }
        drawn++
    }

    // ---- text ----

    private fun drawText(c: dynamic, e: Element) {
        var size = pick(e.sizes) ?: return
        e.attrs["boxdata"]?.let { bd ->
            boxes[bd] = Rect(size.left, size.top, size.left + size.width, size.top + size.height)
            parseBox(values[bd])?.let { size = it }
        }
        e.resolve("click", ctx)?.let { hits.add(Hit(it, Rect(size.left, size.top, size.left + size.width, size.top + size.height))) }
        var text = ctx.sub(e.resolve("text", ctx, e.text) ?: "")
        if (text.isBlank()) return
        fun flag(key: String) = ctx.sub(e.options[key] ?: "").trim().equals("on", ignoreCase = true)
        if (flag("allcaps")) text = uppercaseOutsideTags(text)
        val font = pick(e.fonts)
        val paint = TPaint()
        val picked = ctx.sub(e.options["fontpick"] ?: "").trim().takeIf { it.isNotEmpty() }
        if (picked != null) assets.font(picked)?.let { paint.font = it }
        if (picked == null) font?.let { f -> assets.font(f.name)?.let { paint.font = it } }
        if (font?.style?.contains("bold", ignoreCase = true) == true) paint.fakeBold = true
        if (font?.style?.contains("italic", ignoreCase = true) == true || flag("italic")) paint.skewX = -0.25f
        paint.color = cssColor(ctx.sub(pick(e.colors) ?: "#000000").trim())
        val fontSize = font?.size ?: 12f
        paint.size = fontSize

        val flags = ctx.sub(pick(e.aligns) ?: "left").lowercase().split('|').map { it.trim() }
        val h = when {
            "right" in flags || "justright" in flags -> 2
            "left" in flags || "ragleft" in flags || "justall" in flags -> 0
            "center" in flags || "hcenter" in flags || "center_horizontal" in flags || "justcenter" in flags -> 1
            else -> 0
        }
        val justifyMode = when {
            "justall" in flags -> 2
            "justcenter" in flags || "justright" in flags -> 1
            "ragleft" in flags -> 0
            else -> -1
        }
        val singleLine = e.resolve("singleline", ctx) == "true"
        var v = if ("vcenter" in flags || "center" in flags || "center_vertical" in flags) 0.5f else 0f
        e.options["valign"]?.let { raw -> ctx.sub(raw).toFloatOrNull()?.let { v = it } }
        ctx.sub(e.options["weight"] ?: "").toFloatOrNull()?.let { w -> if (w > 0f) paint.strokeWidth = fontSize * w / 1000f }

        val nameFx: Map<String, String>? = e.options["namestyle"]?.let { NameStyle.resolve(ctx.sub(it), layout, userPresets) }
        if (singleLine && nameFx != null) {
            nameFx["font"]?.takeIf { it.isNotBlank() }?.let { fn ->
                val file = layout.datas["namefonts"]?.items?.firstOrNull { it.first == fn }?.second ?: fn
                assets.font(file)?.let { paint.font = it }
            }
        }
        val newOneLine = singleLine && (e.options.containsKey("textmenu") || ctx.sub(e.options["engine"] ?: "").trim().equals("new", ignoreCase = true))
        if (singleLine && !newOneLine) {
            val measured = Measure.width(paint, text)
            if (measured > size.width && measured > 0f) paint.scaleX = (size.width / measured).coerceAtLeast(ONE_LINE_MIN_SQUEEZE)
            val drawW = Measure.width(paint, text)
            val lineH = paint.bottom - paint.top
            val x = when (h) {
                2 -> size.left + size.width - drawW
                1 -> size.left + (size.width - drawW) / 2f
                else -> size.left
            }
            val y = size.top + (size.height - lineH) * v - paint.top
            if (nameFx != null) {
                WebFx.drawLine(c, text, x, y, paint, Rect(size.left, size.top, size.left + size.width, size.top + size.height), drawW, nameFx, curScale, layout, assets)
            } else {
                drawTextRun(c, paint, text, x, y)
            }
            drawn++
            return
        }

        fun num(key: String): Float = ctx.sub(e.options[key] ?: "").trim().toFloatOrNull() ?: 0f
        val baseSpacing = e.resolve("line-space-scale", ctx)?.toFloatOrNull() ?: 1f
        val spacing = baseSpacing * (num("linespace").takeIf { it > 0f } ?: 1f) * ((num("leading").takeIf { it > 0f } ?: 100f) / 100f)
        val opt = TextOptions(
            condense = num("condense"),
            fitMode = num("fitmode").let { if (it <= 0f) 1 else (it + 0.5f).toInt() },
            minSizePct = num("minsize"), maxSizePct = num("maxsize"), minLines = num("minline"),
            justify = num("justify"), lastStretch = num("justifylast"), flow = num("justifyflow"),
            fontScale = num("sizepx").takeIf { it > 0f }?.let { it * 100f / fontSize } ?: num("fontscale"),
            letterSpace = num("letterspace") + num("tracking") / 1000f,
            hScale = num("hscale").takeIf { it > 0f } ?: 100f,
            vScale = num("vscale").takeIf { it > 0f } ?: 100f,
            baselineShift = num("baseline"),
            wordSpace = num("wordspace").takeIf { it > 0f } ?: 100f,
            leadingPx = num("leadingpx"), spacing = spacing,
            indentLeft = num("indentleft"), indentRight = num("indentright"), indentFirst = num("indentfirst"),
            spaceBefore = num("spacebefore"), spaceAfter = num("spaceafter"),
            wordSpaceMin = num("wordspacemin"), wordSpaceMax = num("wordspacemax"),
            composer = if (ctx.sub(e.options["composer"] ?: "").trim().equals("everyline", ignoreCase = true) || num("composer") >= 1f) 1 else 0,
            photoshopFirstBaseline = ctx.sub(e.options["firstbaseline"] ?: "").trim().equals("photoshop", ignoreCase = true),
            justifyMode = justifyMode,
            hideOverflow = ctx.sub(e.options["overflow"] ?: "").trim().equals("hide", ignoreCase = true),
            autoLeading = ctx.sub(e.options["autoleading"] ?: "").trim().equals("photoshop", ignoreCase = true),
            trackAfter = ctx.sub(e.options["trackingside"] ?: "").trim().equals("after", ignoreCase = true),
        )
        var body = indentText(text, num("indent"))
        if (e.resolve("keepWord", ctx) == "true") body = keepWordSlashes(body)
        ctx.sub(e.options["materials"] ?: "").replace("\n", " ").trim().takeIf { it.isNotEmpty() && !it.startsWith("{{") }?.let { body = "$it\n$body" }
        val steps = if (ctx.sub(e.options["fitsteps"] ?: "").trim().equals("on", ignoreCase = true))
            (1..MAX_FIT_STEPS).mapNotNull { parseFitStep(ctx.sub(e.options["fitstep$it"] ?: "")) }
        else emptyList()
        val policy = FitPolicy(
            force = ctx.sub(e.options["fitforce"] ?: "").trim().toFloatOrNull()?.toInt() ?: 0,
            avoidLone = ctx.sub(e.options["fitlone"] ?: "").trim().equals("on", ignoreCase = true),
            preferPct = ctx.sub(e.options["fitprefer"] ?: "").trim().toFloatOrNull()?.coerceIn(0f, 100f) ?: 0f,
        )
        val squeeze = ctx.sub(e.options["fitsqueeze"] ?: "").split('/', ',', ' ', ';').mapNotNull { it.trim().toFloatOrNull() }.filter { it > 0f }
        if (newOneLine) {
            drawOneLine(c, e, body, paint, size, opt, nameFx, h, v)
            drawn++
            return
        }
        val engine = WebTextEngine(body, paint, size.width, size.height, opt, ::fontLookup, steps, squeeze, policy, inlineImage)
        engine.imageSink = { b, r -> inlineShapes.getOrPut(e) { ArrayList() }.add(Pair(b, r)) }
        val used = engine.fit()
        if (js("typeof window !== \"undefined\" && window.tbxDebug === true") == true) console.log("fit", e.label ?: "", size.width, size.height, used, engine.usedValues()?.joinToString(","), opt.condense, opt.fitMode, paint.size)
        publishFit(e, opt, engine, steps.size)
        val top = size.top + (size.height - used).coerceAtLeast(0f) * v
        if (nameFx != null) {
            val block = Rect(size.left, minOf(size.top, top), size.left + size.width, maxOf(size.top + size.height, top + used))
            WebFx.drawBlock(c, block, nameFx, curScale, layout, assets) { cc -> engine.draw(cc, size.left, top, h) }
        } else {
            engine.draw(c, size.left, top, h)
        }
        if (engine.hiddenLines > 0) {
            val what = drawingLayer?.name ?: e.label ?: e.resolve("click", ctx) ?: "text"
            overset.add("$what: ${engine.hiddenLines} line${if (engine.hiddenLines == 1) "" else "s"} hidden")
        }
        probeName?.let { pn ->
            if (e.text.contains("{{$pn}}")) {
                probeRects = engine.glyphRects(size.left, top)
                probeText = engine.engineText
                probeBox = Rect(size.left, size.top, size.left + size.width, size.top + size.height)
                probeLayer = drawingLayer?.let { d -> curParent?.let { ImageLayers.toWorld(d, it) } ?: d }
            }
        }
        drawn++
    }

    /** "/" not after "<" gets a word joiner, so the line breaker does not break after it (keepWord). */
    private fun keepWordSlashes(s: String): String {
        val sb = StringBuilder()
        for (i in s.indices) {
            sb.append(s[i])
            if (s[i] == '/' && (i == 0 || s[i - 1] != '<')) sb.append('⁠')
        }
        return sb.toString()
    }

    private fun drawOneLine(c: dynamic, e: Element, raw: String, paint: TPaint, size: Rect4, opt0: TextOptions, nameFx: Map<String, String>?, h: Int, v: Float) {
        var body = raw.replace(Regex("<br>", RegexOption.IGNORE_CASE), " ").replace('\n', ' ')
        val slashEm = ctx.sub(e.options["slashspace"] ?: "").trim().toFloatOrNull() ?: 0f
        val capEm = ctx.sub(e.options["capspace"] ?: "").trim().toFloatOrNull() ?: 0f
        val spaced = slashEm != 0f || capEm != 0f
        if (spaced) body = typeLineSpacing(body, slashEm, capEm)
        val base = opt0.copy(
            trackAfter = opt0.trackAfter || spaced,
            fontScale = opt0.fontScale.takeIf { it > 0f } ?: 100f,
            justify = 0f, lastStretch = 0f, flow = 0f, justifyMode = 0, minLines = 0f,
            indentLeft = 0f, indentRight = 0f, indentFirst = 0f, spaceBefore = 0f, spaceAfter = 0f, hideOverflow = false,
        )
        val tall = 100000f
        val probe = WebTextEngine(body, paint, tall, tall, base, ::fontLookup, imageLookup = inlineImage)
        probe.fit()
        val natural = probe.naturalWidth
        val hs0 = base.hScale.takeIf { it > 0f } ?: 100f
        var squeeze = if (natural > size.width && natural > 0f) (size.width / natural).coerceAtLeast(ONE_LINE_MIN_SQUEEZE) else 1f
        // A <scale=..> run keeps its own width while the rest squeezes, so the squeezed line is measured again (laid out
        // without a width limit, so it can't wrap) and squeezed a little more if it is still too wide.
        var opt = base.copy(hScale = hs0 * squeeze)
        var w = natural * squeeze
        for (pass in 0 until 3) {
            if (squeeze == 1f) break
            val p = WebTextEngine(body, paint, tall, tall, opt, ::fontLookup, imageLookup = inlineImage)
            p.fit()
            w = p.naturalWidth
            if (w <= size.width + 0.01f || squeeze <= ONE_LINE_MIN_SQUEEZE) break
            squeeze = (squeeze * size.width / w).coerceAtLeast(ONE_LINE_MIN_SQUEEZE)
            opt = base.copy(hScale = hs0 * squeeze)
        }
        // A hair wider than the line so it never wraps.
        val bw = maxOf(size.width, w) + 0.01f
        val left = size.left + (size.width - bw) * h / 2f
        val engine = WebTextEngine(body, paint, bw, tall, opt, ::fontLookup, imageLookup = inlineImage)
        engine.imageSink = { b, r -> inlineShapes.getOrPut(e) { ArrayList() }.add(Pair(b, r)) }
        engine.fit()
        val sp = paint.copy().also { it.size = paint.size * base.fontScale / 100f }
        val baseline = size.top + (size.height - (sp.bottom - sp.top)) * v - sp.top
        val top = baseline - engine.firstBaseline
        if (nameFx != null) {
            val glyphs = engine.glyphRects(left, top).filterNotNull()
            val plain = engine.engineText.replace(' ', ' ')
            val ink = Measure.inkBounds(sp, plain)
            val pat = if (glyphs.isEmpty()) null else Rect(glyphs.minOf { it.left }, baseline + ink.first - 1f, glyphs.maxOf { it.right }, baseline + ink.second + 1f)
            WebFx.drawBlock(c, Rect(size.left, size.top, size.left + size.width, size.top + size.height), nameFx, curScale, layout, assets, patRect = pat) { cc ->
                engine.draw(cc, left, top, h)
            }
        } else {
            engine.draw(c, left, top, h)
        }
        probeName?.let { pn ->
            if (e.text.contains("{{$pn}}")) {
                probeRects = engine.glyphRects(left, top)
                probeText = engine.engineText
                probeBox = Rect(size.left, size.top, size.left + size.width, size.top + size.height)
                probeLayer = drawingLayer?.let { d -> curParent?.let { ImageLayers.toWorld(d, it) } ?: d }
            }
        }
    }

    fun typeLineSpacing(s: String, slashEm: Float, capEm: Float): String {
        fun f(x: Float) = if (x == x.toInt().toFloat()) x.toInt().toString() else x.toString()
        val vis = ArrayList<Int>()
        val ownKern = HashSet<Int>()
        var depth = 0
        var i = 0
        while (i < s.length) {
            if (s[i] == '<') {
                val end = s.indexOf('>', i)
                if (end > i) {
                    val tag = s.substring(i + 1, end).trim().lowercase()
                    if (tag.startsWith("kern=")) depth++ else if (tag == "/kern" && depth > 0) depth--
                    i = end + 1
                    continue
                }
            }
            if (depth > 0) ownKern.add(i)
            vis.add(i)
            i++
        }
        val extra = HashMap<Int, Float>()
        for (n in vis.indices) {
            val at = vis[n]
            if (at in ownKern) continue
            val ch = s[at]
            val next = vis.getOrNull(n + 1)?.let { s[it] }
            if (ch == '/' && slashEm != 0f) extra[at] = slashEm
            else if (capEm != 0f && ch.isUpperCase() && next != null && next.isLowerCase()) extra[at] = capEm
        }
        if (extra.isEmpty()) return s
        val sb = StringBuilder()
        for (k in s.indices) {
            val x = extra[k]
            if (x != null) sb.append("<kern=").append(f(x)).append('>').append(s[k]).append("</kern>") else sb.append(s[k])
        }
        return sb.toString()
    }

    private fun publishFit(e: Element, opt: TextOptions, engine: WebTextEngine, stepCount: Int) {
        val hasSteps = (1..MAX_FIT_STEPS).any { parseFitStep(ctx.sub(e.options["fitstep$it"] ?: "")) != null }
        if (!hasSteps) return
        val refRx = Regex("^\\s*\\{\\{\\s*([A-Za-z0-9_]+)\\s*\\}\\}\\s*$")
        fun ref(key: String): String? = e.options[key]?.let { refRx.find(it)?.groupValues?.get(1) }
        val g = FitGroup(ref("sizepx"), ref("leadingpx"), ref("tracking"), ref("hscale"))
        if (g.names().isEmpty()) return
        g.on = stepCount > 0
        g.auto = g.on && opt.fontScale <= 0f
        g.step = engine.usedStep
        g.steps = stepCount
        engine.usedValues()?.let { u ->
            g.squeeze = if (opt.hScale > 0f) u[3] / opt.hScale else 1f
            g.size?.let { g.values[it] = u[0] }
            g.leading?.let { g.values[it] = u[1] }
            g.tracking?.let { g.values[it] = u[2] }
            g.hscale?.let { g.values[it] = u[3] }
        }
        fitGroups.add(g)
    }

    private fun indentText(s: String, amount: Float): String {
        val n = (amount + 0.5f).toInt().coerceAtMost(8)
        if (amount <= 0f || n < 1) return s
        val pad = " ".repeat(n)
        return pad + s.replace("\n", "\n" + pad)
    }
}

private fun skewMatrix(kx: Float, ky: Float): dynamic { val d: dynamic = js("new DOMMatrix()"); d.b = ky; d.c = kx; return d }
private fun point(x: Float, y: Float): dynamic { val p: dynamic = js("({})"); p.x = x; p.y = y; return p }
