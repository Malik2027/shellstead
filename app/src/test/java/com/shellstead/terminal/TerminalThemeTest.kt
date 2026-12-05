package com.shellstead.terminal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class TerminalThemeTest {

    @Test
    fun `every theme is complete and uniquely identified`() {
        val themes = TerminalThemes.all
        assertEquals(themes.size, themes.map { it.id }.toSet().size)
        assertEquals(themes.size, themes.map { it.name }.toSet().size)
        themes.forEach { assertEquals("${it.id} needs 16 colours", 16, it.ansi.size) }
        assertTrue(themes.any { it.id == TerminalThemes.DEFAULT.id })
    }

    @Test
    fun `default text colour is the theme foreground`() {
        // the buffer uses ANSI colour 7 for text that has no colour set
        TerminalThemes.all.forEach { assertEquals(it.id, it.foreground, it.ansi[7]) }
    }

    @Test
    fun `body text meets WCAG AA contrast in every theme`() {
        // 4.5:1 is the AA requirement for normal text. Solarized Dark's official palette sits just above it.
        TerminalThemes.all.forEach {
            val ratio = TerminalThemes.contrast(it.foreground, it.background)
            assertTrue("${it.name}: text contrast $ratio", ratio >= 4.5)
        }
    }

    @Test
    fun `coloured output stays readable against the background`() {
        TerminalThemes.all.forEach { t ->
            // red, green, yellow, blue, magenta, cyan in both normal and bright rows
            for (i in listOf(1, 2, 3, 4, 5, 6, 9, 10, 11, 12, 13, 14)) {
                val ratio = TerminalThemes.contrast(t.ansi[i], t.background)
                assertTrue("${t.name}: ansi[$i] contrast $ratio", ratio >= 3.0)
            }
        }
    }

    @Test
    fun `the cursor is visible against the background`() {
        TerminalThemes.all.forEach {
            assertTrue("${it.name} cursor", TerminalThemes.contrast(it.cursor, it.background) >= 3.0)
        }
    }

    @Test
    fun `unknown or missing ids fall back to the default`() {
        assertSame(TerminalThemes.DEFAULT, TerminalThemes.byId(null))
        assertSame(TerminalThemes.DEFAULT, TerminalThemes.byId("deleted-theme"))
        assertSame(TerminalThemes.DRACULA, TerminalThemes.byId("dracula"))
    }

    @Test
    fun `contrast maths matches the WCAG reference values`() {
        assertEquals(21.0, TerminalThemes.contrast(0xFF000000, 0xFFFFFFFF), 0.01)
        assertEquals(1.0, TerminalThemes.contrast(0xFF123456, 0xFF123456), 0.0001)
        assertEquals(TerminalThemes.contrast(0xFFFFFFFF, 0xFF777777), TerminalThemes.contrast(0xFF777777, 0xFFFFFFFF), 0.0001)
        assertEquals(4.48, TerminalThemes.contrast(0xFF777777, 0xFFFFFFFF), 0.02)
    }

    @Test
    fun `the high contrast theme really is the strongest`() {
        val hc = TerminalThemes.contrast(TerminalThemes.HIGH_CONTRAST.foreground, TerminalThemes.HIGH_CONTRAST.background)
        TerminalThemes.all.forEach {
            assertTrue(hc >= TerminalThemes.contrast(it.foreground, it.background) - 0.001)
        }
    }
}
