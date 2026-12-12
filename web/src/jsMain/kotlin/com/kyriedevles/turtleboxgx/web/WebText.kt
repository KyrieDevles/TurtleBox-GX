package com.kyriedevles.turtleboxgx.web

import com.kyriedevles.turtleboxgx.TextOptions
import com.kyriedevles.turtleboxgx.text.FitPolicy
import com.kyriedevles.turtleboxgx.text.FitStep
import com.kyriedevles.turtleboxgx.text.LaidLine
import com.kyriedevles.turtleboxgx.text.LayoutCore
import com.kyriedevles.turtleboxgx.text.LayoutOptions
import com.kyriedevles.turtleboxgx.text.LayoutResult
import com.kyriedevles.turtleboxgx.text.Metrics
import com.kyriedevles.turtleboxgx.text.RunExtra
import com.kyriedevles.turtleboxgx.text.RunSpec
import com.kyriedevles.turtleboxgx.text.Source
import com.kyriedevles.turtleboxgx.text.chooseFitStep
import com.kyriedevles.turtleboxgx.text.extraOf
import com.kyriedevles.turtleboxgx.text.extractFixedLines
import com.kyriedevles.turtleboxgx.text.parseRich
import com.kyriedevles.turtleboxgx.text.squeezeLimitFor
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.round

private const val SCRIPT_SIZE = 0.583f
private const val SCRIPT_SHIFT = 0.333f
private const val SMALL_CAPS_SIZE = 0.7f
private const val AUTO_LEADING = 1.2f

/** A loaded font: its CSS family name and the numbers read from the file (in em). */
class WebFont(val family: String, val info: FontInfo?)

/** The table values Android's text engine (Skia / FreeType) uses, read from a TrueType / OpenType file. */
class FontInfo(
    val ascent: Float, val descent: Float, val top: Float, val bottom: Float,
    val strikePos: Float?, val strikeSize: Float?, val underlinePos: Float?, val underlineSize: Float?,
) {
    companion object {
        fun parse(b: ByteArray): FontInfo? = try {
            fun u16(o: Int) = (b[o].toInt() and 0xff shl 8) or (b[o + 1].toInt() and 0xff)
            fun s16(o: Int) = u16(o).toShort().toInt()
            fun u32(o: Int) = (u16(o) shl 16) or u16(o + 2)
            val n = u16(4)
            val tables = HashMap<String, Int>()
            for (i in 0 until n) {
                val r = 12 + i * 16
                val tag = CharArray(4) { (b[r + it].toInt() and 0xff).toChar() }.concatToString()
                tables[tag] = u32(r + 8)
            }
            val head = tables["head"]!!
            val upem = u16(head + 18).toFloat()
            val yMin = s16(head + 38) / upem
            val yMax = s16(head + 42) / upem
            val hhea = tables["hhea"]
            val os2 = tables["OS/2"]
            var asc = hhea?.let { s16(it + 4) / upem } ?: 0f
            var desc = hhea?.let { s16(it + 6) / upem } ?: 0f
            if (asc == 0f && desc == 0f && os2 != null) {
                asc = s16(os2 + 68) / upem
                desc = s16(os2 + 70) / upem
            }
            var sp: Float? = null; var ss: Float? = null
            if (os2 != null) {
                val size = s16(os2 + 26); val pos = s16(os2 + 28)
                if (size > 0) { ss = size / upem; sp = pos / upem }
            }
            var up: Float? = null; var us: Float? = null
            tables["post"]?.let { p ->
                val pos = s16(p + 8); val th = s16(p + 10)
                if (th > 0) { us = th / upem; up = pos / upem }
            }
            FontInfo(-asc, -desc, -yMax, -yMin, sp, ss, up, us)
        } catch (e: Throwable) {
            null
        }
    }
}

/** One measured / drawn text style: what an Android TextPaint holds. */
const val REF_SIZE = 100f

