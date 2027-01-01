package com.kyriedevles.turtleboxgx

import android.graphics.Bitmap
import android.graphics.Canvas

/** Draws the cards of a [Spread] and joins them into one picture. */
object SpreadDraw {
    /** [hits] holds the other cards' tap targets by card position, each in its own card's units. */
    class Result(val bitmap: Bitmap, val hits: Map<Pair<Int, Int>, List<Hit>>, val overset: List<String>, val notes: List<String>)

    /**
     * A renderer for one card of the spread. [across] is off while that card is drawn on its own (something is being
     * moved on it): the artwork then stays in its own window.
     */
    fun renderer(layout: Layout, spread: Spread, card: Spread.Card, values: MutableMap<String, String>, assets: Assets, across: Boolean = true): Renderer {
        val own = spread.view(layout, card, values)
        return Renderer(layout, Ctx(layout, own), assets, own).also {
            it.spread = spread
            it.card = card
            it.sharedCtx = if (card.isMain) null else Ctx(layout, values)
            // Each side of a double-sided card is its own card: nothing stretches from one to the other.
            it.across = across && spread.flip == null
        }
    }

    /** [drawn] is [drawnCard] already drawn (by [renderer]) at [scale]; the other cards are drawn around it. */
    fun join(drawn: Bitmap, drawnCard: Spread.Card, layout: Layout, spread: Spread, values: MutableMap<String, String>, assets: Assets, scale: Float): Result {
        val w = drawn.width
        val h = drawn.height
        val out = Bitmap.createBitmap(w * spread.cols, h * spread.rows, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        fun place(b: Bitmap, card: Spread.Card) = c.drawBitmap(b, ((card.x - spread.minX) * w).toFloat(), ((card.y - spread.minY) * h).toFloat(), null)
        place(drawn, drawnCard)
        val hits = HashMap<Pair<Int, Int>, List<Hit>>()
        val overset = ArrayList<String>()
        val notes = ArrayList<String>()
        for (card in spread.cards) {
            if (card.x == drawnCard.x && card.y == drawnCard.y) continue
            val r = renderer(layout, spread, card, values, assets)
            val bmp = r.render(scale)
            place(bmp, card)
            bmp.recycle()
            hits[card.x to card.y] = r.hits.toList()
            r.overset.forEach { overset.add("${card.label}: $it") }
            r.notes.forEach { notes.add("${card.label}: $it") }
        }
        return Result(out, hits, overset, notes)
    }
}
