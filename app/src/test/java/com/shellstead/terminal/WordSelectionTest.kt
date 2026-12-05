package com.shellstead.terminal

import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WordSelectionTest {
    private fun row(text: String, width: Int = text.length + 4): List<TerminalCell> =
        (0 until width).map { i -> TerminalCell(char = if (i < text.length) text[i] else ' ') }

    private fun word(text: String, col: Int): String? {
        val r = row(text)
        return WordFinder.wordAt(r, col)?.let { WordFinder.textOf(r, it) }
    }

    @Test
    fun `a plain word is found from any of its characters`() {
        for (c in 4..8) assertEquals("hello", word("say hello world", c), "col $c")
        assertEquals("say", word("say hello world", 0))
        assertEquals("world", word("say hello world", 14))
    }

    @Test
    fun `paths urls hosts and emails stay whole`() {
        assertEquals("/var/log/syslog", word("tail /var/log/syslog now", 10))
        assertEquals("https://example.com/a?b=1&c=2", word("open https://example.com/a?b=1&c=2 ok", 12))
        assertEquals("user@host.example.com", word("mail user@host.example.com please", 8))
        assertEquals("--flag=value", word("run --flag=value now", 6))
        assertEquals("~/notes_2024-01.txt", word("cat ~/notes_2024-01.txt", 6))
    }

    @Test
    fun `quotes brackets and shell punctuation end a word`() {
        assertEquals("name", word("echo \"name\" end", 7))
        assertEquals("foo", word("(foo)", 2))
        assertEquals("a", word("a|b", 0)); assertEquals("b", word("a|b", 2))
        assertEquals("x", word("[x]", 1)); assertEquals("cmd", word("`cmd`", 2))
        assertEquals("one", word("one;two", 1)); assertEquals("two", word("one;two", 5))
    }

    @Test
    fun `sentence punctuation at the end is not part of the word`() {
        assertEquals("/var/log/syslog", word("see /var/log/syslog.", 6))
        assertEquals("done", word("it is done!", 8))
        assertEquals("host:22", word("ssh host:22,", 6).also { }, "inner colon kept, trailing comma dropped")
    }

    @Test
    fun `touching the trailing punctuation itself still selects the word`() {
        assertEquals("syslog.", word("see syslog.", 10), "the touched cell is never dropped")
    }

    @Test
    fun `blank cells separators and pure punctuation select nothing`() {
        assertNull(word("a   b", 2))
        assertNull(word("a (b) c", 2))
        assertNull(word("x ... y", 3))
        assertNull(word("hi", 2), "past the text is blank")
        assertNull(WordFinder.wordAt(row("hi"), -1))
        assertNull(WordFinder.wordAt(row("hi"), 99))
        assertNull(WordFinder.wordAt(emptyList(), 0))
    }

    @Test
    fun `empty cells count as spaces`() {
        val r = listOf('a', '\u0000', 'b').map { TerminalCell(char = it) }
        assertEquals(0..0, WordFinder.wordAt(r, 0))
        assertNull(WordFinder.wordAt(r, 1))
        assertEquals(2..2, WordFinder.wordAt(r, 2))
    }

    @Test
    fun `unicode letters count as word characters`() {
        assertEquals("café", word("x café y", 4))
        assertEquals("中文", word("a 中文 b", 3))
    }

    @Test
    fun `select returns the row, columns and text together`() {
        val r = row("go build ./...")
        val sel = WordFinder.select(r, 7, 4)!!
        assertEquals(7, sel.row); assertEquals(3..7, sel.columns); assertEquals("build", sel.text)
        assertNull(WordFinder.select(r, 7, 2))
    }

    // ------------------------------------------------------------- double tap
    @Test
    fun `two quick taps close together are a double tap`() {
        val d = DoubleTapDetector()
        assertFalse(d.onTap(1000, 100f, 100f))
        assertTrue(d.onTap(1200, 110f, 95f))
    }

    @Test
    fun `slow or far apart taps are not`() {
        val d = DoubleTapDetector()
        d.onTap(1000, 100f, 100f)
        assertFalse(d.onTap(1400, 100f, 100f), "too slow")
        d.reset()
        d.onTap(1000, 100f, 100f)
        assertFalse(d.onTap(1100, 400f, 100f), "too far")
    }

    @Test
    fun `the interval is inclusive and a third tap starts over`() {
        val d = DoubleTapDetector()
        d.onTap(0, 0f, 0f)
        assertTrue(d.onTap(300, 0f, 0f))
        assertFalse(d.onTap(350, 0f, 0f), "the third tap is a fresh first tap")
        assertTrue(d.onTap(500, 0f, 0f), "and a fourth makes a new pair")
    }

    @Test
    fun `a clock going backwards never counts`() {
        val d = DoubleTapDetector()
        d.onTap(5000, 0f, 0f)
        assertFalse(d.onTap(4000, 0f, 0f))
    }
}
