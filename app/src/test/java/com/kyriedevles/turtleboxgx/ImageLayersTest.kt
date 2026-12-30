package com.kyriedevles.turtleboxgx

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ImageLayersTest {
    private fun layer(id: String, z: Float) = Layer(id, id, z)

    @Test fun blendAndClipPartSurviveSaving() {
        val v = HashMap<String, String>()
        ImageLayers.write(v, listOf(layer("a", 1f).apply { blend = "multiply"; clipPart = "Card name" }, layer("b", 2f)))
        val back = ImageLayers.read(v)
        assertEquals("multiply", back[0].blend)
        assertEquals("Card name", back[0].clipPart)
        assertEquals("", back[1].blend)
        assertEquals("", back[1].clipPart)
    }

    @Test fun fillSurvivesSaving() {
        val a = layer("a", 1f)
        a.fill = 0.25f
        val values = HashMap<String, String>()
        ImageLayers.write(values, listOf(a, layer("b", 2f)))
        val back = ImageLayers.read(values)
        assertEquals(0.25f, back[0].fill, 0f)
        assertEquals(1f, back[1].fill, 0f)
        assertEquals(0.25f, back[0].copy().fill, 0f)
    }

    @Test fun restackSwapsTheSameIndexNumbers() {
        val a = layer("a", 101f)
        val b = layer("b", 40f)
        val c = layer("c", 5f)
        ImageLayers.restack(listOf(c, a, b))
        assertEquals(101f, c.z, 0f)
        assertEquals(40f, a.z, 0f)
        assertEquals(5f, b.z, 0f)
    }

    @Test fun restackSeparatesEqualNumbers() {
        val a = layer("a", 3f)
        val b = layer("b", 3f)
        ImageLayers.restack(listOf(b, a))
        assertTrue(b.z > a.z)
    }
}
