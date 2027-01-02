package com.kyriedevles.turtleboxgx

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.BlurMaskFilter
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Shader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.view.MotionEvent
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Live editing of one layer on the card: drag to move, corner handles scale, edge handles stretch, the round
 * handle rotates, two fingers pinch to scale and rotate. With [grid] on, a fine grid is drawn and moves snap
 * to the card's edges and centre (and then to grid lines).
 */
class LayerEditor(val layer: Layer, bmp0: Bitmap, val cardW: Float, val cardH: Float) {
    var bmp: Bitmap = bmp0
    var grid = false
    var lock = true

    /** Snap to the card's edges and centre (and the canvas's, inside one) without the grid; remembered between edits. */
    var snap = snapOn
        set(v) { field = v; snapOn = v }

    companion object {
        /** The Snap switch's last setting (on by default). */
        var snapOn = true
    }

    /** Skew mode (Photoshop's Edit > Transform > Skew): the side handles slant the layer instead of stretching it. */
    var skew = false

    /** Frames: while on, a drag inside the frame moves the picture within it (in Fill), not the frame. */
    var pan = false

    /** A frame with no picture yet: its box is shown tinted. */
    var emptyFrame = false

    /**
     * Editing a canvas: [bmp] is its layers in its frame over (−card width, −card height)…(card width, card height).
     * Resizing keeps them where they are on the card (Photoshop artboards): [shiftX], [shiftY] add up how far the
     * centre moved by resizing, on the card, so the layers can be moved back by as much.
     */
    var canvasMode = false
    var shiftX = 0f
    var shiftY = 0f

    /** Editing a layer inside a canvas: the canvas (on the card). The layer is shown trimmed to it and snaps to it. */
    var inCanvas: Layer? = null

    /** Further lines to snap to (card px): other zones' edges and middles in the field editor. */
    var snapX = FloatArray(0)
    var snapY = FloatArray(0)

    /** The Eraser window: the layer can't be moved, resized or turned, only erased. */
    var moveLocked = false
    var onChange: (() -> Unit)? = null
    var onCommit: (() -> Unit)? = null
    var onBegin: (() -> Unit)? = null
    var redraw: (() -> Unit)? = null

    /** What the layout draws in front of this layer, so it stays visible while editing. */
    var above: Bitmap? = null

    // ---- eraser: the one-finger drag erases (or restores) pixels of the layer's own picture ----

    var eraser = false
    var restore = false
    /** Magic wand: a tap erases the connected area of the tapped colour, within [tolerance] (0–255). */
    var wand = false
    var tolerance = 32
    var brush = 35f // diameter in card pixels of a 421-wide card (scaled by [u])

