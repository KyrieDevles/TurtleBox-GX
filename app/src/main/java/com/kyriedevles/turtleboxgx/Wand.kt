package com.kyriedevles.turtleboxgx

/** The eraser's Magic wand: clears the connected area of one colour. Plain arrays, so it can be tested. */
object Wand {
    /**
     * Makes transparent every pixel of [px] ([w] × [h], ARGB) that touches ([x], [y]) through pixels of about its
     * colour: red, green and blue each within [tolerance] (0–255) of the tapped pixel. Returns how many it cleared;
     * 0 for a tap outside the picture or on a part already erased.
     */
    fun erase(px: IntArray, w: Int, h: Int, x: Int, y: Int, tolerance: Int): Int {
        if (x !in 0 until w || y !in 0 until h) return 0
        val seed = px[y * w + x]
        if (seed ushr 24 == 0) return 0
        val r = seed shr 16 and 255
        val g = seed shr 8 and 255
        val b = seed and 255
        fun like(c: Int) = c ushr 24 != 0 &&
            kotlin.math.abs((c shr 16 and 255) - r) <= tolerance &&
            kotlin.math.abs((c shr 8 and 255) - g) <= tolerance &&
            kotlin.math.abs((c and 255) - b) <= tolerance
        var stack = IntArray(1024)
        var n = 0
        var cleared = 0
        // A cleared pixel is transparent, so it is never taken twice.
        fun take(i: Int) {
            if (!like(px[i])) return
            px[i] = 0
            cleared++
            if (n == stack.size) stack = stack.copyOf(n * 2)
            stack[n++] = i
        }
        take(y * w + x)
        while (n > 0) {
            val i = stack[--n]
            val cx = i % w
            if (cx > 0) take(i - 1)
            if (cx < w - 1) take(i + 1)
            if (i >= w) take(i - w)
            if (i + w < px.size) take(i + w)
        }
        return cleared
    }
}
