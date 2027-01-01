package com.kyriedevles.turtleboxgx

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DeckTest {
    private fun deck() = Deck(
        "Test\tdeck",
        mutableListOf(
            DeckEntry(1, "A", Deck.MAIN, "Monster", 3, "a.png"),
            DeckEntry(2, "B", Deck.MAIN, "Spell", 4, "b.png", source = "Picture"),
            DeckEntry(3, "X", Deck.EXTRA, "Monster", 2, "x.png", "x2.png"),
            DeckEntry(4, "S", Deck.SIDE, "Trap", 1, "s.png"),
        ),
    )

    @Test fun savesAndReads() {
        val d = Deck.read(deck().write())
        assertEquals("Test deck", d.name)
        assertEquals(deck().entries, d.entries)
        assertEquals(7, d.total(Deck.MAIN))
        assertEquals(5, d.nextId())
    }

    @Test fun startsWithoutSideAndDraws() {
        val g = Duel(deck(), kotlin.random.Random(1))
        assertEquals(7, g.inZone(Duel.DECK).size)
        assertEquals(2, g.inZone(Duel.EXTRA).size)
        val c = g.draw()!!
        assertEquals(Duel.HAND, c.zone)
        assertEquals(6, g.inZone(Duel.DECK).size)
    }

    @Test fun pilesResetAndTokensVanish() {
        val g = Duel(deck(), kotlin.random.Random(1))
        val c = g.draw()!!
        g.move(c.uid, "m1")
        c.def = true
        c.counters = 2
        g.move(c.uid, Duel.GY)
        assertEquals(false, c.def)
        assertEquals(0, c.counters)
        assertTrue(g.token())
        val t = g.top("m1")!!
        g.move(t.uid, Duel.GY)
        assertNull(g.card(t.uid))
        repeat(5) { assertTrue(g.token()) }
        assertEquals(false, g.token())
    }

    @Test fun canGoToTheBottom() {
        val g = Duel(deck(), kotlin.random.Random(1))
        val c = g.draw()!!
        g.move(c.uid, Duel.DECK, bottom = true)
        assertEquals(c.uid, g.inZone(Duel.DECK).first().uid)
    }
}
