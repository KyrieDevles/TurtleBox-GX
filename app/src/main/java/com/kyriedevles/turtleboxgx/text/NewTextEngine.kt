package com.kyriedevles.turtleboxgx.text

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Build
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.style.StyleSpan
import com.kyriedevles.turtleboxgx.TextOptions
import com.kyriedevles.turtleboxgx.exactWidth

private class StyledTextView(val text: String, val styles: IntArray)

private fun spanStyle(v: Int): Int = when (v and 3) {
    1 -> Typeface.BOLD
    2 -> Typeface.ITALIC
    3 -> Typeface.BOLD_ITALIC
    else -> Typeface.NORMAL
}

// Super/subscript and small caps proportions. These are InDesign's documented defaults (58.3% size, 33.3% shift, 70% small
// caps); Photoshop's own values were not checked, so they are named here to be easy to change.
private const val SCRIPT_SIZE = 0.583f
private const val SCRIPT_SHIFT = 0.333f
private const val SMALL_CAPS_SIZE = 0.7f
// Photoshop's Auto Leading: 120% of the size.
private const val AUTO_LEADING = 1.2f

/** Calls [block] for each stretch of text[from, to) that is all lowercase or all not lowercase. */
private inline fun runsByCase(text: String, from: Int, to: Int, block: (Int, Int, Boolean) -> Unit) {
    var a = from
    while (a < to) {
        val lower = text[a].isLowerCase()
        var b = a + 1
        while (b < to && text[b].isLowerCase() == lower) b++
        block(a, b, lower)
        a = b
    }
}

/** [Metrics] read from a real paint. The same paints draw the text, so measuring and drawing cannot disagree. */
class PaintMetrics(
    base: TextPaint,
    private val size: Float,
    scaleX: Float,
    private val extras: List<RunExtra> = emptyList(),
    private val fonts: (String) -> Typeface? = { null },
    /** The box's Horizontal Scale (1 = 100%). A <scale=..> run is absolute, like Photoshop's: it replaces this. */
    private val boxHScale: Float = 1f,
    /** Finds the picture an <img=path> asks for; null draws nothing (its space stays). */
    private val images: (String) -> android.graphics.Bitmap? = { null },
) : Metrics {
    private val plain = TextPaint(base).also { it.textSize = size; it.textScaleX = scaleX }
    private val boxScaleX = scaleX
    private val cache = HashMap<Int, TextPaint>()
    private val smallCache = HashMap<Int, TextPaint>()
    private val fm = plain.fontMetrics
    private val fmi = plain.fontMetricsInt

    /** What a style id carries beyond bold and italic, or null. */
    fun extra(style: Int): RunExtra? = extraOf(style, extras)

    private fun build(style: Int, sizeMul: Float): TextPaint {
        val ex = extra(style)
        val p = TextPaint(plain)
        ex?.font?.let { f -> fonts(f)?.let { p.typeface = it } }
        val k = style and 3
        val fileFont = p.typeface
        if (k != 0) StyleSpan(spanStyle(k)).updateDrawState(p)
        // Bold / italic make a new typeface: it keeps the font file's underline and strikethrough positions.
        if (fileFont != null && p.typeface !== fileFont) FontLines.alias(p.typeface, fileFont)
        ex?.color?.let { p.color = it }
        var mul = sizeMul
        if (ex != null && ex.script != 0) mul *= SCRIPT_SIZE
        // <size=..> and <scale=..> runs.
        p.textSize = (ex?.sizeAt(size) ?: size) * mul
        if (ex != null && ex.scale > 0f) p.textScaleX = boxScaleX * ex.scale / 100f / boxHScale.coerceAtLeast(0.01f)
        // <fauxbold=..> and <fauxitalic>, the same as the box's Faux Bold and Faux Italic.
        if (ex != null && ex.weight > 0f) {
            p.style = Paint.Style.FILL_AND_STROKE
            p.strokeJoin = Paint.Join.ROUND
            p.strokeWidth = p.textSize * ex.weight / 1000f
        }
        if (ex != null && ex.fauxItalic) p.textSkewX = -0.25f
        return p
    }

    fun paintFor(style: Int, letterEm: Float): TextPaint {
        val p = cache.getOrPut(style) { build(style, 1f) }
        p.letterSpacing = letterEm
        return p
    }

    /** The paint for the lowercase letters of a small-caps run: capitals drawn smaller. */
    fun smallPaintFor(style: Int, letterEm: Float): TextPaint {
        val p = smallCache.getOrPut(style) { build(style, SMALL_CAPS_SIZE) }
        p.letterSpacing = letterEm
        return p
    }

    /** An inline picture's width and height in px at this size (see [RunExtra.image]). */
    fun imageSize(ex: RunExtra): Pair<Float, Float> {
        val run = ex.sizeAt(size)
        val bmp = ex.image?.let { images(it) }
        val aspect = if (bmp != null && bmp.height > 0) bmp.width.toFloat() / bmp.height else 1f
        var w = ex.imageW * run
        var h = ex.imageH * run
        if (w <= 0f && h <= 0f) h = run
        if (w <= 0f) w = h * aspect
        if (h <= 0f) h = w / aspect
        return w to h
    }

    fun imageOf(ex: RunExtra): android.graphics.Bitmap? = ex.image?.let { images(it) }

    override fun advance(text: String, from: Int, to: Int, style: Int, letterEm: Float): Float {
        val ex = extra(style)
        // An inline picture: its own width (not squeezed by the box), plus the tracking after it.
        if (ex?.image != null) return (to - from) * (imageSize(ex).first + letterEm * ex.sizeAt(size))
        if (ex == null || !ex.smallCaps) return exactWidth(paintFor(style, letterEm), text.substring(from, to))
        var w = 0f
        runsByCase(text, from, to) { a, b, lower ->
            w += if (lower) exactWidth(smallPaintFor(style, letterEm), text.substring(a, b).uppercase())
            else exactWidth(paintFor(style, letterEm), text.substring(a, b))
        }
        return w
    }

    override val top get() = fm.top
    override val ascent get() = fm.ascent
    override val descent get() = fm.descent
    override val bottom get() = fm.bottom
    override val lineTop get() = fmi.top.toFloat()
    override val lineAscent get() = fmi.ascent.toFloat()
    override val lineDescent get() = fmi.descent.toFloat()
    override val lineBottom get() = fmi.bottom.toFloat()

    /** Height of "d" in the box font (exact, from its outline), or the ascent when the font has no such glyph. */
    private val dHeight: Float by lazy {
        val path = Path()
        plain.getTextPath("d", 0, 1, 0f, 0f, path)
        val r = RectF()
        path.computeBounds(r, true)
        if (r.isEmpty || r.top >= 0f) -fm.ascent else -r.top
    }
    override val firstLineAscent get() = dHeight
    override val emSize get() = size
}

