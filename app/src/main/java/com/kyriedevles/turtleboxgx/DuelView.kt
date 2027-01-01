package com.kyriedevles.turtleboxgx

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration

/** The test field and hand, drawn by hand so cards can be dragged between zones. */
class DuelView(context: Context, private val duel: Duel, private val store: DeckStore) : View(context) {
    /** The selected card's uid, or 0. */
    var selected = 0
        private set
    var onChanged: () -> Unit = {}
    var onPile: (String) -> Unit = {}
    var onLook: (DuelCard) -> Unit = {}

    fun select(uid: Int) {
        selected = uid
        onChanged()
        invalidate()
    }

    private val density = resources.displayMetrics.density
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private val zones = LinkedHashMap<String, RectF>()
    private val handRects = ArrayList<Pair<Int, RectF>>()
    private val handArea = RectF()
    private var cardW = 0f
    private var cardH = 0f
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val dash = DashPathEffect(floatArrayOf(5 * density, 4 * density), 0f)
    private val labels = mapOf("emz1" to "EX MZ", "emz2" to "EX MZ", Duel.BANISHED to "BAN", Duel.FIELD to "FIELD", Duel.GY to "GY", Duel.EXTRA to "EXTRA", Duel.DECK to "DECK")

    private var downX = 0f
    private var downY = 0f
    private var x = 0f
    private var y = 0f
    private var held: DuelCard? = null
    private var dragging = false
    private var longDone = false
    private val longPress = Runnable {
        val c = held
        if (c != null && !dragging) {
            longDone = true
            onLook(c)
        }
    }

    private fun layoutZones() {
        zones.clear()
        val gap = 3 * density
        val cell = (width - gap * 8) / 7f
        // Three field rows and a taller hand row must fit the height.
        cardW = minOf(cell, (height - gap * 8) / (3 * 1.46f + 1.75f + 0.25f) )
        cardH = cardW * 1.46f
        val left = (width - (cardW * 7 + gap * 6)) / 2f
        val handH = cardH * 1.2f
        val top = maxOf(gap, (height - handH - 12 * density - (cardH * 3 + gap * 2)) / 2f)
        val rows = listOf(
            listOf("", "", Duel.EMZ[0], "", Duel.EMZ[1], "", Duel.BANISHED),
            listOf(Duel.FIELD) + Duel.MONSTERS + Duel.GY,
            listOf(Duel.EXTRA) + Duel.SPELLS + Duel.DECK,
        )
        rows.forEachIndexed { r, names ->
            names.forEachIndexed { i, name ->
                if (name.isNotEmpty()) {
                    val l = left + i * (cardW + gap)
                    val t = top + r * (cardH + gap)
                    zones[name] = RectF(l, t, l + cardW, t + cardH)
                }
            }
        }
        handArea.set(0f, height - handH - 6 * density, width.toFloat(), height.toFloat())
        handRects.clear()
        val hand = duel.inZone(Duel.HAND)
        if (hand.isEmpty()) return
        val hw = cardW * 1.2f
        val step = if (hand.size == 1) 0f else minOf(hw + gap, (width - 2 * gap - hw) / (hand.size - 1))
        val start = (width - (hw + step * (hand.size - 1))) / 2f
        hand.forEachIndexed { i, c ->
            val l = start + i * step
            handRects.add(c.uid to RectF(l, handArea.top + 3 * density, l + hw, handArea.top + 3 * density + handH))
        }
    }

    override fun onDraw(canvas: Canvas) {
        layoutZones()
        paint.style = Paint.Style.FILL
        paint.color = Theme.plane
        canvas.drawRect(handArea, paint)
        paint.color = Theme.hot
        canvas.drawRect(0f, handArea.top, width.toFloat(), handArea.top + 2 * density, paint)
        for ((name, r) in zones) {
            paint.style = Paint.Style.FILL
            paint.color = Theme.plane
            canvas.drawRect(r, paint)
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = density
            paint.color = if (selected != 0 || dragging) Theme.pink else Color.parseColor("#55555c")
            paint.pathEffect = dash
            canvas.drawRect(r, paint)
            paint.pathEffect = null
            val list = duel.inZone(name).filter { !(dragging && it.uid == held?.uid) }
            val top = list.lastOrNull()
            if (top != null) {
                // The deck and Extra Deck show their backs.
                drawCard(canvas, top, r, facedown = name == Duel.DECK || name == Duel.EXTRA || top.down, ring = top.uid == selected)
            }
            if (name in Duel.PILES) text(canvas, "${labels[name]} ${list.size}", r.centerX(), r.bottom - 4 * density, 9f, true)
            else if (top == null) labels[name]?.let { text(canvas, it, r.centerX(), r.centerY(), 9f, false) }
        }
        for ((uid, r) in handRects) {
            if (dragging && uid == held?.uid) continue
            val c = duel.card(uid) ?: continue
            drawCard(canvas, c, r, facedown = false, ring = uid == selected)
        }
        val c = held
        if (dragging && c != null) {
            val w = cardW * 1.3f
            val h = cardH * 1.3f
            drawCard(canvas, c, RectF(x - w / 2, y - h * 0.75f, x + w / 2, y + h * 0.25f), facedown = c.down, ring = true)
        }
    }

