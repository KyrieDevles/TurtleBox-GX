package com.kyriedevles.turtleboxgx

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.text.Layout as TextLayout
import android.text.StaticLayout
import android.text.TextPaint

/**
 * Phase 1b renderer: draws every visible element of the layout in z-order.
 * Text uses plain wrapping with a simple shrink-to-fit. The real text engine (condense, justify, kerning) is phase 3.
 */
class Hit(val click: String, val rect: RectF)

class Renderer(private val layout: Layout, private val ownCtx: Ctx, private val assets: Assets, private val values: Map<String, String> = emptyMap()) {
    companion object {
        /** Longest style sample: longer text would make the preview so small its effects are hard to see. */
        const val SAMPLE_MAX = 16

        /**
         * How far one-line text (names, type lines) may squeeze sideways to fit its box. Official proxies squeeze long
         * names as far as needed: "D/D/D/D Super-Dimensional Sovereign Emperor Zero Paradox" fills the name box at about
         * 32% of its natural width.
         */
        const val ONE_LINE_MIN_SQUEEZE = 0.2f

        /** Preview bitmap px per card px of the last style preview drawn (for dragging a pattern on it). */
        @Volatile var lastPreviewScale = 1f

        /** A style preview's text: the first line of [raw] without tags, cut to [SAMPLE_MAX] letters with "…", or "Sample". */
        fun shortSample(raw: String): String {
            val line = raw.replace(Regex("<br>", RegexOption.IGNORE_CASE), "\n").replace(Regex("<[^>]*>"), "")
                .lineSequence().firstOrNull { it.isNotBlank() }?.trim() ?: return "Sample"
            return if (line.length <= SAMPLE_MAX) line else line.take(SAMPLE_MAX - 1).trimEnd() + "…"
        }
    }

    /** A layer that is being edited on screen is left out here; the screen draws it live instead. */
    var hideLayerId: String? = null

    /** While a layer is edited: part 1 draws only what is behind index [splitZ], part 2 (on a transparent background) only what is in front of it. */
    var splitZ: Float = 0f
    var part: Int = 0

    var drawn = 0
        private set

    /** Areas that react to a tap, in drawing order (the last one is on top). */
    val hits = ArrayList<Hit>()

    /** The natural (layout) rectangle of every text box that can be moved, by its boxdata name. */
    val boxes = HashMap<String, RectF>()

    /** Fit steps of the text boxes drawn, for the edit menu (see [AutoFit]). */
    val fitGroups = ArrayList<AutoFit.Group>()

    /** Text field to report letter positions for (see [TextProbe]); the results are below after [render]. */
    var probeName: String? = null
    var probeRects: Array<RectF?>? = null
        private set
    var probeText: String = ""
        private set
    /** The text box drawn, in card px (or the text layer's own unrotated coordinates, see [probeLayer]). */
    var probeBox: RectF? = null
        private set
    var probeLayer: Layer? = null
        private set
    /** The probed box has hidden lines. */
    var probeOverset = false
        private set
    private var drawingLayer: Layer? = null

    /** The canvas whose layers are being drawn (their positions are in its frame). */
    private var curParent: Layer? = null

    /** The text layer being drawn, on the card (for the highlight preview, which maps from its frame to the card). */
    private fun probeLayerNow(): Layer? = drawingLayer?.let { d -> curParent?.let { ImageLayers.toWorld(d, it) } ?: d }

    /** Text boxes whose last lines did not fit and were hidden (Photoshop's overset text), for the status under the card. */
    val overset = ArrayList<String>()

    /** Natural size (card px) of each text layer drawn: the line for point text, the box for box text. */
    val textSizes = HashMap<String, Pair<Float, Float>>()

    /** Debug notes shown under the card. */
    val notes = ArrayList<String>()

    private var curScale = 1f
    /** The picture being drawn on, so a layer style's blend modes can see what is under them; null = none. */
    private var backdrop: Bitmap? = null

    /** The settings in use: this card's own, or the main card's while a shared element of a [Spread] is drawn. */
    private var ctx: Ctx = ownCtx

    /** The spread this card belongs to, and which of its cards this is. */
    var spread: Spread? = null
    var card: Spread.Card? = null

    /** The main card's settings, for the elements every card shares (null on the main card). */
    var sharedCtx: Ctx? = null

    /** Drawn as part of the whole picture: shared elements and image layers lie across all the cards. */
    var across = false
    private var spanned: Set<Element> = emptySet()

    fun render(scale: Float): Bitmap {
        curScale = scale
        val bmp = Bitmap.createBitmap(
            // Rounded, so a card 613.63 tall comes out 1172 px at the official proxy's 804 wide.
            Math.round(layout.width * scale).coerceAtLeast(1),
            Math.round(layout.height * scale).coerceAtLeast(1),
            Bitmap.Config.ARGB_8888,
        )
        val c = Canvas(bmp)
        backdrop = bmp
        // No fill: where no card part or layer draws, the card is transparent (hide the card background for a cut-out;
        // PNG exports keep it, JPEG ones are flattened on white).
        c.scale(scale, scale)
        inlineShapes.clear()
        val shared = spread?.sharedElements(layout) ?: emptySet()
        spanned = if (across) shared else emptySet()
        fun ctxFor(e: Element) = if (e in shared) sharedCtx ?: ownCtx else ownCtx
        // The card can move a built-in part to another index and fade it (Layers, dashed rows).
        val ovr = ElementOverrides.read(values)
        curOvr = ovr
        fun idx(e: Element) = ovr[ElementOverrides.nameOf(e)]?.index ?: e.indexFor(ctxFor(e))
        val sorted = layout.elements.filter { part == 0 || (part == 1) == (idx(it) <= splitZ) }.sortedWith(compareBy<Element> { idx(it) }.thenBy { it.order })
        // Image and text layers belong to the front of a double-sided card.
        val allLayers = if (card?.isBack == true) emptyList() else ImageLayers.read(values)
        val layers = ImageLayers.topLevel(allLayers).filter { it.vis && it.id != hideLayerId && (part == 0 || (part == 1) == (it.z <= splitZ)) }.sortedBy { it.z }
        // Image layers are placed on the main card and lie across a spread: the other cards see them shifted.
        val stack = ImageLayers.topLevel(allLayers).sortedBy { it.z }
        fun drawLayer(c: Canvas, l: Layer) {
            // Clipped to a card part: not drawn while that part does not show.
            val parts = if (l.clipPart.isEmpty()) null else layout.elements.filter { e ->
                ctx = ctxFor(e)
                ElementOverrides.nameOf(e) == l.clipPart && shown(e)
            }
            ctx = ownCtx
            if (parts != null && parts.isEmpty()) return
            blended(c, l) {
                val clipped = if (parts != null) c.saveLayer(null, null) else -1
                val saved = c.save()
                val at = if (across) card else null
                if (at != null) c.translate(-at.x * layout.width, -at.y * layout.height)
                drawClipped(c, l, stack) { k -> if (k.isCanvas) drawCanvasGroup(c, k, allLayers) else if (k.isText) drawTextLayer(c, k) else this.drawLayer(c, k) }
                c.restoreToCount(saved)
                if (parts != null) {
                    keepOnly(c) {
                        for (e in parts) {
                            ctx = ctxFor(e)
                            if (e.kind == "image") drawShape(c, e) else drawText(c, e)
                        }
                        ctx = ownCtx
                    }
                    c.restoreToCount(clipped)
                }
            }
        }
        var li = 0
        for (e in sorted) {
            ctx = ownCtx
            while (li < layers.size && layers[li].z < idx(e)) drawLayer(c, layers[li++])
            ctx = ctxFor(e)
            val vis = e.visible
            if (vis != null && !Expr.eval(vis, ctx)) continue
            if (ovr[ElementOverrides.nameOf(e)]?.hidden == true) continue
            val op = ovr[ElementOverrides.nameOf(e)]?.opacity ?: cardOpacity(e, ctx)
            // An image with a blend mode takes its opacity on the paint: inside its own layer it would blend with
            // nothing (the card under it would not be part of that layer).
            val blended = e.kind == "image" && (blendOf(e) != null || e.resolve("clipto", ctx, null)?.isNotBlank() == true)
            val saved = if (op != null && op < 1f && !blended) c.saveLayerAlpha(null, (op.coerceIn(0f, 1f) * 255).toInt()) else -1
            try {
                if (e.kind == "image") drawImage(c, e, if (blended) op ?: 1f else 1f) else drawText(c, e)
            } catch (ex: Exception) {
                assets.missing.add("${e.kind} element failed: ${ex.javaClass.simpleName}")
            }
            if (saved >= 0) c.restoreToCount(saved)
        }
        ctx = ownCtx
        while (li < layers.size) drawLayer(c, layers[li++])
        return bmp
    }