/**
 * Same job and same entry points as the old TextEngine (fit, then draw), but the lines are broken, justified and
 * placed by [LayoutCore], and drawn exactly where it put them.
 */
class NewTextEngine(
    rawText: String,
    private val paint: TextPaint,
    /** Box width in card px, fractions kept (the template's boxes are not whole px). */
    private val boxWidth: Float,
    private val boxHeight: Float,
    private val opt: TextOptions,
    private val materials: String = "",
    private val materialsPct: Float = 100f,
    private val materialsWidthPct: Float = 100f,
    private val materialsLinePct: Float = 100f,
    /** Finds the typeface a <font=name> tag asks for; null when the name is unknown (the box's own font is kept). */
    private val fontLookup: (String) -> Typeface? = { null },
    /** Fit steps (preset size / leading / tracking), tried in order. Empty: the smooth auto-fit. */
    private val fitSteps: List<FitStep> = emptyList(),
    /** Squeeze limits in % for texts of 1, 2 and 3+ paragraphs, used with [fitSteps]. */
    private val squeezeLimits: List<Float> = emptyList(),
    /** Use step / avoid a lone last word / prefer less squeeze. */
    private val fitPolicy: FitPolicy = FitPolicy(),
    /** Finds the picture an <img=path> tag asks for (a layout or card file); null leaves its space empty. */
    private val imageLookup: (String) -> android.graphics.Bitmap? = { null },
) {
    /** Told about every inline picture as it is drawn (the picture and where it went), so a finish can clip to it. */
    var imageSink: ((android.graphics.Bitmap, android.graphics.RectF) -> Unit)? = null

    // <br> is a forced line break inside a paragraph (like Photoshop's Shift+Enter): the line before it is not stretched.
    private val parsed = parseRich(rawText.replace("<br>", "\u2028", ignoreCase = true))
    // [[ ]] around a whole line: it never wraps; too long it squeezes, short it stretches to the full width.
    private val fixedLines = extractFixedLines(parsed.text, parsed.styles)
    private val styled = StyledTextView(fixedLines.text, fixedLines.styles)
    private val text = styled.text
    private val baseSize = paint.textSize
    private val hs = (opt.hScale.takeIf { it > 0f } ?: 100f) / 100f
    private val vs = (opt.vScale.takeIf { it > 0f } ?: 100f) / 100f
    private val baseOptions = LayoutOptions(
            condense = opt.condense, fitMode = opt.fitMode, minSizePct = opt.minSizePct, maxSizePct = opt.maxSizePct,
            minLines = opt.minLines, justify = opt.justify, letterSpace = opt.letterSpace, lastStretch = opt.lastStretch,
            hScale = opt.hScale, wordSpace = opt.wordSpace, leadingPx = opt.leadingPx, fontScale = opt.fontScale,
            flow = opt.flow, spacing = opt.spacing,
            indentLeft = opt.indentLeft, indentRight = opt.indentRight, indentFirst = opt.indentFirst,
            spaceBefore = opt.spaceBefore, spaceAfter = opt.spaceAfter,
            wordSpaceMin = opt.wordSpaceMin, wordSpaceMax = opt.wordSpaceMax, composer = opt.composer,
            photoshopFirstBaseline = opt.photoshopFirstBaseline, justifyMode = opt.justifyMode,
            leadingRatio = if (opt.autoLeading && opt.leadingPx <= 0f) AUTO_LEADING * opt.spacing else 0f,
        )

    /** The per-run Character settings the layout needs (size, tracking, leading), from the tags. */
    private val runSpecs: (Int) -> RunSpec? = { st ->
        extraOf(st, parsed.extras)?.let { e ->
            if (e.sizePx > 0f || e.sizePct > 0f || e.tracking != null || e.leading > 0f || e.kern != 0f) RunSpec(e.sizePx, e.sizePct, e.tracking?.div(1000f), e.leading, e.kern / 1000f) else null
        }
    }

    private fun makeCore(o: LayoutOptions) = LayoutCore(
        Source(text, styled.styles, runSpecs, parsed.paras),
        { size, scaleX -> PaintMetrics(paint, size, scaleX, parsed.extras, fontLookup, hs, imageLookup) },
        boxWidth,
        boxHeight,
        o,
        { size -> materialsHeight(size) },
        baseSize,
        fixedLines.spans,
    )

    /** The layout in use: the plain auto-fit one, or the one of the fit step that was chosen. */
    private var core = makeCore(baseOptions)

    /** Which fit step the last [fit] used (-1 = below the last step or no steps) and the tracking it used (1/1000 em). */
    var usedStep = -1
        private set
    var usedTracking = opt.letterSpace * 1000f
        private set

    /** The values the last [fit] used, as the Characters panel shows them: size px, leading px, tracking, horizontal scale %. */
    fun usedValues(): FloatArray? {
        val r = result ?: return null
        return floatArrayOf(r.size, r.lineHeight, usedTracking, hs * r.scaleX * 100f)
    }
    private var result: LayoutResult? = null
    private var placedAlign = 0
    private var matLayout: StaticLayout? = null
    private var matScale = 1f
    private var matH = 0f
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG)

    private fun matBase(bodySize: Float): Float = if (opt.fontScale > 0f) baseSize else bodySize

    private fun matPaint(bodySize: Float): TextPaint = TextPaint(paint).also {
        it.letterSpacing = 0f
        it.textSize = matBase(bodySize) * materialsPct / 100f
    }

    private fun buildMaterials(p: TextPaint): StaticLayout =
        StaticLayout.Builder.obtain(materials, 0, materials.length, p, 100000)
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setLineSpacing(0f, opt.spacing)
            .setIncludePad(true)
            .setHyphenationFrequency(Layout.HYPHENATION_FREQUENCY_NONE)
            .setBreakStrategy(Layout.BREAK_STRATEGY_SIMPLE)
            .build()

    private fun materialsHeight(bodySize: Float): Float {
        if (materials.isEmpty()) return 0f
        return buildMaterials(matPaint(bodySize)).height.toFloat() * materialsLinePct / 100f
    }

    /**
     * True when a paragraph of two or more lines ends on a line holding a single short word (under 40% of the width).
     */
    private fun hasLoneWord(r: LayoutResult): Boolean {
        for ((i, ln) in r.lines.withIndex()) {
            if (i == 0) continue
            val endsPara = ln.end >= text.length || text[ln.end] == '\n' || (ln.end > 0 && text[ln.end - 1] == '\n')
            if (!endsPara) continue
            val prev = r.lines[i - 1]
            val prevEndsPara = prev.end >= text.length || text[prev.end] == '\n' || (prev.end > 0 && text[prev.end - 1] == '\n')
            if (prevEndsPara) continue
            val body = text.substring(ln.start.coerceIn(0, text.length), ln.end.coerceIn(0, text.length)).trim()
            if (body.isNotEmpty() && !body.contains(' ') && !body.contains('\u00a0') && ln.width < r.wrapWidth * 0.4f) return true
        }
        return false
    }

    /** Chooses the size and squeeze and lays the text out. Returns the height used, materials row included. */
    fun fit(): Float {
        placedAlign = 0
        val r: LayoutResult
        // Fit steps apply unless the size was set by hand (Size % or Size px), like the auto-fit they replace.
        if (fitSteps.isNotEmpty() && opt.fontScale <= 0f) {
            val paragraphs = text.split('\n').count { it.isNotBlank() }
            val chosen = chooseFitStep(
                fitSteps, squeezeLimitFor(paragraphs, squeezeLimits), baseOptions, baseSize,
                { o -> makeCore(o).also { it.align = 0 } },
                { res -> res.textHeight + materialsHeight(res.size) <= boxHeight + 0.01f },
                fitPolicy,
                { res -> hasLoneWord(res) },
            )
            core = chosen.core
            r = chosen.result
            usedStep = chosen.step
            usedTracking = chosen.tracking
        } else {
            core = makeCore(baseOptions)
            core.align = 0
            r = core.layout()
            usedStep = -1
            usedTracking = opt.letterSpace * 1000f
        }
        result = r
        matLayout = null
        matH = 0f
        if (materials.isNotEmpty()) {
            val p = matPaint(r.size)
            p.textScaleX = 1f
            val natural = exactWidth(p, materials)
            // The width setting stretches or squeezes it; it never goes past the box, so a long line still fits on one line.
            matScale = if (natural > 0f) minOf(materialsWidthPct / 100f, boxWidth / natural).coerceAtLeast(0.3f) else 1f
            val ml = buildMaterials(p)
            matLayout = ml
            matH = ml.height.toFloat() * materialsLinePct / 100f
        }
        return r.textHeight + matH
    }

    private fun drawMaterials(c: Canvas, left: Float, top: Float, h: Int, size: Float, ml: StaticLayout) {
        val p = matPaint(size)
        p.textScaleX = matScale
        val mw = exactWidth(p, materials)
        val x = left + when (h) {
            2 -> boxWidth - mw
            1 -> (boxWidth - mw) / 2f
            else -> 0f
        }
        c.drawText(materials, x, top + ml.getLineBaseline(0), p)
    }

    /**
     * Draws text[a, b), all in style [st], with its left edge at [x]. Small caps draw the lowercase letters as smaller
     * capitals; superscript and subscript sit above or below the baseline. Returns the advance.
     */
    private fun drawRun(c: Canvas, pm: PaintMetrics, a: Int, b: Int, x: Float, baseline: Float, st: Int, em: Float, bodySize: Float): Float {
        val ex = pm.extra(st)
        val runSize = ex?.sizeAt(bodySize) ?: bodySize
        val y = when (ex?.script) {
            1 -> baseline - runSize * SCRIPT_SHIFT
            2 -> baseline + runSize * SCRIPT_SHIFT
            else -> baseline
        } - (ex?.baseline ?: 0f)
        // <vscale=..>: these letters stretched up or down from their baseline (the advance does not change).
        if (ex != null && ex.vscale > 0f && ex.vscale != 100f) {
            val saved = c.save()
            c.scale(1f, ex.vscale / 100f, x, y)
            val adv = drawRunPlain(c, pm, a, b, x, y, st, em, ex)
            c.restoreToCount(saved)
            return adv
        }
        return drawRunPlain(c, pm, a, b, x, y, st, em, ex)
    }

    private fun drawRunPlain(c: Canvas, pm: PaintMetrics, a: Int, b: Int, x: Float, y: Float, st: Int, em: Float, ex: RunExtra?): Float {
        if (ex?.image != null) {
            // Inline pictures: each one with its bottom on the baseline (raised by imageY em), then its tracking.
            val (w, h) = pm.imageSize(ex)
            val run = pm.paintFor(st, em).textSize
            val step = w + em * run
            val bmp = pm.imageOf(ex)?.let { Downscale.forCanvas(c, ex.image!!, it, w, h) }
            if (bmp != null) {
                val bottom = y - ex.imageY * run
                val p = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
                for (k in 0 until (b - a)) {
                    val left = x + k * step
                    val r = android.graphics.RectF(left, bottom - h, left + w, bottom)
                    c.drawBitmap(bmp, null, r, p)
                    imageSink?.invoke(bmp, r)
                }
            }
            return step * (b - a)
        }
        if (ex == null || !ex.smallCaps) {
            val p = pm.paintFor(st, em)
            c.drawText(text, a, b, x - trackLead(p), y, p)
            return exactWidth(p, text.substring(a, b))
        }
        var cx = x
        runsByCase(text, a, b) { s, e, lower ->
            if (lower) {
                val p = pm.smallPaintFor(st, em)
                val seg = text.substring(s, e).uppercase()
                c.drawText(seg, cx - trackLead(p), y, p)
                cx += exactWidth(p, seg)
            } else {
                val p = pm.paintFor(st, em)
                c.drawText(text, s, e, cx - trackLead(p), y, p)
                cx += exactWidth(p, text.substring(s, e))
            }
        }
        return cx - x
    }

    /**
     * Android puts half of the tracking before each letter and half after; Photoshop puts all of it after. Drawing this
     * much further left puts each letter where Photoshop has it (widths and line breaks do not change).
     */
    private fun trackLead(p: TextPaint): Float = if (opt.trackAfter) p.letterSpacing * p.textSize * p.textScaleX / 2f else 0f

    /** Underline or strikethrough from [x0] to [x1], using the run's own font metrics where the system gives them. */
    private fun drawLine(c: Canvas, p: TextPaint, baseline: Float, x0: Float, x1: Float, strike: Boolean) {
        if (x1 <= x0) return
        val sz = p.textSize
        var off: Float
        var thick: Float
        if (Build.VERSION.SDK_INT >= 29) {
            off = if (strike) p.strikeThruPosition else p.underlinePosition
            thick = if (strike) p.strikeThruThickness else p.underlineThickness
        } else {
            off = if (strike) -sz * 0.3f else sz * 0.12f
            thick = sz / 16f
        }
        // The font file's own values win (as in Photoshop): Android falls back to fixed ones for some fonts.
        FontLines.of(p.typeface)?.let { fl ->
            val pos = if (strike) fl.strikePos else fl.underlinePos
            val size = if (strike) fl.strikeSize else fl.underlineSize
            if (pos != null && size != null) { off = -pos * sz; thick = size * sz }
        }
        // Card px: 1 px here is 2-3 px in the exported image, so allow a thin line.
        val t = thick.coerceAtLeast(0.4f)
        linePaint.color = p.color
        val top = baseline + off
        c.drawRect(x0, top, x1, top + t, linePaint)
    }

    /** How many lines the last [draw] left out because they did not fit (only with hideOverflow). */
    var hiddenLines = 0
        private set

    /** A line that runs past the box bottom (its descent included) and is not drawn, like Photoshop's overset text. */
    private fun hidden(line: LaidLine, pm: PaintMetrics): Boolean =
        opt.hideOverflow && matH + line.baseline + pm.descent * vs > boxHeight + 0.5f

    /** Widest line of the last [fit], in card px (horizontal scale included). */
    val naturalWidth: Float get() = (result?.lines?.maxOfOrNull { it.width * it.scaleX } ?: 0f) * hs

    /** How far below the top given to [draw] the first baseline lands (before Baseline Shift). */
    val firstBaseline: Float get() = matH + (result?.lines?.firstOrNull()?.baseline ?: 0f)

    /** The text as the engine lays it out (tags removed, <br> as U+2028, [[ ]] removed). */
    val engineText: String get() = text

    /**
     * Where each character of [engineText] was drawn by the last [draw] at ([left], [top]), in the same coordinates
     * (null for characters not drawn, such as line breaks). Used to highlight text in the edit menu's preview.
     */
    fun glyphRects(left: Float, top: Float): Array<android.graphics.RectF?> {
        val out = arrayOfNulls<android.graphics.RectF>(text.length)
        val r = result ?: return out
        val pm = PaintMetrics(paint, r.size, r.scaleX, parsed.extras, fontLookup, hs, imageLookup)
        val styles = styled.styles
        val bodyTop = top + matH
        var wi = 0
        for (line in r.lines) {
            if (hidden(line, pm)) {
                while (wi < r.words.size && r.words[wi].line == line.index) wi++
                continue
            }
            val baseline = bodyTop + line.baseline - opt.baselineShift
            val em = usedTracking / 1000f + line.letterExtraEm
            val ox = left + line.originX
            fun toCard(x: Float): Float = left + hs * (ox + line.scaleX * (x - ox) - left)
            while (wi < r.words.size && r.words[wi].line == line.index) {
                val w = r.words[wi++]
                var x = left + w.x
                for (k in w.start until w.end) {
                    val st = styles[k]
                    val adv = pm.advance(text, k, k + 1, st, core.runEm(st, em))
                    val ex = pm.extra(st)
                    val rs = ex?.sizeAt(r.size) ?: r.size
                    val y = baseline - (ex?.baseline ?: 0f)
                    val rv = vs * ((ex?.vscale?.takeIf { it > 0f } ?: 100f) / 100f)
                    out[k] = android.graphics.RectF(toCard(x), y - rs * 0.8f * rv, toCard(x + adv), y + rs * 0.25f * rv)
                    // The space after a word belongs to it, so a highlight across words has no gaps.
                    x += adv
                }
                val next = r.words.getOrNull(wi)?.takeIf { it.line == line.index }
                if (next != null) {
                    var k = w.end
                    val nx = left + next.x
                    while (k < next.start && k < text.length) {
                        val prev = out[k - 1] ?: break
                        out[k] = android.graphics.RectF(prev.right, prev.top, toCard(nx), prev.bottom)
                        k++
                    }
                }
            }
        }
        return out
    }

    /** Draws the laid-out text with its top at [top]. [h] is 0 left, 1 centre, 2 right. */
    fun draw(c: Canvas, left: Float, top: Float, h: Int) {
        var r = result ?: return
        if (h != placedAlign) {
            core.align = h
            r = core.place(r.size, r.scaleX)
            result = r
            placedAlign = h
        }
        matLayout?.let { drawMaterials(c, left, top, h, r.size, it) }
        val saved = c.save()
        if (hs != 1f) c.scale(hs, 1f, left, top)
        val bodyTop = top + matH
        val pm = PaintMetrics(paint, r.size, r.scaleX, parsed.extras, fontLookup, hs, imageLookup)
        val styles = styled.styles
        var wi = 0
        hiddenLines = 0
        for (line in r.lines) {
            if (hidden(line, pm)) {
                if (line.end > line.start) hiddenLines++
                while (wi < r.words.size && r.words[wi].line == line.index) wi++
                continue
            }
            val baseline = bodyTop + line.baseline - opt.baselineShift
            // The tracking the layout used (the fit step's included), plus this line's stretch.
            val em = usedTracking / 1000f + line.letterExtraEm
            val lineSaved = c.save()
            if (vs != 1f) c.scale(1f, vs, left, baseline)
            if (line.scaleX != 1f) c.scale(line.scaleX, 1f, left + line.originX, baseline)
            while (wi < r.words.size && r.words[wi].line == line.index) {
                val w = r.words[wi++]
                val next = r.words.getOrNull(wi)?.takeIf { it.line == line.index }
                var x = left + w.x
                var a = w.start
                while (a < w.end) {
                    val st = styles[a]
                    var b = a + 1
                    while (b < w.end && styles[b] == st) b++
                    val runEm = core.runEm(st, em)
                    val adv = drawRun(c, pm, a, b, x, baseline, st, runEm, r.size)
                    val ex = pm.extra(st)
                    if (ex != null && (ex.underline || ex.strike)) {
                        // Underline and strikethrough carry on across a space that has the same style, so a marked
                        // phrase reads as one line instead of one dash per word.
                        var endU = x + adv
                        var endS = x + adv
                        if (b >= w.end && next != null && w.end < text.length && text[w.end] == ' ') {
                            val sx = pm.extra(styles[w.end])
                            if (sx != null) {
                                if (sx.underline) endU = left + next.x
                                if (sx.strike) endS = left + next.x
                            }
                        }
                        val p = pm.paintFor(st, runEm)
                        val rs = ex.sizeAt(r.size)
                        val lineY = when (ex.script) {
                            1 -> baseline - rs * SCRIPT_SHIFT
                            2 -> baseline + rs * SCRIPT_SHIFT
                            else -> baseline
                        } - ex.baseline
                        if (ex.underline) drawLine(c, p, lineY, x, endU, false)
                        if (ex.strike) drawLine(c, p, lineY, x, endS, true)
                    }
                    x += adv
                    a = b
                }
            }
            c.restoreToCount(lineSaved)
        }
        c.restoreToCount(saved)
    }
}
