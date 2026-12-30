package com.kyriedevles.turtleboxgx

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView

/** Where the crop frame is, in the coordinates of the (unflipped or flipped) preview picture. */
class CropParams(
    val cx: Float, val cy: Float, val fw: Float, val theta: Float, val flipH: Boolean, val flipV: Boolean,
    /** The frame's height when it was stretched away from the art box's shape; 0 = that shape. */
    val fh: Float = 0f,
)

/**
 * The picture stays still; the crop frame is what you move, as a layer is on the card: drag inside it, drag a corner or
 * side handle to resize, drag the round handle to tilt, pinch and twist with two fingers. It starts in the art box's
 * shape; with [lock] off the handles stretch it.
 */
class CropView(context: Context, base: Bitmap, private val aspect: Float, private val origScale: Float, private val keepShape: Boolean) : View(context) {
    private var bmp = base
    private val bw get() = bmp.width.toFloat()
    private val bh get() = bmp.height.toFloat()
    private var cx = 0f
    private var cy = 0f
    private var fw = 0f
    private var fh = 0f
    /** Resizing keeps the frame's shape. */
    var lock = true
    private var theta = 0f
    private var flipH = false
    private var flipV = false
    private var s = 1f
    private var tx = 0f
    private var ty = 0f
    private val d = resources.displayMetrics.density
    private val bmpPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val dim = Paint().apply { color = Color.argb(140, 0, 0, 0) }
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#ff1493")
        style = Paint.Style.STROKE
        strokeWidth = 1f * d
        pathEffect = DashPathEffect(floatArrayOf(6f * d, 4f * d), 0f)
    }
    private val grid = Paint().apply {
        color = Color.argb(110, 255, 255, 255)
        strokeWidth = 1f
    }
    private val handleFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val handleLine = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#ff1493")
        style = Paint.Style.STROKE
        strokeWidth = 2f * d
    }
    var onAngle: ((Float) -> Unit)? = null
    var onInfo: ((String) -> Unit)? = null

    private val sx = floatArrayOf(-1f, 1f, 1f, -1f)
    private val sy = floatArrayOf(-1f, -1f, 1f, 1f)
    private fun rx(x: Float, y: Float, deg: Float): Float = x * Math.cos(Math.toRadians(deg.toDouble())).toFloat() - y * Math.sin(Math.toRadians(deg.toDouble())).toFloat()
    private fun ry(x: Float, y: Float, deg: Float): Float = x * Math.sin(Math.toRadians(deg.toDouble())).toFloat() + y * Math.cos(Math.toRadians(deg.toDouble())).toFloat()

    private fun cornerX(i: Int, cx: Float, cy: Float, w: Float, h: Float, th: Float) = cx + rx(sx[i] * w / 2f, sy[i] * h / 2f, th)
    private fun cornerY(i: Int, cx: Float, cy: Float, w: Float, h: Float, th: Float) = cy + ry(sx[i] * w / 2f, sy[i] * h / 2f, th)

    private fun valid(cx: Float, cy: Float, w: Float, h: Float, th: Float): Boolean {
        for (i in 0..3) {
            val x = cornerX(i, cx, cy, w, h, th)
            val y = cornerY(i, cx, cy, w, h, th)
            if (x < -0.5f || y < -0.5f || x > bw + 0.5f || y > bh + 0.5f) return false
        }
        return true
    }

    /** The smallest side the frame may have. */
    private fun minSide() = minOf(bw, bh) * 0.05f

    /** The largest share (up to 1) of [w] × [h] that stays inside the picture about this centre. */
    private fun fitAbout(cx: Float, cy: Float, th: Float, w: Float, h: Float): Float {
        if (valid(cx, cy, w, h, th)) return 1f
        var lo = 0f
        var hi = 1f
        for (i in 0 until 24) {
            val mid = (lo + hi) / 2f
            if (valid(cx, cy, w * mid, h * mid, th)) lo = mid else hi = mid
        }
        return lo
    }

    /** Takes the size [w] × [h] at the tilt [th], shrunk in shape when it does not fit. */
    private fun take(w: Float, h: Float, th: Float) {
        theta = th
        val k = fitAbout(cx, cy, th, w, h)
        fw = w * k
        fh = h * k
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        val pad = 20f * d
        // Extra room above the picture for the tilt handle.
        val top = 48f * d
        s = minOf((w - 2 * pad) / bw, (h - top - pad) / bh)
        tx = (w - bw * s) / 2f
        ty = top + (h - top - pad - bh * s) / 2f
        if (fw == 0f) reset()
    }

    fun reset() {
        theta = 0f
        fw = minOf(bw, bh * aspect)
        fh = fw / aspect
        cx = bw / 2f
        cy = bh / 2f
        onAngle?.invoke(0f)
        changed()
    }

    private fun stretched() = Math.abs(fw / fh - aspect) > aspect * 0.005f

    private fun changed() {
        val w = Math.round(fw * origScale)
        val h = Math.round(fh * origScale)
        val note = if (!keepShape && stretched()) " · stretched to fit" else ""
        onInfo?.invoke("Crop $w × $h px$note")
        invalidate()
    }

    /** The size the frame had before tilting began to shrink it, so tilting back gives it back. */
    private var wantW = 0f
    private var wantH = 0f
    private var fitW = -1f
    private var fitH = -1f

    fun rotateTo(deg: Float) {
        if (fw != fitW || fh != fitH) {
            wantW = fw
            wantH = fh
        }
        take(wantW, wantH, deg)
        fitW = fw
        fitH = fh
        changed()
    }

    /** Mirrors the picture itself (the frame stays on the same part of it). */
    fun flip(vertical: Boolean) {
        val m = Matrix()
        if (vertical) {
            m.postScale(1f, -1f)
            m.postTranslate(0f, bh)
            cy = bh - cy
            flipV = !flipV
        } else {
            m.postScale(-1f, 1f)
            m.postTranslate(bw, 0f)
            cx = bw - cx
            flipH = !flipH
        }
        bmp = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, if (vertical) Matrix().apply { setScale(1f, -1f) } else Matrix().apply { setScale(-1f, 1f) }, true)
        theta = -theta
        onAngle?.invoke(theta)
        changed()
    }

    fun snapshot() = CropParams(cx, cy, fw, theta, flipH, flipV, if (stretched()) fh else 0f)

    /** Puts the frame back where an earlier crop had it; the default frame if it no longer fits. */
    fun restore(p: CropParams) {
        reset()
        if (p.flipH) flip(false)
        if (p.flipV) flip(true)
        // The art box may have another shape by now (card type changed): an unstretched frame takes the new one.
        val h = if (p.fh > 0f) p.fh else p.fw / aspect
        val k = fitAbout(p.cx, p.cy, p.theta, p.fw, h)
        if (minOf(p.fw, h) * k >= minSide()) {
            cx = p.cx
            cy = p.cy
            theta = p.theta
            fw = p.fw * k
            fh = h * k
        }
        onAngle?.invoke(theta)
        changed()
    }

    private enum class Mode { NONE, MOVE, RESIZE, ROTATE }

    private var mode = Mode.NONE
    /** The dragged handle: -1, 0 or 1 across and down. */
    private var hx = 0
    private var hy = 0
    /** The frame when the drag began. */
    private var w0 = 0f
    private var h0 = 0f
    private var lastX = 0f
    private var lastY = 0f
    /** Two fingers: the angle between them when they met, and the tilt then. */
    private var twist0 = 0f
    private var tilt0 = 0f
    private var twisting = false
    private val scaler = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(det: ScaleGestureDetector): Boolean {
            val f = det.scaleFactor.coerceAtLeast(minOf(1f, minSide() / minOf(fw, fh)))
            take(fw * f, fh * f, theta)
            changed()
            return true
        }
    })

    private fun toBx(vx: Float) = (vx - tx) / s
    private fun toBy(vy: Float) = (vy - ty) / s

    /** A point of the frame, [ax] and [ay] half-sizes from its centre, on the screen. */
    private fun atX(ax: Float, ay: Float) = tx + (cx + rx(ax * fw / 2f, ay * fh / 2f, theta)) * s
    private fun atY(ax: Float, ay: Float) = ty + (cy + ry(ax * fw / 2f, ay * fh / 2f, theta)) * s
    private fun knobX() = atX(0f, -1f) + rx(0f, -32f * d, theta)
    private fun knobY() = atY(0f, -1f) + ry(0f, -32f * d, theta)

    private fun fingerAngle(ev: MotionEvent) = Math.toDegrees(Math.atan2((ev.getY(1) - ev.getY(0)).toDouble(), (ev.getX(1) - ev.getX(0)).toDouble())).toFloat()

    private fun wrap(a: Float): Float {
        var v = a % 360f
        if (v > 180f) v -= 360f
        if (v < -180f) v += 360f
        return v
    }

    private fun tiltTo(a: Float) {
        var v = wrap(a)
        // Holds the upright positions when close to them.
        val q = Math.round(v / 90f) * 90f
        if (Math.abs(v - q) <= 1.5f) v = q
        rotateTo(v)
        onAngle?.invoke(theta)
    }

    /** Drags the handle to the screen point: the opposite corner or side stays where it is. */
    private fun resize(x: Float, y: Float) {
        val ox = cx + rx(-hx * fw / 2f, -hy * fh / 2f, theta)
        val oy = cy + ry(-hx * fw / 2f, -hy * fh / 2f, theta)
        val px = toBx(x) - ox
        val py = toBy(y) - oy
        val lx = rx(px, py, -theta) * hx
        val ly = ry(px, py, -theta) * hy
        fun ncx(w: Float, h: Float) = ox + rx(hx * w / 2f, hy * h / 2f, theta)
        fun ncy(w: Float, h: Float) = oy + ry(hx * w / 2f, hy * h / 2f, theta)
        /** Goes towards [w] × [h] as far as the picture allows. */
        fun go(w: Float, h: Float) {
            var t = 1f
            if (!valid(ncx(w, h), ncy(w, h), w, h, theta)) {
                var lo = 0f
                var hi = 1f
                for (i in 0 until 24) {
                    val mid = (lo + hi) / 2f
                    val mw = fw + (w - fw) * mid
                    val mh = fh + (h - fh) * mid
                    if (valid(ncx(mw, mh), ncy(mw, mh), mw, mh, theta)) lo = mid else hi = mid
                }
                t = lo
            }
            val nw = fw + (w - fw) * t
            val nh = fh + (h - fh) * t
            cx = ncx(nw, nh)
            cy = ncy(nw, nh)
            fw = nw
            fh = nh
        }
        val min = minSide()
        if (lock) {
            val k = when {
                hy == 0 -> lx / w0
                hx == 0 -> ly / h0
                else -> (lx * w0 + ly * h0) / (w0 * w0 + h0 * h0)
            }.coerceAtLeast(min / minOf(w0, h0))
            go(w0 * k, h0 * k)
        } else {
            // One side at a time, so a side that has reached the edge does not stop the other.
            if (hx != 0) go(lx.coerceAtLeast(min), fh)
            if (hy != 0) go(fw, ly.coerceAtLeast(min))
        }
        changed()
    }

    override fun onTouchEvent(ev: MotionEvent): Boolean {
        scaler.onTouchEvent(ev)
        if (ev.pointerCount > 1) {
            mode = Mode.NONE
            if (ev.actionMasked == MotionEvent.ACTION_POINTER_DOWN) {
                twist0 = fingerAngle(ev)
                tilt0 = theta
                twisting = false
            } else if (ev.actionMasked == MotionEvent.ACTION_MOVE) {
                val turn = wrap(fingerAngle(ev) - twist0)
                // A plain pinch must not tilt the picture by accident.
                if (!twisting && Math.abs(turn) > 6f) {
                    twisting = true
                    twist0 = fingerAngle(ev)
                } else if (twisting) {
                    tiltTo(tilt0 + turn)
                }
            }
            return true
        }
        if (scaler.isInProgress) return true
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                mode = Mode.NONE
                var best = 28f * d
                fun near(x: Float, y: Float) = Math.hypot((ev.x - x).toDouble(), (ev.y - y).toDouble()).toFloat()
                if (near(knobX(), knobY()) <= best) {
                    mode = Mode.ROTATE
                    best = near(knobX(), knobY())
                }
                for ((ax, ay) in handles) {
                    val away = near(atX(ax.toFloat(), ay.toFloat()), atY(ax.toFloat(), ay.toFloat()))
                    if (away < best) {
                        best = away
                        mode = Mode.RESIZE
                        hx = ax
                        hy = ay
                    }
                }
                if (mode == Mode.NONE) {
                    // Inside the frame? Look at the point in the frame's own axes.
                    val px = toBx(ev.x) - cx
                    val py = toBy(ev.y) - cy
                    val lx = rx(px, py, -theta)
                    val ly = ry(px, py, -theta)
                    if (Math.abs(lx) <= fw / 2f && Math.abs(ly) <= fh / 2f) mode = Mode.MOVE
                }
                w0 = fw
                h0 = fh
                lastX = ev.x
                lastY = ev.y
            }
            MotionEvent.ACTION_MOVE -> when (mode) {
                Mode.MOVE -> {
                    val dx = (ev.x - lastX) / s
                    val dy = (ev.y - lastY) / s
                    lastX = ev.x
                    lastY = ev.y
                    when {
                        valid(cx + dx, cy + dy, fw, fh, theta) -> { cx += dx; cy += dy }
                        valid(cx + dx, cy, fw, fh, theta) -> cx += dx
                        valid(cx, cy + dy, fw, fh, theta) -> cy += dy
                    }
                    changed()
                }
                Mode.RESIZE -> resize(ev.x, ev.y)
                Mode.ROTATE -> tiltTo(Math.toDegrees(Math.atan2((toBy(ev.y) - cy).toDouble(), (toBx(ev.x) - cx).toDouble())).toFloat() + 90f)
                Mode.NONE -> {}
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> mode = Mode.NONE
        }
        return true
    }

    /** Corners, then side middles. */
    private val handles = listOf(-1 to -1, 1 to -1, 1 to 1, -1 to 1, 0 to -1, 1 to 0, 0 to 1, -1 to 0)

    private fun vx(i: Int) = tx + cornerX(i, cx, cy, fw, fh, theta) * s
    private fun vy(i: Int) = ty + cornerY(i, cx, cy, fw, fh, theta) * s

    override fun onDraw(c: Canvas) {
        c.drawColor(Color.BLACK)
        c.save()
        c.translate(tx, ty)
        c.scale(s, s)
        c.drawBitmap(bmp, 0f, 0f, bmpPaint)
        c.restore()
        val frame = Path().apply {
            moveTo(vx(0), vy(0))
            lineTo(vx(1), vy(1))
            lineTo(vx(2), vy(2))
            lineTo(vx(3), vy(3))
            close()
        }
        val outside = Path().apply {
            fillType = Path.FillType.EVEN_ODD
            addRect(tx, ty, tx + bw * s, ty + bh * s, Path.Direction.CW)
            addPath(frame)
        }
        c.drawPath(outside, dim)
        for (i in 1..2) {
            val t = i / 3f
            // lines parallel to the top/bottom edges and to the left/right edges
            c.drawLine(vx(0) + (vx(3) - vx(0)) * t, vy(0) + (vy(3) - vy(0)) * t, vx(1) + (vx(2) - vx(1)) * t, vy(1) + (vy(2) - vy(1)) * t, grid)
            c.drawLine(vx(0) + (vx(1) - vx(0)) * t, vy(0) + (vy(1) - vy(0)) * t, vx(3) + (vx(2) - vx(3)) * t, vy(3) + (vy(2) - vy(3)) * t, grid)
        }
        c.drawPath(frame, line)
        c.drawLine(atX(0f, -1f), atY(0f, -1f), knobX(), knobY(), handleLine)
        for ((ax, ay) in handles) {
            val x = atX(ax.toFloat(), ay.toFloat())
            val y = atY(ax.toFloat(), ay.toFloat())
            val r = (if (ax != 0 && ay != 0) 7f else 5.5f) * d
            c.drawCircle(x, y, r, handleFill)
            c.drawCircle(x, y, r, handleLine)
        }
        c.drawCircle(knobX(), knobY(), 7f * d, handleFill)
        c.drawCircle(knobX(), knobY(), 7f * d, handleLine)
    }
}

