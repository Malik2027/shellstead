package com.shellstead.terminal

/** A word picked on the terminal: which row, which columns, and its text. */
class WordSelection(val row: Int, val columns: IntRange, val text: String)

/** Finds the word under a touch, for double-tap selection. */
object WordFinder {
    /**
     * Characters that belong inside a word besides letters and digits, so paths, URLs, hostnames, emails
     * and options such as `--flag=value` stay in one piece.
     */
    private const val INSIDE = "_-./:@~%+=,#?&"

    /** Punctuation that usually ends a sentence rather than a word ("see /var/log/syslog."). */
    private const val TRAILING = ".,:;!?"

    private fun isWordChar(c: Char) = c.isLetterOrDigit() || c in INSIDE

    private fun charAt(row: List<TerminalCell>, col: Int): Char =
        row[col].char.let { if (it.code == 0) ' ' else it }

    /**
     * The columns of the word at [col] on [row], or null when that cell is blank or a separator
     * (a space, quote, bracket and so on).
     */
    fun wordAt(row: List<TerminalCell>, col: Int): IntRange? {
        if (col !in row.indices || !isWordChar(charAt(row, col))) return null
        var start = col
        var end = col
        while (start > 0 && isWordChar(charAt(row, start - 1))) start--
        while (end < row.lastIndex && isWordChar(charAt(row, end + 1))) end++
        // Drop sentence punctuation from the end, but never past the touched cell.
        while (end > col && charAt(row, end) in TRAILING) end--
        // A word that is only punctuation (e.g. "...") is not worth selecting.
        if ((start..end).none { charAt(row, it).isLetterOrDigit() }) return null
        return start..end
    }

    fun textOf(row: List<TerminalCell>, columns: IntRange): String =
        columns.joinToString("") { charAt(row, it).toString() }

    fun select(row: List<TerminalCell>, rowIndex: Int, col: Int): WordSelection? =
        wordAt(row, col)?.let { WordSelection(rowIndex, it, textOf(row, it)) }
}

/**
 * Recognises a double tap from a stream of taps. It never consumes anything, so it can sit beside a
 * single-tap handler without breaking it.
 */
class DoubleTapDetector(
    private val maxIntervalMs: Long = 300,
    private val maxDistancePx: Float = 60f
) {
    private var lastTime = Long.MIN_VALUE
    private var lastX = 0f
    private var lastY = 0f

    /** Feed each completed tap; true when this one is the second of a double tap. */
    fun onTap(timeMs: Long, x: Float, y: Float): Boolean {
        val isSecond = lastTime != Long.MIN_VALUE &&
            timeMs - lastTime in 0..maxIntervalMs &&
            kotlin.math.hypot((x - lastX).toDouble(), (y - lastY).toDouble()) <= maxDistancePx
        if (isSecond) {
            lastTime = Long.MIN_VALUE   // a third tap starts over rather than counting as another double
        } else {
            lastTime = timeMs; lastX = x; lastY = y
        }
        return isSecond
    }

    fun reset() { lastTime = Long.MIN_VALUE }
}