    /** Set while a clipping base is drawn as a mask: its Layer Effects are left out, as they do not widen the clip. */
    private var masking = false

    /** Fill opacity of the styled text layer being drawn (1 for everything else). */
    private var textFill = 1f

    /** Draws [l] with [draw], trimmed to its clipping base's pixels when it has one. A hidden base hides it. */
    private fun drawClipped(c: Canvas, l: Layer, siblings: List<Layer>, draw: (Layer) -> Unit) {
        val base = ImageLayers.clipBase(l, siblings) ?: return draw(l)
        if (!base.vis) return
        val saved = c.saveLayer(null, null)
        draw(l)
        keepOnly(c) { draw(base) }
        c.restoreToCount(saved)
    }

    /** Draws with [l]'s blend mode over what is already on the card. */
    private fun blended(c: Canvas, l: Layer, draw: () -> Unit) {
        val mode = if (l.blend.isEmpty()) null else modeOf(l.blend)
        if (mode == null || android.os.Build.VERSION.SDK_INT < 29) return draw()
        val saved = c.saveLayer(null, Paint().apply { blendMode = mode })
        draw()
        c.restoreToCount(saved)
    }

    /** Trims the open layer to the pixels [mask] draws. */
    private fun keepOnly(c: Canvas, mask: () -> Unit) {
        val saved = c.saveLayer(null, Paint().apply { xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.DST_IN) })
        // Drawing the base again must not add tap areas, counts or messages.
        val h = hits.size
        val d = drawn
        val f = fitGroups.size
        val o = overset.size
        val n = notes.size
        val probe = probeName
        probeName = null
        masking = true
        try {
            mask()
        } finally {
            masking = false
            probeName = probe
            while (hits.size > h) hits.removeAt(hits.size - 1)
            while (fitGroups.size > f) fitGroups.removeAt(fitGroups.size - 1)
            while (overset.size > o) overset.removeAt(overset.size - 1)
            while (notes.size > n) notes.removeAt(notes.size - 1)
            drawn = d
        }
        c.restoreToCount(saved)
    }

    private fun drawLayer(c: Canvas, l: Layer) {
        if (l.isText) return drawTextLayer(c, l)
        if (l.isFrame && assets.bytes(l.file) == null) return // an empty frame shows only while editing (CardView)
        val bmp = assets.bitmap(l.file) ?: return
        val fx = imageLayerStyle(l)
        // Fill fades the layer's own pixels; a clipping mask keeps the full shape.
        val fill = if (masking) 1f else l.fill.coerceIn(0f, 1f)
        val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG).apply { alpha = if (fx == null) (l.opacity.coerceIn(0f, 1f) * fill * 255).toInt() else 255 }
        val saved = c.save()
        l.applyTo(c)
        val dst = RectF(-l.w / 2f, -l.h / 2f, l.w / 2f, l.h / 2f)
        // A frame's picture follows its fit and is trimmed to the frame.
        val pic = ImageLayers.picRect(l, bmp.width, bmp.height)
        if (l.isFrame) {
            val clipped = RectF(pic).apply { if (!intersect(dst)) setEmpty() }
            if (fx != null) {
                val a = (l.opacity.coerceIn(0f, 1f) * 255).toInt()
                if (a < 255) c.saveLayerAlpha(null, a)
                NameFx.drawBlock(c, clipped, fx, curScale, layout.width, layout, assets, recolor = false, fillAlpha = fill, backdrop = backdrop) { cv -> cv.save(); cv.clipRect(dst); Mip.draw(cv, l.file, bmp, null, pic, paint); cv.restore() }
            } else {
                c.clipRect(dst)
                Mip.draw(c, l.file, bmp, null, pic, paint)
            }
            c.restoreToCount(saved)
            drawn++
            return
        }
        if (fx != null) {
            // Layer Effects around the picture's shape (its transparent parts are outside it); opacity fades all of it.
            val a = (l.opacity.coerceIn(0f, 1f) * 255).toInt()
            if (a < 255) c.saveLayerAlpha(null, a)
            NameFx.drawBlock(c, dst, fx, curScale, layout.width, layout, assets, recolor = false, fillAlpha = fill, backdrop = backdrop) { cv -> Mip.draw(cv, l.file, bmp, null, dst, paint) }
        } else {
            Mip.draw(c, l.file, bmp, null, dst, paint)
        }
        c.restoreToCount(saved)
        drawn++
    }

    /** A canvas: its layers in its own frame, trimmed to its box, faded together by its opacity. */
    private fun drawCanvasGroup(c: Canvas, cv: Layer, all: List<Layer>) {
        val stack = ImageLayers.childrenOf(cv, all)
        val kids = stack.filter { it.vis && it.id != hideLayerId }
        if (kids.isEmpty()) return
        val saved = c.save()
        cv.applyTo(c)
        c.clipRect(-cv.w / 2f, -cv.h / 2f, cv.w / 2f, cv.h / 2f)
        val a = (cv.opacity.coerceIn(0f, 1f) * 255).toInt()
        if (a < 255) c.saveLayerAlpha(-cv.w / 2f, -cv.h / 2f, cv.w / 2f, cv.h / 2f, a)
        curParent = cv
        try {
            for (k in kids) blended(c, k) { drawClipped(c, k, stack) { if (it.isText) drawTextLayer(c, it) else drawLayer(c, it) } }
        } finally {
            curParent = null
        }
        c.restoreToCount(saved)
        drawn++
    }

    /**
     * A canvas's layers alone, unclipped, on a transparent picture covering its frame from (−card width, −card
     * height) to (card width, card height) at scale 1: what is moved on the card while the canvas itself is edited.
     */
    fun renderCanvasGroup(cv: Layer): Bitmap {
        curScale = 1f
        backdrop = null
        val all = ImageLayers.read(values)
        val bmp = Bitmap.createBitmap(Math.ceil(layout.width * 2.0).toInt(), Math.ceil(layout.height * 2.0).toInt(), Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.translate(layout.width, layout.height)
        curParent = cv
        try {
            val stack = ImageLayers.childrenOf(cv, all)
            for (k in stack.filter { it.vis }) blended(c, k) { drawClipped(c, k, stack) { if (it.isText) drawTextLayer(c, it) else drawLayer(c, it) } }
        } finally {
            curParent = null
        }
        return bmp
    }

    /** An image layer's Layer Effects (`style_il<id>` in the card), or null for none. */
    private fun imageLayerStyle(l: Layer): Map<String, String>? {
        val raw = values["style_il${l.id}"]?.takeUnless { masking } ?: return null
        return NameStyle.resolve(raw, layout, ctx.value("namepresets_user").takeIf { u -> !u.startsWith("{{") } ?: "")
    }

    /** Samples of styles on an image layer's own picture, for the Layer Effects editor. */
    fun previewImage(maps: List<Map<String, String>?>, l: Layer, w: Int, h: Int): List<Bitmap> {
        val bmp = assets.bitmap(l.file)
        return maps.map { m ->
            val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            if (bmp != null) {
                val c = Canvas(out)
                val k = minOf((w - 16f) / bmp.width, (h - 16f) / bmp.height)
                lastPreviewScale = 1f
                val dw = bmp.width * k
                val dh = bmp.height * k
                val dst = RectF((w - dw) / 2f, (h - dh) / 2f, (w + dw) / 2f, (h + dh) / 2f)
                val p = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
                // Effects are sized for the card; the sample is drawn at about card scale so they read the same.
                if (m != null) NameFx.drawBlock(c, dst, m, 1f, layout.width, layout, assets, recolor = false) { cv -> cv.drawBitmap(bmp, null, dst, p) }
                else c.drawBitmap(bmp, null, dst, p)
            }
            out
        }
    }

    // ---- text layers (see TextLayers) ----

    private fun layerValue(key: String, l: Layer): String {
        val v = ctx.value("${key}_${TextLayers.tm(l.id)}")
        return if (v.startsWith("{{")) "" else v.trim()
    }

    private fun layerText(l: Layer): String {
        var t = ctx.value("text_${TextLayers.tm(l.id)}").let { if (it.startsWith("{{")) "" else it }
        if (layerValue("allcaps", l).equals("on", true)) t = com.kyriedevles.turtleboxgx.text.uppercaseOutsideTags(t)
        return t
    }

    /** The paint of a point text layer: font, size, colour and the Characters settings that apply to one line. */
    private fun pointPaint(l: Layer): TextPaint {
        val p = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG or Paint.LINEAR_TEXT_FLAG)
        if (android.os.Build.VERSION.SDK_INT >= 33) p.hinting = Paint.HINTING_OFF
        assets.font(TextLayers.fontFile(layout, values, l.id))?.let { p.typeface = it }
        p.textSize = layerValue("sizepx", l).toFloatOrNull()?.takeIf { it > 0f } ?: TextLayers.DEFAULT_SIZE * layout.unit
        p.color = try { Color.parseColor(layerValue("color", l)) } catch (e: Exception) { Color.BLACK }
        if (layerValue("italic", l).equals("on", true)) p.textSkewX = -0.25f
        layerValue("tracking", l).toFloatOrNull()?.let { p.letterSpacing = it / 1000f }
        layerValue("hscale", l).toFloatOrNull()?.takeIf { it > 0f }?.let { p.textScaleX = it / 100f }
        layerValue("weight", l).toFloatOrNull()?.takeIf { it > 0f }?.let { w ->
            p.style = Paint.Style.FILL_AND_STROKE
            p.strokeJoin = Paint.Join.ROUND
            p.strokeWidth = p.textSize * w / 1000f
        }
        return p
    }

    // Spaces at the end of a line do not count for alignment (they hang past the edge in Photoshop).
    private fun pointLines(l: Layer): List<String> = layerText(l).replace(Regex("<br>", RegexOption.IGNORE_CASE), "\n").split('\n').map { it.trimEnd() }

    /** Line pitch of point text: Leading px, else Photoshop's automatic 120% of the size. */
    private fun pointLeading(l: Layer, p: Paint): Float = layerValue("leadingpx", l).toFloatOrNull()?.takeIf { it > 0f } ?: p.textSize * 1.2f

    /**
     * Which side of point text stays put when the text changes, from its Alignment: 0 left, 1 centre, 2 right (Photoshop
     * anchors point text at its click point the same way). Lines are aligned to each other the same way.
     */
    fun pointAnchor(l: Layer): Int = when (layerValue("halign", l).lowercase()) {
        "hcenter", "center", "justcenter" -> 1
        "right", "justright" -> 2
        else -> 0
    }

    /** Natural size of a point text layer: its widest line, and its lines' height (vertical scale included). */
    fun pointSize(l: Layer): Pair<Float, Float> = pointLayout(l).size

    /**
     * Point text laid out by the New engine, so it takes the same tags and highlight editing as box text: never wraps,
     * lines aligned to each other by Alignment, Leading px or 120% of the size, tracking after each letter.
     */
    private class PointLayout(val engine: com.kyriedevles.turtleboxgx.text.NewTextEngine, val size: Pair<Float, Float>, val width: Float, val paint: TextPaint)
    private val pointLayouts = HashMap<String, PointLayout>()

    /**
     * Squeeze width of point text (Squeeze to width on): the widest it may be before it narrows sideways, as the card
     * name does (down to [ONE_LINE_MIN_SQUEEZE]); 0 means the layer's current width. Null when off.
     */
    private fun pointSqueeze(l: Layer): Float? {
        if (layerValue("squeeze", l) != "on") return null
        return layerValue("squeezew", l).toFloatOrNull()?.takeIf { it > 0f } ?: l.w.takeIf { it > 0f }
    }

    private fun pointLayout(l: Layer): PointLayout = pointLayouts.getOrPut(l.id + "|" + layerText(l) + "|" + pointSqueeze(l)) {
        val p = pointPaint(l)
        val tracking = p.letterSpacing
        val hscale = p.textScaleX
        // The engine applies tracking and horizontal scale itself.
        p.letterSpacing = 0f
        p.textScaleX = 1f
        val fm = p.fontMetrics
        val vs = layerValue("vscale", l).toFloatOrNull()?.takeIf { it > 0f }?.div(100f) ?: 1f
        val lead = pointLeading(l, p)
        val opt = TextOptions(
            fontScale = 100f, letterSpace = tracking, hScale = hscale * 100f, leadingPx = lead, justifyMode = 0, trackAfter = true,
        )
        val body = layerText(l).replace(Regex("<br>", RegexOption.IGNORE_CASE), "\n")
        val fontLookup: (String) -> android.graphics.Typeface? = { fn ->
            assets.font(layout.datas["namefonts"]?.items?.firstOrNull { it.first == fn }?.second ?: fn)
        }
        val tall = 100000f
        val probe = com.kyriedevles.turtleboxgx.text.NewTextEngine(body, p, tall, tall, opt, fontLookup = fontLookup, imageLookup = inlineImage)
        probe.fit()
        var w = probe.naturalWidth.coerceAtLeast(p.textSize * 0.5f)
        var useOpt = opt
        val sw = pointSqueeze(l)
        if (sw != null && w > sw) {
            // Too long for its squeeze width: narrower sideways (tracking stays, so measure again once).
            var k = sw / w
            for (pass in 0 until 2) {
                val kk = k.coerceIn(ONE_LINE_MIN_SQUEEZE, 1f)
                useOpt = opt.copy(hScale = hscale * 100f * kk)
                val pr = com.kyriedevles.turtleboxgx.text.NewTextEngine(body, p, tall, tall, useOpt, fontLookup = fontLookup, imageLookup = inlineImage)
                pr.fit()
                w = pr.naturalWidth.coerceAtLeast(p.textSize * 0.25f)
                if (w <= sw + 0.01f || kk <= ONE_LINE_MIN_SQUEEZE) break
                k = kk * sw / w
            }
        }
        val engine = com.kyriedevles.turtleboxgx.text.NewTextEngine(body, p, w + 0.01f, tall, useOpt, fontLookup = fontLookup, imageLookup = inlineImage)
        engine.fit()
        val lines = body.split('\n').size
        val h = (fm.descent - fm.ascent) + (lines - 1) * lead
        PointLayout(engine, w to h * vs, w, p)
    }

    /** Draws a text layer centred on (0, 0), unrotated. Returns its natural size. */
    private fun drawTextLayerContent(c: Canvas, l: Layer): Pair<Float, Float> {
        if (!TextLayers.isPoint(values, l.id)) {
            val e = TextLayers.boxElement(l, layout, values)
            drawText(c, e)
            return l.w to l.h
        }
        val pl = pointLayout(l)
        val (tw, th) = pl.size
        if (pointLines(l).all { it.isBlank() }) return tw to th
        val vs = layerValue("vscale", l).toFloatOrNull()?.takeIf { it > 0f }?.div(100f) ?: 1f
        val shift = layerValue("baseline", l).toFloatOrNull() ?: 0f
        val anchor = pointAnchor(l)
        val fx = if (masking) null else NameStyle.resolve(layerValue("style", l), layout, ctx.value("namepresets_user").takeIf { u -> !u.startsWith("{{") } ?: "")
        val engine = pl.engine
        c.save()
        c.translate(0f, -shift)
        c.scale(1f, vs, 0f, 0f)
        val top = -th / vs / 2f
        val left = -tw / 2f
        if (fx != null) {
            val glyphs = engine.glyphRects(left, top).filterNotNull()
            val block = RectF(left, top, left + tw, top + th / vs)
            val pat = if (glyphs.isEmpty()) null else RectF(glyphs.minOf { it.left }, top, glyphs.maxOf { it.right }, top + th / vs)
            NameFx.drawBlock(c, block, fx, curScale, layout.width, layout, assets, patRect = pat, fillAlpha = textFill, backdrop = backdrop) { cv -> engine.draw(cv, left, top, anchor) }
        } else {
            engine.draw(c, left, top, anchor)
        }
        c.restore()
        // Highlight editing: letter boxes in the layer's own frame (centre at 0, 0, before rotation), as for box text.
        probeName?.let { pn ->
            if (pn == "text_${TextLayers.tm(l.id)}") {
                val off = pointOffset(l, pl.size)
                fun tf(r: RectF) = RectF(r.left + off.first, off.second - shift + r.top * vs, r.right + off.first, off.second - shift + r.bottom * vs)
                probeRects = engine.glyphRects(left, top).map { it?.let(::tf) }.toTypedArray()
                probeText = engine.engineText
                probeOverset = false
                probeBox = RectF(-l.w / 2f, -l.h / 2f, l.w / 2f, l.h / 2f)
                probeLayer = probeLayerNow()
            }
        }
        return tw to th
    }

    /**
     * Where a point text layer's text sits in its box: the side its Alignment anchors stays at the box's side, and the
     * first line at the box's top, so editing the text grows it from there instead of from the middle.
     */
    private fun pointOffset(l: Layer, size: Pair<Float, Float>): Pair<Float, Float> {
        val dx = when (pointAnchor(l)) {
            1 -> 0f
            2 -> l.w / 2f - size.first / 2f
            else -> -l.w / 2f + size.first / 2f
        }
        return dx to (-l.h / 2f + size.second / 2f)
    }

    private fun drawTextLayer(c: Canvas, l: Layer) {
        val point = TextLayers.isPoint(values, l.id)
        val off = if (point) pointOffset(l, pointSize(l)) else 0f to 0f
        c.save()
        l.applyTo(c)
        c.translate(off.first, off.second)
        // With Layer Effects, Fill goes to the effects drawing (they stay at full strength); without, it is plain fading.
        val fill = if (masking) 1f else l.fill.coerceIn(0f, 1f)
        val styled = fill < 1f && NameStyle.resolve(layerValue("style", l), layout, ctx.value("namepresets_user").takeIf { u -> !u.startsWith("{{") } ?: "") != null
        val alpha = (l.opacity.coerceIn(0f, 1f) * (if (styled) 1f else fill) * 255).toInt()
        if (alpha < 255) c.saveLayerAlpha(null, alpha)
        textFill = if (styled) fill else 1f
        drawingLayer = l
        val size = try { drawTextLayerContent(c, l) } catch (e: Exception) { assets.missing.add("text layer failed: ${e.javaClass.simpleName}"); l.w to l.h }
        drawingLayer = null
        textFill = 1f
        c.restore()
        textSizes[l.id] = size
        // Tap area: the rotated box's bounds.
        val m = android.graphics.Matrix()
        m.postTranslate(off.first, off.second)
        m.postConcat(l.matrix())
        curParent?.let { m.postConcat(it.matrix()) }
        val r = RectF(-size.first / 2f, -size.second / 2f, size.first / 2f, size.second / 2f)
        m.mapRect(r)
        hits.add(Hit("layermenu_${TextLayers.tm(l.id)}", r))
        drawn++
    }

    /** A text layer alone on a transparent picture at its natural size (the preview moved while editing it on the card). */
    fun renderTextLayer(l: Layer, scale: Float): Pair<Bitmap, Pair<Float, Float>> {
        curScale = scale
        backdrop = null
        val size = if (TextLayers.isPoint(values, l.id)) pointSize(l) else l.w to l.h
        val bmp = Bitmap.createBitmap(Math.ceil((size.first * scale).toDouble()).toInt().coerceAtLeast(1), Math.ceil((size.second * scale).toDouble()).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.scale(scale, scale)
        c.translate(size.first / 2f, size.second / 2f)
        drawingLayer = l
        drawTextLayerContent(c, l)
        drawingLayer = null
        return bmp to size
    }

    /** Small "Card Name" samples of name styles (for the Name Style panel), drawn with the layout's name font and colour. */
    /** The card's own text of the element styled by [key] (a namestyle setting), tags and all; "" when none. */
    fun styledText(key: String): String {
        val rx = Regex("\\{\\{\\s*" + Regex.escape(key) + "\\s*\\}\\}")
        val e = layout.elements.firstOrNull { el -> el.options["namestyle"]?.let { rx.containsMatchIn(it) } == true } ?: return ""
        return ctx.sub(e.resolve("text", ctx, e.text) ?: "")
    }

    fun previewName(maps: List<Map<String, String>?>, w: Int, h: Int, sample: String = "Card Name", fontFile: String? = null, color: Int? = null): List<Bitmap> {
        val e = layout.elements.firstOrNull { it.options.containsKey("namestyle") }
        val out = ArrayList<Bitmap>()
        val font = e?.let { pick(it.fonts) }
        for (m in maps) {
            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val c = Canvas(bmp)
            val paint = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG or Paint.LINEAR_TEXT_FLAG)
            val picked = e?.let { ctx.sub(it.options["fontpick"] ?: "").trim().takeIf { v -> v.isNotEmpty() } }
            (fontFile ?: picked ?: font?.name)?.let { f -> assets.font(f)?.let { paint.typeface = it } }
            paint.color = color ?: try {
                Color.parseColor(ctx.sub(e?.let { pick(it.colors) } ?: "#000000").trim())
            } catch (ex: Exception) {
                Color.BLACK
            }
            paint.textSize = font?.size ?: 50f
            m?.get("font")?.takeIf { it.isNotBlank() }?.let { fn ->
                val file = layout.datas["namefonts"]?.items?.firstOrNull { it.first == fn }?.second ?: fn
                assets.font(file)?.let { paint.typeface = it }
            }
            val tw = exactWidth(paint, sample)
            val k = ((w - 16f) / (tw + 8f)).coerceAtMost(h / (paint.textSize * 1.5f))
            lastPreviewScale = k
            c.scale(k, k)
            val wu = w / k
            val hu = h / k
            val fm = paint.fontMetrics
            val x = (wu - tw) / 2f
            val tb = android.graphics.Rect()
            paint.getTextBounds(sample, 0, sample.length, tb)
            val y = hu / 2f - (tb.top + tb.bottom) / 2f
            if (m != null) {
                val blends = m.entries.any { (key, v) -> key.contains("blend") && v != "normal" }
                if (blends) bmp.eraseColor(Color.parseColor("#8a8a90"))
                NameFx.draw(c, sample, x, y, paint, RectF(0f, 0f, wu, hu), tw, m, k, layout.width, layout, assets, backdrop = if (blends) bmp else null)
            } else {
                c.drawText(sample, x, y, paint)
            }
            out.add(bmp)
        }
        return out
    }

    /**
     * An element's Layer Effects: the card's choice (`<namestyle>`), else, while that is Auto or there is none, the
     * layout's `<layerstyle>`.
     */
    private fun elementStyle(e: Element): Map<String, String>? {
        fun read(raw: String) = NameStyle.resolve(raw, layout, ctx.value("namepresets_user").takeIf { u -> !u.startsWith("{{") } ?: "")
        val chosen = (e.resolve("namestyle", ctx, null) ?: e.options["namestyle"]?.let { ctx.sub(it) })?.let { read(it) }
        return chosen ?: e.layerStyleFor(ctx)?.let { read(it) }
    }

    private fun <T> pick(list: List<Cond<T>>): T? {
        for (cnd in list) {
            val w = cnd.whenExpr
            if (w == null || Expr.eval(w, ctx)) return cnd.value
        }
        return null
    }

    /**
     * `<blend>` on an image element: Photoshop's blend mode for that picture, since a PNG can't keep one (for example
     * `multiply` for a shadow or glow that should tint itself to the card under it). Android 10 and later only;
     * older phones draw it Normal. Null = Normal.
     */
    private fun blendOf(e: Element): android.graphics.BlendMode? =
        BlendList.parse(e.resolve("blend", ctx, null)).firstNotNullOfOrNull { modeOf(it.mode) }

    /** The steps of an image's `<blend>` (see [BlendList]); empty = draw it once, Normal. */
    private fun blendSteps(e: Element): List<BlendList.Step> = BlendList.parse(e.resolve("blend", ctx, null))

    private fun modeOf(v: String): android.graphics.BlendMode? {
        if (android.os.Build.VERSION.SDK_INT < 29) return null
        return when (v) {
            "normal" -> android.graphics.BlendMode.SRC_OVER
            "multiply" -> android.graphics.BlendMode.MULTIPLY
            "screen" -> android.graphics.BlendMode.SCREEN
            "overlay" -> android.graphics.BlendMode.OVERLAY
            "darken" -> android.graphics.BlendMode.DARKEN
            "lighten" -> android.graphics.BlendMode.LIGHTEN
            "colordodge" -> android.graphics.BlendMode.COLOR_DODGE
            "colorburn" -> android.graphics.BlendMode.COLOR_BURN
            "hardlight" -> android.graphics.BlendMode.HARD_LIGHT
            "softlight" -> android.graphics.BlendMode.SOFT_LIGHT
            "difference" -> android.graphics.BlendMode.DIFFERENCE
            "exclusion" -> android.graphics.BlendMode.EXCLUSION
            "hue" -> android.graphics.BlendMode.HUE
            "saturation" -> android.graphics.BlendMode.SATURATION
            "color", "colour" -> android.graphics.BlendMode.COLOR
            "luminosity" -> android.graphics.BlendMode.LUMINOSITY
            "lineardodge", "add" -> android.graphics.BlendMode.PLUS
            else -> null
        }
    }

    /** Inline pictures each text element drew in this render (see `<clipto>name:images</clipto>`). */
    private val inlineShapes = HashMap<Element, MutableList<Pair<Bitmap, RectF>>>()

    /** The picture an `<img=path>` text tag asks for: a card file or a layout file. */
    private val inlineImage: (String) -> Bitmap? = { path -> assets.bitmap(path.trim()) }

    /** The element `<clipto>` names: by its `id`, else by the comment above it ("artwork image" = `artwork-image`). */
    private fun elementNamed(name: String): Element? {
        val n = name.trim().lowercase()
        return layout.elements.firstOrNull { it.attrs["id"]?.lowercase() == n }
            ?: layout.elements.firstOrNull { it.label?.trim()?.lowercase()?.replace(Regex("\\s+"), "-") == n }
    }

    /**
     * The elements a `<clipto>` value names: one name, several separated by commas, or a name ending in `*` for every
     * element whose id starts with it (`star-*`).
     */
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

    private var curOvr: Map<String, ElementOverrides.Ovr> = emptyMap()
    private val tintCache = LinkedHashMap<String, Bitmap>()

    /**
     * `<tint>#rrggbb</tint>`: the picture dyed that colour as ygocarder dyes foil (greyscale, the colour laid on with
     * Overlay, kept to the picture's shape). Blank or not a colour = no tint. Android 10 and later.
     */
    private fun tinted(e: Element, key: String, bmp: Bitmap): Bitmap {
        val t = e.resolve("tint", ctx, null)?.trim().orEmpty().removePrefix("#")
        if (!Regex("[0-9a-fA-F]{6}").matches(t) || android.os.Build.VERSION.SDK_INT < 29) return bmp
        tintCache["$key|$t"]?.let { return it }
        val out = Bitmap.createBitmap(bmp.width, bmp.height, Bitmap.Config.ARGB_8888)
        val cv = Canvas(out)
        val grey = android.graphics.ColorMatrix().apply { setSaturation(0f) }
        cv.drawBitmap(bmp, 0f, 0f, Paint(Paint.FILTER_BITMAP_FLAG).apply { colorFilter = android.graphics.ColorMatrixColorFilter(grey) })
        cv.drawRect(0f, 0f, bmp.width.toFloat(), bmp.height.toFloat(), Paint().apply {
            color = Color.parseColor("#$t")
            blendMode = android.graphics.BlendMode.OVERLAY
        })
        cv.drawBitmap(bmp, 0f, 0f, Paint().apply { xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.DST_IN) })
        if (tintCache.size >= 6) tintCache.remove(tintCache.keys.first())
        tintCache["$key|$t"] = out
        return out
    }

    /** Opacity the card's own settings give a background (the Extended and Overframe pictures), in 0..1, or null. */
    private fun cardOpacity(e: Element, ctx: Ctx): Float? {
        // <opacity when="...">: percent, 0 to 100, as the Extended and Overframe sliders.
        e.resolve("opacity", ctx, null)?.let { v -> v.toFloatOrNull()?.let { return (it / 100f).coerceIn(0f, 1f) } }
        val key = when (e.attrs["id"]) {
            "extended-bg" -> "extopacity"
            "overframe-bg" -> "overopacity"
            else -> return null
        }
        return ctx.value(key).toFloatOrNull()?.div(100f)
    }

    /** Where and how an image element's picture goes on this card. */
    private class ImgGeo(val bmp: Bitmap?, val crop: android.graphics.Rect?, val rect: RectF, val dest: RectF, val clip: Boolean, val key: String = "")

    private fun imageGeo(e: Element, size0: Rect4): ImgGeo {
        // A shared element's box stretches from the first card's window to the last one's; each card draws its part.
        val span = e in spanned
        val sp = spread
        val at = card
        val size = if (span && sp != null && at != null) Rect4(
            size0.left + (sp.minX - at.x) * layout.width, size0.top + (sp.minY - at.y) * layout.height,
            size0.width + (sp.cols - 1) * layout.width, size0.height + (sp.rows - 1) * layout.height,
        ) else size0
        var rect = RectF(size.left, size.top, size.left + size.width, size.top + size.height)
        val src = pick(e.srcs) ?: return ImgGeo(null, null, rect, rect, false)
        val key = ctx.sub(src)
        val raw = assets.bitmap(key) ?: return ImgGeo(null, null, rect, rect, false)
        val bmp = tinted(e, key, raw)
        var dest = rect
        // <crop>left,top,width,height</crop>: only that part of the picture (in its own pixels) is drawn. It keeps its
        // shape: scaled to cover the box and trimmed to it (or fitted inside it with scaleType FIT_CENTER).
        val crop = parseBox(e.resolve("crop", ctx))?.let { b ->
            android.graphics.Rect(
                b.left.toInt().coerceIn(0, bmp.width - 1), b.top.toInt().coerceIn(0, bmp.height - 1),
                (b.left + b.width).toInt().coerceIn(1, bmp.width), (b.top + b.height).toInt().coerceIn(1, bmp.height),
            ).takeIf { it.width() > 0 && it.height() > 0 }
        }
        val sw = (crop?.width() ?: bmp.width).toFloat()
        val sh = (crop?.height() ?: bmp.height).toFloat()
        // With a crop, <size> may leave out width and/or height: the piece keeps the scale it has on a full-card
        // picture (card width / picture width), or the missing side follows the given one, so its shape is kept.
        if (crop != null && (size.width <= 0f || size.height <= 0f)) {
            val k0 = layout.width / bmp.width
            val w = when {
                size.width > 0f -> size.width
                size.height > 0f -> size.height * sw / sh
                else -> sw * k0
            }
            val h = if (size.height > 0f) size.height else w * sh / sw
            rect = RectF(size.left, size.top, size.left + w, size.top + h)
            dest = rect
        }
        val fit = e.resolve("scaleType", ctx).equals("FIT_CENTER", ignoreCase = true)
        // Spanned pictures cover their box without stretching, whatever shape they are.
        if ((fit || crop != null || span) && sw > 0f && sh > 0f) {
            val k = if (fit) minOf(rect.width() / sw, rect.height() / sh) else maxOf(rect.width() / sw, rect.height() / sh)
            val w = sw * k
            val h = sh * k
            dest = RectF(rect.centerX() - w / 2f, rect.centerY() - h / 2f, rect.centerX() + w / 2f, rect.centerY() + h / 2f)
        }
        return ImgGeo(bmp, crop, rect, dest, (crop != null || span) && !fit, key)
    }

    private fun paintPicture(c: Canvas, g: ImgGeo, paint: Paint) {
        val bmp = g.bmp ?: return
        if (g.clip) {
            c.save()
            c.clipRect(g.rect)
            Mip.draw(c, g.key, bmp, g.crop, g.dest, paint)
            c.restore()
        } else Mip.draw(c, g.key, bmp, g.crop, g.dest, paint)
    }

    /** The area an element's shape can cover (its box and its picture), so a clipped layer is no bigger than needed. */
    private fun shapeBounds(e: Element): RectF? {
        val size = pick(e.sizes) ?: return null
        val g = imageGeo(e, size)
        return RectF(g.rect).apply { union(g.dest) }
    }

    /** Draws an element's background and picture plainly, as the shape another element is clipped to. */
    private fun drawShape(c: Canvas, e: Element) {
        val size = pick(e.sizes) ?: return
        val g = imageGeo(e, size)
        e.resolve("background", ctx)?.let { bg ->
            try { c.drawRect(g.rect, Paint().apply { color = Color.parseColor(bg) }) } catch (ex: IllegalArgumentException) { }
        }
        paintPicture(c, g, Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))
    }

    private fun drawImage(c: Canvas, e: Element, opacity: Float = 1f) {
        // <clipto>name</clipto>: drawn only where that element is (its picture's shape, and its background box if it
        // has one). Without a <size> of its own it covers that element's box. Not drawn when that element is not.
        val clipName = e.resolve("clipto", ctx, null)?.trim()?.takeIf { it.isNotEmpty() }
        // "name:images": the inline pictures (<img=...>) that text element drew, e.g. the Spell/Trap icon.
        val parts = clipName?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() } ?: emptyList()
        val imageClips = parts.filter { it.endsWith(":images", ignoreCase = true) }
            .flatMap { n -> elementsNamed(n.dropLast(7)).filter { it !== e && shown(it) }.flatMap { inlineShapes[it] ?: emptyList() } }
        val elementNames = parts.filterNot { it.endsWith(":images", ignoreCase = true) }.joinToString(",")
        val targets = if (elementNames.isEmpty()) emptyList() else elementsNamed(elementNames).filter { it !== e && shown(it) }
        if (clipName != null && targets.isEmpty() && imageClips.isEmpty()) return
        val target = targets.firstOrNull()
        val imageBox = imageClips.map { it.second }.reduceOrNull { a, b -> RectF(a).apply { union(b) } }
        val size = pick(e.sizes) ?: target?.let { pick(it.sizes) }
            ?: imageBox?.let { Rect4(it.left, it.top, it.width(), it.height()) } ?: return
        val g = imageGeo(e, size)
        val click = e.resolve("click", ctx)
        e.resolve("background", ctx)?.let { bg ->
            try {
                val p = Paint().apply { color = Color.parseColor(bg) }
                c.drawRect(g.rect, p)
            } catch (ex: IllegalArgumentException) {
            }
        }
        if (g.bmp == null) {
            click?.let { hits.add(Hit(it, g.rect)) }
            return
        }
        // <layerstyle> / <namestyle> on a picture: effects around the picture's shape.
        val style = if (masking || target != null || imageClips.isNotEmpty()) null else elementStyle(e)
        if (style != null) {
            val area = RectF(if (g.clip) g.rect else g.dest)
            val a = (opacity.coerceIn(0f, 1f) * 255).toInt()
            val group = if (a < 255) c.saveLayerAlpha(null, a) else -1
            val mode = blendSteps(e).firstNotNullOfOrNull { modeOf(it.mode) }
            val blendLayer = if (mode != null && android.os.Build.VERSION.SDK_INT >= 29) c.saveLayer(null, Paint().apply { blendMode = mode }) else -1
            NameFx.drawBlock(c, area, style, curScale, layout.width, layout, assets, recolor = false, backdrop = backdrop) { cv ->
                paintPicture(cv, g, Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))
            }
            if (blendLayer >= 0) c.restoreToCount(blendLayer)
            if (group >= 0) c.restoreToCount(group)
            click?.let { hits.add(Hit(it, if (g.clip) g.rect else g.dest)) }
            drawn++
            return
        }
        // <blend>: one mode, or a list drawn once per entry ("color-dodge 66, multiply 64").
        val steps = blendSteps(e).ifEmpty { listOf(BlendList.Step("normal", 1f)) }
        for (st in steps) {
            val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
            val a = opacity.coerceIn(0f, 1f) * st.opacity
            if (a < 1f) paint.alpha = (a * 255).toInt()
            modeOf(st.mode)?.let { if (android.os.Build.VERSION.SDK_INT >= 29) paint.blendMode = it }
            if (target != null || imageClips.isNotEmpty()) {
                // The clip shape and the picture inside it are made in their own layer, which then goes on the card
                // with this step's blend and opacity.
                val bounds = (targets.mapNotNull { shapeBounds(it) } + listOfNotNull(imageBox)).reduceOrNull { a, b -> RectF(a).apply { union(b) } }
                val saved = c.saveLayer(bounds, paint)
                for (t in targets) drawShape(c, t)
                val mp = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
                for ((b, r) in imageClips) Mip.draw(c, "clip", b, null, r, mp)
                paintPicture(c, g, Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG).apply {
                    xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.SRC_IN)
                })
                c.restoreToCount(saved)
            } else paintPicture(c, g, paint)
        }
        click?.let { hits.add(Hit(it, if (g.clip) g.rect else g.dest)) }
        drawn++
    }

    /** "left,top,width,height" as typed into a box option, or null. */
    private fun parseBox(v: String?): Rect4? {
        val p = v?.split(',')?.mapNotNull { it.trim().toFloatOrNull() } ?: return null
        return if (p.size == 4 && p[2] > 0f && p[3] > 0f) Rect4(p[0], p[1], p[2], p[3]) else null
    }

    private fun drawText(c: Canvas, e: Element) {
        var size = pick(e.sizes) ?: return
        // A text element with boxdata="name" can be moved and resized by the user; the card keeps the new box.
        e.attrs["boxdata"]?.let { bd ->
            boxes[bd] = RectF(size.left, size.top, size.left + size.width, size.top + size.height)
            parseBox(values.inherited(bd))?.let { size = it }
        }
        e.resolve("click", ctx)?.let { hits.add(Hit(it, RectF(size.left, size.top, size.left + size.width, size.top + size.height))) }
        var text = ctx.sub(e.resolve("text", ctx, e.text) ?: "")
        if (text.isBlank()) return
        // Whole-box character styles from <allcaps> and <italic> children (values "on" or "off").
        fun flag(key: String) = ctx.sub(e.options[key] ?: "").trim().equals("on", ignoreCase = true)
        if (flag("allcaps")) text = com.kyriedevles.turtleboxgx.text.uppercaseOutsideTags(text)
        val font = pick(e.fonts)
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG or Paint.LINEAR_TEXT_FLAG)
        if (android.os.Build.VERSION.SDK_INT >= 33) paint.hinting = Paint.HINTING_OFF
        // <fontpick>{{font_id}}</fontpick> (the Font row of a <textmenu> menu): a chosen font file wins over <font name>.
        val picked = ctx.sub(e.options["fontpick"] ?: "").trim().takeIf { it.isNotEmpty() }
        if (picked != null) assets.font(picked)?.let { paint.typeface = it }
        if (picked == null) font?.let { f ->
            val tf = assets.font(f.name)
            if (tf != null) paint.typeface = tf
            if (f.name.contains("LINK", ignoreCase = true)) notes.add("LINK font ${f.name}: ${if (tf != null) "loaded" else "NOT loaded"}, text \"$text\"")
        }
        if (font?.style?.contains("bold", ignoreCase = true) == true) paint.isFakeBoldText = true
        if (font?.style?.contains("italic", ignoreCase = true) == true || flag("italic")) paint.textSkewX = -0.25f
        paint.color = try {
            Color.parseColor(ctx.sub(pick(e.colors) ?: "#000000").trim())
        } catch (ex: IllegalArgumentException) {
            Color.BLACK
        }
        val fontSize = font?.size ?: 12f
        paint.textSize = fontSize

        // Same rules as the old app: align tokens become Android gravity flags. Without a vertical token the
        // text sits at the top (TextView adds TOP), and "top"/"bottom" are not recognised, so they count as top.
        val flags = ctx.sub(pick(e.aligns) ?: "left").lowercase().split('|').map { it.trim() }
        // Photoshop's paragraph alignments:
        // ragleft = Left (ragged), justcenter / justright = Justify Last Centred / Right, justall = Justify All.
        // Plain "left" keeps its old meaning, which is Justify Last Left.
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
        var v = when {
            "vcenter" in flags || "center" in flags || "center_vertical" in flags -> 0.5f
            else -> 0f
        }
        e.options["valign"]?.let { raw ->
            ctx.sub(raw).toFloatOrNull()?.let { v = it }
        }
        ctx.sub(e.options["weight"] ?: "").toFloatOrNull()?.let { w ->
            if (w > 0f) {
                paint.style = Paint.Style.FILL_AND_STROKE
                paint.strokeJoin = Paint.Join.ROUND
                paint.strokeWidth = fontSize * w / 1000f
            }
        }

        // <namestyle when="...">: the first matching child wins (e.g. Foil Gold for an "auto" name on a gold card).
        val nameFx: Map<String, String>? = if (masking) null else elementStyle(e)
        if (singleLine && nameFx != null) {
            nameFx["font"]?.takeIf { it.isNotBlank() }?.let { fn ->
                val file = layout.datas["namefonts"]?.items?.firstOrNull { it.first == fn }?.second ?: fn
                assets.font(file)?.let { paint.typeface = it }
            }
        }
        // One-line text with <textmenu> goes through the New engine below (tags, Character settings).
        // (or <engine>new</engine>: the same drawing without adding menu settings, e.g. for ATK/DEF labels)
        val newOneLine = singleLine && (e.options.containsKey("textmenu") || ctx.sub(e.options["engine"] ?: "").trim().equals("new", ignoreCase = true))
        if (singleLine && !newOneLine) {
            val measured = exactWidth(paint, text)
            if (measured > size.width && measured > 0f) paint.textScaleX = (size.width / measured).coerceAtLeast(ONE_LINE_MIN_SQUEEZE)
            val drawW = exactWidth(paint, text)
            val fm = paint.fontMetrics
            val lineH = fm.bottom - fm.top
            val x = when (h) {
                2 -> size.left + size.width - drawW
                1 -> size.left + (size.width - drawW) / 2f
                else -> size.left
            }
            val y = size.top + (size.height - lineH) * v - fm.top
            if (nameFx != null) {
                NameFx.draw(c, text, x, y, paint, RectF(size.left, size.top, size.left + size.width, size.top + size.height), drawW, nameFx, curScale, layout.width, layout, assets, fillAlpha = textFill, backdrop = backdrop)
            } else {
                c.drawText(text, x, y, paint)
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
            minSizePct = num("minsize"),
            maxSizePct = num("maxsize"),
            minLines = num("minline"),
            justify = num("justify"),
            lastStretch = num("justifylast"),
            flow = num("justifyflow"),
            // Size in px (as in Photopea) turns into the same percent of the layout's font size that Size % uses.
            fontScale = num("sizepx").takeIf { it > 0f }?.let { it * 100f / fontSize } ?: num("fontscale"),
            letterSpace = num("letterspace") + num("tracking") / 1000f,
            hScale = num("hscale").takeIf { it > 0f } ?: 100f,
            vScale = num("vscale").takeIf { it > 0f } ?: 100f,
            baselineShift = num("baseline"),
            wordSpace = num("wordspace").takeIf { it > 0f } ?: 100f,
            leadingPx = num("leadingpx"),
            spacing = spacing,
            indentLeft = num("indentleft"),
            indentRight = num("indentright"),
            indentFirst = num("indentfirst"),
            spaceBefore = num("spacebefore"),
            spaceAfter = num("spaceafter"),
            wordSpaceMin = num("wordspacemin"),
            wordSpaceMax = num("wordspacemax"),
            composer = if (ctx.sub(e.options["composer"] ?: "").trim().equals("everyline", ignoreCase = true) || num("composer") >= 1f) 1 else 0,
            photoshopFirstBaseline = ctx.sub(e.options["firstbaseline"] ?: "").trim().equals("photoshop", ignoreCase = true),
            justifyMode = justifyMode,
            hideOverflow = ctx.sub(e.options["overflow"] ?: "").trim().equals("hide", ignoreCase = true),
            autoLeading = ctx.sub(e.options["autoleading"] ?: "").trim().equals("photoshop", ignoreCase = true),
            trackAfter = ctx.sub(e.options["trackingside"] ?: "").trim().equals("after", ignoreCase = true),
        )
        var body = indentText(text, num("indent"))
        // keepWord: do not break inside a word. The line breaker allows a break after "/", so glue it with a word joiner.
        // Not after the "/" of a closing tag (</i>, </b>): the joiner would break the tag before the engine reads it.
        if (e.resolve("keepWord", ctx) == "true") body = body.replace(Regex("(?<!<)/"), "/\u2060")
        // <materials>: drawn as the text's first paragraph, as in the Photoshop template (cards move the value into the
        // text when they open; see MainActivity.migrateMaterials). The old separate row is no longer used.
        ctx.sub(e.options["materials"] ?: "").replace("\n", " ").trim().takeIf { it.isNotEmpty() && !it.startsWith("{{") }?.let { body = "$it\n$body" }
        val mats = ""
        val matPct = 100f
        val matWidthPct = 100f
        val matLinePct = 100f
        // <font=name> in the card text: a name from the layout's `namefonts` list, else a font file name.
        val fontLookup: (String) -> android.graphics.Typeface? = { fn ->
            assets.font(layout.datas["namefonts"]?.items?.firstOrNull { it.first == fn }?.second ?: fn)
        }
        // Fit steps: <fitsteps>on</fitsteps> with <fitstep1>..<fitstep6> ("size px / leading px / tracking") and
        // <fitsqueeze> (squeeze limits in % for 1 / 2 / 3+ paragraphs).
        val steps = if (ctx.sub(e.options["fitsteps"] ?: "").trim().equals("on", ignoreCase = true))
            (1..com.kyriedevles.turtleboxgx.text.MAX_FIT_STEPS).mapNotNull { com.kyriedevles.turtleboxgx.text.parseFitStep(ctx.sub(e.options["fitstep$it"] ?: "")) }
        else emptyList()
        // <fitforce> (1-based step, 0 = automatic), <fitlone>on</fitlone>, <fitprefer> (squeeze %, 0 = off).
        val policy = com.kyriedevles.turtleboxgx.text.FitPolicy(
            force = ctx.sub(e.options["fitforce"] ?: "").trim().toFloatOrNull()?.toInt() ?: 0,
            avoidLone = ctx.sub(e.options["fitlone"] ?: "").trim().equals("on", ignoreCase = true),
            preferPct = ctx.sub(e.options["fitprefer"] ?: "").trim().toFloatOrNull()?.coerceIn(0f, 100f) ?: 0f,
        )
        val squeeze = ctx.sub(e.options["fitsqueeze"] ?: "").split('/', ',', ' ', ';').mapNotNull { it.trim().toFloatOrNull() }.filter { it > 0f }
        if (newOneLine) {
            drawOneLine(c, e, body, paint, size, opt, fontLookup, nameFx, h, v)
            drawn++
            return
        }
        val engine = com.kyriedevles.turtleboxgx.text.NewTextEngine(body, paint, size.width, size.height, opt, mats, matPct, matWidthPct, matLinePct, fontLookup, steps, squeeze, policy, inlineImage)
        val used = engine.fit()
        publishFit(e, opt, engine, steps.size)
        val top = size.top + (size.height - used).coerceAtLeast(0f) * v
        if (nameFx != null) {
            // Name Style effects (outline, shadow, gradient...) around the whole block of lines.
            val block = RectF(size.left, minOf(size.top, top), size.left + size.width, maxOf(size.top + size.height, top + used))
            NameFx.drawBlock(c, block, nameFx, curScale, layout.width, layout, assets, fillAlpha = textFill, backdrop = backdrop) { cv -> engine.draw(cv, size.left, top, h) }
        } else {
            engine.imageSink = { b, r -> inlineShapes.getOrPut(e) { ArrayList() }.add(b to RectF(r)) }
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
                probeOverset = engine.hiddenLines > 0
                probeBox = RectF(size.left, size.top, size.left + size.width, size.top + size.height)
                probeLayer = probeLayerNow()
            }
        }
        drawn++
    }

    /**
     * One-line text through the New engine (`singleline="true"` with `<textmenu>`): never wraps, keeps its size (the
     * layout's, or Font Size), and squeezes sideways to the box width when too long (down to [ONE_LINE_MIN_SQUEEZE]), as the
     * plain one-line path does. Placed vertically like that path too, so turning it on does not move the line.
     */
    private fun drawOneLine(
        c: Canvas, e: Element, raw: String, paint: TextPaint, size: Rect4, opt0: TextOptions,
        fontLookup: (String) -> android.graphics.Typeface?, nameFx: Map<String, String>?, h: Int, v: Float,
    ) {
        var body = raw.replace(Regex("<br>", RegexOption.IGNORE_CASE), " ").replace('\n', ' ')
        // <slashspace> / <capspace> (1/1000 em): extra room after each "/" and after a capital that starts a small-caps
        // word, as the template's type line has (it builds "[ Dragon / Fusion ]" from separately sized pieces). Tracking
        // then sits after each letter, as in Photoshop.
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
        val probe = com.kyriedevles.turtleboxgx.text.NewTextEngine(body, paint, tall, tall, base, fontLookup = fontLookup, imageLookup = inlineImage)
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
            val p = com.kyriedevles.turtleboxgx.text.NewTextEngine(body, paint, tall, tall, opt, fontLookup = fontLookup, imageLookup = inlineImage)
            p.fit()
            w = p.naturalWidth
            if (w <= size.width + 0.01f || squeeze <= ONE_LINE_MIN_SQUEEZE) break
            squeeze = (squeeze * size.width / w).coerceAtLeast(ONE_LINE_MIN_SQUEEZE)
            opt = base.copy(hScale = hs0 * squeeze)
        }
        // A hair wider than the line so it never wraps.
        val bw = maxOf(size.width, w) + 0.01f
        val left = size.left + (size.width - bw) * h / 2f
        val engine = com.kyriedevles.turtleboxgx.text.NewTextEngine(body, paint, bw, tall, opt, fontLookup = fontLookup, imageLookup = inlineImage)
        engine.fit()
        val sp = TextPaint(paint).apply { textSize = paint.textSize * base.fontScale / 100f }
        val fm = sp.fontMetrics
        val baseline = size.top + (size.height - (fm.bottom - fm.top)) * v - fm.top
        val top = baseline - engine.firstBaseline
        if (nameFx != null) {
            // Gradients and patterns stretch over the letters, as on the plain one-line path, not the whole box.
            val glyphs = engine.glyphRects(left, top).filterNotNull()
            val plain = engine.engineText.replace('\u2028', ' ')
            val ink = android.graphics.Rect().also { sp.getTextBounds(plain, 0, plain.length, it) }
            val pat = if (glyphs.isEmpty()) null else RectF(glyphs.minOf { it.left }, baseline + ink.top - 1f, glyphs.maxOf { it.right }, baseline + ink.bottom + 1f)
            NameFx.drawBlock(c, RectF(size.left, size.top, size.left + size.width, size.top + size.height), nameFx, curScale, layout.width, layout, assets, patRect = pat, fillAlpha = textFill, backdrop = backdrop) { cv ->
                engine.draw(cv, left, top, h)
            }
        } else {
            engine.imageSink = { b, r -> inlineShapes.getOrPut(e) { ArrayList() }.add(b to RectF(r)) }
            engine.draw(c, left, top, h)
        }
        probeName?.let { pn ->
            if (e.text.contains("{{$pn}}")) {
                probeRects = engine.glyphRects(left, top)
                probeText = engine.engineText
                probeOverset = false
                probeBox = RectF(size.left, size.top, size.left + size.width, size.top + size.height)
                probeLayer = probeLayerNow()
            }
        }
    }

    /**
     * Wraps each "/" and each capital followed by a lower-case letter (outside tags) in a `<kern>` tag, so it gets
     * [slashEm] / [capEm] extra room after it. Letters already inside a `<kern>` of the user's own are left alone.
     */
    internal fun typeLineSpacing(s: String, slashEm: Float, capEm: Float): String {
        fun fmt(f: Float) = if (f == f.toInt().toFloat()) f.toInt().toString() else f.toString()
        // Visible characters with their index in s, and which of them already have a kern of their own.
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
            if (x != null) sb.append("<kern=").append(fmt(x)).append('>').append(s[k]).append("</kern>") else sb.append(s[k])
        }
        return sb.toString()
    }

    /**
     * Tell the edit menu what fit steps chose, through the menu fields named in this box's option tags
     * (`<sizepx>{{sizepx_effect}}</sizepx>` and so on). Only boxes that have fit steps written in take part.
     */
    private fun publishFit(e: Element, opt: TextOptions, engine: com.kyriedevles.turtleboxgx.text.NewTextEngine, stepCount: Int) {
        val hasSteps = (1..com.kyriedevles.turtleboxgx.text.MAX_FIT_STEPS).any { com.kyriedevles.turtleboxgx.text.parseFitStep(ctx.sub(e.options["fitstep$it"] ?: "")) != null }
        if (!hasSteps) return
        val refRx = Regex("^\\s*\\{\\{\\s*([A-Za-z0-9_]+)\\s*\\}\\}\\s*$")
        fun ref(key: String): String? = e.options[key]?.let { refRx.find(it)?.groupValues?.get(1) }
        val g = AutoFit.Group(ref("sizepx"), ref("leadingpx"), ref("tracking"), ref("hscale"))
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

    /** First-line indent: non-breaking spaces at the start of every paragraph, like the old app (1 to 8). */
    private fun indentText(s: String, amount: Float): String {
        val n = (amount + 0.5f).toInt().coerceAtMost(8)
        if (amount <= 0f || n < 1) return s
        val pad = "\u00a0".repeat(n)
        return pad + s.replace("\n", "\n" + pad)
    }
}
