package com.kyriedevles.turtleboxgx

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HistoryTest {
    @Test fun undoThenRedo() {
        val h = History()
        h.reset(mapOf("a" to "1"), emptyMap())
        h.mark(mapOf("a" to "2"), emptyMap())
        h.mark(mapOf("a" to "2"), emptyMap())
        assertEquals("1", h.undo()!!.values["a"])
        assertFalse(h.canUndo)
        assertEquals("2", h.redo()!!.values["a"])
        assertNull(h.redo())
    }

    @Test fun aNewChangeDropsRedo() {
        val h = History()
        h.reset(mapOf("a" to "1"), emptyMap())
        h.mark(mapOf("a" to "2"), emptyMap())
        h.undo()
        h.mark(mapOf("a" to "3"), emptyMap())
        assertFalse(h.canRedo)
        assertEquals("1", h.undo()!!.values["a"])
    }

    @Test fun aReplacedFileIsAStepAndOldPicturesAreCapped() {
        val h = History(limit = 10, maxBytes = 25)
        h.reset(emptyMap(), mapOf("f" to ByteArray(10)))
        repeat(4) { h.mark(emptyMap(), mapOf("f" to ByteArray(10))) }
        var steps = 0
        while (h.undo() != null) steps++
        assertEquals(2, steps)
        assertTrue(h.canRedo)
    }
}
