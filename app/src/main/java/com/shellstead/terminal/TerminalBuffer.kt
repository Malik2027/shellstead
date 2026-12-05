package com.shellstead.terminal

/**
 * Represents a single character cell on the terminal screen.
 */
data class TerminalCell(
    val char: Char = ' ',
    val foregroundColor: Int = 7,   // Default foreground (white)
    val backgroundColor: Int = 0,   // Default background (black)
    val bold: Boolean = false,
    val dim: Boolean = false,
    val italic: Boolean = false,
    val underline: Boolean = false,
    val blink: Boolean = false,
    val reverse: Boolean = false,
    val invisible: Boolean = false
)

/**
 * Scrollable screen buffer for terminal emulation.
 * Maintains a grid of character cells with scrollback history.
 */
class TerminalBuffer(
    var width: Int = 80,
    var height: Int = 24,
    val scrollbackSize: Int = 2000
) {
    internal val mainScreen = mutableListOf<MutableList<TerminalCell>>()
    internal val scrollbackBuffer = mutableListOf<MutableList<TerminalCell>>()

    /**
     * Returns the character content of a screen line as a plain string,
     * for tests and consumers that only care about text.
     */
    fun getLineText(row: Int): String {
        val line = mainScreen.getOrNull(row) ?: return ""
        return line.joinToString("") { it.char.toString() }
    }

    /**
     * Returns a single cell, or null if out of bounds.
     */
    fun getCell(row: Int, col: Int): TerminalCell? {
        return mainScreen.getOrNull(row)?.getOrNull(col)
    }

    var cursorX: Int = 0
    var cursorY: Int = 0
    var cursorVisible: Boolean = true

    // Current text attributes
    private var currentFg: Int = 7
    private var currentBg: Int = 0
    private var currentBold: Boolean = false
    private var currentDim: Boolean = false
    private var currentItalic: Boolean = false
    private var currentUnderline: Boolean = false
    private var currentBlink: Boolean = false
    private var currentReverse: Boolean = false
    private var currentInvisible: Boolean = false

    // Scroll region
    var scrollRegionTop: Int = 0
    var scrollRegionBottom: Int = height - 1

    // Tab stops
    private val tabStops = mutableSetOf<Int>()

    // Scroll offset for scrollback viewing
    var scrollOffset: Int = 0

    init {
        for (row in 0 until height) {
            mainScreen.add(MutableList(width) { TerminalCell() })
        }
        initTabStops()
    }

    private fun initTabStops() {
        tabStops.clear()
        var col = 8
        while (col < width) {
            tabStops.add(col)
            col += 8
        }
    }

    /**
     * Resets the buffer to a new size.
     */
    fun resize(newWidth: Int, newHeight: Int) {
        if (newWidth == width && newHeight == height) return

        // Save current content
        val oldScreen = mainScreen.toList()
        val oldWidth = width
        val oldHeight = height

        width = newWidth
        height = newHeight
        scrollRegionBottom = height - 1

        // Create new screen
        mainScreen.clear()
        for (row in 0 until height) {
            val newRow = MutableList(width) { col ->
                if (row < oldHeight && col < oldWidth) {
                    oldScreen[row][col]
                } else {
                    TerminalCell()
                }
            }
            mainScreen.add(newRow)
        }

        // Clamp cursor
        cursorX = cursorX.coerceIn(0, width - 1)
        cursorY = cursorY.coerceIn(0, height - 1)

        initTabStops()
    }

    /**
     * Writes a character at the current cursor position.
     */
    fun writeChar(c: Char) {
        if (cursorY >= height) {
            // Need to scroll
            scroll()
        }
        if (cursorY < height && cursorX < width) {
            mainScreen[cursorY][cursorX] = TerminalCell(
                char = c,
                foregroundColor = currentFg,
                backgroundColor = currentBg,
                bold = currentBold,
                dim = currentDim,
                italic = currentItalic,
                underline = currentUnderline,
                blink = currentBlink,
                reverse = currentReverse,
                invisible = currentInvisible
            )
            cursorX++
            if (cursorX >= width) {
                // Wrap now: keep the cursor inside the grid. Writing the last
                // cell of the last row scrolls the screen (standard terminal
                // behavior) instead of leaving cursorY == height, which used
                // to make every later edit op throw IndexOutOfBounds.
                cursorX = 0
                if (cursorY + 1 >= height) {
                    scroll()
                } else {
                    cursorY++
                }
            }
        }
    }

    /**
     * Scrolls the screen up by one line.
     */
    fun scroll() {
        // Move top line to scrollback
        if (mainScreen.isNotEmpty()) {
            val topLine = mainScreen.removeAt(0).toMutableList()
            scrollbackBuffer.add(topLine)
            while (scrollbackBuffer.size > scrollbackSize) {
                scrollbackBuffer.removeFirst()
            }
            // Add blank line at bottom
            mainScreen.add(MutableList(width) { TerminalCell() })
            cursorY = height - 1
        }
    }

    /**
     * Scrolls the scroll region up by one line.
     */
    fun scrollRegion() {
        val regionHeight = scrollRegionBottom - scrollRegionTop + 1
        if (regionHeight > 0) {
            // When the region covers the whole screen, a scroll moves the top
            // line into scrollback history (matches xterm behavior).
            if (scrollRegionTop == 0 && scrollRegionBottom == height - 1 && mainScreen.isNotEmpty()) {
                scrollbackBuffer.add(mainScreen[0].toMutableList())
                while (scrollbackBuffer.size > scrollbackSize) {
                    scrollbackBuffer.removeFirst()
                }
            }
            // Remove top line of region
            mainScreen.removeAt(scrollRegionTop)
            // Add blank line at bottom of region
            mainScreen.add(scrollRegionBottom, MutableList(width) { TerminalCell() })
            // Remove the extra line that shifted
            if (mainScreen.size > height) {
                mainScreen.removeAt(mainScreen.size - 1)
            }
        }
    }

    /**
     * Inserts blank lines at cursor position.
     */
    fun insertLines(count: Int) {
        repeat(count) {
            if (cursorY < height) {
                mainScreen.add(cursorY, MutableList(width) { TerminalCell() })
                if (mainScreen.size > height) {
                    mainScreen.removeAt(mainScreen.size - 1)
                }
            }
        }
    }

    /**
     * Deletes lines at cursor position.
     */
    fun deleteLines(count: Int) {
        repeat(count) {
            if (cursorY < height) {
                mainScreen.removeAt(cursorY)
                mainScreen.add(MutableList(width) { TerminalCell() })
            }
        }
    }

    /**
     * Erases from cursor to end of screen.
     */
    fun eraseDisplayFromCursor() {
        // Erase rest of current line
        eraseLineFromCursor()
        // Erase all lines below
        for (row in cursorY + 1 until height) {
            for (col in 0 until width) {
                mainScreen[row][col] = TerminalCell(
                    backgroundColor = currentBg
                )
            }
        }
    }

    /**
     * Erases from beginning of screen to cursor.
     */
    fun eraseDisplayToCursor() {
        // Erase lines above
        for (row in 0 until cursorY) {
            for (col in 0 until width) {
                mainScreen[row][col] = TerminalCell(
                    backgroundColor = currentBg
                )
            }
        }
        // Erase beginning of current line
        for (col in 0..cursorX) {
            mainScreen[cursorY][col] = TerminalCell(
                backgroundColor = currentBg
            )
        }
    }

    /**
     * Erases entire display.
     */
    fun eraseDisplay() {
        for (row in 0 until height) {
            for (col in 0 until width) {
                mainScreen[row][col] = TerminalCell(
                    backgroundColor = currentBg
                )
            }
        }
    }

    /**
     * Erases from cursor to end of line.
     */
    fun eraseLineFromCursor() {
        if (cursorY !in mainScreen.indices) return
        for (col in cursorX until width) {
            mainScreen[cursorY][col] = TerminalCell(
                backgroundColor = currentBg
            )
        }
    }

    /**
     * Erases from beginning of line to cursor.
     */
    fun eraseLineToCursor() {
        if (cursorY !in mainScreen.indices) return
        for (col in 0..cursorX) {
            mainScreen[cursorY][col] = TerminalCell(
                backgroundColor = currentBg
            )
        }
    }

    /**
     * Erases entire line.
     */
    fun eraseLine() {
        if (cursorY !in mainScreen.indices) return
        for (col in 0 until width) {
            mainScreen[cursorY][col] = TerminalCell(
                backgroundColor = currentBg
            )
        }
    }

    /**
     * Sets cursor position (0-based).
     */
    fun setCursor(x: Int, y: Int) {
        cursorX = x.coerceIn(0, width - 1)
        cursorY = y.coerceIn(0, height - 1)
    }

    /**
     * Moves cursor relative to current position.
     */
    fun moveCursor(dx: Int, dy: Int) {
        cursorX = (cursorX + dx).coerceIn(0, width - 1)
        cursorY = (cursorY + dy).coerceIn(0, height - 1)
    }

    /**
     * Sets tab stop at current position.
     */
    fun setTabStop() {
        tabStops.add(cursorX)
    }

    /**
     * Clears tab stop at current position.
     */
    fun clearTabStop() {
        tabStops.remove(cursorX)
    }

    /**
     * Clears all tab stops.
     */
    fun clearAllTabStops() {
        tabStops.clear()
    }

    /**
     * Moves to next tab stop.
     */
    fun tabForward() {
        val nextTab = tabStops.filter { it > cursorX }.minOrNull()
        if (nextTab != null) {
            cursorX = nextTab
        } else {
            cursorX = (cursorX / 8 + 1) * 8
        }
        cursorX = cursorX.coerceIn(0, width - 1)
    }

    /**
     * Moves to previous tab stop.
     */
    fun tabBackward() {
        val prevTab = tabStops.filter { it < cursorX }.maxOrNull()
        if (prevTab != null) {
            cursorX = prevTab
        } else {
            cursorX = (cursorX / 8) * 8
        }
        cursorX = cursorX.coerceIn(0, width - 1)
    }

    /**
     * Applies SGR (Select Graphic Rendition) parameters.
     */
    fun setSgr(params: List<Int>) {
        var i = 0
        while (i < params.size) {
            when (params[i]) {
                0 -> { // Reset
                    currentFg = 7
                    currentBg = 0
                    currentBold = false
                    currentDim = false
                    currentItalic = false
                    currentUnderline = false
                    currentBlink = false
                    currentReverse = false
                    currentInvisible = false
                }
                1 -> currentBold = true
                2 -> currentDim = true
                3 -> currentItalic = true
                4 -> currentUnderline = true
                5, 6 -> currentBlink = true
                7 -> currentReverse = true
                8 -> currentInvisible = true
                22 -> { currentBold = false; currentDim = false }
                23 -> currentItalic = false
                24 -> currentUnderline = false
                25 -> currentBlink = false
                27 -> currentReverse = false
                28 -> currentInvisible = false
                30, 31, 32, 33, 34, 35, 36, 37 -> // Standard fg
                    currentFg = params[i] - 30
                38 -> { // Extended fg (256/truecolor)
                    if (i + 1 < params.size) {
                        when (params[i + 1]) {
                            5 -> if (i + 2 < params.size) {
                                currentFg = 256 + params[i + 2]
                                i += 2
                            }
                            2 -> if (i + 4 < params.size) {
                                currentFg = 512 + params[i + 2] * 36 + params[i + 3] * 6 + params[i + 4]
                                i += 4
                            }
                        }
                    }
                }
                39 -> currentFg = 7 // Default fg
                40, 41, 42, 43, 44, 45, 46, 47 -> // Standard bg
                    currentBg = params[i] - 40
                48 -> { // Extended bg (256/truecolor)
                    if (i + 1 < params.size) {
                        when (params[i + 1]) {
                            5 -> if (i + 2 < params.size) {
                                currentBg = 256 + params[i + 2]
                                i += 2
                            }
                            2 -> if (i + 4 < params.size) {
                                currentBg = 512 + params[i + 2] * 36 + params[i + 3] * 6 + params[i + 4]
                                i += 4
                            }
                        }
                    }
                }
                49 -> currentBg = 0 // Default bg
                90, 91, 92, 93, 94, 95, 96, 97 -> // Bright fg
                    currentFg = params[i] - 82
                100, 101, 102, 103, 104, 105, 106, 107 -> // Bright bg
                    currentBg = params[i] - 92
            }
            i++
        }
    }

    /**
     * Returns the current screen content as a grid of cells.
     */
    fun getScreen(): List<List<TerminalCell>> {
        // Always return copies of the rows: consumers render these on another
        // thread while the buffer keeps mutating. TerminalCell is immutable,
        // so copying the row lists is sufficient to make the snapshot safe.
        return if (scrollOffset > 0) {
            // Show scrollback + visible screen
            val offset = scrollOffset.coerceAtMost(scrollbackBuffer.size)
            val startIdx = scrollbackBuffer.size - offset
            val result = mutableListOf<List<TerminalCell>>()
            for (i in startIdx until scrollbackBuffer.size) {
                result.add(scrollbackBuffer[i].toList())
            }
            result.addAll(mainScreen.map { it.toList() })
            // Viewport shows history at top; trim to screen height from the end
            return if (result.size > height) result.take(height) else result
        } else {
            mainScreen.map { it.toList() }
        }
    }

    /**
     * Scrollback history followed by the live screen, oldest first. History rows never change after
     * they scroll off, so they are shared rather than copied; live rows are copied because the
     * buffer keeps mutating them while the UI renders.
     */
    fun getFullContent(): ScreenSnapshot {
        val history = scrollbackBuffer.toList()
        val rows = ArrayList<List<TerminalCell>>(history.size + mainScreen.size)
        rows.addAll(history)
        mainScreen.mapTo(rows) { it.toList() }
        return ScreenSnapshot(rows, history.size)
    }

    /**
     * Resets the terminal state.
     */
    fun reset() {
        mainScreen.clear()
        scrollbackBuffer.clear()
        for (row in 0 until height) {
            mainScreen.add(MutableList(width) { TerminalCell() })
        }
        cursorX = 0
        cursorY = 0
        cursorVisible = true
        currentFg = 7
        currentBg = 0
        currentBold = false
        currentDim = false
        currentItalic = false
        currentUnderline = false
        currentBlink = false
        currentReverse = false
        currentInvisible = false
        scrollRegionTop = 0
        scrollRegionBottom = height - 1
        scrollOffset = 0
        initTabStops()
    }
}

/** Rows to render (history first) plus how many of them are history, so the cursor row can be located. */
class ScreenSnapshot(
    private val rows: List<List<TerminalCell>>,
    val historySize: Int
) : List<List<TerminalCell>> by rows {
    companion object {
        val EMPTY = ScreenSnapshot(emptyList(), 0)
    }
}
