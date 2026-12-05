package com.shellstead.terminal

object TerminalInput {

    const val MIN_FONT_SP = 8f
    const val MAX_FONT_SP = 28f
    const val DEFAULT_FONT_SP = 13f

    val ESC = byteArrayOf(27)
    val TAB = byteArrayOf(9)
    val UP = byteArrayOf(27, 91, 65)
    val DOWN = byteArrayOf(27, 91, 66)
    val RIGHT = byteArrayOf(27, 91, 67)
    val LEFT = byteArrayOf(27, 91, 68)

    /** Control byte for Ctrl+[c], or null when the character has no control mapping. */
    fun ctrl(c: Char): Byte? = when (c) {
        in 'a'..'z' -> (c - 'a' + 1).toByte()
        in 'A'..'Z' -> (c - 'A' + 1).toByte()
        '@', ' ', '2' -> 0
        '[' -> 27
        '\\' -> 28
        ']' -> 29
        '^', '6' -> 30
        '_', '/' -> 31
        '?' -> 127
        else -> null
    }

    /**
     * Bytes to send for pasted text: line breaks become CR, and control characters
     * (notably ESC) are removed so pasted content cannot inject terminal escape sequences.
     */
    fun pasteBytes(text: String, bracketed: Boolean = false): ByteArray {
        val cleaned = buildString {
            val normalized = text.replace("\r\n", "\r").replace('\n', '\r')
            for (c in normalized) {
                if (c == '\r' || c == '\t' || (c.code >= 32 && c.code != 127)) append(c)
            }
        }
        val body = cleaned.toByteArray(Charsets.UTF_8)
        return if (bracketed) "\u001b[200~".toByteArray() + body + "\u001b[201~".toByteArray() else body
    }

    /** Plain text of the given screen rows; trailing spaces and trailing blank lines are dropped. */
    fun extractText(screen: List<List<TerminalCell>>, rows: IntRange): String {
        if (screen.isEmpty() || rows.isEmpty() || rows.first > screen.lastIndex || rows.last < 0) return ""
        val first = rows.first.coerceIn(0, screen.lastIndex)
        val last = rows.last.coerceIn(0, screen.lastIndex)
        if (first > last) return ""
        return (first..last)
            .joinToString("\n") { r ->
                screen[r].joinToString("") { cell -> if (cell.char.code == 0) " " else cell.char.toString() }.trimEnd()
            }
            .trimEnd('\n')
    }

    fun clampFontSp(value: Float): Float = value.coerceIn(MIN_FONT_SP, MAX_FONT_SP)
}
