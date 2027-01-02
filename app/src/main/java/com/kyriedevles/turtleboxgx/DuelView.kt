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
    /** While set, the next tap names a card (null: none) instead of doing anything else. */
    var pick: ((DuelCard?) -> Unit)? = null
    /** While on, dragging a card takes its whole zone along. */
    var wholeStack = false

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
    /** Where every card on the field is, bottom ones first. [at] is before the zone is turned, [lean] extra turn. */
    private class Spot(val uid: Int, val zone: Zone, val at: RectF, val lean: Float)

    private val spots = ArrayList<Spot>()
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
            if (zone == Duel.GY || zone == Duel.BANISHED || (zone != Duel.HAND && !duel.isPile(zone) && !isSpread(zone) && !wholeStack && duel.inZone(zone).size > 1) || duel.isPile(zone) && zone !in Duel.PILES) {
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

    /** Rows, grids, fans and open areas show every card by itself. */
    private fun isSpread(zone: String) = zones.any { it.name == zone && it.def.kind in FieldLayout.SPREAD }

    /** The cards that move with the one being dragged. */
    private fun carried(c: DuelCard): Set<Int> {
        if (wholeStack && c.zone != Duel.HAND && !duel.isPile(c.zone)) return duel.inZone(c.zone).map { it.uid }.toSet()
        return duel.cards.filter { it.host == c.uid }.map { it.uid }.toSet() + c.uid
    }

    /** How a card lies on the screen, before its zone is turned. */
    private fun angleOf(z: Zone, c: DuelCard): Float = (if (z.turned) 180f else 0f) + (if (c.turn != 0) c.turn.toFloat() else z.def.angle)

    /** The upright box around a card turned by [angle]. */
    private fun around(cx: Float, cy: Float, angle: Float): RectF {
        val a = Math.toRadians(angle.toDouble())
        val sin = Math.abs(Math.sin(a)).toFloat()
        val cos = Math.abs(Math.cos(a)).toFloat()
        val w = cardW * cos + cardH * sin
        val h = cardW * sin + cardH * cos
        return RectF(cx - w / 2, cy - h / 2, cx + w / 2, cy + h / 2)
    }

    private fun layoutSpots() {
        spots.clear()
        val gap = 4 * density
        val gone = held?.takeIf { dragging }?.let { carried(it) } ?: emptySet()
        // Open areas come last: their loose cards lie on top of the other zones.
        for (z in zones.sortedBy { it.def.kind == FieldLayout.FREE }) {
            if (!z.usable) continue
            var list = duel.inZone(z.name).filter { it.uid !in gone }
            if (duel.isPile(z.name)) list = list.takeLast(1)
            if (list.isEmpty()) continue
            val here = list.map { it.uid }.toSet()
            val bases = list.filter { it.host !in here }
            val places = HashMap<Int, Triple<Float, Float, Float>>()
            bases.forEachIndexed { i, c ->
                val n = bases.size
                places[c.uid] = when (if (duel.isPile(z.name)) "" else z.def.kind) {
                    FieldLayout.ROW, FieldLayout.FAN -> {
                        val step = if (n < 2) 0f else maxOf(0f, minOf(cardW + gap, (z.w - cardW) / (n - 1)))
                        val x = z.cx - step * (n - 1) / 2 + step * i
                        if (z.def.kind == FieldLayout.ROW) Triple(x, z.cy, 0f)
                        else {
                            // A fan: the ends lean outwards and hang lower than the middle.
                            val off = if (n < 2) 0f else i / (n - 1f) * 2 - 1
                            Triple(x, z.cy + off * off * cardH * 0.18f, off * minOf(30f, 5f * n))
                        }
                    }
                    FieldLayout.GRID -> {
                        val columns = maxOf(1, ((z.w + gap) / (cardW + gap)).toInt())
                        val rows = (n + columns - 1) / columns
                        val step = if (rows < 2) 0f else maxOf(0f, minOf(cardH + gap, (z.h - cardH) / (rows - 1)))
                        Triple(z.cx - z.w / 2 + cardW / 2 + (i % columns) * (cardW + gap), z.cy - z.h / 2 + cardH / 2 + (i / columns) * step, 0f)
                    }
                    FieldLayout.FREE -> {
                        val box = around(0f, 0f, angleOf(z, c))
                        Triple(
                            inside(z.cx - z.w / 2 + c.px * z.w, z.cx - z.w / 2, z.w, box.width()),
                            inside(z.cy - z.h / 2 + c.py * z.h, z.cy - z.h / 2, z.h, box.height()), 0f,
                        )
                    }
                    else -> Triple(z.cx, z.cy, 0f)
                }
            }
            val counted = HashMap<Int, Int>()
            for (c in list) {
                val own = places[c.uid]
                val (x, y, lean) = own ?: run {
                    // Tucked or attached: a little below or beside its card, further for each one more.
                    val at = places[c.host] ?: Triple(z.cx, z.cy, 0f)
                    val k = (counted[c.host] ?: 0) + 1
                    counted[c.host] = k
                    if (c.equip) Triple(at.first + cardW * 0.24f * k, at.second, at.third) else Triple(at.first, at.second + cardH * 0.18f * k, at.third)
                }
                spots.add(Spot(c.uid, z, cardRect(x, y), lean))
            }
        }
    }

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
        layoutSpots()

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
        for (spot in spots) {
            val z = spot.zone
            val c = duel.card(spot.uid) ?: continue
            if (z.name == Duel.DECK && shuffle < 1f) continue
            turned(canvas, z) {
                drawCard(
                    canvas, c, spot.at.centerX(), spot.at.centerY(),
                    facedown = z.name == Duel.DECK || z.name == Duel.EXTRA || c.down,
                    angle = angleOf(z, c) + spot.lean, ring = c.uid == selected,
                )
            }
        }
        for (z in zones) {
            if (!z.usable || (z.name != Duel.DECK && z.name != Duel.EXTRA)) continue
            turned(canvas, z) {
                if (z.name == Duel.DECK && shuffle < 1f) drawShuffle(canvas, z)
                text(canvas, duel.inZone(z.name).size.toString(), z.cx, z.cy + cardH / 2 - 3 * density, 11f)
            }
        }
        for ((uid, r) in handRects) {
            if (dragging && uid == held?.uid) continue
            val c = duel.card(uid) ?: continue
            drawCard(canvas, c, r.centerX(), r.centerY(), facedown = false, angle = 0f, ring = uid == selected)
        }
        val c = held
        if (dragging && c != null) {
            val zone = zones.firstOrNull { it.name == c.zone }
            val angle = (zone?.def?.rot ?: 0f) + c.turn
            val more = carried(c).size - 1
            drawCard(canvas, c, x, dragY(), facedown = c.down || c.zone == Duel.DECK, angle = angle, ring = true)
            if (more > 0) text(canvas, "+$more", x, dragY() + cardH / 2 + 12 * density, 13f)
        }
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
        // A peeked card is face-down with its face showing through.
        val hidden = facedown && !c.peek
        val bmp: Bitmap? = if (hidden || c.file.isEmpty()) null else store.picture(if (c.otherSide && c.back.isNotEmpty()) c.back else c.file)
        when {
            hidden -> drawBack(canvas, r)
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
        if (facedown && c.peek) {
            paint.style = Paint.Style.FILL
            paint.color = Color.argb(150, 40, 20, 0)
            canvas.drawRect(r, paint)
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
        c.marks.entries.take(3).forEachIndexed { i, m ->
            text(canvas, "${m.key.take(6)} ${m.value}", cx, r.bottom - 4 * density - i * 9 * density, 8f)
        }
        if (c.note.isNotEmpty()) text(canvas, c.note.take(12), cx, r.top + 18 * density, 8f)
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

    /** The card under a point: the hand's front-most first, then the top-most card drawn there, then a pile's top. */
    private fun cardAt(px: Float, py: Float): DuelCard? {
        handRects.lastOrNull { it.second.contains(px, py) }?.let { return duel.card(it.first) }
        spots.lastOrNull { spot ->
            val (lx, ly) = spot.zone.local(px, py)
            val c = duel.card(spot.uid)
            c != null && around(spot.at.centerX(), spot.at.centerY(), angleOf(spot.zone, c) + spot.lean).contains(lx, ly)
        }?.let { return duel.card(it.uid) }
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
        val stack = wholeStack && c.zone != Duel.HAND && !duel.isPile(c.zone)
        duel.mark()
        // Where in an open area the card was let go, kept inside the edges.
        fun spot(card: DuelCard): Pair<Float, Float> {
            val z = area!!
            val box = around(0f, 0f, angleOf(z, card))
            val left = z.cx - z.w / 2
            val top = z.cy - z.h / 2
            val (lx, ly) = z.local(x, dragY())
            return (inside(lx, left, z.w, box.width()) - left) / z.w to (inside(ly, top, z.h, box.height()) - top) / z.h
        }
        when {
            stack -> {
                if (zone != c.zone) duel.moveStack(c.zone, zone)
                if (area != null) {
                    val (px, py) = spot(c)
                    duel.inZone(zone).forEach { it.px = px; it.py = py }
                }
            }
            area != null -> {
                val (px, py) = spot(c)
                duel.place(c.uid, zone, px, py)
            }
            // Put back into its own zone: a tucked or attached card comes loose.
            zone == c.zone -> c.host = 0
            // A token leaves the game and an Extra Deck card goes home; others are asked about.
            zone == Duel.DECK && !c.token -> if (c.fromExtra) duel.move(c.uid, Duel.EXTRA) else onDeckDrop(c)
            else -> duel.move(c.uid, zone)
        }
        select(0)
    }

    private fun tap(c: DuelCard?) {
        val zone = zoneAt(x, y)
        pick?.let {
            pick = null
            it(c)
            return
        }
        duel.mark()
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
