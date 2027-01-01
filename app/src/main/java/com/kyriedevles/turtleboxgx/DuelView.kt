package com.kyriedevles.turtleboxgx

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration

/**
 * The test mat and hand, drawn by hand so cards can be dragged between zones. The mat follows a two-player playmat:
 * seven columns a card's height apart (so a Defense Position card fits without shrinking), five rows, the other side
 * turned round. Every card is drawn at one size.
 */
class DuelView(context: Context, private val duel: Duel, private val store: DeckStore) : View(context) {
    /** The selected card's uid, or 0. */
    var selected = 0
        private set
    var onChanged: () -> Unit = {}
    var onPile: (String) -> Unit = {}
    /** A card was dropped on the deck: ask where in it. */
    var onDeckDrop: (DuelCard) -> Unit = {}

    fun select(uid: Int) {
        selected = uid
        onChanged()
        invalidate()
    }

    private class Zone(val name: String, val label: String, val color: Int, val cx: Float, val cy: Float, val turned: Boolean, val usable: Boolean)

    private val density = resources.displayMetrics.density
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private val zones = ArrayList<Zone>()
    private val handRects = ArrayList<Pair<Int, RectF>>()
    private var handTop = 0f
    private var cardW = 0f
    private var cardH = 0f
    private var pitchX = 0f
    private var pitchY = 0f
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

    private var downX = 0f
    private var downY = 0f
    private var x = 0f
    private var y = 0f
    private var held: DuelCard? = null
    private var dragging = false
    private var moved = false

    /**
     * Holding still opens the GY, the banished cards or a stack's overlays, and picks any other card up. Sliding the
     * finger straight away always drags the top card.
     */
    private val pickUp = Runnable {
        val c = held
        if (c != null && !dragging) {
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            val zone = c.zone
            if (zone == Duel.GY || zone == Duel.BANISHED || (zone != Duel.HAND && zone !in Duel.PILES && duel.inZone(zone).size > 1)) {
                held = null
                // Lifting the finger afterwards must not count as a tap.
                moved = true
                select(0)
                onPile(zone)
            } else startDrag()
        }
    }

    private var shuffle = 1f
    private var animator: ValueAnimator? = null