    /** Distances below were set for a 421-wide card. */
    private val u get() = cardW / 421f
    var hardness = 70f // 0..100
    var aboveFinger = false
    var dirty = false
    var onStroke: (() -> Unit)? = null
    private var orig: Bitmap? = null
    private var origShader: BitmapShader? = null
    private var workCanvas: Canvas? = null
    private val undoS = ArrayList<Bitmap>()
    private val redoS = ArrayList<Bitmap>()
    private var maxSteps = 8
    private var curX = 0f
    private var curY = 0f
    private var lastPx = 0f
    private var lastPy = 0f
    val hasWork: Boolean get() = workCanvas != null
    val canUndo: Boolean get() = undoS.isNotEmpty()
    val canRedo: Boolean get() = redoS.isNotEmpty()
    private val srcP = Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC) }
    private val brushP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    /** [work] is the editable copy that is shown from now on; [original] is what Restore paints back. */
    fun startErasing(work: Bitmap, original: Bitmap) {
        work.setHasAlpha(true) // a JPEG's copy would otherwise drop what is erased
        bmp = work
        orig = original
        origShader = BitmapShader(original, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
        workCanvas = Canvas(work)
        maxSteps = ((48L * 1024 * 1024) / (work.width.toLong() * work.height * 4)).toInt().coerceIn(2, 12)
        undoS.clear()
        redoS.clear()
    }

    private fun snap(): Bitmap = bmp.copy(Bitmap.Config.ARGB_8888, false)

    private fun trim(l: ArrayList<Bitmap>) {
        while (l.size > maxSteps) l.removeAt(0).recycle()
    }

    private fun pushUndo() {
        undoS.add(snap())
        trim(undoS)
        redoS.forEach { it.recycle() }
        redoS.clear()
    }

    private fun put(src: Bitmap) {
        workCanvas?.drawBitmap(src, 0f, 0f, srcP)
    }

    private fun cancelStroke() {
        if (undoS.isEmpty()) return
        val s = undoS.removeAt(undoS.size - 1)
        put(s)
        s.recycle()
        changed()
    }

    fun undoErase() {
        if (undoS.isEmpty()) return
        redoS.add(snap())
        trim(redoS)
        val s = undoS.removeAt(undoS.size - 1)
        put(s)
        s.recycle()
        dirty = true
        changed()
    }

    fun redoErase() {
        if (redoS.isEmpty()) return
        undoS.add(snap())
        trim(undoS)
        val s = redoS.removeAt(redoS.size - 1)
        put(s)
        s.recycle()
        dirty = true
        changed()
    }

    /** Card point to a pixel of the layer's picture (undoing rotation, mirror and flip). */
    private fun toBmp(wx: Float, wy: Float): Pair<Float, Float> {
        var (lx, ly) = local(layer, wx, wy)
        if (layer.mx) lx = -lx
        if (layer.fy) ly = -ly
        val pr = ImageLayers.picRect(layer, bmp.width, bmp.height)
        return ((lx - pr.left) / pr.width() * bmp.width) to ((ly - pr.top) / pr.height() * bmp.height)
    }

    private fun dab(x0: Float, y0: Float, x1: Float, y1: Float) {
        val c = workCanvas ?: return
        val size = max(1f, brush * u * bmp.width / max(1f, ImageLayers.picRect(layer, bmp.width, bmp.height).width()))
        val soft = if (hardness >= 99f) 0f else max(0.5f, (1f - hardness / 100f) * size / 4f)
        brushP.strokeWidth = max(1f, size - 2f * soft)
        brushP.maskFilter = if (soft > 0f) BlurMaskFilter(soft, BlurMaskFilter.Blur.NORMAL) else null
        if (restore) {
            brushP.xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC)
            brushP.shader = origShader
        } else {
            brushP.xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR)
            brushP.shader = null
        }
        if (x0 == x1 && y0 == y1) c.drawPoint(x1, y1, brushP) else c.drawLine(x0, y0, x1, y1, brushP)
    }

    fun changed() {
        redraw?.invoke()
        onChange?.invoke()
    }

    /** Magic wand at a card point. */
    private fun wandAt(wx: Float, wy: Float) {
        if (workCanvas == null) return
        val (px, py) = toBmp(wx, wy)
        val x = kotlin.math.floor(px).toInt()
        val y = kotlin.math.floor(py).toInt()
        val all = IntArray(bmp.width * bmp.height)
        bmp.getPixels(all, 0, bmp.width, 0, 0, bmp.width, bmp.height)
        if (Wand.erase(all, bmp.width, bmp.height, x, y, tolerance) == 0) return
        pushUndo()
        bmp.setPixels(all, 0, bmp.width, 0, 0, bmp.width, bmp.height)
        dirty = true
        changed()
    }

    private enum class Mode { NONE, MOVE, ROT, CORNER, EDGE, SKEW, PINCH, ERASE, PAN, WAND }

    private var mode = Mode.NONE
    private var l0 = layer.copy()
    private var tx0 = 0f
    private var ty0 = 0f
    private var hsx = 0
    private var hsy = 0
    private var dist0 = 1f
    private var ang0 = 0f
    private var mx0 = 0f
    private var my0 = 0f
    private var guideX: Float? = null
    private var guideY: Float? = null

    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val fillP = Paint(Paint.ANTI_ALIAS_FLAG)
    private val imgP = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)

    private fun rad(d: Float) = Math.toRadians(d.toDouble())

    /** local (unrotated, unskewed, centred) point of layer [l] to card coordinates. */
    private fun world(l: Layer, lx0: Float, ly0: Float): Pair<Float, Float> {
        val lx = lx0 + l.kx * ly0
        val ly = ly0 + l.ky * lx0
        val a = rad(l.rot)
        val c = cos(a).toFloat()
        val s = sin(a).toFloat()
        return (l.cx + lx * c - ly * s) to (l.cy + lx * s + ly * c)
    }

    /** A move by (lx, ly) in the layer's own frame, as a move on the card. */
    private fun dir(l: Layer, lx: Float, ly: Float): Pair<Float, Float> = world(l, lx, ly).let { (x, y) -> (x - l.cx) to (y - l.cy) }

    /** A card point in the layer's frame with only the rotation undone (the skew stays). */
    private fun unrotated(l: Layer, wx: Float, wy: Float): Pair<Float, Float> {
        val a = rad(-l.rot)
        val c = cos(a).toFloat()
        val s = sin(a).toFloat()
        val dx = wx - l.cx
        val dy = wy - l.cy
        return (dx * c - dy * s) to (dx * s + dy * c)
    }

    private fun local(l: Layer, wx: Float, wy: Float): Pair<Float, Float> {
        val (x, y) = unrotated(l, wx, wy)
        if (!l.skewed) return x to y
        val det = 1f - l.kx * l.ky
        if (abs(det) < 1e-4f) return x to y
        return ((x - l.kx * y) / det) to ((y - l.ky * x) / det)
    }

    // ---- drawing (view-space: dest is the card rectangle on screen) ----

    fun draw(c: Canvas, dest: RectF, density: Float) {
        val k = dest.width() / cardW
        fun sx(wx: Float) = dest.left + wx * k
        fun sy(wy: Float) = dest.top + wy * k
        val l = layer
        c.save()
        c.clipRect(dest)
        c.save()
        inCanvas?.let { p ->
            // Inside a canvas: only the part within it shows (its outline is drawn below).
            val path = android.graphics.Path()
            val ph = listOf(-p.w / 2f to -p.h / 2f, p.w / 2f to -p.h / 2f, p.w / 2f to p.h / 2f, -p.w / 2f to p.h / 2f).map { world(p, it.first, it.second) }
            path.moveTo(sx(ph[0].first), sy(ph[0].second))
            for (i in 1..3) path.lineTo(sx(ph[i].first), sy(ph[i].second))
            path.close()
            c.clipPath(path)
        }
        c.translate(dest.left, dest.top)
        l.applyTo(c, k)
        imgP.alpha = (l.opacity.coerceIn(0f, 1f) * 255).toInt()
        val box = RectF(-l.w * k / 2f, -l.h * k / 2f, l.w * k / 2f, l.h * k / 2f)
        if (canvasMode) {
            // The canvas's layers stay put on the card while it is resized: offset by the resize shift so far.
            var rx = shiftX
            var ry = shiftY
            if (mode == Mode.CORNER || mode == Mode.EDGE) { rx += l.cx - l0.cx; ry += l.cy - l0.cy }
            val a = rad(-l.rot)
            val lx = (rx * cos(a) - ry * sin(a)).toFloat()
            val ly = (rx * sin(a) + ry * cos(a)).toFloat()
            c.save()
            c.clipRect(box)
            c.drawBitmap(bmp, null, RectF((-cardW - lx) * k, (-cardH - ly) * k, (cardW - lx) * k, (cardH - ly) * k), imgP)
            c.restore()
        } else if (l.isFrame) {
            val pr = ImageLayers.picRect(l, bmp.width, bmp.height, k)
            if (emptyFrame) {
                // A light tint and a "+" inside the solid edit box (no dashed edge).
                fillP.color = Color.argb(40, 255, 20, 147)
                c.drawRect(box, fillP)
                line.color = Color.argb(230, 255, 110, 199)
                line.strokeWidth = 2f * density
                val arm = minOf(box.width(), box.height()) * 0.12f
                c.drawLine(-arm, 0f, arm, 0f, line)
                c.drawLine(0f, -arm, 0f, arm, line)
            } else {
                // Moving the picture inside: the trimmed parts show faintly around the frame.
                if (pan) { imgP.alpha = 80; c.drawBitmap(bmp, null, pr, imgP); imgP.alpha = (l.opacity.coerceIn(0f, 1f) * 255).toInt() }
                c.save()
                c.clipRect(box)
                c.drawBitmap(bmp, null, pr, imgP)
                c.restore()
            }
        } else {
            c.drawBitmap(bmp, null, box, imgP)
        }
        c.restore()
        above?.let { c.drawBitmap(it, null, dest, null) }
        if (grid) {
            val step = cardW / 40f
            line.strokeWidth = 1f
            for (i in 0..40) {
                line.color = if (i % 5 == 0) Color.argb(110, 255, 110, 199) else Color.argb(50, 255, 255, 255)
                c.drawLine(sx(i * step), dest.top, sx(i * step), dest.bottom, line)
            }
            var y = 0f
            var j = 0
            while (y <= cardH + 0.01f) {
                line.color = if (j % 5 == 0) Color.argb(110, 255, 110, 199) else Color.argb(50, 255, 255, 255)
                c.drawLine(dest.left, sy(y), dest.right, sy(y), line)
                y += step
                j++
            }
            line.color = Color.argb(200, 255, 20, 147)
            line.strokeWidth = 2f
            c.drawLine(sx(cardW / 2f), dest.top, sx(cardW / 2f), dest.bottom, line)
            c.drawLine(dest.left, sy(cardH / 2f), dest.right, sy(cardH / 2f), line)
        }
        guideX?.let { line.color = Color.CYAN; line.strokeWidth = 2f; c.drawLine(sx(it), dest.top, sx(it), dest.bottom, line) }
        guideY?.let { line.color = Color.CYAN; line.strokeWidth = 2f; c.drawLine(dest.left, sy(it), dest.right, sy(it), line) }
        c.restore()
        // outline and handles
        val hw = l.w / 2f
        val hh = l.h / 2f
        val corners = listOf(-hw to -hh, hw to -hh, hw to hh, -hw to hh).map { world(l, it.first, it.second) }
        line.color = Color.WHITE
        line.strokeWidth = 2f * density
        for (i in 0..3) {
            val a = corners[i]
            val b = corners[(i + 1) % 4]
            c.drawLine(sx(a.first), sy(a.second), sx(b.first), sy(b.second), line)
        }
        if (eraser && wand) return
        if (eraser) {
            // The brush ring, where the next stroke will land.
            val rr = brush * k / 2f
            line.color = Color.BLACK
            line.strokeWidth = 3f * density
            c.drawCircle(sx(curX), sy(curY), rr, line)
            line.color = Color.WHITE
            line.strokeWidth = 1.5f * density
            c.drawCircle(sx(curX), sy(curY), rr, line)
            return
        }
        val r = 7f * density
        fun dot(p: Pair<Float, Float>, color: Int) {
            fillP.color = Color.WHITE
            c.drawCircle(sx(p.first), sy(p.second), r, fillP)
            fillP.color = color
            c.drawCircle(sx(p.first), sy(p.second), r - 2.5f * density, fillP)
        }
        for (p in corners) dot(p, Color.parseColor("#ff1493"))
        for ((ex, ey) in listOf(0f to -hh, hw to 0f, 0f to hh, -hw to 0f)) dot(world(l, ex, ey), Color.parseColor("#ff6ec7"))
        val top = world(l, 0f, -hh)
        val rh = world(l, 0f, -hh - 38f * density / k)
        line.strokeWidth = 2f * density
        c.drawLine(sx(top.first), sy(top.second), sx(rh.first), sy(rh.second), line)
        dot(rh, Color.parseColor("#ff1493"))
    }

    // ---- touch ----

    private fun targetsKey(horizontal: Boolean): FloatArray {
        val base = (if (horizontal) floatArrayOf(0f, cardW / 2f, cardW) else floatArrayOf(0f, cardH / 2f, cardH)) + (if (horizontal) snapX else snapY)
        val p = inCanvas ?: return base
        // Inside a canvas: its edges and centre too (its bounds on the card when it is turned).
        val pts = listOf(-p.w / 2f to -p.h / 2f, p.w / 2f to -p.h / 2f, p.w / 2f to p.h / 2f, -p.w / 2f to p.h / 2f).map { world(p, it.first, it.second) }
        val vs = if (horizontal) pts.map { it.first } else pts.map { it.second }
        return base + floatArrayOf(vs.min(), if (horizontal) p.cx else p.cy, vs.max())
    }

    /** Nearest snap target for value [v]: card edges/centre first, then grid lines. Returns the delta or null. */
    private fun snapDelta(v: Float, horizontal: Boolean): Float? {
        if (!grid && !snap) return null
        var best: Float? = null
        if (snap) for (t in targetsKey(horizontal)) if (abs(t - v) <= 10f * u && (best == null || abs(t - v) < abs(best))) best = t - v
        if (best != null || !grid) return best
        val step = cardW / 40f
        val g = (v / step).roundToInt() * step
        return if (abs(g - v) <= 4f * u) g - v else null
    }

    private fun applyMoveSnap() {
        guideX = null
        guideY = null
        if (!grid && !snap) return
        val l = layer
        val pts = listOf(-l.w / 2f to -l.h / 2f, l.w / 2f to -l.h / 2f, l.w / 2f to l.h / 2f, -l.w / 2f to l.h / 2f).map { world(l, it.first, it.second) }
        val xs = listOf(pts.minOf { it.first }, l.cx, pts.maxOf { it.first })
        val ys = listOf(pts.minOf { it.second }, l.cy, pts.maxOf { it.second })
        var bx = 0f
        var hasX = false
        for (v in xs) {
            val d = snapDelta(v, true) ?: continue
            if (!hasX || abs(d) < abs(bx)) { bx = d; hasX = true }
        }
        var by = 0f
        var hasY = false
        for (v in ys) {
            val d = snapDelta(v, false) ?: continue
            if (!hasY || abs(d) < abs(by)) { by = d; hasY = true }
        }
        l.cx += bx
        l.cy += by
        for (v in xs) for (t in targetsKey(true)) if (abs(v + bx - t) < 0.5f) guideX = t
        for (v in ys) for (t in targetsKey(false)) if (abs(v + by - t) < 0.5f) guideY = t
    }

    fun touch(ev: MotionEvent, dest: RectF, density: Float): Boolean {
        if (moveLocked && !eraser) return true
        val k = dest.width() / cardW
        fun cx(x: Float) = (x - dest.left) / k
        fun cy(y: Float) = (y - dest.top) / k
        val l = layer
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (eraser && wand && workCanvas != null) {
                    // It acts when the finger lifts, so a second finger or a drag calls it off.
                    mode = Mode.WAND
                    tx0 = ev.x
                    ty0 = ev.y
                    return true
                }
                if (eraser && workCanvas != null) {
                    val ex = cx(ev.x)
                    val ey = cy(ev.y - if (aboveFinger) 56f * density else 0f)
                    pushUndo()
                    mode = Mode.ERASE
                    curX = ex
                    curY = ey
                    val (px, py) = toBmp(ex, ey)
                    lastPx = px
                    lastPy = py
                    dab(px, py, px, py)
                    dirty = true
                    changed()
                    return true
                }
                val wx = cx(ev.x)
                val wy = cy(ev.y)
                val thr = 26f * density / k
                val hw = l.w / 2f
                val hh = l.h / 2f
                mode = Mode.NONE
                if (pan && l.isFrame && !emptyFrame) {
                    // Moving the picture inside the frame: any drag on the frame (Fill is set when Pan turns on).
                    val (lx, ly) = local(l, wx, wy)
                    if (abs(lx) <= hw + thr && abs(ly) <= hh + thr) {
                        mode = Mode.PAN
                        onBegin?.invoke()
                        l0 = l.copy()
                        tx0 = wx
                        ty0 = wy
                        return true
                    }
                    return false
                }
                val rh = world(l, 0f, -hh - 38f * density / k)
                if (hypot(wx - rh.first, wy - rh.second) <= thr) {
                    mode = Mode.ROT
                } else {
                    var bestD = thr
                    for ((sxn, syn) in listOf(-1 to -1, 1 to -1, 1 to 1, -1 to 1)) {
                        val p = world(l, sxn * hw, syn * hh)
                        val d = hypot(wx - p.first, wy - p.second)
                        if (d < bestD) { bestD = d; mode = Mode.CORNER; hsx = sxn; hsy = syn }
                    }
                    if (mode == Mode.NONE) {
                        for ((sxn, syn) in listOf(0 to -1, 1 to 0, 0 to 1, -1 to 0)) {
                            val p = world(l, sxn * hw, syn * hh)
                            val d = hypot(wx - p.first, wy - p.second)
                            if (d < bestD) { bestD = d; mode = if (skew) Mode.SKEW else Mode.EDGE; hsx = sxn; hsy = syn }
                        }
                    }
                    if (mode == Mode.NONE) {
                        val (lx, ly) = local(l, wx, wy)
                        if (abs(lx) <= hw && abs(ly) <= hh) mode = Mode.MOVE
                    }
                }
                if (mode == Mode.NONE) return false
                onBegin?.invoke()
                l0 = l.copy()
                tx0 = wx
                ty0 = wy
                return true
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                if (canvasMode && (mode == Mode.CORNER || mode == Mode.EDGE)) { shiftX += l.cx - l0.cx; shiftY += l.cy - l0.cy }
                if (mode == Mode.ERASE) cancelStroke()
                if (eraser || moveLocked) {
                    // Erasing: a second finger only stops the stroke (zooming is the magnifier's job).
                    mode = Mode.NONE
                    return true
                }
                if (ev.pointerCount == 2) {
                    mode = Mode.PINCH
                    l0 = l.copy()
                    val ax = cx(ev.getX(0)); val ay = cy(ev.getY(0)); val bx = cx(ev.getX(1)); val by = cy(ev.getY(1))
                    dist0 = max(1f, hypot(bx - ax, by - ay))
                    ang0 = Math.toDegrees(atan2((by - ay).toDouble(), (bx - ax).toDouble())).toFloat()
                    mx0 = (ax + bx) / 2f
                    my0 = (ay + by) / 2f
                }
                return true
            }
            MotionEvent.ACTION_POINTER_UP -> {
                mode = Mode.NONE
                onCommit?.invoke()
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (mode == Mode.NONE) return true
                if (mode == Mode.WAND) {
                    if (hypot(ev.x - tx0, ev.y - ty0) > 16f * density) mode = Mode.NONE
                    return true
                }
                if (mode == Mode.ERASE) {
                    if (ev.pointerCount == 1) {
                        val ex = cx(ev.x)
                        val ey = cy(ev.y - if (aboveFinger) 56f * density else 0f)
                        curX = ex
                        curY = ey
                        val (px, py) = toBmp(ex, ey)
                        dab(lastPx, lastPy, px, py)
                        lastPx = px
                        lastPy = py
                        changed()
                    }
                    return true
                }
                if (mode == Mode.PINCH && ev.pointerCount >= 2) {
                    val ax = cx(ev.getX(0)); val ay = cy(ev.getY(0)); val bx = cx(ev.getX(1)); val by = cy(ev.getY(1))
                    val d = max(1f, hypot(bx - ax, by - ay))
                    val a = Math.toDegrees(atan2((by - ay).toDouble(), (bx - ax).toDouble())).toFloat()
                    val s = d / dist0
                    l.w = max(8f * u, l0.w * s)
                    l.h = max(8f * u, l0.h * s)
                    l.rot = l0.rot + (a - ang0)
                    l.cx = l0.cx + (ax + bx) / 2f - mx0
                    l.cy = l0.cy + (ay + by) / 2f - my0
                    changed()
                    return true
                }
                if (ev.pointerCount != 1) return true
                val wx = cx(ev.x)
                val wy = cy(ev.y)
                when (mode) {
                    Mode.PAN -> {
                        val (ax, ay) = local(l0, tx0, ty0)
                        val (bx, by) = local(l0, wx, wy)
                        var dx = bx - ax
                        var dy = by - ay
                        if (l0.mx) dx = -dx
                        if (l0.fy) dy = -dy
                        val pr = ImageLayers.picRect(l0, bmp.width, bmp.height)
                        val ox = pr.width() - l0.w
                        val oy = pr.height() - l0.h
                        if (ox > 0.5f) l.px = (l0.px - 2f * dx / ox).coerceIn(-1f, 1f)
                        if (oy > 0.5f) l.py = (l0.py - 2f * dy / oy).coerceIn(-1f, 1f)
                    }
                    Mode.MOVE -> {
                        l.cx = l0.cx + (wx - tx0)
                        l.cy = l0.cy + (wy - ty0)
                        applyMoveSnap()
                    }
                    Mode.ROT -> {
                        var a = Math.toDegrees(atan2((wy - l0.cy).toDouble(), (wx - l0.cx).toDouble())).toFloat() + 90f
                        if (grid) {
                            val q = (a / 15f).roundToInt() * 15f
                            if (abs(q - a) <= 4f) a = q
                        }
                        l.rot = a
                    }
                    Mode.CORNER, Mode.EDGE -> {
                        var (tlx, tly) = local(l0, wx, wy)
                        val unrot = abs(l0.rot % 360f) < 0.01f
                        guideX = null
                        guideY = null
                        if (unrot && (grid || snap)) {
                            if (hsx != 0) snapDelta(l0.cx + tlx, true)?.let { tlx += it; guideX = l0.cx + tlx }
                            if (hsy != 0) snapDelta(l0.cy + tly, false)?.let { tly += it; guideY = l0.cy + tly }
                        }
                        if (mode == Mode.CORNER && lock) {
                            // Ratio kept, the opposite corner stays where it is: scale by how far the finger is
                            // along the diagonal measured from that fixed corner.
                            val dx = hsx * l0.w
                            val dy = hsy * l0.h
                            val px = tlx + hsx * l0.w / 2f
                            val py = tly + hsy * l0.h / 2f
                            val s = max(max(0.02f, 8f * u / min(l0.w, l0.h)), (px * dx + py * dy) / (dx * dx + dy * dy))
                            val nw = l0.w * s
                            val nh = l0.h * s
                            val shx = hsx * (nw - l0.w) / 2f
                            val shy = hsy * (nh - l0.h) / 2f
                            val (mvx, mvy) = dir(l0, shx, shy)
                            l.w = nw
                            l.h = nh
                            l.cx = l0.cx + mvx
                            l.cy = l0.cy + mvy
                        } else {
                            var nw = l0.w
                            var nh = l0.h
                            var shx = 0f
                            var shy = 0f
                            if (hsx != 0) { nw = max(8f * u, hsx * tlx + l0.w / 2f); shx = hsx * (nw - l0.w) / 2f }
                            if (hsy != 0) { nh = max(8f * u, hsy * tly + l0.h / 2f); shy = hsy * (nh - l0.h) / 2f }
                            if (lock && mode == Mode.EDGE) {
                                // Lock keeps the ratio: dragging an edge scales both sides, the opposite edge stays put.
                                val sc = if (hsx != 0) nw / l0.w else nh / l0.h
                                nw = l0.w * sc
                                nh = l0.h * sc
                            }
                            val (mvx, mvy) = dir(l0, shx, shy)
                            l.w = nw
                            l.h = nh
                            l.cx = l0.cx + mvx
                            l.cy = l0.cy + mvy
                        }
                    }
                    Mode.SKEW -> {
                        // The dragged side slides along itself; the opposite side stays put (Photoshop's Skew).
                        val (ux, uy) = unrotated(l0, wx, wy)
                        val (u0x, u0y) = unrotated(l0, tx0, ty0)
                        val hw = l0.w / 2f
                        val hh = l0.h / 2f
                        val lim = Math.tan(Math.toRadians(75.0)).toFloat()
                        var mvx = 0f
                        var mvy = 0f
                        if (hsy != 0) {
                            val d = ux - u0x
                            var nk = (l0.kx + hsy * d / (2f * hh)).coerceIn(-lim, lim)
                            var deg = -Math.toDegrees(Math.atan(nk.toDouble())).toFloat()
                            if (grid) { val q = (deg / 5f).roundToInt() * 5f; if (abs(q - deg) <= 1.5f) deg = q }
                            nk = -Math.tan(Math.toRadians(deg.toDouble())).toFloat()
                            l.skx = deg
                            mvx = hsy * (nk - l0.kx) * hh
                        } else {
                            val d = uy - u0y
                            var nk = (l0.ky + hsx * d / (2f * hw)).coerceIn(-lim, lim)
                            var deg = -Math.toDegrees(Math.atan(nk.toDouble())).toFloat()
                            if (grid) { val q = (deg / 5f).roundToInt() * 5f; if (abs(q - deg) <= 1.5f) deg = q }
                            nk = -Math.tan(Math.toRadians(deg.toDouble())).toFloat()
                            l.sky = deg
                            mvy = hsx * (nk - l0.ky) * hw
                        }
                        // Keep the opposite side still: the centre moves by mv (half of the dragged side's own shift).
                        val a = rad(l0.rot)
                        val cs = cos(a).toFloat()
                        val sn = sin(a).toFloat()
                        val hx = mvx
                        val hy = mvy
                        l.cx = l0.cx + hx * cs - hy * sn
                        l.cy = l0.cy + hx * sn + hy * cs
                    }
                    else -> {}
                }
                changed()
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (canvasMode && (mode == Mode.CORNER || mode == Mode.EDGE)) { shiftX += l.cx - l0.cx; shiftY += l.cy - l0.cy }
                if (mode == Mode.WAND) {
                    if (ev.actionMasked == MotionEvent.ACTION_UP) { wandAt(cx(ev.x), cy(ev.y)); onStroke?.invoke() }
                } else if (mode == Mode.ERASE) onStroke?.invoke() else if (mode != Mode.NONE) onCommit?.invoke()
                mode = Mode.NONE
                guideX = null
                guideY = null
                changed()
                return true
            }
        }
        return true
    }
}