object Cropper {
    /** Crops from the ORIGINAL file at its own resolution (up to [maxW] px wide); falls back to the preview if that fails. */
    fun render(p: CropParams, aspect: Float, base: Bitmap, bytes: ByteArray, origW: Int, maxW: Int, keepShape: Boolean): Bitmap {
        val r = origW.toFloat() / base.width
        val fh = if (p.fh > 0f) p.fh else p.fw / aspect
        // A stretched frame fills the art box's shape, unless the picture takes the frame's own shape ([keepShape]).
        val shape = if (keepShape && p.fh > 0f) p.fw / fh else aspect
        val ow = minOf(Math.round(maxOf(p.fw, fh * shape) * r), maxW, (maxW * maxOf(1f, shape)).toInt()).coerceAtLeast(1)
        val oh = (ow / shape).toInt().coerceAtLeast(1)
        val kx = ow / p.fw
        val ky = if (p.fh > 0f) oh / fh else kx
        val pw = base.width.toFloat()
        val ph = base.height.toFloat()
        val cosT = Math.cos(Math.toRadians(p.theta.toDouble())).toFloat()
        val sinT = Math.sin(Math.toRadians(p.theta.toDouble())).toFloat()

        fun compose(toPreview: Matrix): Matrix {
            val mat = Matrix(toPreview)
            if (p.flipH) { mat.postScale(-1f, 1f); mat.postTranslate(pw, 0f) }
            if (p.flipV) { mat.postScale(1f, -1f); mat.postTranslate(0f, ph) }
            mat.postTranslate(-p.cx, -p.cy)
            mat.postRotate(-p.theta)
            mat.postScale(kx, ky)
            mat.postTranslate(ow / 2f, oh / 2f)
            return mat
        }

        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        try {
            // Region of the original that the (rotated) frame touches.
            var x0 = Float.MAX_VALUE
            var y0 = Float.MAX_VALUE
            var x1 = -Float.MAX_VALUE
            var y1 = -Float.MAX_VALUE
            val sx = floatArrayOf(-1f, 1f, 1f, -1f)
            val sy = floatArrayOf(-1f, -1f, 1f, 1f)
            for (i in 0..3) {
                val lx = sx[i] * p.fw / 2f
                val ly = sy[i] * fh / 2f
                var x = p.cx + lx * cosT - ly * sinT
                var y = p.cy + lx * sinT + ly * cosT
                if (p.flipH) x = pw - x
                if (p.flipV) y = ph - y
                x0 = minOf(x0, x * r); x1 = maxOf(x1, x * r)
                y0 = minOf(y0, y * r); y1 = maxOf(y1, y * r)
            }
            val region = Rect(
                (x0.toInt() - 2).coerceAtLeast(0),
                (y0.toInt() - 2).coerceAtLeast(0),
                (x1.toInt() + 3).coerceAtMost(Math.round(base.width * r)),
                (y1.toInt() + 3).coerceAtMost(Math.round(base.height * r)),
            )
            @Suppress("DEPRECATION")
            val dec = BitmapRegionDecoder.newInstance(bytes, 0, bytes.size, false)
            val src = dec.decodeRegion(region, BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.ARGB_8888 })
            dec.recycle()
            val toPreview = Matrix()
            toPreview.postTranslate(region.left.toFloat(), region.top.toFloat())
            toPreview.postScale(1f / r, 1f / r)
            val out = Bitmap.createBitmap(ow, oh, Bitmap.Config.ARGB_8888)
            Canvas(out).drawBitmap(src, compose(toPreview), paint)
            return out
        } catch (t: Throwable) {
            val out = Bitmap.createBitmap(ow, oh, Bitmap.Config.ARGB_8888)
            Canvas(out).drawBitmap(base, compose(Matrix()), paint)
            return out
        }
    }

    /** Full-screen crop. [onCrop] gets the cropped picture, [onWhole] means "use the whole image" (true = keep the original resolution). */
    fun show(
        activity: Activity, preview: Bitmap, bytes: ByteArray, origW: Int, aspect: Float, onCrop: (Bitmap) -> Unit, onWhole: (Boolean) -> Unit,
        start: CropParams? = null, onParams: ((CropParams) -> Unit)? = null,
        /** The picture takes the frame's own shape when stretched (a free layer), not the shape given. */
        keepShape: Boolean = false,
    ) {
        val d = activity.resources.displayMetrics.density
        val pink = Theme.pink
        val dlg = Dialog(activity, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
        dlg.window?.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Theme.ground)
        }
        val info = TextView(activity).apply {
            setTextColor(Theme.label)
            gravity = Gravity.CENTER
            setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 12f)
        }
        val cv = CropView(activity, preview, aspect, origW.toFloat() / preview.width, keepShape)
        fun pill(t: String) = TextView(activity).apply {
            text = t
            gravity = Gravity.CENTER
            maxLines = 1
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 13f)
            setTextColor(pink)
            setPadding((12 * d).toInt(), 0, (12 * d).toInt(), 0)
            background = Theme.field(10 * d, 1.5f * d)
        }
        val lockPill = pill("Lock ratio")
        fun showLock() {
            lockPill.setTextColor(if (cv.lock) Theme.onPink else pink)
            lockPill.background = Theme.choice(cv.lock, 8 * d, 1.5f * d, 3 * d)
            lockPill.isSelected = cv.lock
            lockPill.contentDescription = if (cv.lock) "Lock ratio, on" else "Lock ratio, off"
        }
        showLock()
        lockPill.setOnClickListener { cv.lock = !cv.lock; showLock() }
        val top = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding((12 * d).toInt(), (28 * d).toInt(), (12 * d).toInt(), (6 * d).toInt())
        }
        top.addView(lockPill, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, (34 * d).toInt()))
        top.addView(info, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        top.addView(pill("Reset").apply { setOnClickListener { cv.reset() } }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, (34 * d).toInt()))
        root.addView(top, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        root.addView(cv, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        cv.onInfo = { info.text = it }

        fun btn(t: String, strong: Boolean) = Button(activity).apply {
            text = t
            isAllCaps = false
            setTextColor(if (strong) Color.WHITE else pink)
            setTextColor(if (strong) Theme.onPink else Theme.pink)
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            background = if (strong) Theme.on(cut = 14 * d, shadow = 6 * d) else Theme.field(14 * d, 1.5f * d, 4 * d)
        }
        val angleBox = EditText(activity).apply {
            setText("0")
            setTextColor(pink)
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL or InputType.TYPE_NUMBER_FLAG_SIGNED
            setSingleLine(true)
            setSelectAllOnFocus(true)
            background = Theme.field(10 * d, 1.5f * d)
            setPadding((6 * d).toInt(), (4 * d).toInt(), (6 * d).toInt(), (4 * d).toInt())
        }
        val seek = SeekBar(activity).apply {
            max = 3600
            progress = 1800
            progressTintList = android.content.res.ColorStateList.valueOf(pink)
            thumbTintList = android.content.res.ColorStateList.valueOf(pink)
        }
        var busy = false
        fun fmtA(v: Float): String {
            val r = Math.round(v * 100f) / 100f
            return if (r == Math.round(r).toFloat()) Math.round(r).toString() else r.toString()
        }
        // The frame's tilt in degrees, -180..180: slider in 0.1 steps, or any fraction typed in the box.
        fun setAngle(deg: Float, fromBox: Boolean = false) {
            val v = deg.coerceIn(-180f, 180f)
            cv.rotateTo(v)
            busy = true
            if (!fromBox) angleBox.setText(fmtA(v))
            seek.progress = Math.round((v + 180f) * 10f)
            busy = false
        }
        cv.onAngle = { v ->
            busy = true
            angleBox.setText(fmtA(v))
            seek.progress = Math.round((v + 180f) * 10f).coerceIn(0, 3600)
            busy = false
        }
        seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                if (fromUser && !busy) setAngle(p / 10f - 180f)
            }

            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {}
        })
        angleBox.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(t: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(t: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(t: Editable?) {
                if (busy) return
                val v = t?.toString()?.toFloatOrNull() ?: return
                setAngle(v, fromBox = true)
            }
        })
        val angleRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding((12 * d).toInt(), 0, (12 * d).toInt(), 0)
        }
        angleRow.addView(TextView(activity).apply { text = "Tilt"; setTextColor(pink); setPadding(0, 0, (8 * d).toInt(), 0) })
        angleRow.addView(seek, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        angleRow.addView(angleBox, LinearLayout.LayoutParams((84 * d).toInt(), (42 * d).toInt()))
        angleRow.addView(TextView(activity).apply { text = "°"; setTextColor(pink); setPadding((4 * d).toInt(), 0, 0, 0) })

        val cur = { (seek.progress / 10f - 180f) }
        // One joined bar, so each label has room.
        val tools = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            background = Theme.field(12 * d, 1.5f * d)
        }
        fun tool(t: String, says: String, act: () -> Unit) {
            if (tools.childCount > 0) {
                tools.addView(View(activity).apply { setBackgroundColor(Color.argb(70, 255, 110, 199)) },
                    LinearLayout.LayoutParams((1 * d).toInt(), ViewGroup.LayoutParams.MATCH_PARENT).apply { topMargin = (10 * d).toInt(); bottomMargin = (10 * d).toInt() })
            }
            val cell = pill(t).apply {
                background = null
                setPadding(0, 0, 0, 0)
                contentDescription = says
                setOnClickListener { act() }
            }
            tools.addView(cell, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
        }
        tool("↺ 90°", "Turn left") { var v = cur() - 90f; if (v < -180f) v += 360f; setAngle(v) }
        tool("↻ 90°", "Turn right") { var v = cur() + 90f; if (v > 180f) v -= 360f; setAngle(v) }
        tool("⇋ Mirror", "Mirror") { cv.flip(false) }
        tool("⇅ Flip", "Flip") { cv.flip(true) }
        val bar = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding((12 * d).toInt(), (8 * d).toInt(), (12 * d).toInt(), (20 * d).toInt())
        }
        val keep = android.widget.CheckBox(activity).apply {
            text = "Keep original resolution"
            isChecked = true
            setTextColor(Theme.label)
            buttonTintList = android.content.res.ColorStateList.valueOf(pink)
            setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 13f)
            setPadding((12 * d).toInt(), 0, (12 * d).toInt(), 0)
        }
        val cancel = btn("Cancel", false).apply { setOnClickListener { dlg.dismiss() } }
        val whole = btn("Whole image", false).apply { setOnClickListener { dlg.dismiss(); onWhole(keep.isChecked) } }
        val ok = btn("Crop", true)
        ok.setOnClickListener {
            val params = cv.snapshot()
            val keepOriginal = keep.isChecked
            ok.text = "Cropping…"
            for (b in listOf(ok, cancel, whole)) b.isEnabled = false
            Thread {
                val out = render(params, aspect, preview, bytes, origW, if (keepOriginal) 8192 else 2000, keepShape)
                activity.runOnUiThread {
                    dlg.dismiss()
                    onParams?.invoke(params)
                    onCrop(out)
                }
            }.start()
        }
        for (b in listOf(cancel, whole, ok)) {
            bar.addView(b, LinearLayout.LayoutParams(0, (48 * d).toInt(), 1f).apply { marginStart = (4 * d).toInt(); marginEnd = (4 * d).toInt() })
        }
        root.addView(angleRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        root.addView(tools, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (44 * d).toInt()).apply {
            setMargins((12 * d).toInt(), (6 * d).toInt(), (12 * d).toInt(), (6 * d).toInt())
        })
        root.addView(keep, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        root.addView(bar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        dlg.setContentView(root)
        // After the angle and size read-outs are connected, so they show the restored frame.
        start?.let { cv.restore(it) }
        dlg.show()
    }
}
