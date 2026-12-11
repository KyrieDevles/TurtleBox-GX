package com.kyriedevles.turtleboxgx

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BlendListTest {
    @Test
    fun singleMode() {
        assertEquals(listOf(BlendList.Step("multiply", 1f)), BlendList.parse("multiply"))
        assertEquals(listOf(BlendList.Step("colordodge", 1f)), BlendList.parse(" Color-Dodge "))
    }

    @Test
    fun listWithOpacity() {
        assertEquals(
            listOf(BlendList.Step("darken", 0.08f), BlendList.Step("colordodge", 0.28f), BlendList.Step("multiply", 0.48f)),
            BlendList.parse("darken 8, color dodge 28%, multiply 48"),
        )
    }

    @Test
    fun blankIsEmpty() {
        assertTrue(BlendList.parse("").isEmpty())
        assertTrue(BlendList.parse(null).isEmpty())
        assertEquals(listOf(BlendList.Step("normal", 0.5f)), BlendList.parse("normal 50;"))
    }
}
