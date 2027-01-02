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

    @Test fun writesZonesOfItsOwnAndReadsThemBack() {
        val built = FieldLayout.parse(File("src/main/assets/field/field.xml").readText()).upright
        val own = FieldLayout.Zone("z1", 5f, 6f, "Mana & \"more\"", "#4da3ff", 1f, 0f, false, 0f, "", FieldLayout.ROW, 800f, 300f, true, true, -45f)
        val set = FieldLayout.parse(built.with(built.zones + own).write())
        assertEquals(emptyList<String>(), set.notes)
        assertEquals(built.zones + own, set.upright.zones)
        assertEquals(built.cardWidth, set.upright.cardWidth, 0f)
    }

    @Test fun zonesOfItsOwnBehaveAsSet() {
        val deck = Deck("d")
        deck.entries.add(DeckEntry(1, "Card", Deck.MAIN, "Monster", 3, "f", "", ""))
        val duel = Duel(deck)
        fun zone(id: String, kind: String, down: Boolean = false, turn: Boolean = false) =
            FieldLayout.Zone(id, 0f, 0f, id, "#ffffff", 1f, 0f, false, 0f, "", kind, 0f, 0f, down, turn)
        duel.configure(listOf(zone("z1", FieldLayout.PILE), zone("z2", FieldLayout.SLOT, down = true, turn = true)))
        val a = duel.draw()!!
        duel.move(a.uid, "z2")
        assertTrue(a.down)
        duel.cycle(a.uid)
        duel.move(a.uid, "z1")
        assertTrue(!a.down && !a.def)
        assertTrue(duel.isPile("z1"))
    }

    @Test fun openAreaKeepsTheSpotAndPutsTheLastMovedOnTop() {
        val deck = Deck("d")
        deck.entries.add(DeckEntry(1, "Card", Deck.MAIN, "Monster", 2, "f", "", ""))
        val duel = Duel(deck)
        val a = duel.draw()!!
        val b = duel.draw()!!
        duel.place(a.uid, "z1", 0.2f, 0.3f)
        duel.place(b.uid, "z1", 0.7f, 0.8f)
        duel.place(a.uid, "z1", 0.4f, 0.5f)
        assertEquals(listOf(b.uid, a.uid), duel.inZone("z1").map { it.uid })
        assertEquals(0.4f, a.px, 0f)
        assertEquals(0.8f, b.py, 0f)
    }
}
