package com.kyriedevles.turtleboxgx

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.GradientDrawable
import android.view.MotionEvent
import android.view.View

object Hot {
    val pink = Color.parseColor("#ff4da6")
    val pinkLight = Color.parseColor("#ff6ec7")
    val pinkDeep = Color.parseColor("#ff1493")
    val pinkEdge = Color.parseColor("#ff00aa")
    val muted = Color.parseColor("#e7c3d6")
    val dim = Color.parseColor("#c9a6b9")
    val inactive = Color.parseColor("#d9b3c8")
    val line = Color.parseColor("#3a1a2c")
    val ok = Color.parseColor("#7be8a8")
    val bad = Color.parseColor("#ff8da1")

    fun gradient(radius: Float, horizontal: Boolean = false) = GradientDrawable(
        if (horizontal) GradientDrawable.Orientation.LEFT_RIGHT else GradientDrawable.Orientation.TL_BR,
        intArrayOf(pinkLight, pinkDeep, pinkEdge),
    ).apply { cornerRadius = radius }

    fun outline(radius: Float, strokePx: Int, color: Int, fill: Int = Color.BLACK) = GradientDrawable().apply {
        setColor(fill)
        setStroke(strokePx, color)
        cornerRadius = radius
    }
}

/** The icons from the mockup, drawn with the hot pink gradient (or one flat colour when inactive). */
class HotIcon(context: Context, private val kind: String) : View(context) {
    var gradient = true
        set(v) {
            field = v
            invalidate()
        }

    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }

    private fun path(): Path = Path().apply {
        when (kind) {
            "save" -> {
                moveTo(5f, 3f); lineTo(16f, 3f); lineTo(19f, 6f); lineTo(19f, 21f); lineTo(5f, 21f); close()
                moveTo(8f, 3f); lineTo(8f, 9f); lineTo(15f, 9f); lineTo(15f, 3f)
                addRect(8f, 13f, 16f, 21f, Path.Direction.CW)
            }
            "eye" -> {
                moveTo(2f, 12f); quadTo(12f, -2f, 22f, 12f); quadTo(12f, 26f, 2f, 12f); close()
                addCircle(12f, 12f, 3f, Path.Direction.CW)
            }
            "image" -> {
                addRoundRect(RectF(3f, 4f, 21f, 20f), 2f, 2f, Path.Direction.CW)
                addCircle(9f, 10f, 1.5f, Path.Direction.CW)
                moveTo(21f, 16f); lineTo(16f, 11f); lineTo(7f, 20f)
            }
            "clear" -> {
                moveTo(5f, 7f); lineTo(19f, 7f)
                moveTo(9f, 7f); lineTo(9f, 4f); lineTo(15f, 4f); lineTo(15f, 7f)
                moveTo(7f, 7f); lineTo(8f, 21f); lineTo(16f, 21f); lineTo(17f, 7f)
                moveTo(10f, 11f); lineTo(10f, 17f)
                moveTo(14f, 11f); lineTo(14f, 17f)
            }
            "card" -> {
                addRoundRect(RectF(5f, 3f, 19f, 21f), 2f, 2f, Path.Direction.CW)
                moveTo(9f, 8f); lineTo(15f, 8f)
                moveTo(9f, 12f); lineTo(15f, 12f)
            }
            "deck" -> {
                addRoundRect(RectF(8f, 7f, 19f, 21f), 1.5f, 1.5f, Path.Direction.CW)
                moveTo(5f, 18f); lineTo(5f, 4f); lineTo(16f, 4f)
            }
            "layouts" -> {
                moveTo(4f, 7f); lineTo(20f, 7f)
                moveTo(4f, 12f); lineTo(20f, 12f)
                moveTo(4f, 17f); lineTo(14f, 17f)
            }
            "text" -> {
                moveTo(4f, 6f); lineTo(20f, 6f)
                moveTo(4f, 11f); lineTo(20f, 11f)
                moveTo(4f, 16f); lineTo(14f, 16f)
            }
            "name" -> {
                moveTo(5f, 19f); lineTo(12f, 5f); lineTo(19f, 19f)
                moveTo(8f, 14f); lineTo(16f, 14f)
            }
            "stats" -> {
                moveTo(12f, 3f); lineTo(20f, 6f); lineTo(20f, 12f)
                cubicTo(20f, 17f, 16f, 20f, 12f, 21f)
                cubicTo(8f, 20f, 4f, 17f, 4f, 12f)
                lineTo(4f, 6f); close()
            }
            "frame" -> {
                addRoundRect(RectF(4f, 4f, 20f, 20f), 2f, 2f, Path.Direction.CW)
                addRoundRect(RectF(8f, 8f, 16f, 16f), 1f, 1f, Path.Direction.CW)
            }
            "layers" -> {
                moveTo(12f, 3f); lineTo(21f, 8f); lineTo(12f, 13f); lineTo(3f, 8f); close()
                moveTo(3f, 12f); lineTo(12f, 17f); lineTo(21f, 12f)
                moveTo(3f, 16f); lineTo(12f, 21f); lineTo(21f, 16f)
            }
            "star" -> {
                moveTo(12f, 3f); lineTo(14.6f, 8.6f); lineTo(20.6f, 9.3f); lineTo(16.1f, 13.4f)
                lineTo(17.3f, 19.4f); lineTo(12f, 16.4f); lineTo(6.7f, 19.4f); lineTo(7.9f, 13.4f)
                lineTo(3.4f, 9.3f); lineTo(9.4f, 8.6f); close()
            }
            "link" -> {
                moveTo(7f, 17f); lineTo(17f, 7f)
                moveTo(9f, 7f); lineTo(17f, 7f); lineTo(17f, 15f)
            }
            "plus" -> {
                moveTo(12f, 5f); lineTo(12f, 19f)
                moveTo(5f, 12f); lineTo(19f, 12f)
            }
            "zoom", "zoomin", "zoomout" -> {
                addCircle(10f, 10f, 6.5f, Path.Direction.CW)
                moveTo(14.8f, 14.8f); lineTo(20.5f, 20.5f)
                if (kind != "zoom") { moveTo(7f, 10f); lineTo(13f, 10f) }
                if (kind == "zoomin") { moveTo(10f, 7f); lineTo(10f, 13f) }
            }
            "fit" -> {
                moveTo(4f, 9f); lineTo(4f, 4f); lineTo(9f, 4f)
                moveTo(15f, 4f); lineTo(20f, 4f); lineTo(20f, 9f)
                moveTo(20f, 15f); lineTo(20f, 20f); lineTo(15f, 20f)
                moveTo(9f, 20f); lineTo(4f, 20f); lineTo(4f, 15f)
            }
            "tag" -> {
                addRoundRect(RectF(3f, 8f, 21f, 16f), 2f, 2f, Path.Direction.CW)
            }
            "undo" -> {
                moveTo(9f, 5f); lineTo(4f, 10f); lineTo(9f, 15f)
                moveTo(4f, 10f); lineTo(14f, 10f); cubicTo(22f, 10f, 22f, 19f, 14f, 19f); lineTo(10f, 19f)
            }
            "redo" -> {
                moveTo(15f, 5f); lineTo(20f, 10f); lineTo(15f, 15f)
                moveTo(20f, 10f); lineTo(10f, 10f); cubicTo(2f, 10f, 2f, 19f, 10f, 19f); lineTo(14f, 19f)
            }
            "up" -> {
                moveTo(6f, 15f); lineTo(12f, 9f); lineTo(18f, 15f)
            }
            "down" -> {
                moveTo(6f, 9f); lineTo(12f, 15f); lineTo(18f, 9f)
            }
            "right" -> {
                moveTo(9f, 6f); lineTo(15f, 12f); lineTo(9f, 18f)
            }
            "sets" -> {
                addRoundRect(RectF(3f, 3f, 11f, 11f), 1f, 1f, Path.Direction.CW)
                addRoundRect(RectF(13f, 3f, 21f, 11f), 1f, 1f, Path.Direction.CW)
                addRoundRect(RectF(3f, 13f, 11f, 21f), 1f, 1f, Path.Direction.CW)
                addRoundRect(RectF(13f, 13f, 21f, 21f), 1f, 1f, Path.Direction.CW)
            }
            else -> addCircle(12f, 12f, 6f, Path.Direction.CW)
        }
    }

    private val shape by lazy { path() }

    /** A picture icon (PNG etc.). Only its transparency is used: it is tinted with the pink gradient. */
    var bitmap: Bitmap? = null
        set(v) {
            field = v
            invalidate()
        }
    private val tint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val tintOver = Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_IN) }

    override fun onDraw(c: Canvas) {
        val bmp = bitmap
        if (bmp != null) {
            val side = minOf(width, height).toFloat()
            val dst = RectF((width - side) / 2f, (height - side) / 2f, (width + side) / 2f, (height + side) / 2f)
            val layer = c.saveLayer(dst, null)
            c.drawBitmap(bmp, null, dst, tint)
            tintOver.shader = if (gradient) {
                LinearGradient(dst.left, dst.top, dst.right, dst.bottom, intArrayOf(Hot.pinkLight, Hot.pinkDeep, Hot.pinkEdge), null, Shader.TileMode.CLAMP)
            } else {
                null
            }
            tintOver.color = Hot.inactive
            c.drawRect(dst, tintOver)
            c.restoreToCount(layer)
            return
        }
        val s = minOf(minOf(width, height) / 24f, resources.displayMetrics.density)
        c.save()
        c.translate((width - 24f * s) / 2f, (height - 24f * s) / 2f)
        c.scale(s, s)
        val shader = if (gradient) {
            LinearGradient(0f, 0f, 24f, 24f, intArrayOf(Hot.pinkLight, Hot.pinkDeep, Hot.pinkEdge), null, Shader.TileMode.CLAMP)
        } else {
            null
        }
        stroke.shader = shader
        fill.shader = shader
        stroke.color = Hot.inactive
        fill.color = Hot.inactive
        if (kind == "more") {
            c.drawCircle(12f, 5f, 2f, fill)
            c.drawCircle(12f, 12f, 2f, fill)
            c.drawCircle(12f, 19f, 2f, fill)
        } else {
            c.drawPath(shape, stroke)
        }
        c.restore()
    }
}