class TPaint(
    var font: WebFont? = null,
    var size: Float = 12f,
    var scaleX: Float = 1f,
    var color: String = "#000000",
    var letterEm: Float = 0f,
    var bold: Boolean = false,
    var italic: Boolean = false,
    var skewX: Float = 0f,
    var strokeWidth: Float = 0f,
    var fakeBold: Boolean = false,
) {
    fun copy() = TPaint(font, size, scaleX, color, letterEm, bold, italic, skewX, strokeWidth, fakeBold)

    fun css(): String = cssAt(size)

    /** The font at the reference size: text is measured and drawn there and scaled, so widths grow exactly with the
     *  size, as Android's linear text does (the browser rounds advances a little at small sizes). */
    fun refCss(): String = cssAt(REF_SIZE)

    private fun cssAt(px: Float): String {
        val fam = font?.family?.let { "\"$it\"" } ?: "serif"
        return (if (italic) "italic " else "") + (if (bold) "bold " else "") + "${px}px $fam"
    }

    val info: FontInfo? get() = font?.info
    val ascent: Float get() = (info?.ascent ?: -0.9f) * size
    val descent: Float get() = (info?.descent ?: 0.22f) * size
    val top: Float get() = (info?.top ?: -1.0f) * size
    val bottom: Float get() = (info?.bottom ?: 0.3f) * size
}

object Measure {
    private val canvas: dynamic = document.createElement("canvas")
    val ctx: dynamic = canvas.getContext("2d")
    private val cache = HashMap<String, Float>()

    fun clearCache() = cache.clear()

    /** Natural advance of [s] in [p] (no scale, no tracking). */
    fun raw(p: TPaint, s: String): Float {
        if (s.isEmpty()) return 0f
        val css = p.refCss()
        val key = css + "\u0000" + s
        val unit = cache[key] ?: run {
            ctx.font = css
            val w = (ctx.measureText(s).width as Double).toFloat() / REF_SIZE
            if (cache.size > 40000) cache.clear()
            cache[key] = w
            w
        }
        return unit * p.size
    }

    /** What Android's getRunAdvance gives: scaled advance plus the tracking after every character. */
    fun width(p: TPaint, s: String): Float {
        if (s.isEmpty()) return 0f
        var w = raw(p, s) * p.scaleX
        if (p.letterEm != 0f) w += clusters(s) * p.letterEm * p.size * p.scaleX
        return w
    }

    private fun clusters(s: String): Int {
        var n = 0
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c.isHighSurrogate() && i + 1 < s.length) i++
            n++
            i++
        }
        return n
    }

    /** Ink top of "d" (positive up), or null. */
    // Ink is measured at a large size and scaled: at small sizes the browser rounds it to whole pixels.
    private const val INK_SIZE = 1000f

    fun dHeight(p: TPaint): Float? {
        ctx.font = p.copy().also { it.size = INK_SIZE }.css()
        val m: dynamic = ctx.measureText("d")
        val a = m.actualBoundingBoxAscent as? Double ?: return null
        return a.toFloat() * p.size / INK_SIZE
    }

    fun inkBounds(p: TPaint, s: String): Pair<Float, Float> {
        ctx.font = p.copy().also { it.size = INK_SIZE }.css()
        val m: dynamic = ctx.measureText(s)
        val k = p.size / INK_SIZE
        val a = (m.actualBoundingBoxAscent as? Double ?: 0.0).toFloat() * k
        val d = (m.actualBoundingBoxDescent as? Double ?: 0.0).toFloat() * k
        return -a to d
    }
}

/** CSS colour from an Android-style colour string (#RRGGBB, #AARRGGBB, names). */
fun cssColor(s: String?, fallback: String = "#000000"): String {
    val v = s?.trim() ?: return fallback
    if (v.isEmpty()) return fallback
    if (v.startsWith("#")) {
        val h = v.substring(1)
        return when (h.length) {
            6 -> if (h.all { it.isLetterOrDigit() }) v else fallback
            8 -> "#" + h.substring(2) + h.substring(0, 2)
            3 -> v
            else -> fallback
        }
    }
    return if (v.all { it.isLetter() }) v else fallback
}

fun argbCss(c: Int): String {
    val a = (c ushr 24) and 0xff
    val r = (c shr 16) and 0xff
    val g = (c shr 8) and 0xff
    val b = c and 0xff
    return "rgba($r,$g,$b,${a / 255.0})"
}

