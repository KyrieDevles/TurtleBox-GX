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
 * The test mat and hand, drawn by hand so cards can be dragged between zones. Where everything is comes from
 * `field.xml` ([FieldLayout]); every card is drawn at one size.
 */
class DuelView(context: Context, private val duel: Duel, private val store: DeckStore, private val fields: FieldFiles) : View(context) {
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

    private class Zone(val def: FieldLayout.Zone, val cx: Float, val cy: Float, val w: Float, val h: Float) {
        /** A screen point as this zone sees it before it is turned. */
        fun local(px: Float, py: Float): Pair<Float, Float> {
            if (def.rot == 0f) return px to py
            val a = Math.toRadians(-def.rot.toDouble())
            val c = Math.cos(a).toFloat()
            val s = Math.sin(a).toFloat()
            return (cx + (px - cx) * c - (py - cy) * s) to (cy + (px - cx) * s + (py - cy) * c)
        }

        val name: String get() = def.id
        val turned: Boolean get() = def.turned
        val usable: Boolean get() = def.usable
    }

    private var field = fields.set.upright
    /** Screen pixels per field unit, and where the field's top-left corner lands. */
    private var scale = 1f
    private var originX = 0f
    private var originY = 0f

    private val density = resources.displayMetrics.density
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private val zones = ArrayList<Zone>()
    private val handRects = ArrayList<Pair<Int, RectF>>()
    /** The cards spread out in rows and open areas, and where each is. */
    private val rowRects = ArrayList<Pair<Int, RectF>>()
    private var handTop = 0f
    private var cardW = 0f
    private var cardH = 0f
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
            if (zone == Duel.GY || zone == Duel.BANISHED || (zone != Duel.HAND && !duel.isPile(zone) && !isSpread(zone) && duel.inZone(zone).size > 1) || duel.isPile(zone) && zone !in Duel.PILES) {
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

    /** Rows and open areas show every card by itself. */
    private fun isSpread(zone: String) = zones.any { it.name == zone && (it.def.kind == FieldLayout.ROW || it.def.kind == FieldLayout.FREE) }

    private fun layoutZones() {
        zones.clear()
        field = fields.set.forScreen(Side.land(context))
        val gap = 4 * density
        // The field and the hand (a card and a quarter) share the height.
        scale = minOf((width - 2 * gap) / field.width, (height - 3 * gap) / (field.height + field.cardHeight * 1.25f))
        cardW = field.cardWidth * scale
        cardH = field.cardHeight * scale
        handTop = height - cardH - 2 * gap
        originX = (width - field.width * scale) / 2f
        originY = maxOf(gap, (handTop - field.height * scale) / 2f)
        for (z in field.zones) {
            val w = if (z.width > 0f) z.width * scale else cardW
            val h = if (z.height > 0f) z.height * scale else cardH
            zones.add(Zone(z, originX + z.x * scale + w / 2, originY + z.y * scale + h / 2, w, h))
        }
        rowRects.clear()
        for (z in zones) {
            if (z.def.kind == FieldLayout.FREE) {
                for (c in duel.inZone(z.name)) {
                    val (wide, tall) = extent(z, c.def)
                    val cx = inside(z.cx - z.w / 2 + c.px * z.w, z.cx - z.w / 2, z.w, wide)
                    val cy = inside(z.cy - z.h / 2 + c.py * z.h, z.cy - z.h / 2, z.h, tall)
                    rowRects.add(c.uid to cardRect(cx, cy))
                }
            }
            if (z.def.kind != FieldLayout.ROW) continue
            val list = duel.inZone(z.name)
            val step = if (list.size < 2) 0f else maxOf(0f, minOf(cardW + gap, (z.w - cardW) / (list.size - 1)))
            val start = z.cx - (cardW + step * (list.size - 1)) / 2
            list.forEachIndexed { i, c -> rowRects.add(c.uid to RectF(start + i * step, z.cy - cardH / 2, start + i * step + cardW, z.cy + cardH / 2)) }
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

    /** How wide and tall a card lies in [z], turned sideways or not. */
    private fun extent(z: Zone, def: Boolean): Pair<Float, Float> =
        if (Math.abs((if (def) -90f else z.def.angle) % 180f) == 90f) cardH to cardW else cardW to cardH

    /** The middle of a card [card] long, kept between [from] and [from] + [length]: flush with an edge at most. */
    private fun inside(at: Float, from: Float, length: Float, card: Float): Float =
        if (length <= card) from + length / 2 else at.coerceIn(from + card / 2, from + length - card / 2)

    private fun cardRect(cx: Float, cy: Float) = RectF(cx - cardW / 2, cy - cardH / 2, cx + cardW / 2, cy + cardH / 2)

    override fun onDraw(canvas: Canvas) {
        layoutZones()
        canvas.drawColor(color(field.background, Theme.ground))
        for (p in field.images) {
            val bmp = fields.picture(p.src) ?: continue
            val l = originX + p.x * scale
            val t = originY + p.y * scale
            paint.style = Paint.Style.FILL
            paint.color = Color.WHITE
            canvas.drawBitmap(bmp, null, RectF(l, t, l + p.width * scale, t + p.height * scale), paint)
        }
        paint.style = Paint.Style.FILL
        paint.color = color(field.handColor, Theme.plane)
        canvas.drawRect(0f, handTop, width.toFloat(), height.toFloat(), paint)
        paint.color = Theme.hot
        canvas.drawRect(0f, handTop, width.toFloat(), handTop + 2 * density, paint)
        val target = if (dragging) zoneAt(x, dragY()) else null
        // Open areas lie underneath the other zones; their loose cards lie on top of them.
        val (open, fixed) = zones.partition { it.def.kind == FieldLayout.FREE }
        for (z in open + fixed) turned(canvas, z) { drawZone(canvas, z, target == z.name) }
        for (z in fixed + open) {
            if (!z.usable) continue
            canvas.save()
            canvas.rotate(z.def.rot, z.cx, z.cy)
            val list = duel.inZone(z.name).filter { !(dragging && it.uid == held?.uid) }
            val top = list.lastOrNull()
            if (z.name == Duel.DECK && shuffle < 1f) drawShuffle(canvas, z)
            else if (duel.isPile(z.name)) top?.let { drawInZone(canvas, z, it) }
            else if (isSpread(z.name)) {
                for ((uid, r) in rowRects) {
                    val c = list.firstOrNull { it.uid == uid } ?: continue
                    drawInZone(canvas, z, c, r.centerX(), r.centerY())
                }
            }
            // A stack on the field: the cards lie exactly on each other, each in its own position.
            else list.forEach { drawInZone(canvas, z, it) }
            if (z.name == Duel.DECK || z.name == Duel.EXTRA) text(canvas, list.size.toString(), z.cx, z.cy + cardH / 2 - 3 * density, 11f)
            canvas.restore()
        }
        for ((uid, r) in handRects) {
            if (dragging && uid == held?.uid) continue
            val c = duel.card(uid) ?: continue
            drawCard(canvas, c, r.centerX(), r.centerY(), facedown = false, angle = 0f, ring = uid == selected)
        }
        val c = held
        if (dragging && c != null) {
            val lean = zones.firstOrNull { it.name == c.zone }?.def?.rot ?: 0f
            drawCard(canvas, c, x, dragY(), facedown = c.down || c.zone == Duel.DECK, angle = lean + if (c.def) -90f else 0f, ring = true)
        }
    }

    private fun drawInZone(canvas: Canvas, z: Zone, c: DuelCard, cx: Float = z.cx, cy: Float = z.cy) {
        drawCard(
            canvas, c, cx, cy,
            facedown = z.name == Duel.DECK || z.name == Duel.EXTRA || c.down,
            // A Defense Position card is sideways; otherwise it lies as the zone says.
            angle = (if (z.turned) 180f else 0f) + (if (c.def) -90f else z.def.angle),
            ring = c.uid == selected,
        )
    }

    /** The dragged card sits a little above the finger, and lands where it is drawn. */
    private fun dragY() = y - cardH * 0.45f

    private fun color(s: String, fallback: Int): Int = try {
        Color.parseColor(s)
    } catch (e: IllegalArgumentException) {
        fallback
    }

    private inline fun turned(canvas: Canvas, z: Zone, draw: () -> Unit) {
        canvas.save()
        canvas.rotate(z.def.rot, z.cx, z.cy)
        draw()
        canvas.restore()
    }

    private fun drawZone(canvas: Canvas, z: Zone, target: Boolean) {
        canvas.save()
        if (z.turned) canvas.rotate(180f, z.cx, z.cy)
        val sideways = Math.abs(z.def.angle % 180f) == 90f
        val own = z.def.width > 0f || z.def.height > 0f
        val r = when {
            own -> RectF(z.cx - z.w / 2, z.cy - z.h / 2, z.cx + z.w / 2, z.cy + z.h / 2)
            sideways -> RectF(z.cx - cardH / 2, z.cy - cardW / 2, z.cx + cardH / 2, z.cy + cardW / 2)
            else -> cardRect(z.cx, z.cy)
        }
        val c = color(z.def.color, Color.GRAY)
        val strength = z.def.opacity
        paint.style = Paint.Style.FILL
        paint.color = c
        paint.alpha = (90 * strength).toInt()
        canvas.drawRect(r, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 1.5f * density
        paint.color = c
        paint.alpha = (Color.alpha(c) * strength).toInt()
        canvas.drawRect(r, paint)
        fields.picture(z.def.src)?.let {
            paint.style = Paint.Style.FILL
            paint.color = Color.WHITE
            canvas.drawBitmap(it, null, r, paint)
        }
        // The wide box a sideways card lies in.
        if (z.def.box > 0f) {
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = density
            paint.color = color(field.lineColor, Color.CYAN)
            paint.alpha = (Color.alpha(paint.color) * strength).toInt()
            val half = z.def.box * scale / 2
            canvas.drawRect(z.cx - half + density, z.cy - cardW / 2, z.cx + half - density, z.cy + cardW / 2, paint)
        }
        if (target) {
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 3 * density
            paint.color = Color.WHITE
            canvas.drawRect(r, paint)
        }
        if (field.labels && z.def.label.isNotEmpty()) text(canvas, z.def.label, z.cx, r.bottom - 2 * density, if (z.def.label.length > 7) 5.5f else 7f)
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
        paint.color = Color.WHITE
        val own = fields.picture(field.back)
        if (own != null) {
            canvas.drawBitmap(own, null, r, paint)
            return
        }
        paint.color = color(field.backColor, Color.parseColor("#6b3f20"))
        canvas.drawRect(r, paint)
        paint.color = Color.argb(140, 0, 0, 0)
        canvas.drawOval(RectF(r.left + r.width() * 0.2f, r.top + r.height() * 0.28f, r.right - r.width() * 0.2f, r.bottom - r.height() * 0.28f), paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = density
        paint.color = Color.argb(110, 255, 255, 255)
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

    private fun zoneAt(px: Float, py: Float): String? {
        if (py >= handTop) return Duel.HAND
        // A slot or pile inside an open area still takes a card dropped on it.
        return zones.filter { z ->
            if (z.def.kind == FieldLayout.FREE) return@filter false
            val wide = maxOf(cardH, z.def.box * scale, z.w) / 2
            val half = maxOf(cardH * 1.1f, z.h) / 2
            val (lx, ly) = z.local(px, py)
            z.usable && Math.abs(lx - z.cx) <= wide && Math.abs(ly - z.cy) <= half
        }.minByOrNull { Math.hypot((px - it.cx).toDouble(), (py - it.cy).toDouble()) }?.name
            // A card pushed a little past an open area's edge still lands in it, flush with the edge.
            ?: openAt(px, py, 0f, 0f)
            ?: openAt(px, py, cardW / 2, cardH / 2)
    }

    private fun openAt(px: Float, py: Float, overX: Float, overY: Float): String? = zones.lastOrNull {
        val (lx, ly) = it.local(px, py)
        it.def.kind == FieldLayout.FREE && Math.abs(lx - it.cx) <= it.w / 2 + overX && Math.abs(ly - it.cy) <= it.h / 2 + overY
    }?.name

    /** The card under a point: the hand's front-most first, then the top of a zone. */
    private fun cardAt(px: Float, py: Float): DuelCard? {
        handRects.lastOrNull { it.second.contains(px, py) }?.let { return duel.card(it.first) }
        rowRects.lastOrNull { (uid, r) ->
            val z = zones.firstOrNull { it.name == duel.card(uid)?.zone }
            val (lx, ly) = z?.local(px, py) ?: (px to py)
            r.contains(lx, ly)
        }?.let { return duel.card(it.first) }
        val zone = zoneAt(px, py)?.takeIf { it != Duel.HAND && !isSpread(it) } ?: return null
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
        val area = zones.firstOrNull { it.name == zone && it.def.kind == FieldLayout.FREE }
        when {
            // In an open area the card stays where it was let go, kept inside the edges.
            area != null -> {
                val (wide, tall) = extent(area, c.def)
                val left = area.cx - area.w / 2
                val top = area.cy - area.h / 2
                val (lx, ly) = area.local(x, dragY())
                duel.place(c.uid, zone, (inside(lx, left, area.w, wide) - left) / area.w, (inside(ly, top, area.h, tall) - top) / area.h)
            }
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
            // A loose card lying over a pile is still the one tapped.
            c != null && isSpread(c.zone) -> {
                duel.cycle(c.uid)
                select(c.uid)
            }
            zone == Duel.DECK -> {
                duel.draw()
                select(0)
            }
            zone != null && duel.isPile(zone) -> onPile(zone)
            c == null -> select(0)
            // A card on the field changes position; a card in hand is only selected.
            c.zone != Duel.HAND -> {
                duel.cycle(c.uid)
                select(c.uid)
            }
            else -> select(if (selected == c.uid) 0 else c.uid)
        }
    }
}
