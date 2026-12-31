package com.kyriedevles.turtleboxgx

import com.kyriedevles.turtleboxgx.fx.Bevel
import com.kyriedevles.turtleboxgx.fx.Blend
import com.kyriedevles.turtleboxgx.fx.Blending
import com.kyriedevles.turtleboxgx.fx.Contour
import com.kyriedevles.turtleboxgx.fx.Gradients
import com.kyriedevles.turtleboxgx.fx.LayerStyleXml
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LayerFxTest {
    private fun rgb(mode: Blend, b: Int, s: Int) = Blending.mix(mode, b, s)

    @Test
    fun blendModes() {
        assertEquals(0x000000, rgb(Blend.MULTIPLY, 0x000000, 0xffffff))
        assertEquals(0x404040, rgb(Blend.MULTIPLY, 0x808080, 0x808080))
        assertEquals(0xffffff, rgb(Blend.SCREEN, 0xffffff, 0x123456))
        assertEquals(0x000000, rgb(Blend.LINEAR_BURN, 0x404040, 0x404040))
        assertEquals(0x808080, rgb(Blend.LINEAR_DODGE, 0x404040, 0x404040))
        assertEquals(0xffff00, rgb(Blend.HARD_MIX, 0xc08040, 0x808040))
        assertEquals(0x102030, rgb(Blend.DARKER_COLOR, 0xffffff, 0x102030))
        // Color keeps the backdrop's lightness: grey under any colour of the same lightness stays put.
        assertEquals(0x808080, rgb(Blend.LUMINOSITY, 0x808080, 0x808080))
        assertEquals(Blend.LINEAR_BURN, Blend.of("Linear Burn"))
        assertEquals(Blend.LINEAR_DODGE, Blend.of("add"))
        assertEquals(Blend.NORMAL, Blend.of("nonsense"))
    }

    @Test
    fun insideKeepsTheShape() {
        val letters = intArrayOf(0xff808080.toInt(), 0)
        Blending.inside(letters, intArrayOf(0xff808080.toInt(), 0xffffffff.toInt()), Blend.MULTIPLY)
        assertEquals(0xff404040.toInt(), letters[0])
        assertEquals(0, letters[1])
    }

    @Test
    fun againstLeavesEmptyBackdropAlone() {
        val src = intArrayOf(0x80ff0000.toInt(), 0x80ff0000.toInt())
        Blending.against(intArrayOf(0, 0xff000000.toInt()), src, Blend.MULTIPLY)
        assertEquals(0x80ff0000.toInt(), src[0])
        assertEquals(0x80000000.toInt(), src[1])
    }

    @Test
    fun contours() {
        assertNull(Contour.table("linear"))
        val cone = Contour.table("Cone")!!
        assertEquals(0, cone[0])
        assertEquals(255, cone[128])
        assertEquals(0, cone[255])
        assertEquals(100, Contour.table("0:100,255:100")!![37])
    }

    @Test
    fun gradientStylesAndStopAlpha() {
        val ramp = Gradients.ramp(Gradients.stops("0|#000000,1|#80ffffff"))
        assertEquals(0xff000000.toInt(), ramp[0])
        assertEquals(0x80ffffff.toInt(), ramp[255])
        val out = IntArray(9 * 9)
        Gradients.fill(out, 9, 9, 0f, 0f, 9f, 9f, "linear", 0f, 1f, 0f, 0f, ramp)
        assertTrue((out[4] and 255) < (out[8 * 9 + 4] and 255))
        Gradients.fill(out, 9, 9, 0f, 0f, 9f, 9f, "reflected", 0f, 1f, 0f, 0f, ramp)
        assertEquals(out[4], out[8 * 9 + 4])
    }

    @Test
    fun bevelLightsTheSideFacingTheLight() {
        val w = 40
        val square = IntArray(w * w) { if (it % w in 10..29 && it / w in 10..29) 255 else 0 }
        val r = Bevel.compute(square, w, w, Bevel.Options(size = 6f, angle = 90f, altitude = 30f))
        assertTrue(r.highlight[12 * w + 20] > 60)
        assertTrue(r.shadow[27 * w + 20] > 60)
        assertEquals(0, r.highlight[20 * w + 20])
        // Inner bevel stays inside the shape.
        assertEquals(0, r.highlight[5 * w + 20])
        val outer = Bevel.compute(square, w, w, Bevel.Options(style = "outer", size = 6f, angle = 90f))
        assertTrue(outer.highlight[7 * w + 20] > 30)
    }

    @Test
    fun readableXmlBecomesAStyle() {
        val s = LayerStyleXml.toStyle(
            listOf(
                "stroke" to mapOf("size" to "5", "color" to "#ff0000", "blend" to "multiply", "position" to "inside"),
                "dropShadow" to mapOf("angle" to "120", "distance" to "4"),
                "dropshadow" to mapOf("x" to "2"),
                "nothing" to mapOf("a" to "b"),
            ),
            "135",
        )
        assertEquals(
            "custom|light=135;outline=1;olw=10;olcolor=#ff0000;olblend=multiply;olpos=in;shadow=1;shang=120;shdist=4;shcount=2;shx2=2",
            s,
        )
    }

    @Test
    fun layoutReadsLayerStyle() {
        val xml = """<style width="813" height="1185"><data name="x" default="a"/><layout>
<text index="1"><size left="0" top="0" width="10" height="10"/><font name="f" size="10"/>
<layerstyle><stroke size="2" color="#000000"/></layerstyle>
<layerstyle when="'{{x}}' == 'b'"><outerglow size="3"/></layerstyle>
<text>hi</text></text></layout></style>"""
        val l = LayoutParser.parse(xml)
        val e = l.elements.single()
        assertEquals("custom|outline=1;olw=4;olcolor=#000000", e.layerStyleFor(Ctx(l, hashMapOf())))
        assertEquals("custom|glow=1;glblur=3", e.layerStyleFor(Ctx(l, hashMapOf("x" to "b"))))
        assertEquals("hi", e.text)
    }
}
