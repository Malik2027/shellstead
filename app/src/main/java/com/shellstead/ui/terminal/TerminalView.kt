package com.shellstead.ui.terminal

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.ui.input.pointer.pointerInput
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.filter
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.shellstead.terminal.TerminalCell
import com.shellstead.terminal.TerminalTheme
import com.shellstead.terminal.TerminalThemes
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

private fun getAnsiColor(index: Int, theme: TerminalTheme): Color {
    if (index in 0..15) return Color(theme.ansi[index])
    return ansiColors[index] ?: Color(theme.foreground)
}

/** Ask the terminal to scroll [row] into view; [nonce] makes repeated requests for the same row count. */
data class ScrollRequest(val row: Int, val nonce: Int)

private val MatchTint = Color(0xFFD29922)
private val SelectionTint = Color(0xFF1F6FEB)

/**
 * Terminal output renderer: scrollback history followed by the live screen, with ANSI styling.
 * It follows new output until the user scrolls up, and resumes following when they scroll back down.
 */
@Composable
fun TerminalOutput(
    screen: List<List<TerminalCell>>,
    cursorX: Int,
    cursorY: Int,
    showCursor: Boolean,
    modifier: Modifier = Modifier,
    fontSizeSp: Float = 13f,
    historySize: Int = 0,
    selectedRows: IntRange? = null,
    onSelectRows: (IntRange?) -> Unit = {},
    onZoom: (Float) -> Unit = {},
    matchRows: Set<Int> = emptySet(),
    currentMatchRow: Int? = null,
    scrollRequest: ScrollRequest? = null,
    theme: TerminalTheme = TerminalThemes.DEFAULT
) {
    val density = LocalDensity.current
    val fontSize = fontSizeSp.sp
    val lineHeightSp = fontSize * 1.2f
    val rowHeightDp = with(density) { lineHeightSp.toDp() }
    val rowHeightPx = with(density) { lineHeightSp.toPx() }

    val listState = rememberLazyListState()
    val horizontalScrollState = rememberScrollState()
    var follow by remember { mutableStateOf(true) }

    // Follow state only changes when the user finishes a scroll, so new output cannot flip it by itself.
    LaunchedEffect(listState) {
        snapshotFlow { listState.isScrollInProgress }.filter { !it }.collect { follow = !listState.canScrollForward }
    }
    LaunchedEffect(screen.size) {
        if (follow && screen.isNotEmpty()) listState.scrollToItem(screen.size - 1)
    }
    LaunchedEffect(scrollRequest) {
        scrollRequest?.let {
            follow = false
            listState.scrollToItem((it.row - 3).coerceIn(0, (screen.size - 1).coerceAtLeast(0)))
        }
    }

    val backgroundColor = Color(theme.background)
    val textStyle = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontSize = fontSize,
        lineHeight = lineHeightSp,
        color = Color(theme.foreground)
    )

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(backgroundColor)
            .pointerInput(Unit) {
                detectTransformGestures { _, _, zoom, _ -> if (zoom != 1f) onZoom(zoom) }
            }
            .pointerInput(rowHeightPx, screen.size) {
                var anchor = 0
                fun rowAt(y: Float): Int {
                    val offset = (y + listState.firstVisibleItemScrollOffset) / rowHeightPx
                    return (listState.firstVisibleItemIndex + offset.toInt()).coerceIn(0, (screen.size - 1).coerceAtLeast(0))
                }
                detectDragGesturesAfterLongPress(
                    onDragStart = { offset ->
                        anchor = rowAt(offset.y)
                        onSelectRows(anchor..anchor)
                    },
                    onDrag = { change, _ ->
                        change.consume()
                        val row = rowAt(change.position.y)
                        onSelectRows(minOf(anchor, row)..maxOf(anchor, row))
                    },
                    onDragEnd = {},
                    onDragCancel = {}
                )
            }
    ) {
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .horizontalScroll(horizontalScrollState)
        ) {
            items(count = screen.size, key = { it }) { rowIdx ->
                val row = screen[rowIdx]
                val cursorCol = if (showCursor && rowIdx == historySize + cursorY) cursorX else -1
                val annotated = remember(row, cursorCol, theme) { buildRow(row, cursorCol, theme) }
                val tint = when {
                    selectedRows?.contains(rowIdx) == true -> SelectionTint.copy(alpha = 0.4f)
                    rowIdx == currentMatchRow -> MatchTint.copy(alpha = 0.55f)
                    rowIdx in matchRows -> MatchTint.copy(alpha = 0.25f)
                    else -> Color.Transparent
                }
                Text(
                    text = annotated,
                    style = textStyle,
                    modifier = Modifier
                        .height(rowHeightDp)
                        .background(tint)
                )
            }
        }
    }
}

/** Styles one terminal row; [cursorCol] is the cursor column on this row, or -1 when the cursor is elsewhere. */
private fun buildRow(row: List<TerminalCell>, cursorCol: Int, theme: TerminalTheme): androidx.compose.ui.text.AnnotatedString =
    buildAnnotatedString {
        val backgroundColor = Color(theme.background)
        var currentFg = Color(theme.foreground)
        var currentBg = backgroundColor
        var currentBold = false
        var currentUnderline = false

        for ((colIdx, cell) in row.withIndex()) {
            val fg = getAnsiColor(cell.foregroundColor, theme)
            val bg = if (cell.backgroundColor > 0 && cell.backgroundColor < 16) {
                getAnsiColor(cell.backgroundColor, theme)
            } else if (cell.backgroundColor >= 16 && cell.backgroundColor < 256) {
                getAnsiColor(256 + ((cell.backgroundColor - 16) % 16), theme)
            } else null

            val isCursor = colIdx == cursorCol
            val effectiveFg = if (cell.reverse) (bg ?: backgroundColor) else fg
            val effectiveBg = if (cell.reverse) currentFg else (bg ?: if (isCursor) Color(theme.cursor).copy(alpha = 0.35f) else Color.Transparent)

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
