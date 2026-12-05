package com.shellstead.terminal

/** Text search over terminal rows. Pure, so it is easy to test. */
object ScrollbackSearch {
    const val MAX_QUERY = 200

    fun rowText(row: List<TerminalCell>): String =
        buildString(row.size) { row.forEach { append(if (it.char.code == 0) ' ' else it.char) } }.trimEnd()

    /** Indexes of rows containing [query], case-insensitively, oldest first. Blank queries match nothing. */
    fun find(rows: List<List<TerminalCell>>, query: String): List<Int> {
        val q = query.take(MAX_QUERY)
        if (q.isBlank()) return emptyList()
        val result = ArrayList<Int>()
        for ((i, row) in rows.withIndex()) {
            if (rowText(row).contains(q, ignoreCase = true)) result.add(i)
        }
        return result
    }

    /** Next position in a list of [count] matches, wrapping around. [current] may be -1 for "none yet". */
    fun step(current: Int, count: Int, forward: Boolean): Int {
        if (count <= 0) return -1
        return when {
            current !in 0 until count -> if (forward) 0 else count - 1
            forward -> (current + 1) % count
            else -> (current - 1 + count) % count
        }
    }
}
