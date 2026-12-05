package com.shellstead.ui.terminal

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.shellstead.terminal.TerminalCell
import com.shellstead.ui.theme.*

/**
 * ANSI color palette mapped to Compose colors.
 */
private val ansiColors = mapOf(
    0 to AnsiBlack,
    1 to AnsiRed,
    2 to AnsiGreen,
    3 to AnsiYellow,
    4 to AnsiBlue,
    5 to AnsiMagenta,
    6 to AnsiCyan,
    7 to AnsiWhite,
    // Bright variants
    8 to AnsiBrightBlack,
    9 to AnsiBrightRed,
    10 to AnsiBrightGreen,
    11 to AnsiBrightYellow,
    12 to AnsiBrightBlue,
    13 to AnsiBrightMagenta,
    14 to AnsiBrightCyan,
    15 to AnsiBrightWhite,
    // Extended 256 colors - simplified mapping
    256 to Color(0xFF000000),
    257 to Color(0xFF800000),
    258 to Color(0xFF008000),
    259 to Color(0xFF808000),
    260 to Color(0xFF000080),
    261 to Color(0xFF800080),
    262 to Color(0xFF008080),
    263 to Color(0xFFC0C0C0),
    264 to Color(0xFF808080),
    265 to Color(0xFFFF0000),
    266 to Color(0xFF00FF00),
    267 to Color(0xFFFFFF00),
    268 to Color(0xFF0000FF),
    269 to Color(0xFFFF00FF),
    270 to Color(0xFF00FFFF),
    271 to Color(0xFFFFFFFF)
)

private fun getAnsiColor(index: Int): Color {
    return ansiColors[index] ?: AnsiWhite
}

/**
 * Terminal output renderer that displays the character grid with ANSI styling.
 */
@Composable
fun TerminalOutput(
    screen: List<List<TerminalCell>>,
    cursorX: Int,
    cursorY: Int,
    showCursor: Boolean,
    modifier: Modifier = Modifier
) {
    val density = LocalDensity.current
    val fontSize = 13.sp
    val lineHeightSp = fontSize * 1.2f
    val rowHeightDp = with(density) { lineHeightSp.toDp() }

    val verticalScrollState = rememberScrollState()
    val horizontalScrollState = rememberScrollState()

    // Auto-scroll to bottom when new content arrives
    LaunchedEffect(screen.size) {
        verticalScrollState.animateScrollTo(verticalScrollState.maxValue)
    }

    val backgroundColor = TerminalDarkBg

    val textStyle = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontSize = fontSize,
        lineHeight = lineHeightSp,
        color = AnsiWhite
    )

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(backgroundColor)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(verticalScrollState)
                .horizontalScroll(horizontalScrollState)
        ) {
            val visibleRows = screen
            for ((rowIdx, row) in visibleRows.withIndex()) {
                var currentFg = AnsiWhite
                var currentBg = backgroundColor
                var currentBold = false
                var currentUnderline = false

                val annotatedString = buildAnnotatedString {
                    for ((colIdx, cell) in row.withIndex()) {
                        // Determine effective colors
                        val fg = getAnsiColor(cell.foregroundColor)
                        val bg = if (cell.backgroundColor > 0 && cell.backgroundColor < 16) {
                            getAnsiColor(cell.backgroundColor)
                        } else if (cell.backgroundColor >= 16 && cell.backgroundColor < 256) {
                            getAnsiColor(256 + ((cell.backgroundColor - 16) % 16))
                        } else null

                        // Check if this is the cursor position
                        val isCursor = showCursor && colIdx == cursorX && rowIdx == cursorY

                        // Apply reverse video
                        val effectiveFg = if (cell.reverse) (bg ?: backgroundColor) else fg
                        val effectiveBg = if (cell.reverse) currentFg else (bg ?: if (isCursor) Color(0xFF58A6FF).copy(alpha = 0.3f) else Color.Transparent)

                        // Only push style if it changed
                        if (effectiveFg != currentFg || effectiveBg != currentBg ||
                            cell.bold != currentBold || cell.underline != currentUnderline
                        ) {
                            currentFg = effectiveFg
                            currentBg = effectiveBg
                            currentBold = cell.bold
                            currentUnderline = cell.underline

                            pushStyle(
                                SpanStyle(
                                    color = effectiveFg,
                                    background = effectiveBg,
                                    fontWeight = if (cell.bold) FontWeight.Bold else FontWeight.Normal,
                                    textDecoration = if (cell.underline) androidx.compose.ui.text.style.TextDecoration.Underline else null
                                )
                            )
                        }

                        append(if (cell.char.code == 0) " " else cell.char.toString())
                    }
                }

                Text(
                    text = annotatedString,
                    style = textStyle,
                    modifier = Modifier.height(rowHeightDp)
                )
            }
        }
    }
}