/** Shows the drawn card centred on a dark radial glow. Taps inside the card come back as fractions of it. */
class CardView(context: Context) : View(context) {
    var bitmap: Bitmap? = null
        set(v) {
            field = v
            invalidate()
        }
    var hint: String = ""
        set(v) {
            field = v
            invalidate()
        }
    var onTapCard: ((Float, Float) -> Unit)? = null
    var insetBottom = 0
        set(v) {
            field = v
            invalidate()
        }
    var editor: LayerEditor? = null
        set(v) {
            field = v
            v?.redraw = { invalidate() }
            invalidate()
        }

    /** The card just switched to in a spread, as fractions of the picture: outlined, then slowly faded away. */
    private var flashRect: RectF? = null
    private var flashAt = 0L
    private val flashEdge = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }

    fun flash(part: RectF) {
        flashRect = part
        flashAt = android.os.SystemClock.uptimeMillis()
        invalidate()
    }

    private fun drawFlash(c: Canvas) {
        val part = flashRect ?: return
        val age = android.os.SystemClock.uptimeMillis() - flashAt
        // Fully visible for a second, then gone over the next one and a half.
        if (age >= 2500L) {
            flashRect = null
            return
        }
        val alpha = if (age <= 1000L) 1f else 1f - (age - 1000L) / 1500f
        val dn = resources.displayMetrics.density
        flashEdge.strokeWidth = 3f * dn
        flashEdge.color = Color.argb((alpha * 255).toInt(), 255, 79, 157)
        val inset = flashEdge.strokeWidth / 2f
        c.drawRect(
            dest.left + part.left * dest.width() + inset, dest.top + part.top * dest.height() + inset,
            dest.left + part.right * dest.width() - inset, dest.top + part.bottom * dest.height() - inset, flashEdge,
        )
        if (age < 1000L) postInvalidateDelayed(1000L - age) else postInvalidateOnAnimation()
    }

    /** Frames with no picture yet, outlined on the card (they are not part of the card picture). */
    var emptyFrames: List<Layer> = emptyList()
        set(v) {
            field = v
            invalidate()
        }
    var cardW = 0f
    private val frameFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(60, 255, 20, 147) }
    private val frameEdge = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = Color.argb(230, 255, 110, 199)
    }

    /** A text box being moved or resized on the card. */
    var boxEditor: BoxEditor? = null
        set(v) {
            field = v
            v?.redraw = { invalidate() }
            invalidate()
        }

    // ---- The cards of a spread coming together ----

    /** The cards' cells in the picture, as (column, row) counted from its top left, and the picture's size in cards. */
    private var gatherCells: List<Pair<Int, Int>> = emptyList()
    private var gatherCols = 1
    private var gatherRows = 1
    private var gatherAt = 1f
    private var gatherAnim: android.animation.ValueAnimator? = null

    /** The cards slide in from apart, and light bursts as they join. */
    fun gather(cells: List<Pair<Int, Int>>, cols: Int, rows: Int, time: Int) {
        endGather()
        gatherCells = cells
        gatherCols = cols
        gatherRows = rows
        gatherAt = 0f
        gatherAnim = android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
            duration = time.toLong()
            interpolator = android.view.animation.LinearInterpolator()
            addUpdateListener {
                gatherAt = it.animatedValue as Float
                if (gatherAt >= 1f) gatherAnim = null
                invalidate()
            }
            start()
        }
        invalidate()
    }

    /** Straight to the finished picture. */
    fun endGather() {
        val a = gatherAnim ?: return
        gatherAnim = null
        a.removeAllUpdateListeners()
        a.cancel()
        invalidate()
    }

    private val flashFill = Paint()

    private fun drawGather(c: Canvas, b: Bitmap) {
        val cw = dest.width() / gatherCols
        val ch = dest.height() / gatherRows
        // The first 65% is the approach, slow to start and quick to close; the rest is the burst dying away.
        val k = (gatherAt / 0.65f).coerceAtMost(1f)
        val apart = 1f - k * k * (3f - 2f * k)
        val burst = if (gatherAt < 0.55f) 0f else if (gatherAt < 0.68f) (gatherAt - 0.55f) / 0.13f else 1f - (gatherAt - 0.68f) / 0.32f
        val pop = 1f + 0.05f * burst
        bmpPaint.alpha = (255 * (k * 3f).coerceAtMost(1f)).toInt()
        c.save()
        c.scale(pop, pop, dest.centerX(), dest.centerY())
        for ((x, y) in gatherCells) {
            val dx = (x - (gatherCols - 1) / 2f) * cw * 0.8f * apart
            val dy = (y - (gatherRows - 1) / 2f) * ch * 0.8f * apart
            val from = android.graphics.Rect(b.width * x / gatherCols, b.height * y / gatherRows, b.width * (x + 1) / gatherCols, b.height * (y + 1) / gatherRows)
            val to = RectF(dest.left + x * cw + dx, dest.top + y * ch + dy, dest.left + (x + 1) * cw + dx, dest.top + (y + 1) * ch + dy)
            c.drawBitmap(b, from, to, bmpPaint)
            if (burst > 0f) {
                flashFill.color = Color.argb((230 * burst.coerceIn(0f, 1f)).toInt(), 255, 250, 225)
                c.drawRect(to, flashFill)
            }
        }
        c.restore()
        bmpPaint.alpha = 255
    }

    // ---- A double-sided card (`<flip>`): swipe or button turns it over ----

    /** The other side and how it turns, or null when the card shown has one side. */
    var flip: FlipMotion.Setup? = null
        set(v) {
            field = v
            if (v == null) motion.reset()
            invalidate()
        }

    /** The card came to rest on its other side ([bitmap] is already that side). */
    var onFlipped: (() -> Unit)? = null

    private val motion: FlipMotion = FlipMotion({ invalidate() }) { turned -> if (turned) showOtherSide() }

    private fun showOtherSide() {
        val f = flip ?: return
        val front = bitmap ?: return
        flip = FlipMotion.Setup(front, f.style, f.drag, f.free, f.random, f.swap, f.revolutions, f.time)
        bitmap = f.other
        onFlipped?.invoke()
    }

    /** The flip button. */
    fun flipOver() {
        val f = flip ?: return
        if (bitmap != null) motion.flipOnce(f.time)
    }

    private val camera = android.graphics.Camera()
    private val turnMatrix = android.graphics.Matrix()

    /** The card part way round: the side facing us, narrowed in perspective. */
    private fun drawTurning(c: Canvas, f: FlipMotion.Setup, front: Bitmap) {
        val half = Math.round(motion.angle / 180f)
        val side = if (Math.floorMod(half, 2) == 0) front else f.other
        val rest = motion.angle - half * 180f
        val bulge = Math.abs(Math.sin(Math.toRadians(motion.angle.toDouble()))).toFloat()
        val dn = resources.displayMetrics.density
        val size = when (f.style) {
            "lift" -> 1f + 0.12f * bulge
            "dip" -> 1f - 0.2f * bulge
            else -> 1f
        }
        camera.save()
        camera.setLocation(0f, 0f, -14f * dn)
        camera.rotateY(rest)
        camera.getMatrix(turnMatrix)
        camera.restore()
        turnMatrix.preTranslate(-dest.centerX(), -dest.centerY())
        turnMatrix.postScale(size, size)
        turnMatrix.postTranslate(dest.centerX(), dest.centerY() - if (f.style == "lift") 10f * dn * bulge else 0f)
        c.save()
        c.concat(turnMatrix)
        c.drawBitmap(side, null, dest, bmpPaint)
        c.restore()
    }

    private var swipeX = 0f
    private var swipeY = 0f
    private var swipeFrom = 0f
    private var swiping = false
    private var caught = false
    private var velocity: android.view.VelocityTracker? = null

    private fun dropSwipe() {
        swiping = false
        caught = false
        velocity?.recycle()
        velocity = null
    }

    /** A sideways swipe turns the card under the finger. True when the touch is the flip's own. */
    private fun flipTouch(ev: MotionEvent): Boolean {
        val f = flip ?: return false
        val span = dest.width() * 0.8f
        if (span <= 0f) return false
        if (ev.actionMasked == MotionEvent.ACTION_DOWN) {
            dropSwipe()
            // Touching a turning card catches it.
            caught = motion.moving
            motion.stop()
            swipeX = ev.x
            swipeY = ev.y
            swipeFrom = motion.angle
            if (!f.drag && !caught) return false
            velocity = android.view.VelocityTracker.obtain()
        }
        val tracker = velocity ?: return false
        tracker.addMovement(ev)
        when (ev.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                val dx = ev.x - swipeX
                val slop = android.view.ViewConfiguration.get(context).scaledTouchSlop
                if (!swiping && f.drag && Math.abs(dx) > slop && Math.abs(dx) > Math.abs(ev.y - swipeY)) {
                    swiping = true
                    // It is a swipe, not a tap.
                    val cancel = MotionEvent.obtain(ev)
                    cancel.action = MotionEvent.ACTION_CANCEL
                    gestures.onTouchEvent(cancel)
                    cancel.recycle()
                    swipeX = ev.x
                    return true
                }
                if (swiping) {
                    var turn = swipeFrom + dx / span * 180f
                    if (!f.free) turn = turn.coerceIn(swipeFrom - 180f, swipeFrom + 180f)
                    motion.dragTo(turn)
                    return true
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val mine = swiping || caught
                if (swiping && ev.actionMasked == MotionEvent.ACTION_UP) {
                    tracker.computeCurrentVelocity(1)
                    motion.release(tracker.xVelocity / span * 180f, f.free, f.random, f.swap, f.revolutions, swipeFrom, f.time)
                } else if (mine) {
                    motion.settle(f.time)
                }
                dropSwipe()
                return mine
            }
        }
        return swiping || caught
    }

    private val dest = RectF()
    private val bgPaint = Paint()
    private val glow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.BLACK
        setShadowLayer(40f, 0f, 10f, Color.argb(90, 255, 20, 147))
    }
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f
        color = Hot.pinkDeep
    }
    private val bmpPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Hot.muted
        textAlign = Paint.Align.CENTER
        textSize = 15f * resources.displayMetrics.scaledDensity
    }

    init {
        setLayerType(LAYER_TYPE_SOFTWARE, null)
    }

    override fun onDraw(c: Canvas) {
        if (Theme.glass) {
            c.drawColor(Color.argb(80, 0, 0, 0))
        } else {
            bgPaint.shader = RadialGradient(width / 2f, height * 0.4f, maxOf(width, height) * 0.7f, Color.parseColor("#26141d"), Theme.ground, Shader.TileMode.CLAMP)
            c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), bgPaint)
        }
        val b = bitmap
        if (b == null) {
            hint.split('\n').forEachIndexed { i, line ->
                c.drawText(line, width / 2f, height / 2f + i * text.textSize * 1.4f, text)
            }
            return
        }
        val pad = 14f * resources.displayMetrics.density
        val k = minOf((width - 2 * pad) / b.width, (height - insetBottom - 2 * pad) / b.height)
        val w = b.width * k
        val h = b.height * k
        fit.set((width - w) / 2f, (height - insetBottom - h) / 2f, (width + w) / 2f, (height - insetBottom + h) / 2f)
        clampPan()
        val zw = w * zoom
        val zh = h * zoom
        val cx = fit.centerX() + panX
        val cy = fit.centerY() + panY
        dest.set(cx - zw / 2f, cy - zh / 2f, cx + zw / 2f, cy + zh / 2f)
        val turning = flip
        if (turning != null && motion.moving) {
            drawTurning(c, turning, b)
            return
        }
        if (gatherAnim != null) {
            drawGather(c, b)
            return
        }
        // A checkerboard under the card shows where it is transparent (only seen if a part such as the background is hidden).
        c.drawRect(dest, checker())
        c.drawBitmap(b, null, dest, bmpPaint)
        drawFlash(c)
        if (emptyFrames.isNotEmpty() && cardW > 0f) {
            val dn = resources.displayMetrics.density
            val k = dest.width() / cardW
            frameEdge.strokeWidth = 2f * dn
            frameEdge.pathEffect = android.graphics.DashPathEffect(floatArrayOf(6f * dn, 4f * dn), 0f)
            c.save()
            c.clipRect(dest)
            for (f in emptyFrames) {
                c.save()
                c.translate(dest.left, dest.top)
                f.applyTo(c, k)
                val r = RectF(-f.w * k / 2f, -f.h * k / 2f, f.w * k / 2f, f.h * k / 2f)
                if (f.isCanvas) {
                    // A canvas is always outlined on screen (its layers are in the card picture).
                    c.drawRect(r, frameEdge)
                    c.restore()
                    continue
                }
                c.drawRect(r, frameFill)
                c.drawRect(r, frameEdge)
                val arm = minOf(r.width(), r.height()) * 0.12f
                frameEdge.pathEffect = null
                c.drawLine(-arm, 0f, arm, 0f, frameEdge)
                c.drawLine(0f, -arm, 0f, arm, frameEdge)
                frameEdge.pathEffect = android.graphics.DashPathEffect(floatArrayOf(6f * dn, 4f * dn), 0f)
                c.restore()
            }
            c.restore()
        }
        editor?.draw(c, dest, resources.displayMetrics.density)
        boxEditor?.draw(c, dest, resources.displayMetrics.density)
    }

    private var checkerPaint: Paint? = null

    private fun checker(): Paint {
        checkerPaint?.let { return it }
        val n = (8f * resources.displayMetrics.density).toInt().coerceAtLeast(4)
        val tile = Bitmap.createBitmap(n * 2, n * 2, Bitmap.Config.ARGB_8888)
        val tc = Canvas(tile)
        tc.drawColor(Color.parseColor("#e6e6e6"))
        val dark = Paint().apply { color = Color.parseColor("#b4b4b4") }
        tc.drawRect(0f, 0f, n.toFloat(), n.toFloat(), dark)
        tc.drawRect(n.toFloat(), n.toFloat(), 2f * n, 2f * n, dark)
        val p = Paint().apply { shader = android.graphics.BitmapShader(tile, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT) }
        checkerPaint = p
        return p
    }

    // ---- Zoom and move (the magnifier: drag, pinch, double-tap; or its Fit / + / − buttons) ----

    /** The card's zoom over its fitted size (1 = fitted) and how far it is moved from the middle, in view px. */
    private var zoom = 1f
    private var panX = 0f
    private var panY = 0f
    private val fit = RectF()

    /**
     * The magnifier (header button): while on, every touch on the card zooms and moves it (one finger moves, two
     * fingers pinch, double-tap zooms in or back to fit). Taps, layer editing, the eraser and text boxes get no
     * touches, so nothing being edited moves by accident. Off: the card keeps its zoom and touches work as usual.
     */
    var magnify = false
        set(v) {
            field = v
            invalidate()
        }

    /** The magnifier's dropdown buttons: zoom in or out about the middle of the card area. */
    fun zoomIn() = zoomTo(zoom * 1.25f, fit.centerX(), fit.centerY())
    fun zoomOut() = zoomTo(zoom / 1.25f, fit.centerX(), fit.centerY())

    /** Back to the fitted card (a different card was opened, or Fit was chosen). */
    fun resetZoom() {
        zoom = 1f
        panX = 0f
        panY = 0f
        invalidate()
    }

    private fun clampPan() {
        // Keep at least part of the card on screen (it can be moved at any zoom).
        val maxX = maxOf(0f, (fit.width() * zoom - fit.width()) / 2f + fit.width() * 0.4f)
        val maxY = maxOf(0f, (fit.height() * zoom - fit.height()) / 2f + fit.height() * 0.4f)
        panX = panX.coerceIn(-maxX, maxX)
        panY = panY.coerceIn(-maxY, maxY)
    }

    /** Zooms to [z] keeping the card point under ([fx], [fy]) where it is. */
    private fun zoomTo(z: Float, fx: Float, fy: Float) {
        val nz = z.coerceIn(0.5f, 8f)
        val cx = fit.centerX() + panX
        val cy = fit.centerY() + panY
        val r = nz / zoom
        panX = fx - (fx - cx) * r - fit.centerX()
        panY = fy - (fy - cy) * r - fit.centerY()
        zoom = nz
        clampPan()
        invalidate()
    }


    private val scaler = android.view.ScaleGestureDetector(context, object : android.view.ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(d: android.view.ScaleGestureDetector): Boolean {
            zoomTo(zoom * d.scaleFactor, d.focusX, d.focusY)
            return true
        }
    })

    private var lastFocusX = 0f
    private var lastFocusY = 0f

    private val gestures = android.view.GestureDetector(context, object : android.view.GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent) = true

        override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
            if (magnify) return true
            if (bitmap != null && dest.contains(e.x, e.y)) {
                onTapCard?.invoke((e.x - dest.left) / dest.width(), (e.y - dest.top) / dest.height())
            }
            return true
        }

        override fun onDoubleTap(e: MotionEvent): Boolean {
            if (!magnify) return false
            if (zoom > 1.01f) resetZoom() else zoomTo(2f, e.x, e.y)
            return true
        }

        override fun onScroll(e1: MotionEvent?, e2: MotionEvent, dx: Float, dy: Float): Boolean {
            if (!magnify || e2.pointerCount > 1) return false
            panX -= dx
            panY -= dy
            clampPan()
            invalidate()
            return true
        }
    })

    /** This touch became a pinch. */
    private var multi = false

    /** Two-finger move (pan) while pinching. */
    private fun twoFingerPan(ev: MotionEvent) {
        if (ev.pointerCount < 2) return
        val fx = (ev.getX(0) + ev.getX(1)) / 2f
        val fy = (ev.getY(0) + ev.getY(1)) / 2f
        if (ev.actionMasked == MotionEvent.ACTION_MOVE) {
            panX += fx - lastFocusX
            panY += fy - lastFocusY
            clampPan()
            invalidate()
        }
        lastFocusX = fx
        lastFocusY = fy
    }

    override fun onTouchEvent(ev: MotionEvent): Boolean {
        if (bitmap == null) return true
        // A touch skips to the finished picture.
        if (ev.actionMasked == MotionEvent.ACTION_DOWN) endGather()
        if (magnify) {
            // Magnifier on: zoom and move only.
            if (ev.actionMasked == MotionEvent.ACTION_DOWN) multi = false
            scaler.onTouchEvent(ev)
            if (ev.pointerCount >= 2 || scaler.isInProgress) {
                if (!multi) {
                    multi = true
                    val cancel = MotionEvent.obtain(ev)
                    cancel.action = MotionEvent.ACTION_CANCEL
                    gestures.onTouchEvent(cancel)
                    cancel.recycle()
                }
                twoFingerPan(ev)
                return true
            }
            if (multi) return true
            gestures.onTouchEvent(ev)
            return true
        }
        // Moving a layer on the card uses its own two-finger pinch, so it keeps every touch.
        editor?.let { e ->
            if (bitmap != null) return e.touch(ev, dest, resources.displayMetrics.density)
        }
        boxEditor?.let { e ->
            return e.touch(ev, dest, resources.displayMetrics.density)
        }
        if (flipTouch(ev)) return true
        // Zooming and moving the card is the magnifier's job now; here a touch is only a tap on the card.
        if (ev.actionMasked == MotionEvent.ACTION_DOWN) multi = false
        if (ev.pointerCount >= 2) {
            if (!multi) {
                multi = true
                val cancel = MotionEvent.obtain(ev)
                cancel.action = MotionEvent.ACTION_CANCEL
                gestures.onTouchEvent(cancel)
                cancel.recycle()
            }
            return true
        }
        if (multi) return true
        gestures.onTouchEvent(ev)
        return true
    }
}