/** Draws [s] with its left edge (Android origin) at [x], baseline [y], as Android draws a TextPaint run. */
fun drawTextRun(c: dynamic, p: TPaint, s: String, x: Float, y: Float) {
    if (s.isEmpty()) return
    c.save()
    c.font = p.refCss()
    c.fillStyle = p.color
    c.strokeStyle = p.color
    c.translate(x.toDouble(), y.toDouble())
    if (p.skewX != 0f) c.transform(1.0, 0.0, p.skewX.toDouble(), 1.0, 0.0, 0.0)
    if (p.scaleX != 1f) c.scale(p.scaleX.toDouble(), 1.0)
    // Drawn at the reference size and scaled down (see TPaint.refCss); positions below are in real px.
    val k = (p.size / REF_SIZE).toDouble()
    c.scale(k, k)
    val stroke = p.strokeWidth + (if (p.fakeBold) p.size / 28f else 0f)
    fun put(t: String, tx: Double) {
        if (stroke > 0f) {
            c.lineWidth = (stroke / p.scaleX).toDouble() / k
            c.lineJoin = "round"
            c.strokeText(t, tx / k, 0.0)
        }
        c.fillText(t, tx / k, 0.0)
    }
    if (p.letterEm == 0f) {
        put(s, 0.0)
    } else {
        // Each letter after the tracking of the ones before it, half a step in (Android's placement).
        val track = p.letterEm * p.size
        var i = 0
        var n = 0
        while (i < s.length) {
            var j = i + 1
            if (s[i].isHighSurrogate() && j < s.length) j++
            val pre = Measure.raw(p, s.substring(0, i))
            put(s.substring(i, j), (pre + (n + 0.5f) * track).toDouble())
            n++
            i = j
        }
    }
    c.restore()
}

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

/** [Metrics] from canvas measuring, the same numbers the drawing uses. */
class CanvasMetrics(
    base: TPaint,
    private val size: Float,
    scaleX: Float,
    private val extras: List<RunExtra> = emptyList(),
    private val fonts: (String) -> WebFont? = { null },
    private val boxHScale: Float = 1f,
    private val images: (String) -> dynamic = { null },
) : Metrics {
    private val plain = base.copy().also { it.size = size; it.scaleX = scaleX }
    private val boxScaleX = scaleX
    private val cache = HashMap<Int, TPaint>()
    private val smallCache = HashMap<Int, TPaint>()

    fun extra(style: Int): RunExtra? = extraOf(style, extras)

    private fun build(style: Int, sizeMul: Float): TPaint {
        val ex = extra(style)
        val p = plain.copy()
        ex?.font?.let { f -> fonts(f)?.let { p.font = it } }
        val k = style and 3
        if (k and 1 != 0) p.bold = true
        if (k and 2 != 0) p.italic = true
        ex?.color?.let { p.color = argbCss(it) }
        var mul = sizeMul
        if (ex != null && ex.script != 0) mul *= SCRIPT_SIZE
        p.size = (ex?.sizeAt(size) ?: size) * mul
        if (ex != null && ex.scale > 0f) p.scaleX = boxScaleX * ex.scale / 100f / boxHScale.coerceAtLeast(0.01f)
        if (ex != null && ex.weight > 0f) p.strokeWidth = p.size * ex.weight / 1000f
        if (ex != null && ex.fauxItalic) p.skewX = -0.25f
        return p
    }

    fun paintFor(style: Int, letterEm: Float): TPaint {
        val p = cache.getOrPut(style) { build(style, 1f) }
        p.letterEm = letterEm
        return p
    }

    fun smallPaintFor(style: Int, letterEm: Float): TPaint {
        val p = smallCache.getOrPut(style) { build(style, SMALL_CAPS_SIZE) }
        p.letterEm = letterEm
        return p
    }

    /** An inline picture's width and height in px at this size (see [RunExtra.image]). */
    fun imageSize(ex: RunExtra): Pair<Float, Float> {
        val run = ex.sizeAt(size)
        val bmp: dynamic = imageOf(ex)
        var aspect = 1f
        if (bmp != null) {
            val bw = (bmp.width as Number).toFloat()
            val bh = (bmp.height as Number).toFloat()
            if (bh > 0f) aspect = bw / bh
        }
        var w = ex.imageW * run
        var h = ex.imageH * run
        if (w <= 0f && h <= 0f) h = run
        if (w <= 0f) w = h * aspect
        if (h <= 0f) h = w / aspect
        return w to h
    }

    fun imageOf(ex: RunExtra): dynamic {
        val path = ex.image ?: return null
        return images(path)
    }

    override fun advance(text: String, from: Int, to: Int, style: Int, letterEm: Float): Float {
        val ex = extra(style)
        // An inline picture: its own width (not squeezed by the box), plus the tracking after it.
        if (ex?.image != null) return (to - from) * (imageSize(ex).first + letterEm * ex.sizeAt(size))
        if (ex == null || !ex.smallCaps) return Measure.width(paintFor(style, letterEm), text.substring(from, to))
        var w = 0f
        runsByCase(text, from, to) { a, b, lower ->
            w += if (lower) Measure.width(smallPaintFor(style, letterEm), text.substring(a, b).uppercase())
            else Measure.width(paintFor(style, letterEm), text.substring(a, b))
        }
        return w
    }

    override val top get() = plain.top
    override val ascent get() = plain.ascent
    override val descent get() = plain.descent
    override val bottom get() = plain.bottom
    // Skia's FontMetricsInt: top floored, ascent / descent rounded, bottom ceiled.
    override val lineTop get() = floor(plain.top.toDouble()).toFloat()
    override val lineAscent get() = round(plain.ascent.toDouble()).toFloat()
    override val lineDescent get() = round(plain.descent.toDouble()).toFloat()
    override val lineBottom get() = ceil(plain.bottom.toDouble()).toFloat()
    private val dH: Float by lazy { Measure.dHeight(plain)?.takeIf { it > 0f } ?: -plain.ascent }
    override val firstLineAscent get() = dH
    override val emSize get() = size
}

