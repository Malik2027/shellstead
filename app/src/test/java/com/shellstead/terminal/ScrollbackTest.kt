package com.shellstead.terminal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ScrollbackTest {

    private fun row(text: String) = text.map { TerminalCell(char = it) }

    // ---------------------------------------------------------------- search

    @Test
    fun `search finds rows case-insensitively, oldest first`() {
        val rows = listOf(row("Error: disk full"), row("ok"), row("another ERROR here"), row("fine"))
        assertEquals(listOf(0, 2), ScrollbackSearch.find(rows, "error"))
        assertEquals(listOf(1), ScrollbackSearch.find(rows, "OK"))
    }

    @Test
    fun `blank and missing queries match nothing`() {
        val rows = listOf(row("abc"), row(""))
        assertEquals(emptyList<Int>(), ScrollbackSearch.find(rows, ""))
        assertEquals(emptyList<Int>(), ScrollbackSearch.find(rows, "   "))
        assertEquals(emptyList<Int>(), ScrollbackSearch.find(rows, "zzz"))
        assertEquals(emptyList<Int>(), ScrollbackSearch.find(emptyList(), "a"))
    }

    @Test
    fun `search treats the query as plain text, not a pattern`() {
        val rows = listOf(row("a.b"), row("axb"), row("(x)"))
        assertEquals(listOf(0), ScrollbackSearch.find(rows, "a.b"))
        assertEquals(listOf(2), ScrollbackSearch.find(rows, "(x)"))
        assertEquals(emptyList<Int>(), ScrollbackSearch.find(rows, ".*"))
    }

    @Test
    fun `padding spaces and null cells do not create or hide matches`() {
        val withNulls = listOf(TerminalCell(char = 'h'), TerminalCell(char = 0.toChar()), TerminalCell(char = 'i'))
        assertEquals("h i", ScrollbackSearch.rowText(withNulls))
        assertEquals("hi", ScrollbackSearch.rowText(row("hi      ")))
        assertEquals(listOf(0), ScrollbackSearch.find(listOf(withNulls), "h i"))
    }

    @Test
    fun `an enormous query is truncated rather than rejected or slow`() {
        val rows = listOf(row("x".repeat(50)))
        assertEquals(emptyList<Int>(), ScrollbackSearch.find(rows, "x".repeat(ScrollbackSearch.MAX_QUERY + 500) + "y"))
    }

    @Test
    fun `stepping wraps around in both directions`() {
        assertEquals(1, ScrollbackSearch.step(0, 3, forward = true))
        assertEquals(0, ScrollbackSearch.step(2, 3, forward = true))
        assertEquals(2, ScrollbackSearch.step(0, 3, forward = false))
        assertEquals(1, ScrollbackSearch.step(2, 3, forward = false))
        assertEquals(0, ScrollbackSearch.step(-1, 3, forward = true))
        assertEquals(2, ScrollbackSearch.step(-1, 3, forward = false))
        assertEquals(-1, ScrollbackSearch.step(0, 0, forward = true))
        assertEquals(0, ScrollbackSearch.step(0, 1, forward = true))
    }

    // ---------------------------------------------------------------- history snapshot

    /** Writes [text] padded to a full row, so the cursor wraps to the next row by itself. */
    private fun TerminalBuffer.line(text: String) {
        for (c in text.padEnd(width)) writeChar(c)
    }

    @Test
    fun `full content is history followed by the live screen`() {
        val buffer = TerminalBuffer(width = 10, height = 3, scrollbackSize = 100)
        for (i in 1..6) buffer.line("line$i")

        val snapshot = buffer.getFullContent()
        assertEquals(buffer.scrollbackBuffer.size, snapshot.historySize)
        assertEquals(snapshot.historySize + buffer.height, snapshot.size)
        // oldest first: the first history row is the first line written
        assertEquals("line1", ScrollbackSearch.rowText(snapshot[0]))
        // the live screen is the tail
        for (r in 0 until buffer.height) {
            assertEquals(buffer.getLineText(r).trimEnd(), ScrollbackSearch.rowText(snapshot[snapshot.historySize + r]))
        }
        // every line ever written is findable
        for (i in 1..6) assertTrue("line$i missing", ScrollbackSearch.find(snapshot, "line$i").isNotEmpty())
    }

    @Test
    fun `history rows are shared but live rows are copies that later output cannot change`() {
        val buffer = TerminalBuffer(width = 10, height = 3, scrollbackSize = 100)
        for (i in 1..5) buffer.line("old$i")
        val before = buffer.getFullContent()
        val frozenHistory = before.take(before.historySize).map { ScrollbackSearch.rowText(it) }
        val frozenLive = before.drop(before.historySize).map { ScrollbackSearch.rowText(it) }

        for (i in 1..5) buffer.line("new$i")

        assertEquals(frozenHistory, before.take(before.historySize).map { ScrollbackSearch.rowText(it) })
        assertEquals("a snapshot must not change when the buffer does", frozenLive,
            before.drop(before.historySize).map { ScrollbackSearch.rowText(it) })

        val after = buffer.getFullContent()
        assertSame("history rows are not copied", before[0], after[0])
        assertNotSame("live rows are copied", buffer.mainScreen[0], after[after.historySize])
    }

    @Test
    fun `history is capped at the scrollback size`() {
        val buffer = TerminalBuffer(width = 10, height = 2, scrollbackSize = 5)
        for (i in 1..50) buffer.line("l$i")
        val snapshot = buffer.getFullContent()
        assertEquals(5, snapshot.historySize)
        assertTrue(ScrollbackSearch.find(snapshot, "l1 ").isEmpty() && ScrollbackSearch.rowText(snapshot[0]) != "l1")
    }

    @Test
    fun `an empty terminal has no history`() {
        val snapshot = TerminalBuffer(width = 10, height = 3).getFullContent()
        assertEquals(0, snapshot.historySize)
        assertEquals(3, snapshot.size)
        assertEquals(0, ScreenSnapshot.EMPTY.size)
    }
}
