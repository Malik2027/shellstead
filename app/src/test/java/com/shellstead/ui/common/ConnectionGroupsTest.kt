package com.shellstead.ui.common

import com.shellstead.data.ConnectionEntity
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ConnectionGroupsTest {

    private fun c(id: Long, name: String, group: String? = null, tags: String = "", host: String = "h$id", user: String = "u") =
        ConnectionEntity(id = id, name = name, host = host, username = user, groupName = group, tags = tags)

    @Test
    fun `group names are tidied and blank means no group`() {
        assertEquals("Home lab", ConnectionGroups.normalizeGroup("  Home    lab "))
        assertNull(ConnectionGroups.normalizeGroup("   "))
        assertNull(ConnectionGroups.normalizeGroup(null))
        assertEquals("ab", ConnectionGroups.normalizeGroup("a\u0000b\u001b"))
        assertEquals(ConnectionGroups.MAX_GROUP, ConnectionGroups.normalizeGroup("x".repeat(500))!!.length)
    }

    @Test
    fun `tags are lowercased, cleaned, de-duplicated and limited`() {
        assertEquals(listOf("prod", "db", "web-1"), ConnectionGroups.parseTags("Prod, #db  web-1; PROD"))
        assertEquals(listOf("a_b", "c.d"), ConnectionGroups.parseTags("a_b,,, c.d !!!"))
        assertEquals(emptyList(), ConnectionGroups.parseTags(" , ;  # "))
        assertEquals(ConnectionGroups.MAX_TAGS, ConnectionGroups.parseTags((1..30).joinToString(",") { "t$it" }).size)
        assertEquals(ConnectionGroups.MAX_TAG, ConnectionGroups.parseTags("x".repeat(100)).single().length)
    }

    @Test
    fun `tags cannot smuggle the separator or markup into storage`() {
        val parsed = ConnectionGroups.parseTags("a,b <script>x</script> \"q\"")
        assertTrue(parsed.none { it.contains(',') || it.contains('<') || it.contains('"') })
        assertEquals(parsed, ConnectionGroups.decodeTags(ConnectionGroups.encodeTags(parsed)))
    }

    @Test
    fun `tags round trip through storage and display`() {
        val stored = ConnectionGroups.encodeTags(listOf("prod", "db"))
        assertEquals("prod,db", stored)
        assertEquals("prod, db", ConnectionGroups.tagsForEditing(stored))
        assertEquals("#prod  #db", ConnectionGroups.displayTags(stored))
        assertEquals("", ConnectionGroups.displayTags(""))
        assertEquals(emptyList(), ConnectionGroups.decodeTags(""))
    }

    @Test
    fun `search covers name, host, user, group and tags`() {
        val conn = c(1, "Primary DB", group = "Clients", tags = "prod,postgres", host = "10.1.2.3", user = "admin")
        for (q in listOf("primary", "10.1.2", "ADMIN", "client", "prod", "#postgres", "  Post ")) {
            assertTrue(ConnectionGroups.matches(q, conn), "should match '$q'")
        }
        for (q in listOf("staging", "#staging", "zzz")) assertFalse(ConnectionGroups.matches(q, conn), "should not match '$q'")
        assertTrue(ConnectionGroups.matches("", conn))
        assertTrue(ConnectionGroups.matches("   ", conn))
        assertTrue(ConnectionGroups.matches("#", conn))
    }

    @Test
    fun `sections list named groups alphabetically then the ungrouped, keeping order inside`() {
        val list = listOf(
            c(1, "z-server"), c(2, "b1", group = "beta"), c(3, "a1", group = "Alpha"),
            c(4, "b2", group = "beta"), c(5, "another")
        )
        val sections = ConnectionGroups.sections(list)
        assertEquals(listOf<String?>("Alpha", "beta", null), sections.map { it.title })
        assertEquals(listOf(2L, 4L), sections[1].items.map { it.id })
        assertEquals(listOf(1L, 5L), sections[2].items.map { it.id })
        assertEquals(list.size, sections.sumOf { it.items.size })
    }

    @Test
    fun `no groups gives a single ungrouped section and no connections gives none`() {
        assertEquals(listOf<String?>(null), ConnectionGroups.sections(listOf(c(1, "a"), c(2, "b"))).map { it.title })
        assertEquals(0, ConnectionGroups.sections(emptyList()).size)
    }

    @Test
    fun `group suggestions are distinct and sorted`() {
        val names = ConnectionGroups.groupNames(listOf(c(1, "a", "beta"), c(2, "b", "Alpha"), c(3, "c", "beta"), c(4, "d")))
        assertEquals(listOf("Alpha", "beta"), names)
    }
}
