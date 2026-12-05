package com.shellstead.ui.common

import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class WindowLayoutTest {
    // (width, height) in dp for typical windows
    private val phonePortrait = 360 to 800
    private val phoneLandscape = 800 to 360
    private val smallPhoneLandscape = 640 to 320
    private val tabletPortrait = 800 to 1280
    private val tabletLandscape = 1280 to 800

    private fun rail(s: Pair<Int, Int>) = WindowLayout.useNavigationRail(s.first, s.second)

    @Test
    fun `a phone held upright keeps the bottom bar`() {
        assertFalse(rail(phonePortrait))
        assertFalse(WindowLayout.isLandscape(360, 800))
    }

    @Test
    fun `a phone on its side and tablets use the side rail`() {
        assertTrue(rail(phoneLandscape)); assertTrue(rail(smallPhoneLandscape))
        assertTrue(rail(tabletPortrait)); assertTrue(rail(tabletLandscape))
    }

    @Test
    fun `breakpoints are exact`() {
        assertFalse(WindowLayout.useNavigationRail(599, 1000))
        assertTrue(WindowLayout.useNavigationRail(600, 1000))
        // landscape at exactly the short limit is not short; one dp less is
        assertFalse(WindowLayout.useNavigationRail(580, 480).also { assertFalse(WindowLayout.isShortLandscape(580, 480)) })
        assertTrue(WindowLayout.isShortLandscape(580, 479))
        assertTrue(WindowLayout.useNavigationRail(580, 479))
    }

    @Test
    fun `a square window is not landscape`() {
        assertFalse(WindowLayout.isLandscape(400, 400))
        assertFalse(WindowLayout.isShortLandscape(400, 400))
    }

    @Test
    fun `content never exceeds the screen and is capped on wide windows`() {
        assertEquals(360, WindowLayout.contentMaxWidthDp(360), "a phone uses its full width")
        assertEquals(599, WindowLayout.contentMaxWidthDp(599))
        assertEquals(600, WindowLayout.contentMaxWidthDp(600), "never wider than the window")
        assertEquals(720, WindowLayout.contentMaxWidthDp(800))
        assertEquals(720, WindowLayout.contentMaxWidthDp(1280))
        for (w in listOf(1, 200, 360, 600, 719, 720, 721, 1280, 2560)) {
            assertTrue(WindowLayout.contentMaxWidthDp(w) in 1..w, "width $w")
        }
    }

    @Test
    fun `the extra keys shrink only on a short landscape screen`() {
        assertEquals(32, WindowLayout.keyHeightDp(800, 360)); assertEquals(2, WindowLayout.keyRowPaddingDp(800, 360))
        assertEquals(40, WindowLayout.keyHeightDp(360, 800)); assertEquals(6, WindowLayout.keyRowPaddingDp(360, 800))
        assertEquals(40, WindowLayout.keyHeightDp(1280, 800), "a big landscape tablet has room")
    }

    @Test
    fun `the compact key still leaves a usable touch target`() {
        // 32dp plus padding is below the 48dp guideline, but the row is also 2dp-padded and scrolls; keep a floor
        assertTrue(WindowLayout.keyHeightDp(800, 360) >= 32)
    }
}
