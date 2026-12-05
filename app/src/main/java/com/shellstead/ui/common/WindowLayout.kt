package com.shellstead.ui.common

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.dp

/**
 * Decisions about how the app lays itself out for the current window. Kept free of Compose so they can be
 * tested: all sizes are in dp, and rotation, tablets, foldables and split-screen all just change the numbers.
 */
object WindowLayout {
    /** From this width up the screen is tablet-like. */
    const val WIDE_DP = 600

    /** Below this height in landscape, vertical space is scarce (a phone on its side). */
    const val SHORT_DP = 480

    /** Forms and lists stop growing here; wider screens get margins instead of stretched fields. */
    const val CONTENT_MAX_DP = 720

    fun isLandscape(widthDp: Int, heightDp: Int) = widthDp > heightDp

    /** Short landscape: a phone on its side, where every row of chrome costs terminal lines. */
    fun isShortLandscape(widthDp: Int, heightDp: Int) = isLandscape(widthDp, heightDp) && heightDp < SHORT_DP

    /** A side rail instead of a bottom bar on wide screens, and when the bottom bar would eat a short screen. */
    fun useNavigationRail(widthDp: Int, heightDp: Int) = widthDp >= WIDE_DP || isShortLandscape(widthDp, heightDp)

    /** The widest a form or list should be, never more than the screen itself. */
    fun contentMaxWidthDp(widthDp: Int): Int = if (widthDp >= WIDE_DP) minOf(widthDp, CONTENT_MAX_DP) else widthDp

    /** Height of an extra-key button; smaller on a short screen so the terminal keeps its lines. */
    fun keyHeightDp(widthDp: Int, heightDp: Int) = if (isShortLandscape(widthDp, heightDp)) 32 else 40

    fun keyRowPaddingDp(widthDp: Int, heightDp: Int) = if (isShortLandscape(widthDp, heightDp)) 2 else 6
}

/** Centres a screen's content and stops it stretching on wide windows. Apply after the scaffold padding. */
@Composable
fun Modifier.centeredMaxWidth(): Modifier {
    val width = LocalConfiguration.current.screenWidthDp
    return this
        .wrapContentWidth(Alignment.CenterHorizontally)
        .widthIn(max = WindowLayout.contentMaxWidthDp(width).dp)
        .fillMaxWidth()
}