    fun animateShuffle() {
        animator?.cancel()
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 800
            addUpdateListener {
                shuffle = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    override fun onDetachedFromWindow() {
        animator?.cancel()
        removeCallbacks(pickUp)
        super.onDetachedFromWindow()
    }

    private fun layoutZones() {
        zones.clear()
        // Proportions of the playmat: card 200 x 292, columns 294 apart, rows 321 apart.
        val gap = 4 * density
        cardH = minOf((width - 2 * gap) / 7.03f, (height - 3 * gap) / (5.4f + 1.25f))
        cardW = cardH / 1.46f
        pitchX = cardH * 1.005f
        pitchY = cardH * 1.1f
        handTop = height - cardH - 2 * gap
        val left = width / 2f - 3 * pitchX
        val top = maxOf(cardH / 2f + gap, (handTop - cardH * 5.4f) / 2f + cardH / 2f)
        fun add(name: String, label: String, color: Int, col: Int, row: Int, usable: Boolean = true) {
            val turned = name.startsWith(Duel.OPPONENT)
            zones.add(Zone(name, label, color, left + col * pitchX, top + row * pitchY, turned, usable))
        }
        val o = Duel.OPPONENT
        // The other side, seen from across the table. Its piles are only there for the picture.
        add(o + Duel.DECK, "DECK", DECK_COLOR, 0, 0, false)
        add(o + Duel.EXTRA, "EXTRA", EXTRA_COLOR, 6, 0, false)
        add(o + Duel.GY, "GY", PILE_COLOR, 0, 1, false)
        add(o + Duel.BANISHED, "BANISHED", PILE_COLOR, 0, 2, false)
        add(o + Duel.FIELD, "FIELD", FIELD_COLOR, 6, 1)
        for (i in 0..4) {
            val spell = when (i) { 0 -> PEND_RED; 4 -> PEND_BLUE; else -> SPELL_COLOR }
            add(o + Duel.SPELLS[4 - i], if (i == 0 || i == 4) "PEND S/T" else "S/T", spell, i + 1, 0)
            add(o + Duel.MONSTERS[4 - i], "MONSTER", MONSTER_COLOR, i + 1, 1)
        }
        add(Duel.EMZ[0], "EX MONSTER", EMZ_COLOR, 2, 2)
        add(Duel.EMZ[1], "EX MONSTER", EMZ_COLOR, 4, 2)
        add(Duel.BANISHED, "BANISHED", PILE_COLOR, 6, 2)
        add(Duel.FIELD, "FIELD", FIELD_COLOR, 0, 3)
        add(Duel.GY, "GY", PILE_COLOR, 6, 3)
        add(Duel.EXTRA, "EXTRA", EXTRA_COLOR, 0, 4)
        add(Duel.DECK, "DECK", DECK_COLOR, 6, 4)
        for (i in 0..4) {
            val spell = when (i) { 0 -> PEND_BLUE; 4 -> PEND_RED; else -> SPELL_COLOR }
            add(Duel.MONSTERS[i], "MONSTER", MONSTER_COLOR, i + 1, 3)
            add(Duel.SPELLS[i], if (i == 0 || i == 4) "PEND S/T" else "S/T", spell, i + 1, 4)
        }

        handRects.clear()
        val hand = duel.inZone(Duel.HAND)
        if (hand.isEmpty()) return
        val step = if (hand.size == 1) 0f else minOf(cardW + gap, (width - 2 * gap - cardW) / (hand.size - 1))
        val start = (width - (cardW + step * (hand.size - 1))) / 2f
        hand.forEachIndexed { i, c ->
            val l = start + i * step
            handRects.add(c.uid to RectF(l, handTop + gap, l + cardW, handTop + gap + cardH))
        }
    }

    private fun cardRect(cx: Float, cy: Float) = RectF(cx - cardW / 2, cy - cardH / 2, cx + cardW / 2, cy + cardH / 2)

    override fun onDraw(canvas: Canvas) {
        layoutZones()
        paint.style = Paint.Style.FILL
        paint.color = Theme.plane
        canvas.drawRect(0f, handTop, width.toFloat(), height.toFloat(), paint)
        paint.color = Theme.hot
        canvas.drawRect(0f, handTop, width.toFloat(), handTop + 2 * density, paint)
        val target = if (dragging) zoneAt(x, dragY()) else null
        for (z in zones) drawZone(canvas, z, target == z.name)
        for (z in zones) {
            if (!z.usable) continue
            val list = duel.inZone(z.name).filter { !(dragging && it.uid == held?.uid) }
            val top = list.lastOrNull()
            val browsable = z.name == Duel.GY || z.name == Duel.BANISHED
            if (z.name == Duel.DECK && shuffle < 1f) drawShuffle(canvas, z)
            else if (z.name in Duel.PILES) top?.let { drawInZone(canvas, z, it) }
            // A stack on the field: the cards lie exactly on each other, each in its own position.
            else list.forEach { drawInZone(canvas, z, it) }
            if (z.name == Duel.DECK || z.name == Duel.EXTRA) text(canvas, list.size.toString(), z.cx, z.cy + cardH / 2 - 3 * density, 11f)
            // The number on the card: the cards in the GY or banished, or the overlays under a card on the field.
            else if (browsable && list.isNotEmpty()) badge(canvas, z, list.size)
            else if (!browsable && list.size > 1) badge(canvas, z, list.size - 1)
        }
        for ((uid, r) in handRects) {
            if (dragging && uid == held?.uid) continue
            val c = duel.card(uid) ?: continue
            drawCard(canvas, c, r.centerX(), r.centerY(), facedown = false, angle = 0f, ring = uid == selected)
        }
        val c = held
        if (dragging && c != null) {
            drawCard(canvas, c, x, dragY(), facedown = c.down || c.zone == Duel.DECK, angle = if (c.def) -90f else 0f, ring = true)
        }
    }

    private fun drawInZone(canvas: Canvas, z: Zone, c: DuelCard) {
        drawCard(
            canvas, c, z.cx, z.cy,
            facedown = z.name == Duel.DECK || z.name == Duel.EXTRA || c.down,
            // Banished cards lie sideways on the mat.
            angle = (if (z.turned) 180f else 0f) + (if (c.def || z.name == Duel.BANISHED) -90f else 0f),
            ring = c.uid == selected,
        )
    }

    private fun badge(canvas: Canvas, z: Zone, n: Int) {
        val cx = z.cx + cardW / 2 - 6 * density
        val cy = z.cy + cardH / 2 - 7 * density
        paint.style = Paint.Style.FILL
        paint.color = Color.parseColor("#e6121214")
        canvas.drawCircle(cx, cy, 8 * density, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = density
        paint.color = Color.WHITE
        canvas.drawCircle(cx, cy, 8 * density, paint)
        text(canvas, n.toString(), cx, cy + 3.5f * density, 10f)
    }

    /** The dragged card sits a little above the finger, and lands where it is drawn. */
    private fun dragY() = y - cardH * 0.45f

    private fun drawZone(canvas: Canvas, z: Zone, target: Boolean) {
        canvas.save()
        if (z.turned) canvas.rotate(180f, z.cx, z.cy)
        val sideways = z.name.removePrefix(Duel.OPPONENT) == Duel.BANISHED
        val r = if (sideways) RectF(z.cx - cardH / 2, z.cy - cardW / 2, z.cx + cardH / 2, z.cy + cardW / 2) else cardRect(z.cx, z.cy)
        paint.style = Paint.Style.FILL
        paint.color = z.color
        paint.alpha = 90
        canvas.drawRect(r, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 1.5f * density
        paint.color = z.color
        canvas.drawRect(r, paint)
        // Monster Zones also have the wide box a sideways card lies in.
        if (Duel.isMonsterZone(z.name)) {
            paint.strokeWidth = density
            paint.color = LINE_COLOR
            canvas.drawRect(z.cx - pitchX / 2 + density, z.cy - cardW / 2, z.cx + pitchX / 2 - density, z.cy + cardW / 2, paint)
        }
        if (target) {
            paint.strokeWidth = 3 * density
            paint.color = Color.WHITE
            canvas.drawRect(r, paint)
        }
        text(canvas, z.label, z.cx, r.bottom - 2 * density, if (z.label.length > 7) 5.5f else 7f)
        canvas.restore()
    }

    /** The deck's cards fanning out to both sides and back in. */
    private fun drawShuffle(canvas: Canvas, z: Zone) {
        val swing = Math.sin(shuffle * Math.PI).toFloat()
        for (i in 0..5) {
            val side = if (i % 2 == 0) -1f else 1f
            val wave = Math.abs(Math.sin(shuffle * Math.PI * 4 + i * 0.5)).toFloat()
            drawBack(canvas, cardRect(z.cx + side * wave * swing * cardW * 0.7f, z.cy - i * density))
        }
    }

    private fun drawBack(canvas: Canvas, r: RectF) {
        paint.style = Paint.Style.FILL
        paint.color = Color.parseColor("#6b3f20")
        canvas.drawRect(r, paint)
        paint.color = Color.parseColor("#2e1a0d")
        canvas.drawOval(RectF(r.left + r.width() * 0.2f, r.top + r.height() * 0.28f, r.right - r.width() * 0.2f, r.bottom - r.height() * 0.28f), paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = density
        paint.color = Color.parseColor("#c98a52")
        canvas.drawRect(r, paint)
    }

    private fun drawCard(canvas: Canvas, c: DuelCard, cx: Float, cy: Float, facedown: Boolean, angle: Float, ring: Boolean) {
        val r = cardRect(cx, cy)
        canvas.save()
        canvas.rotate(angle, cx, cy)
        val bmp: Bitmap? = if (facedown || c.token) null else store.picture(if (c.otherSide && c.back.isNotEmpty()) c.back else c.file)
        when {
            facedown -> drawBack(canvas, r)
            bmp != null -> {
                paint.style = Paint.Style.FILL
                paint.alpha = 255
                canvas.drawBitmap(bmp, null, r, paint)
            }
            else -> {
                paint.style = Paint.Style.FILL
                paint.color = Color.parseColor("#8a8a92")
                canvas.drawRect(r, paint)
                text(canvas, c.name.take(9), cx, cy, 8f)
            }
        }
        if (ring) {
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 2.5f * density
            paint.color = Color.WHITE
            canvas.drawRect(r, paint)
        }
        canvas.restore()
        if (c.counters > 0) {
            paint.style = Paint.Style.FILL
            paint.color = Theme.crimson
            canvas.drawCircle(r.right - 7 * density, r.top + 7 * density, 7 * density, paint)
            text(canvas, c.counters.toString(), r.right - 7 * density, r.top + 10.5f * density, 9f)
        }
    }

    private fun text(canvas: Canvas, s: String, cx: Float, baseline: Float, dp: Float) {
        paint.style = Paint.Style.FILL
        paint.textSize = dp * density
        paint.textAlign = Paint.Align.CENTER
        paint.color = Color.WHITE
        paint.setShadowLayer(3 * density, 0f, 0f, Color.BLACK)
        canvas.drawText(s, cx, baseline, paint)
        paint.clearShadowLayer()
    }

    private fun zoneAt(px: Float, py: Float): String? = if (py >= handTop) Duel.HAND
        else zones.firstOrNull { it.usable && Math.abs(px - it.cx) <= pitchX / 2 && Math.abs(py - it.cy) <= pitchY / 2 }?.name

    /** The card under a point: the hand's front-most first, then the top of a zone. */
    private fun cardAt(px: Float, py: Float): DuelCard? {
        handRects.lastOrNull { it.second.contains(px, py) }?.let { return duel.card(it.first) }
        val zone = zoneAt(px, py)?.takeIf { it != Duel.HAND } ?: return null
        return duel.top(zone)
    }

    private fun startDrag() {
        dragging = true
        removeCallbacks(pickUp)
        selected = 0
        onChanged()
        invalidate()
    }

    @Suppress("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        x = e.x
        y = e.y
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = x
                downY = y
                dragging = false
                moved = false
                held = cardAt(x, y)
                if (held != null) postDelayed(pickUp, ViewConfiguration.getLongPressTimeout().toLong())
            }
            MotionEvent.ACTION_MOVE -> {
                if (Math.hypot((x - downX).toDouble(), (y - downY).toDouble()) > slop) {
                    moved = true
                    if (!dragging && held != null) startDrag()
                }
                if (dragging) invalidate()
            }
            MotionEvent.ACTION_UP -> {
                removeCallbacks(pickUp)
                val c = held
                val wasDragging = dragging
                dragging = false
                held = null
                if (wasDragging && c != null) {
                    // Picked up and put straight down again: nothing happens.
                    if (moved) drop(c)
                    invalidate()
                } else if (!moved) tap(c)
            }
            MotionEvent.ACTION_CANCEL -> {
                removeCallbacks(pickUp)
                dragging = false
                held = null
                invalidate()
            }
        }
        return true
    }

    private fun drop(c: DuelCard) {
        val zone = zoneAt(x, dragY()) ?: return
        when {
            zone == c.zone -> return
            // A token leaves the game and an Extra Deck card goes home; others are asked about.
            zone == Duel.DECK && !c.token -> if (c.fromExtra) duel.move(c.uid, Duel.EXTRA) else onDeckDrop(c)
            else -> duel.move(c.uid, zone)
        }
        select(0)
    }

    private fun tap(c: DuelCard?) {
        val zone = zoneAt(x, y)
        when {
            zone == Duel.DECK -> {
                duel.draw()
                select(0)
            }
            zone != null && zone in Duel.PILES -> onPile(zone)
            c == null -> select(0)
            // A card on the field changes position; a card in hand is only selected.
            c.zone != Duel.HAND -> {
                duel.cycle(c.uid)
                select(c.uid)
            }
            else -> select(if (selected == c.uid) 0 else c.uid)
        }
    }

    private companion object {
        val DECK_COLOR = Color.parseColor("#c8641e")
        val EXTRA_COLOR = Color.parseColor("#9b6bb5")
        val SPELL_COLOR = Color.parseColor("#1fa596")
        val PEND_BLUE = Color.parseColor("#1e8fe0")
        val PEND_RED = Color.parseColor("#e0336b")
        val MONSTER_COLOR = Color.parseColor("#b07a50")
        val EMZ_COLOR = Color.parseColor("#1c6fd0")
        val FIELD_COLOR = Color.parseColor("#22c03c")
        val PILE_COLOR = Color.parseColor("#9a9a9a")
        val LINE_COLOR = Color.parseColor("#45b9ea")
    }
}
