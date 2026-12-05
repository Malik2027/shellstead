package com.shellstead.terminal

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull

class TerminalInputTest {

    private fun row(text: String, width: Int = 12) =
        text.padEnd(width).map { TerminalCell(char = it) }

    @Test
    fun `ctrl maps letters to control codes`() {
        assertEquals(3, TerminalInput.ctrl('c')) // Ctrl+C
        assertEquals(3, TerminalInput.ctrl('C'))
        assertEquals(4, TerminalInput.ctrl('d'))
        assertEquals(26, TerminalInput.ctrl('z'))
        assertEquals(1, TerminalInput.ctrl('a'))
    }

    @Test
    fun `ctrl maps punctuation and rejects unmapped characters`() {
        assertEquals(27, TerminalInput.ctrl('['))
        assertEquals(28, TerminalInput.ctrl('\\'))
        assertEquals(0, TerminalInput.ctrl('@'))
        assertEquals(127, TerminalInput.ctrl('?'))
        assertNull(TerminalInput.ctrl('1'))
        assertNull(TerminalInput.ctrl('é'))
    }

    @Test
    fun `paste converts newlines to carriage returns`() {
        assertContentEquals("ls\rpwd\r".toByteArray(), TerminalInput.pasteBytes("ls\npwd\n"))
        assertContentEquals("a\rb".toByteArray(), TerminalInput.pasteBytes("a\r\nb"))
    }

    @Test
    fun `paste strips escape sequences and control characters`() {
        val hostile = "echo hi\u001b[2J\u0007\u0000\u007f done"
        assertEquals("echo hi[2J done", String(TerminalInput.pasteBytes(hostile)))
    }

    @Test
    fun `paste keeps tabs and unicode`() {
        assertEquals("a\tb ✓ сервер", String(TerminalInput.pasteBytes("a\tb ✓ сервер"), Charsets.UTF_8))
    }

    @Test
    fun `bracketed paste wraps the content`() {
        assertEquals("\u001b[200~hi\u001b[201~", String(TerminalInput.pasteBytes("hi", bracketed = true)))
    }

    @Test
    fun `extractText joins rows and trims trailing spaces and blank lines`() {
        val screen = listOf(row("user@host:~$"), row("hello"), row(""), row(""))
        assertEquals("user@host:~$\nhello", TerminalInput.extractText(screen, 0..3))
        assertEquals("hello", TerminalInput.extractText(screen, 1..1))
    }

    @Test
    fun `extractText handles NUL cells, ranges out of bounds and empty screens`() {
        val screen = listOf(listOf(TerminalCell(char = 'a'), TerminalCell(char = 0.toChar()), TerminalCell(char = 'b')))
        assertEquals("a b", TerminalInput.extractText(screen, 0..0))
        assertEquals("a b", TerminalInput.extractText(screen, -5..99))
        assertEquals("", TerminalInput.extractText(emptyList(), 0..3))
        assertEquals("", TerminalInput.extractText(screen, 3..1))
    }

    @Test
    fun `font size is clamped to a readable range`() {
        assertEquals(TerminalInput.MIN_FONT_SP, TerminalInput.clampFontSp(1f))
        assertEquals(TerminalInput.MAX_FONT_SP, TerminalInput.clampFontSp(99f))
        assertEquals(15f, TerminalInput.clampFontSp(15f))
    }

    @Test
    fun `arrow sequences are CSI codes`() {
        assertContentEquals(byteArrayOf(27, '['.code.toByte(), 'A'.code.toByte()), TerminalInput.UP)
        assertContentEquals(byteArrayOf(27, '['.code.toByte(), 'D'.code.toByte()), TerminalInput.LEFT)
    }
}