class Rect(var left: Float, var top: Float, var right: Float, var bottom: Float) {
    val width get() = right - left
    val height get() = bottom - top
    val centerX get() = (left + right) / 2f
    val centerY get() = (top + bottom) / 2f
}

/** The New text engine for the browser: [LayoutCore] lays the text out, this measures and draws it on a canvas. */
class WebTextEngine(
    rawText: String,
    private val paint: TPaint,
    private val boxWidth: Float,
    private val boxHeight: Float,
    private val opt: TextOptions,
    private val fontLookup: (String) -> WebFont? = { null },
    private val fitSteps: List<FitStep> = emptyList(),
    private val squeezeLimits: List<Float> = emptyList(),
    private val fitPolicy: FitPolicy = FitPolicy(),
    private val imageLookup: (String) -> dynamic = { null },
) {
    /** Called for each inline picture drawn (picture, box in card px), e.g. for `<clipto>name:images</clipto>`. */
    var imageSink: ((dynamic, Rect) -> Unit)? = null
    private val parsed = parseRich(rawText.replace("<br>", " ", ignoreCase = true))
    private val fixedLines = extractFixedLines(parsed.text, parsed.styles)
    private val text = fixedLines.text
    private val styles = fixedLines.styles
    private val baseSize = paint.size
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

    private val runSpecs: (Int) -> RunSpec? = { st ->
        extraOf(st, parsed.extras)?.let { e ->
            if (e.sizePx > 0f || e.sizePct > 0f || e.tracking != null || e.leading > 0f || e.kern != 0f) RunSpec(e.sizePx, e.sizePct, e.tracking?.div(1000f), e.leading, e.kern / 1000f) else null
        }
    }

    private fun metrics(size: Float, scaleX: Float) = CanvasMetrics(paint, size, scaleX, parsed.extras, fontLookup, hs, imageLookup)

    private fun makeCore(o: LayoutOptions) = LayoutCore(
        Source(text, styles, runSpecs, parsed.paras),
        { size, scaleX -> metrics(size, scaleX) },
        boxWidth, boxHeight, o, { 0f }, baseSize, fixedLines.spans,
    )

    private var core = makeCore(baseOptions)
    var usedStep = -1; private set
    var usedTracking = opt.letterSpace * 1000f; private set
    private var result: LayoutResult? = null
    private var placedAlign = 0

    fun usedValues(): FloatArray? {
        val r = result ?: return null
        return floatArrayOf(r.size, r.lineHeight, usedTracking, hs * r.scaleX * 100f)
    }

    private fun hasLoneWord(r: LayoutResult): Boolean {
        for ((i, ln) in r.lines.withIndex()) {
            if (i == 0) continue
            val endsPara = ln.end >= text.length || text[ln.end] == '\n' || (ln.end > 0 && text[ln.end - 1] == '\n')
            if (!endsPara) continue
            val prev = r.lines[i - 1]
            val prevEndsPara = prev.end >= text.length || text[prev.end] == '\n' || (prev.end > 0 && text[prev.end - 1] == '\n')
            if (prevEndsPara) continue
            val body = text.substring(ln.start.coerceIn(0, text.length), ln.end.coerceIn(0, text.length)).trim()
            if (body.isNotEmpty() && !body.contains(' ') && !body.contains(' ') && ln.width < r.wrapWidth * 0.4f) return true
        }
        return false
    }

    fun fit(): Float {
        placedAlign = 0
        val r: LayoutResult
        if (fitSteps.isNotEmpty() && opt.fontScale <= 0f) {
            val paragraphs = text.split('\n').count { it.isNotBlank() }
            val chosen = chooseFitStep(
                fitSteps, squeezeLimitFor(paragraphs, squeezeLimits), baseOptions, baseSize,
                { o -> makeCore(o).also { it.align = 0 } },
                { res -> res.textHeight <= boxHeight + 0.01f },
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
        return r.textHeight
    }

    private fun trackLead(p: TPaint): Float = if (opt.trackAfter) p.letterEm * p.size * p.scaleX / 2f else 0f

    private fun drawRun(c: dynamic, pm: CanvasMetrics, a: Int, b: Int, x: Float, baseline: Float, st: Int, em: Float, bodySize: Float): Float {
        val ex = pm.extra(st)
        val runSize = ex?.sizeAt(bodySize) ?: bodySize
        val y = when (ex?.script) {
            1 -> baseline - runSize * SCRIPT_SHIFT
            2 -> baseline + runSize * SCRIPT_SHIFT
            else -> baseline
        } - (ex?.baseline ?: 0f)
        if (ex != null && ex.vscale > 0f && ex.vscale != 100f) {
            c.save()
            c.translate(x.toDouble(), y.toDouble()); c.scale(1.0, (ex.vscale / 100f).toDouble()); c.translate(-x.toDouble(), -y.toDouble())
            val adv = drawRunPlain(c, pm, a, b, x, y, st, em, ex)
            c.restore()
            return adv
        }
        return drawRunPlain(c, pm, a, b, x, y, st, em, ex)
    }

    private fun drawRunPlain(c: dynamic, pm: CanvasMetrics, a: Int, b: Int, x: Float, y: Float, st: Int, em: Float, ex: RunExtra?): Float {
        if (ex?.image != null) {
            // Inline pictures: each one with its bottom on the baseline (raised by imageY em), then its tracking.
            val (w, h) = pm.imageSize(ex)
            val run = pm.paintFor(st, em).size
            val step = w + em * run
            val bmp: dynamic = pm.imageOf(ex)
            if (bmp != null) {
                val bottom = y - ex.imageY * run
                for (k in 0 until (b - a)) {
                    val left = x + k * step
                    WebMip.draw(c, ex.image ?: "", bmp, 0.0, 0.0, 0.0, 0.0, left.toDouble(), (bottom - h).toDouble(), w.toDouble(), h.toDouble())
                    imageSink?.invoke(bmp, Rect(left, bottom - h, left + w, bottom))
                }
            }
            return step * (b - a)
        }
        if (ex == null || !ex.smallCaps) {
            val p = pm.paintFor(st, em)
            val s = text.substring(a, b)
            drawTextRun(c, p, s, x - trackLead(p), y)
            return Measure.width(p, s)
        }
        var cx = x
        runsByCase(text, a, b) { s, e, lower ->
            val p = if (lower) pm.smallPaintFor(st, em) else pm.paintFor(st, em)
            val seg = if (lower) text.substring(s, e).uppercase() else text.substring(s, e)
            drawTextRun(c, p, seg, cx - trackLead(p), y)
            cx += Measure.width(p, seg)
        }
        return cx - x
    }

    private fun drawLine(c: dynamic, p: TPaint, baseline: Float, x0: Float, x1: Float, strike: Boolean) {
        if (x1 <= x0) return
        val sz = p.size
        var off = if (strike) -sz * 0.3f else sz * 0.12f
        var thick = sz / 16f
        p.info?.let { fi ->
            val pos = if (strike) fi.strikePos else fi.underlinePos
            val size = if (strike) fi.strikeSize else fi.underlineSize
            if (pos != null && size != null) { off = -pos * sz; thick = size * sz }
        }
        val t = thick.coerceAtLeast(0.4f)
        c.fillStyle = p.color
        c.fillRect(x0.toDouble(), (baseline + off).toDouble(), (x1 - x0).toDouble(), t.toDouble())
    }

    var hiddenLines = 0; private set

    private fun hidden(line: LaidLine, pm: CanvasMetrics): Boolean =
        opt.hideOverflow && line.baseline + pm.descent * vs > boxHeight + 0.5f

    val naturalWidth: Float get() = (result?.lines?.maxOfOrNull { it.width * it.scaleX } ?: 0f) * hs
    val firstBaseline: Float get() = result?.lines?.firstOrNull()?.baseline ?: 0f
    val engineText: String get() = text

    fun glyphRects(left: Float, top: Float): Array<Rect?> {
        val out = arrayOfNulls<Rect>(text.length)
        val r = result ?: return out
        val pm = metrics(r.size, r.scaleX)
        var wi = 0
        for (line in r.lines) {
            if (hidden(line, pm)) {
                while (wi < r.words.size && r.words[wi].line == line.index) wi++
                continue
            }
            val baseline = top + line.baseline - opt.baselineShift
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
                    out[k] = Rect(toCard(x), y - rs * 0.8f * rv, toCard(x + adv), y + rs * 0.25f * rv)
                    x += adv
                }
                val next = r.words.getOrNull(wi)?.takeIf { it.line == line.index }
                if (next != null) {
                    var k = w.end
                    val nx = left + next.x
                    while (k < next.start && k < text.length) {
                        val prev = out[k - 1] ?: break
                        out[k] = Rect(prev.right, prev.top, toCard(nx), prev.bottom)
                        k++
                    }
                }
            }
        }
        return out
    }

    fun draw(c: dynamic, left: Float, top: Float, h: Int) {
        var r = result ?: return
        if (h != placedAlign) {
            core.align = h
            r = core.place(r.size, r.scaleX)
            result = r
            placedAlign = h
        }
        c.save()
        if (hs != 1f) { c.translate(left.toDouble(), top.toDouble()); c.scale(hs.toDouble(), 1.0); c.translate(-left.toDouble(), -top.toDouble()) }
        val pm = metrics(r.size, r.scaleX)
        var wi = 0
        hiddenLines = 0
        for (line in r.lines) {
            if (hidden(line, pm)) {
                if (line.end > line.start) hiddenLines++
                while (wi < r.words.size && r.words[wi].line == line.index) wi++
                continue
            }
            val baseline = top + line.baseline - opt.baselineShift
            val em = usedTracking / 1000f + line.letterExtraEm
            c.save()
            if (vs != 1f) { c.translate(left.toDouble(), baseline.toDouble()); c.scale(1.0, vs.toDouble()); c.translate(-left.toDouble(), -baseline.toDouble()) }
            if (line.scaleX != 1f) {
                val ox = (left + line.originX).toDouble()
                c.translate(ox, baseline.toDouble()); c.scale(line.scaleX.toDouble(), 1.0); c.translate(-ox, -baseline.toDouble())
            }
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
            c.restore()
        }
        c.restore()
    }
}
