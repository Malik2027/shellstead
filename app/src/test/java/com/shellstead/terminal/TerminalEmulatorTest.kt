package com.shellstead.terminal

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class TerminalEmulatorTest {

    private lateinit var emulator: TerminalEmulator

    @Before
    fun setUp() {
        emulator = TerminalEmulator(width = 20, height = 5)
    }

    private fun process(s: String) = emulator.processBytes(s.toByteArray(Charsets.ISO_8859_1))

    private fun line(row: Int) = emulator.buffer.getLineText(row)

    @Test
    fun `plain text is written at cursor`() {
        process("hello")
        assertEquals("hello               ", line(0))
        assertEquals(5, emulator.buffer.cursorX)
    }

    @Test
    fun `CRLF moves cursor to start of next line`() {
        process("abc\r\ndef")
        assertEquals("abc                 ", line(0))
        assertEquals("def                 ", line(1))
    }

    @Test
    fun `backspace moves cursor left without erasing`() {
        process("abc\b\bX")
        // After "abc" cursor is at col 3; two BS -> col 1; X overwrites 'b'
        assertEquals("aXc", line(0).trimEnd())
        assertEquals(2, emulator.buffer.cursorX)
    }

    @Test
    fun `tab advances to next tab stop`() {
        process("\tX")
        assertEquals(8, emulator.buffer.cursorX - 1)
        assertEquals('X', emulator.buffer.getCell(0, 8)!!.char)
    }

    @Test
    fun `CSI cursor movement A B C D`() {
        process("abc")               // cursor at col 3
        process("\u001b[2D")          // back 2 -> col 1
        assertEquals(1, emulator.buffer.cursorX)
        process("\u001b[1C")          // forward 1 -> col 2
        assertEquals(2, emulator.buffer.cursorX)
        process("\u001b[1A")          // up 1 (stays at row 0)
        assertEquals(0, emulator.buffer.cursorY)
        process("\u001b[2B")          // down 2 -> row 2
        assertEquals(2, emulator.buffer.cursorY)
    }

    @Test
    fun `CSI CUP sets absolute position`() {
        process("\u001b[3;5H")
        assertEquals(4, emulator.buffer.cursorX)
        assertEquals(2, emulator.buffer.cursorY)
    }

    @Test
    fun `CUP clamps out-of-range positions`() {
        process("\u001b[99;99H")
        assertEquals(19, emulator.buffer.cursorX)
        assertEquals(4, emulator.buffer.cursorY)
    }

    @Test
    fun `CSI G sets column`() {
        process("\u001b[10G")
        assertEquals(9, emulator.buffer.cursorX)
    }

    @Test
    fun `CSI J 2 erases entire display`() {
        process("old text")
        process("\u001b[1;1H") // cursor home first, like real apps do before ED2
        process("\u001b[2J")
        assertEquals("                    ", line(0))
    }

    @Test
    fun `CSI K 0 erases from cursor to end of line`() {
        process("hello world")
        process("\u001b[1;6H")       // col 5 (0-based), after "hello"
        process("\u001b[K")
        assertEquals("hello               ", line(0))
    }

    @Test
    fun `CSI K 2 erases whole line`() {
        process("hello")
        process("\u001b[2K")
        assertEquals("                    ", line(0))
    }

    @Test
    fun `SGR bold and colors are applied to cells`() {
        process("\u001b[1;31mred\u001b[0m")
        val cell = emulator.buffer.getCell(0, 0)!!
        assertEquals('r', cell.char)
        assertTrue(cell.bold)
        assertEquals(1, cell.foregroundColor)
        // After reset, subsequent text is default
        process("x")
        val after = emulator.buffer.getCell(0, 3)!!
        assertEquals('x', after.char)
        assertFalse(after.bold)
        assertEquals(7, after.foregroundColor)
    }

    @Test
    fun `SGR 256 color foreground`() {
        process("\u001b[38;5;46mg")
        assertEquals(256 + 46, emulator.buffer.getCell(0, 0)!!.foregroundColor)
    }

    @Test
    fun `SGR truecolor foreground`() {
        process("\u001b[38;2;1;2;3mT")
        assertEquals(512 + 1 * 36 + 2 * 6 + 3, emulator.buffer.getCell(0, 0)!!.foregroundColor)
    }

    @Test
    fun `SGR 40-47 sets background color`() {
        process("\u001b[44mb")
        assertEquals(4, emulator.buffer.getCell(0, 0)!!.backgroundColor)
    }

    @Test
    fun `DECSET 25 hides cursor and RESET 25 shows it`() {
        process("\u001b[?25l")
        assertFalse(emulator.buffer.cursorVisible)
        process("\u001b[?25h")
        assertTrue(emulator.buffer.cursorVisible)
    }

    @Test
    fun `DECSTBM sets scroll region and homes cursor`() {
        process("\u001b[2;4r")
        assertEquals(1, emulator.buffer.scrollRegionTop)
        assertEquals(3, emulator.buffer.scrollRegionBottom)
        assertEquals(0, emulator.buffer.cursorX)
        assertEquals(0, emulator.buffer.cursorY)
    }

    @Test
    fun `OSC sequences are consumed without affecting screen`() {
        process("\u001b]0;window title\u0007hello")
        assertEquals("hello               ", line(0))
    }

    @Test
    fun `OSC terminated by ST is consumed`() {
        process("\u001b]2;title\u001b\\ok")
        assertEquals("ok                  ", line(0))
    }

    @Test
    fun `RIS escape c resets the emulator`() {
        process("junk\u001b[1;31m")
        process("\u001bctest")
        assertEquals("test                ", line(0))
        assertEquals(7, emulator.buffer.getCell(0, 0)!!.foregroundColor)
    }

    @Test
    fun `DECSC DECRC saves and restores cursor`() {
        process("ab\u001b7cd\u001b8X")
        // after restore, X overwrites 'c'
        assertEquals("abXd                ", line(0))
    }

    @Test
    fun `IND D moves down and scrolls at region bottom`() {
        process("\u001b[5;1Hbottom")  // row 4 (last)
        process("\u001bD")           // IND at bottom -> scroll
        assertEquals(4, emulator.buffer.cursorY)
        assertEquals(1, emulator.buffer.scrollbackBuffer.size)
    }

    @Test
    fun `RI M moves up and inserts line at region top`() {
        process("row0")
        process("\u001bM")           // reverse index at row 0
        // A blank line was inserted at top, pushing "row0" down
        assertEquals("                    ", line(0))
        assertEquals("row0                ", line(1))
    }

    @Test
    fun `NEL E moves to next line start`() {
        process("abc\u001bEx")
        assertEquals("x", line(1).trim())
        assertEquals(1, emulator.buffer.cursorX)
    }

    @Test
    fun `split escape sequence across byte chunks still parses`() {
        emulator.processBytes("\u001b".toByteArray())
        emulator.processBytes("[1;31m".toByteArray())
        emulator.processBytes("Z".toByteArray())
        assertEquals('Z', emulator.buffer.getCell(0, 0)!!.char)
        assertEquals(1, emulator.buffer.getCell(0, 0)!!.foregroundColor)
    }

    @Test
    fun `state flow is updated after processing`() = runTest {
        val before = emulator.state.first()
        assertEquals(0, before.cursorX)
        process("hi")
        val after = emulator.state.first()
        assertEquals(2, after.cursorX)
        assertTrue(after.needsRedraw)
    }

    @Test
    fun `resize forwards to buffer`() {
        emulator.resize(30, 10)
        assertEquals(30, emulator.buffer.width)
        assertEquals(10, emulator.buffer.height)
    }

    @Test
    fun `reset clears parser state and screen`() {
        process("\u001b[1;31mhalf-escape")  // leaves attributes set
        emulator.reset()
        assertEquals(0, emulator.buffer.cursorX)
        process("a")
        assertEquals(7, emulator.buffer.getCell(0, 0)!!.foregroundColor)
    }

    @Test
    fun `ICH inserts blank characters at cursor`() {
        process("abcdef")
        process("\u001b[1;3H")     // col 2
        process("\u001b[2@")       // insert 2 blanks
        assertEquals("ab  cdef", line(0).trimEnd())
    }

    @Test
    fun `DCH deletes characters at cursor`() {
        process("abcdef")
        process("\u001b[1;3H")     // col 2
        process("\u001b[2P")       // delete 2 chars
        assertEquals("abef                ", line(0))
    }

    @Test
    fun `ECH erases characters at cursor`() {
        process("abcdef")
        process("\u001b[1;2H")
        process("\u001b[3X")
        assertEquals("a   ef", line(0).trimEnd())
    }

    @Test
    fun `IL inserts lines at cursor`() {
        process("r0")
        process("\u001b[2;1Hr1")
        process("\u001b[2;1H")     // cursor to row 1
        process("\u001b[1L")       // insert 1 line
        assertEquals("r0                   ".take(20), line(0))
        assertEquals("                    ", line(1))
        assertEquals("r1                  ", line(2))
    }

    @Test
    fun `DL deletes lines at cursor`() {
        process("r0")
        process("\u001b[2;1Hr1")
        process("\u001b[3;1Hr2")
        process("\u001b[2;1H")     // row 1
        process("\u001b[1M")       // delete line 1
        assertEquals("r0                  ", line(0))
        assertEquals("r2                  ", line(1))
    }

    @Test
    fun `unterminated CSI swallows only its own bytes`() {
        process("abc\u001b[12")
        assertEquals("abc                 ", line(0))
    }

    @Test
    fun `unknown CSI final byte is ignored gracefully`() {
        process("abc\u001b[9Zdef")
        assertEquals("abcdef              ", line(0))
    }

    @Test
    fun `character set designators are consumed`() {
        process("a\u001b(Bb")
        assertEquals("ab                  ", line(0))
    }

    @Test
    fun `full boot sequence style output renders prompt`() {
        // Simulated: login banner + prompt with colors (banner wraps at col 20)
        process("Welcome to Ubuntu 22.04 LTS\r\n")
        process("\u001b[01;32muser@host\u001b[00m:\u001b[01;34m~\u001b[00m$ ")
        assertEquals("Welcome to Ubuntu 22", line(0))
        assertEquals(".04 LTS", line(1).trimEnd())
        assertTrue(line(2).contains("user@host"))
        assertTrue(line(2).contains("$"))
        val userCell = emulator.buffer.getCell(2, 0)!!
        assertTrue(userCell.bold)
        assertEquals(2, userCell.foregroundColor) // green
    }
}
