package com.shellstead.ui.common

object DisplayFormat {

    private const val MINUTE = 60_000L
    private const val HOUR = 60 * MINUTE
    private const val DAY = 24 * HOUR

    fun lastUsed(nowMillis: Long, thenMillis: Long?): String {
        if (thenMillis == null) return "Never connected"
        val delta = (nowMillis - thenMillis).coerceAtLeast(0)
        return when {
            delta < MINUTE -> "Just now"
            delta < HOUR -> "${delta / MINUTE} min ago"
            delta < DAY -> "${delta / HOUR} h ago"
            delta < 7 * DAY -> "${delta / DAY} d ago"
            delta < 60 * DAY -> "${delta / (7 * DAY)} w ago"
            else -> "${delta / (30 * DAY)} mo ago"
        }
    }

    /** First letter or digit of the name, upper-cased; "#" when there is none. */
    fun initial(name: String): String =
        name.firstOrNull { it.isLetterOrDigit() }?.uppercaseChar()?.toString() ?: "#"

    /** Stable palette slot for a name, so a connection keeps its colour between launches. */
    fun colorIndex(name: String, paletteSize: Int): Int {
        require(paletteSize > 0)
        return Math.floorMod(name.trim().lowercase().hashCode(), paletteSize)
    }

    fun matches(query: String, name: String, host: String, username: String): Boolean {
        val q = query.trim()
        if (q.isEmpty()) return true
        return listOf(name, host, username).any { it.contains(q, ignoreCase = true) }
    }
}
