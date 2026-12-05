package com.shellstead.ui.common

import com.shellstead.data.ConnectionEntity

/** Grouping, tagging and searching of saved connections. Pure, so the rules are easy to test. */
object ConnectionGroups {
    const val MAX_GROUP = 40
    const val MAX_TAGS = 8
    const val MAX_TAG = 24

    /** Trims, collapses inner whitespace and limits the length; blank becomes "no group". */
    fun normalizeGroup(raw: String?): String? =
        raw?.trim()?.replace(Regex("\\s+"), " ")?.filter { it.code >= 32 && it.code != 127 }?.take(MAX_GROUP)?.trim()?.ifEmpty { null }

    /** Parses what the user typed ("Prod, #db  web") into clean lowercase tags. */
    fun parseTags(raw: String): List<String> =
        raw.split(',', ' ', ';', '\n', '\t')
            .map { it.trim().removePrefix("#").lowercase().filter { c -> c.isLetterOrDigit() || c == '-' || c == '_' || c == '.' }.take(MAX_TAG) }
            .filter { it.isNotEmpty() }
            .distinct()
            .take(MAX_TAGS)

    fun encodeTags(tags: List<String>): String = tags.joinToString(",")

    fun decodeTags(stored: String): List<String> = stored.split(',').filter { it.isNotBlank() }

    /** What to show in the edit field for stored tags. */
    fun tagsForEditing(stored: String): String = decodeTags(stored).joinToString(", ")

    fun displayTags(stored: String): String = decodeTags(stored).joinToString("  ") { "#$it" }

    /** Case-insensitive match on name, host, user, group or any tag. A blank query matches everything. */
    fun matches(query: String, c: ConnectionEntity): Boolean {
        val q = query.trim().removePrefix("#")
        if (q.isEmpty()) return true
        return listOfNotNull(c.name, c.host, c.username, c.groupName).any { it.contains(q, ignoreCase = true) } ||
            decodeTags(c.tags).any { it.contains(q, ignoreCase = true) }
    }

    class Section(val title: String?, val items: List<ConnectionEntity>)

    /** Named groups alphabetically, then connections without a group. Item order within a section is kept. */
    fun sections(connections: List<ConnectionEntity>): List<Section> {
        val named = connections.filter { it.groupName != null }
            .groupBy { it.groupName!! }
            .toSortedMap(String.CASE_INSENSITIVE_ORDER)
            .map { Section(it.key, it.value) }
        val ungrouped = connections.filter { it.groupName == null }
        return if (ungrouped.isEmpty()) named else named + Section(null, ungrouped)
    }

    /** Distinct group names for suggestions. */
    fun groupNames(connections: List<ConnectionEntity>): List<String> =
        connections.mapNotNull { it.groupName }.distinct().sortedWith(String.CASE_INSENSITIVE_ORDER)
}