    private fun drawCard(canvas: Canvas, c: DuelCard, r: RectF, facedown: Boolean, ring: Boolean) {
        canvas.save()
        if (c.def) {
            // Turned sideways, shrunk a little so it stays near its zone.
            canvas.rotate(-90f, r.centerX(), r.centerY())
            canvas.scale(0.85f, 0.85f, r.centerX(), r.centerY())
        }
        paint.style = Paint.Style.FILL
        val bmp: Bitmap? = if (facedown || c.token) null else store.picture(if (c.otherSide && c.back.isNotEmpty()) c.back else c.file)
        if (bmp != null) canvas.drawBitmap(bmp, null, r, paint)
        else {
            paint.color = if (facedown) Color.parseColor("#6b3f20") else Color.parseColor("#8a8a92")
            canvas.drawRect(r, paint)
            if (facedown) {
                paint.color = Color.parseColor("#2e1a0d")
                canvas.drawOval(RectF(r.left + r.width() * 0.2f, r.top + r.height() * 0.28f, r.right - r.width() * 0.2f, r.bottom - r.height() * 0.28f), paint)
            } else text(canvas, c.name, r.centerX(), r.centerY(), 9f, true)
        }
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = if (ring) 2.5f * density else density
        paint.color = if (ring) Color.WHITE else Theme.ground
        canvas.drawRect(r, paint)
        canvas.restore()
        if (c.counters > 0) {
            paint.style = Paint.Style.FILL
            paint.color = Theme.crimson
            canvas.drawCircle(r.right - 8 * density, r.top + 8 * density, 8 * density, paint)
            text(canvas, c.counters.toString(), r.right - 8 * density, r.top + 11.5f * density, 10f, true)
        }
    }

    private fun text(canvas: Canvas, s: String, cx: Float, baseline: Float, dp: Float, shadow: Boolean) {
        paint.style = Paint.Style.FILL
        paint.textSize = dp * density
        paint.textAlign = Paint.Align.CENTER
        paint.color = if (shadow) Color.WHITE else Theme.label
        if (shadow) paint.setShadowLayer(3 * density, 0f, 0f, Color.BLACK)
        canvas.drawText(s, cx, baseline, paint)
        paint.clearShadowLayer()
    }

    /** The card under a point: the hand's front-most first, then the top of a zone. */
    private fun cardAt(px: Float, py: Float): DuelCard? {
        handRects.lastOrNull { it.second.contains(px, py) }?.let { return duel.card(it.first) }
        val zone = zones.entries.firstOrNull { it.value.contains(px, py) }?.key ?: return null
        return duel.top(zone)
    }

    private fun zoneAt(px: Float, py: Float): String? =
        if (handArea.contains(px, py)) Duel.HAND else zones.entries.firstOrNull { it.value.contains(px, py) }?.key

    @Suppress("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        x = e.x
        y = e.y
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = x
                downY = y
                dragging = false
                longDone = false
                held = cardAt(x, y)
                if (held != null) postDelayed(longPress, ViewConfiguration.getLongPressTimeout().toLong())
            }
            MotionEvent.ACTION_MOVE -> {
                if (!dragging && !longDone && held != null && Math.hypot((x - downX).toDouble(), (y - downY).toDouble()) > slop) {
                    dragging = true
                    removeCallbacks(longPress)
                    selected = 0
                    onChanged()
                }
                if (dragging) invalidate()
            }
            MotionEvent.ACTION_UP -> {
                removeCallbacks(longPress)
                val c = held
                if (dragging && c != null) {
                    dragging = false
                    held = null
                    zoneAt(x, y)?.let { duel.move(c.uid, it) }
                    select(0)
                } else if (!longDone) tap()
                held = null
            }
            MotionEvent.ACTION_CANCEL -> {
                removeCallbacks(longPress)
                dragging = false
                held = null
                invalidate()
            }
        }
        return true
    }

    private fun tap() {
        val zone = zoneAt(x, y)
        val c = held
        val sel = duel.card(selected)
        when {
            // With a card selected, a tap on another zone (or the hand's empty space) puts it there.
            sel != null && zone != null && c?.uid != sel.uid && !(zone == Duel.HAND && c != null) -> {
                duel.move(sel.uid, zone)
                select(0)
            }
            zone == Duel.DECK -> {
                duel.draw()
                select(0)
            }
            zone != null && zone in Duel.PILES -> onPile(zone)
            c != null -> select(if (selected == c.uid) 0 else c.uid)
            else -> select(0)
        }
    }
}
