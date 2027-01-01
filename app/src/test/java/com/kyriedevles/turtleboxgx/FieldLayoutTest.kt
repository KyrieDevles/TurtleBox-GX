package com.kyriedevles.turtleboxgx

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class FieldLayoutTest {
    @Test fun builtInFieldHasEveryZone() {
        val set = FieldLayout.parse(File("src/main/assets/field/field.xml").readText())
        assertEquals(emptyList<String>(), set.notes)
        assertNull(set.landscape)
        assertEquals(FieldLayout.IDS, set.upright.zones.map { it.id }.toSet())
        assertEquals(4, set.upright.zones.count { !it.usable })
    }

    @Test fun readsPicturesAndSideways() {
        val set = FieldLayout.parse(
            """<playmat><field width="10" height="10" cardwidth="2" cardheight="3" back="b.png"><image src="mat.png"/>
            <zone id="m1" x="1" y="2"/><zone id="nope" x="0" y="0"/></field>
            <field orientation="landscape" width="20" height="10" cardwidth="2" cardheight="3"/></playmat>""",
        )
        assertEquals(setOf("b.png", "mat.png"), set.files())
        assertEquals(1, set.upright.zones.size)
        assertEquals(20f, set.forScreen(true).width, 0f)
        assertEquals(1, set.notes.size)
    }

    @Test fun missingNumberIsReported() {
        val message = runCatching { FieldLayout.parse("<field width=\"10\" height=\"10\" cardwidth=\"2\"/>") }.exceptionOrNull()?.message
        assertTrue(message!!.contains("cardheight"))
    }
}
