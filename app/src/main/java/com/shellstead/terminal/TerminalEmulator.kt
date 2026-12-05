package com.shellstead.terminal

import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Parses ANSI/VT100 escape sequences and updates the TerminalBuffer accordingly.
 * Processes raw byte data from the SSH connection and produces terminal state.
 */
class TerminalEmulator(
    width: Int = 80,
    height: Int = 24
) {
    companion object {
        private const val TAG = "TerminalEmulator"
    }

    val buffer = TerminalBuffer(width, height)

    private val _state = MutableStateFlow(TerminalState())
    val state: StateFlow<TerminalState> = _state

    // Parser state
    private enum class ParserState {
        NORMAL,
        ESCAPE,
        CSI,
        OSC,
        CSI_PARAM
    }

    private var parserState = ParserState.NORMAL
    private val csiBuffer = StringBuilder()
    private val oscBuffer = StringBuilder()
    private val params = mutableListOf<Int>()
    private val intermediates = mutableListOf<Char>()

    data class TerminalState(
        val cursorX: Int = 0,
        val cursorY: Int = 0,
        val cursorVisible: Boolean = true,
        val needsRedraw: Boolean = false
    )

    /**
     * Processes raw bytes from the SSH connection.
     *
     * A malformed or unexpected sequence must never take the app down:
     * any per-byte failure is logged and the parser resyncs to NORMAL.
     */
    fun processBytes(data: ByteArray) {
        for (byte in data) {
            val c = byte.toInt() and 0xFF
            try {
                processByte(c)
            } catch (e: Exception) {
                Log.e(TAG, "Terminal parser error at byte 0x${c.toString(16)} - resyncing", e)
                parserState = ParserState.NORMAL
                csiBuffer.clear()
                oscBuffer.clear()
                params.clear()
                intermediates.clear()
            }
        }
        updateState()
    }

    private fun processByte(c: Int) {
        when (parserState) {
            ParserState.NORMAL -> handleNormal(c)
            ParserState.ESCAPE -> handleEscape(c)
            ParserState.CSI -> handleCsi(c)
            ParserState.CSI_PARAM -> handleCsiParam(c)
            ParserState.OSC -> handleOsc(c)
        }
    }

    private fun handleNormal(c: Int) {
        when {
            c == 0x1B -> { // ESC
                parserState = ParserState.ESCAPE
                csiBuffer.clear()
                oscBuffer.clear()
                params.clear()
                intermediates.clear()
            }
            c == 0x07 -> { // BEL
                // Visual bell or notification - skip for now
            }
            c == 0x08 -> { // BS - Backspace
                if (buffer.cursorX > 0) buffer.cursorX--
            }
            c == 0x09 -> { // TAB
                buffer.tabForward()
            }
            c == 0x0A || c == 0x0B || c == 0x0C -> { // LF, VT, FF
                if (buffer.cursorY >= buffer.scrollRegionBottom) {
                    buffer.scrollRegion()
                } else {
                    buffer.cursorY++
                }
            }
            c == 0x0D -> { // CR
                buffer.cursorX = 0
            }
            c in 0x20..0x7E -> { // Printable ASCII
                buffer.writeChar(c.toChar())
            }
            c in 0x80..0x9F -> { // C1 control characters (UTF-8 multibyte handling)
                // Part of UTF-8 sequence - handle as char later or skip
            }
            else -> {
                // Ignore other control characters
            }
        }
    }

    private fun handleEscape(c: Int) {
        when (c) {
            '['.code -> {
                parserState = ParserState.CSI
                csiBuffer.clear()
                params.clear()
                intermediates.clear()
            }
            ']'.code -> {
                parserState = ParserState.OSC
                oscBuffer.clear()
            }
            'c'.code -> { // RIS - Reset
                buffer.reset()
                parserState = ParserState.NORMAL
            }
            'D'.code -> { // IND - Index (scroll down)
                if (buffer.cursorY >= buffer.scrollRegionBottom) {
                    buffer.scrollRegion()
                } else {
                    buffer.cursorY++
                }
                parserState = ParserState.NORMAL
            }
            'M'.code -> { // RI - Reverse Index (scroll up)
                if (buffer.cursorY <= buffer.scrollRegionTop) {
                    buffer.insertLines(1)
                } else {
                    buffer.cursorY--
                }
                parserState = ParserState.NORMAL
            }
            'E'.code -> { // NEL - Next Line
                buffer.cursorX = 0
                if (buffer.cursorY >= buffer.scrollRegionBottom) {
                    buffer.scrollRegion()
                } else {
                    buffer.cursorY++
                }
                parserState = ParserState.NORMAL
            }
            'H'.code -> { // HTS - Horizontal Tab Set
                buffer.setTabStop()
                parserState = ParserState.NORMAL
            }
            '7'.code -> { // DECSC - Save cursor
                savedCursorX = buffer.cursorX
                savedCursorY = buffer.cursorY
                parserState = ParserState.NORMAL
            }
            '8'.code -> { // DECRC - Restore cursor
                buffer.cursorX = savedCursorX
                buffer.cursorY = savedCursorY
                parserState = ParserState.NORMAL
            }
            '('.code -> parserState = ParserState.CSI_PARAM // G0 character set
            ')'.code -> parserState = ParserState.CSI_PARAM // G1 character set
            '*'.code, '+'.code -> parserState = ParserState.CSI_PARAM
            else -> {
                parserState = ParserState.NORMAL
            }
        }
    }

    // Saved cursor position for DECSC/DECRC
    private var savedCursorX: Int = 0
    private var savedCursorY: Int = 0

    private fun handleCsi(c: Int) {
        when {
            c in 0x30..0x3F -> { // Parameter bytes (digits, semicolon, etc.)
                csiBuffer.append(c.toChar())
            }
            c in 0x20..0x2F -> { // Intermediate bytes
                intermediates.add(c.toChar())
            }
            c in 0x40..0x7E -> { // Final byte
                parseCsi(csiBuffer.toString(), c.toChar())
                parserState = ParserState.NORMAL
            }
            else -> {
                parserState = ParserState.NORMAL
            }
        }
    }

    private fun handleCsiParam(c: Int) {
        // Just consume characters until final
        parserState = ParserState.NORMAL
    }

    private fun handleOsc(c: Int) {
        when {
            c == 0x07 -> { // OSC terminated by BEL
                parserState = ParserState.NORMAL
            }
            c == 0x1B -> { // ESC starts ST (ESC \) or a new sequence
                csiBuffer.clear()
                params.clear()
                intermediates.clear()
                parserState = ParserState.ESCAPE
            }
            c in 0x20..0x7E -> {
                oscBuffer.append(c.toChar())
            }
            else -> {
                parserState = ParserState.NORMAL
            }
        }
    }

    private fun parseCsi(paramStr: String, finalChar: Char) {
        // Parse parameters (strip private-mode markers like '?', '>', '=')
        val cleaned = paramStr.filter { it.isDigit() || it == ';' }
        val parsedParams = if (cleaned.isEmpty()) {
            listOf(0)
        } else {
            cleaned.split(';').map { it.toIntOrNull() ?: 0 }
        }
        params.clear()
        params.addAll(parsedParams)

        // Defensive: make sure the cursor is inside the grid before any
        // edit operation touches mainScreen rows directly.
        buffer.setCursor(buffer.cursorX, buffer.cursorY)

        // Guard against pathological counts from the wire: a hostile or
        // buggy server can send e.g. ESC[999999999X and freeze the parser.
        // Counts are clamped to what the screen can actually use.
        val maxRepeat = buffer.width * buffer.height
        fun safeCount(default: Int = 1): Int =
            params.getOrElse(0) { default }.coerceIn(1, maxRepeat)

        when (finalChar) {
            '@' -> { // ICH - Insert Characters
                repeat(safeCount()) {
                    if (buffer.cursorX < buffer.width) {
                        buffer.mainScreen[buffer.cursorY].add(buffer.cursorX, TerminalCell(backgroundColor = buffer.mainScreen[buffer.cursorY][buffer.cursorX].backgroundColor))
                        buffer.mainScreen[buffer.cursorY].removeAt(buffer.mainScreen[buffer.cursorY].lastIndex)
                    }
                }
            }
            'A' -> { // CUU - Cursor Up
                buffer.moveCursor(0, -(params.getOrElse(0) { 1 }))
            }
            'B' -> { // CUD - Cursor Down
                buffer.moveCursor(0, params.getOrElse(0) { 1 })
            }
            'C' -> { // CUF - Cursor Forward
                buffer.moveCursor(params.getOrElse(0) { 1 }, 0)
            }
            'D' -> { // CUB - Cursor Back
                buffer.moveCursor(-(params.getOrElse(0) { 1 }), 0)
            }
            'E' -> { // CNL - Cursor Next Line
                buffer.cursorX = 0
                buffer.moveCursor(0, params.getOrElse(0) { 1 })
            }
            'F' -> { // CPL - Cursor Previous Line
                buffer.cursorX = 0
                buffer.moveCursor(0, -(params.getOrElse(0) { 1 }))
            }
            'G' -> { // CHA - Cursor Horizontal Absolute
                buffer.cursorX = (params.getOrElse(0) { 1 } - 1).coerceIn(0, buffer.width - 1)
            }
            'H', 'f' -> { // CUP - Cursor Position / HVP
                val row = (params.getOrElse(0) { 1 } - 1).coerceIn(0, buffer.height - 1)
                val col = (params.getOrElse(1) { 1 } - 1).coerceIn(0, buffer.width - 1)
                buffer.setCursor(col, row)
            }
            'J' -> { // ED - Erase Display
                when (params.getOrElse(0) { 0 }) {
                    0 -> buffer.eraseDisplayFromCursor()
                    1 -> buffer.eraseDisplayToCursor()
                    2, 3 -> buffer.eraseDisplay()
                }
            }
            'K' -> { // EL - Erase Line
                when (params.getOrElse(0) { 0 }) {
                    0 -> buffer.eraseLineFromCursor()
                    1 -> buffer.eraseLineToCursor()
                    2 -> buffer.eraseLine()
                }
            }
            'L' -> { // IL - Insert Lines
                buffer.insertLines(safeCount())
            }
            'M' -> { // DL - Delete Lines
                buffer.deleteLines(safeCount())
            }
            'P' -> { // DCH - Delete Characters
                val count = safeCount().coerceAtMost(buffer.width - buffer.cursorX)
                repeat(count) {
                    if (buffer.cursorX < buffer.width - 1) {
                        buffer.mainScreen[buffer.cursorY].removeAt(buffer.cursorX)
                        buffer.mainScreen[buffer.cursorY].add(TerminalCell(
                            backgroundColor = buffer.mainScreen[buffer.cursorY].getOrNull(buffer.cursorX)?.backgroundColor ?: 0
                        ))
                    }
                }
            }
            'S' -> { // SU - Scroll Up
                repeat(safeCount()) { buffer.scrollRegion() }
            }
            'T' -> { // SD - Scroll Down
                repeat(safeCount()) { buffer.insertLines(1) }
            }
            'X' -> { // ECH - Erase Characters
                for (i in 0 until safeCount()) {
                    val col = buffer.cursorX + i
                    if (col < buffer.width) {
                        buffer.mainScreen[buffer.cursorY][col] = TerminalCell(
                            backgroundColor = buffer.mainScreen[buffer.cursorY][col].backgroundColor
                        )
                    }
                }
            }
            'd' -> { // VPA - Vertical Position Absolute
                buffer.cursorY = (params.getOrElse(0) { 1 } - 1).coerceIn(0, buffer.height - 1)
            }
            'h' -> { // SM - Set Mode (DEC private modes: ESC[?h)
                if (paramStr.contains('?')) {
                    handleDecModeSet(params)
                }
            }
            'l' -> { // RM - Reset Mode (DEC private modes: ESC[?l)
                if (paramStr.contains('?')) {
                    handleDecModeReset(params)
                }
            }
            'm' -> { // SGR - Select Graphic Rendition
                buffer.setSgr(params)
            }
            'n' -> { // DSR - Device Status Report
                // Would need to send response back via SSH - skip for now
            }
            'r' -> { // DECSTBM - Set Scroll Region
                val top = (params.getOrElse(0) { 1 } - 1).coerceIn(0, buffer.height - 1)
                val bottom = (params.getOrElse(1) { buffer.height } - 1).coerceIn(0, buffer.height - 1)
                buffer.scrollRegionTop = top
                buffer.scrollRegionBottom = bottom
                buffer.cursorX = 0
                buffer.cursorY = 0
            }
            's' -> { // Save cursor (DECSC alternative)
                savedCursorX = buffer.cursorX
                savedCursorY = buffer.cursorY
            }
            'u' -> { // Restore cursor (DECRC alternative)
                buffer.cursorX = savedCursorX
                buffer.cursorY = savedCursorY
            }
            '`' -> { // HPA - Horizontal Position Absolute
                buffer.cursorX = (params.getOrElse(0) { 1 } - 1).coerceIn(0, buffer.width - 1)
            }
        }
    }

    private fun handleDecModeSet(params: List<Int>) {
        for (p in params) {
            when (p) {
                1 -> buffer.cursorVisible = true  // DECCKM - Cursor keys mode
                25 -> buffer.cursorVisible = true // DECTCEM - Text Cursor Enable
            }
        }
    }

    private fun handleDecModeReset(params: List<Int>) {
        for (p in params) {
            when (p) {
                1 -> buffer.cursorVisible = true
                25 -> buffer.cursorVisible = false // DECTCEM - Text Cursor Disable
            }
        }
    }

    private fun updateState() {
        _state.value = TerminalState(
            cursorX = buffer.cursorX,
            cursorY = buffer.cursorY,
            cursorVisible = buffer.cursorVisible,
            needsRedraw = true
        )
    }

    /**
     * Resizes the terminal buffer.
     */
    fun resize(width: Int, height: Int) {
        buffer.resize(width, height)
        updateState()
    }

    /**
     * Resets the emulator to initial state.
     */
    fun reset() {
        buffer.reset()
        parserState = ParserState.NORMAL
        csiBuffer.clear()
        oscBuffer.clear()
        params.clear()
        intermediates.clear()
        savedCursorX = 0
        savedCursorY = 0
        updateState()
    }
}
