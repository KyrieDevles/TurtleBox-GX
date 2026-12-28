package com.kyriedevles.turtleboxgx

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.RectF

/** Draws the side cards of a [Spread] and joins them to the middle card. */
object SpreadDraw {
    /** [hits] are the side cards' tap targets, in the middle card's units (so x runs below 0 and past the width). */
    class Result(val bitmap: Bitmap, val hits: List<Hit>, val overset: List<String>, val missing: List<String>)

    /** The middle card, or null when the card is not spread. Set on its renderer before it draws. */
    fun active(layout: Layout, ctx: Ctx): Spread? = layout.spread?.takeIf { it.active(ctx) }

    /** [middle] is the card already drawn (by a renderer with `spreading` on) at [scale]; the sides go beside it. */
    fun join(middle: Bitmap, layout: Layout, spread: Spread, values: Map<String, String>, ctx: Ctx, assets: Assets, scale: Float): Result {
        val w = middle.width
        val left = if (spread.sides.any { it.at < 0 }) 1 else 0
        val right = if (spread.sides.any { it.at > 0 }) 1 else 0
        val out = Bitmap.createBitmap(w * (left + 1 + right), middle.height, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        c.drawBitmap(middle, (left * w).toFloat(), 0f, null)
        val hits = ArrayList<Hit>()
        val overset = ArrayList<String>()
        val missing = ArrayList<String>()
        for (side in spread.sides) {
            val v = spread.valuesFor(side, values, ctx)
            val r = Renderer(layout, Ctx(layout, v), assets, v)
            r.spreading = true
            r.spreadAt = side.at
            val bmp = r.render(scale)
            c.drawBitmap(bmp, ((left + side.at) * w).toFloat(), 0f, null)
            bmp.recycle()
            val dx = side.at * layout.width
            val menu = side.menu
            if (menu != null) hits.add(Hit(menu, RectF(dx, 0f, dx + layout.width, layout.height)))
            else r.hits.forEach { hits.add(Hit(it.click, RectF(it.rect).apply { offset(dx, 0f) })) }
            val name = if (side.at < 0) "Left" else "Right"
            r.overset.forEach { overset.add("$name: $it") }
            missing.addAll(r.notes.map { "$name: $it" })
        }
        return Result(out, hits, overset, missing)
    }
}
