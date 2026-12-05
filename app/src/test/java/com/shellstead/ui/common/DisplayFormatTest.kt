package com.shellstead.ui.common

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DisplayFormatTest {

    private val now = 1_000_000_000_000L
    private val min = 60_000L
    private val hour = 60 * min
    private val day = 24 * hour

    @Test
    fun `lastUsed buckets`() {
        assertEquals("Never connected", DisplayFormat.lastUsed(now, null))
        assertEquals("Just now", DisplayFormat.lastUsed(now, now - 30_000))
        assertEquals("5 min ago", DisplayFormat.lastUsed(now, now - 5 * min))
        assertEquals("3 h ago", DisplayFormat.lastUsed(now, now - 3 * hour))
        assertEquals("2 d ago", DisplayFormat.lastUsed(now, now - 2 * day))
        assertEquals("2 w ago", DisplayFormat.lastUsed(now, now - 15 * day))
        assertEquals("3 mo ago", DisplayFormat.lastUsed(now, now - 95 * day))
    }

    @Test
    fun `lastUsed never goes negative for a clock in the future`() {
        assertEquals("Just now", DisplayFormat.lastUsed(now, now + 5 * hour))
    }

    @Test
    fun `initial picks the first letter or digit`() {
        assertEquals("P", DisplayFormat.initial("prod-web"))
        assertEquals("D", DisplayFormat.initial("  -dev box"))
        assertEquals("3", DisplayFormat.initial("3rd server"))
        assertEquals("#", DisplayFormat.initial(""))
        assertEquals("#", DisplayFormat.initial("---"))
    }

    @Test
    fun `colorIndex is stable, in range and case-insensitive`() {
        val a = DisplayFormat.colorIndex("Prod", 6)
        assertEquals(a, DisplayFormat.colorIndex("prod ", 6))
        for (n in listOf("", "a", "server-1", "ünïcode", "x".repeat(500))) {
            assertTrue(DisplayFormat.colorIndex(n, 6) in 0..5)
        }
        assertFailsWith<IllegalArgumentException> { DisplayFormat.colorIndex("x", 0) }
    }

    @Test
    fun `search matches name host or user case-insensitively`() {
        assertTrue(DisplayFormat.matches("", "a", "b", "c"))
        assertTrue(DisplayFormat.matches("PROD", "prod-web", "10.0.0.1", "root"))
        assertTrue(DisplayFormat.matches("10.0", "prod-web", "10.0.0.1", "root"))
        assertTrue(DisplayFormat.matches("roo", "prod-web", "10.0.0.1", "root"))
        assertFalse(DisplayFormat.matches("staging", "prod-web", "10.0.0.1", "root"))
    }
}
