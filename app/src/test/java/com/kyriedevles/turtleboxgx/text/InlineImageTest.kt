package com.kyriedevles.turtleboxgx.text

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class InlineImageTest {
    @Test
    fun tagWithOptions() {
        assertEquals(ImageTag("sticon/quick-play.png", 0f, 1.4f, -0.24f), imageTagOf("img=sticon/quick-play.png h=1.4 y=-0.24"))
        assertEquals(ImageTag("my icons/a b.png", 1f, 0f, 0f), imageTagOf("IMG=my icons/a b.png w=1"))
        assertNull(imageTagOf("img="))
        assertNull(imageTagOf("image=x.png"))
    }

    @Test
    fun oneCharacterInTheText() {
        val r = parseRich("[Spell Card <img=sticon/quick-play.png h=1.4>]")
        assertEquals("[Spell Card " + IMAGE_CHAR + "]", r.text)
        val at = r.text.indexOf(IMAGE_CHAR)
        val ex = extraOf(r.styles[at], r.extras)
        assertEquals("sticon/quick-play.png", ex?.image)
        assertEquals(1.4f, ex?.imageH)
        assertNull(extraOf(r.styles[at + 1], r.extras)?.image)
    }

    @Test
    fun keepsBoldAndUppercaseLeavesPath() {
        val r = parseRich("<b>A<img=x.png>B</b>")
        assertEquals(1, r.styles[1] and 3)
        assertEquals("ABC <img=a/b.png> D", uppercaseOutsideTags("abc <img=a/b.png> d"))
    }
}
