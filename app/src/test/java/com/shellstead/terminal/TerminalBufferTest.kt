package com.shellstead.terminal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class TerminalBufferTest {

    private lateinit var buffer: TerminalBuffer

    @Before
    fun setUp() {
        buffer = TerminalBuffer(width = 10, height = 4, scrollbackSize = 100)
    }

    private fun writeString(s: String) {
        for (c in s) buffer.writeChar(c)
    }

    @Test
    fun `initial screen is empty and cursor at origin`() {
        assertEquals(0, buffer.cursorX)
        assertEquals(0, buffer.cursorY)
        for (row in 0 until buffer.height) {
            assertEquals(" ".repeat(10), buffer.getLineText(row))
        }
    }

    @Test
    fun `writeChar writes text at cursor and advances`() {
        writeString("abc")
        assertEquals("abc       ", buffer.getLineText(0))
        assertEquals(3, buffer.cursorX)
    }

    @Test
    fun `writeChar wraps to next line when line is full`() {
        writeString("0123456789X") // 10 chars fill row 0, X wraps to row 1
        assertEquals("0123456789", buffer.getLineText(0))
        assertEquals("X         ", buffer.getLineText(1))
        assertEquals(1, buffer.cursorX)
        assertEquals(1, buffer.cursorY)
    }

    @Test
    fun `scroll moves top line to scrollback and blanks bottom`() {
        writeString("first")
        repeat(4) { buffer.writeChar('\n') } // fill rows then trigger scroll
        buffer.scroll()
        assertEquals(1, buffer.scrollbackBuffer.size)
        assertEquals(
            "first",
            buffer.scrollbackBuffer[0].joinToString("") { it.char.toString() }.trimEnd()
        )
        assertEquals("          ", buffer.getLineText(buffer.height - 1))
    }

    @Test
    fun `scrollback respects scrollbackSize limit`() {
        val small = TerminalBuffer(width = 5, height = 2, scrollbackSize = 3)
        repeat(10) { small.scroll() }
        assertEquals(3, small.scrollbackBuffer.size)
    }

    @Test
    fun `setCursor clamps out-of-bounds positions`() {
        buffer.setCursor(50, 50)
        assertEquals(9, buffer.cursorX)
        assertEquals(3, buffer.cursorY)
        buffer.setCursor(-5, -5)
        assertEquals(0, buffer.cursorX)
        assertEquals(0, buffer.cursorY)
    }

    @Test
    fun `moveCursor is relative and clamped`() {
        buffer.setCursor(5, 2)
        buffer.moveCursor(-2, 1)
        assertEquals(3, buffer.cursorX)
        assertEquals(3, buffer.cursorY)
        buffer.moveCursor(-100, -100)
        assertEquals(0, buffer.cursorX)
        assertEquals(0, buffer.cursorY)
    }

    @Test
    fun `eraseLineFromCursor clears rest of line only`() {
        writeString("hello world")
        buffer.setCursor(5, 0)
        buffer.eraseLineFromCursor()
        assertEquals("hello     ", buffer.getLineText(0))
    }

    @Test
    fun `eraseLineToCursor clears start of line up to and including cursor`() {
        writeString("hello world")
        buffer.setCursor(4, 0)
        buffer.eraseLineToCursor()
        // 'hello world' is 11 chars in a 10-wide buffer; 'd' wrapped to row 1
        assertEquals("worl", buffer.getLineText(0).trim())
    }

    @Test
    fun `eraseLine clears whole line`() {
        writeString("hello")
        buffer.eraseLine()
        assertEquals("          ", buffer.getLineText(0))
    }

    @Test
    fun `eraseDisplay clears all rows with current background`() {
        writeString("hello")
        buffer.setCursor(0, 3)
        buffer.eraseDisplay()
        for (row in 0 until buffer.height) {
            assertEquals("          ", buffer.getLineText(row))
        }
    }

    @Test
    fun `insertLines pushes lines down and drops bottom line`() {
        writeString("r0")
        buffer.setCursor(0, 1); writeString("r1")
        buffer.setCursor(0, 2); writeString("r2")
        buffer.setCursor(0, 1)
        buffer.insertLines(1)
        assertEquals("r0        ", buffer.getLineText(0))
        assertEquals("          ", buffer.getLineText(1))
        assertEquals("r1        ", buffer.getLineText(2))
        assertEquals(4, buffer.height) // height preserved
    }

    @Test
    fun `deleteLines removes line at cursor and adds blank at bottom`() {
        writeString("r0")
        buffer.setCursor(0, 1); writeString("r1")
        buffer.setCursor(0, 2); writeString("r2")
        buffer.setCursor(0, 1)
        buffer.deleteLines(1)
        assertEquals("r0        ", buffer.getLineText(0))
        assertEquals("r2        ", buffer.getLineText(1))
        assertEquals("          ", buffer.getLineText(2))
    }

    @Test
    fun `tabForward moves to next multiple of 8`() {
        assertEquals(8, buffer.tabForward().let { buffer.cursorX })
        buffer.tabForward()
        // width is 10, so clamp to 9
        assertEquals(9, buffer.cursorX)
    }

    @Test
    fun `custom tab stop is honored by tabForward`() {
        buffer.setCursor(4, 0)
        buffer.setTabStop()
        buffer.setCursor(0, 0)
        buffer.tabForward()
        assertEquals(4, buffer.cursorX)
    }

    @Test
    fun `tabBackward moves to previous stop`() {
        buffer.setCursor(9, 0)
        buffer.tabBackward()
        assertEquals(8, buffer.cursorX)
    }

    @Test
    fun `setSgr applies text attributes to written chars`() {
        buffer.setSgr(listOf(1, 4, 31, 44))
        writeString("A")
        val cell = buffer.getCell(0, 0)!!
        assertEquals('A', cell.char)
        assertTrue(cell.bold)
        assertTrue(cell.underline)
        assertEquals(1, cell.foregroundColor)
        assertEquals(4, cell.backgroundColor)
    }

    @Test
    fun `setSgr reset returns to defaults`() {
        buffer.setSgr(listOf(1, 4, 31))
        buffer.setSgr(listOf(0))
        writeString("B")
        val cell = buffer.getCell(0, 0)!!
        assertFalse(cell.bold)
        assertFalse(cell.underline)
        assertEquals(7, cell.foregroundColor)
        assertEquals(0, cell.backgroundColor)
    }

    @Test
    fun `setSgr 256-color extended foreground`() {
        buffer.setSgr(listOf(38, 5, 196))
        writeString("C")
        assertEquals(256 + 196, buffer.getCell(0, 0)!!.foregroundColor)
    }

    @Test
    fun `setSgr truecolor foreground packs RGB`() {
        // 38;2;R;G;B -> 512 + R*36 + G*6 + B
        buffer.setSgr(listOf(38, 2, 10, 20, 30))
        writeString("D")
        assertEquals(512 + 10 * 36 + 20 * 6 + 30, buffer.getCell(0, 0)!!.foregroundColor)
    }

    @Test
    fun `setSgr empty params is a no-op reset`() {
        buffer.setSgr(listOf(1))
        buffer.setSgr(emptyList())
        writeString("E")
        val cell = buffer.getCell(0, 0)!!
        // reset (0) not applied because empty list; bold stays
        assertTrue(cell.bold)
    }

    @Test
    fun `getCell returns null when out of bounds`() {
        assertNull(buffer.getCell(100, 100))
        assertNull(buffer.getCell(0, 999))
    }

    @Test
    fun `resize preserves content and clamps cursor`() {
        writeString("data")
        buffer.resize(8, 3)
        assertEquals(8, buffer.width)
        assertEquals(3, buffer.height)
        assertEquals("data    ", buffer.getLineText(0))
        assertEquals(3, buffer.mainScreen.size)
    }

    @Test
    fun `resize to same size is a no-op`() {
        writeString("keep")
        buffer.resize(10, 4)
        assertEquals("keep      ", buffer.getLineText(0))
    }

    @Test
    fun `reset restores initial state`() {
        writeString("junk")
        buffer.setCursor(5, 3)
        buffer.scroll()
        buffer.reset()
        assertEquals(0, buffer.cursorX)
        assertEquals(0, buffer.cursorY)
        assertEquals(0, buffer.scrollbackBuffer.size)
        assertEquals("          ", buffer.getLineText(0))
    }

    @Test
    fun `getScreen returns full screen grid without scrollback`() {
        writeString("hi")
        val screen = buffer.getScreen()
        assertEquals(4, screen.size)
        assertEquals(10, screen[0].size)
        assertEquals('h', screen[0][0].char)
        assertEquals('i', screen[0][1].char)
    }

    @Test
    fun `getScreen shows scrollback when scrolled up`() {
        writeString("line0")
        repeat(4) { buffer.writeChar('\n') }
        buffer.scroll() // "line0" now in scrollback
        buffer.scrollOffset = 1
        val screen = buffer.getScreen()
        // First visible row should be the oldest scrollback line ("line0")
        assertTrue(screen.first().joinToString("") { it.char.toString() }.trimEnd().startsWith("line0"))
        assertEquals(4, screen.size) // still screen-height worth of rows
    }

    @Test
    fun `scrollRegion scrolls only within region`() {
        writeString("r0")
        buffer.setCursor(0, 1); writeString("r1")
        buffer.setCursor(0, 2); writeString("r2")
        buffer.scrollRegionTop = 1
        buffer.scrollRegionBottom = 2
        buffer.scrollRegion()
        assertEquals("r0        ", buffer.getLineText(0))  // outside region: untouched
        assertEquals("r2        ", buffer.getLineText(1))  // r1 scrolled away
        assertEquals("          ", buffer.getLineText(2))  // blank inserted at region bottom
    }

    @Test
    fun `writeChar with reverse video records attribute`() {
        buffer.setSgr(listOf(7))
        writeString("R")
        assertTrue(buffer.getCell(0, 0)!!.reverse)
    }

    @Test
    fun `writeChar with invisible attribute records it`() {
        buffer.setSgr(listOf(8))
        writeString("I")
        assertTrue(buffer.getCell(0, 0)!!.invisible)
    }
}
