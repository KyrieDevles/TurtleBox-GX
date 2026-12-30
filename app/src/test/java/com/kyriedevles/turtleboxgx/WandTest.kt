package com.kyriedevles.turtleboxgx

import org.junit.Assert.assertEquals
import org.junit.Test

class WandTest {
    private val white = 0xFFFFFFFF.toInt()
    private val nearly = 0xFFF0F0F0.toInt()
    private val black = 0xFF000000.toInt()

    /** White, a black wall in the middle column, white again. */
    private fun picture() = intArrayOf(
        white, black, white,
        nearly, black, white,
    )

    @Test fun clearsOnlyTheConnectedColour() {
        val p = picture()
        assertEquals(2, Wand.erase(p, 3, 2, 0, 0, 32))
        assertEquals(0, p[0])
        assertEquals(0, p[3])
        assertEquals(black, p[1])
        assertEquals(white, p[2])
    }

    @Test fun toleranceLimitsIt() {
        assertEquals(1, Wand.erase(picture(), 3, 2, 0, 0, 5))
    }

    @Test fun nothingOutsideOrOnAnErasedPart() {
        val p = picture()
        assertEquals(0, Wand.erase(p, 3, 2, 3, 0, 32))
        Wand.erase(p, 3, 2, 0, 0, 32)
        assertEquals(0, Wand.erase(p, 3, 2, 0, 0, 32))
    }
}
