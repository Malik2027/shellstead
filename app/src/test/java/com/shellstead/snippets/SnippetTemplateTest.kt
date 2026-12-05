package com.shellstead.snippets

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class SnippetTemplateTest {

    @Test
    fun `placeholders are found once each, in order`() {
        assertEquals(listOf("host", "port"), SnippetTemplate.variables("ssh {{host}} -p {{port}} # {{host}}"))
        assertEquals(listOf("a"), SnippetTemplate.variables("{{ a }}"))
        assertEquals(emptyList(), SnippetTemplate.variables("plain command"))
    }

    @Test
    fun `malformed placeholders are ignored`() {
        assertEquals(emptyList(), SnippetTemplate.variables("{{}} {{1abc}} {{a-b}} { {x} } {{a b}} \${x}"))
        assertEquals(listOf("ok_1"), SnippetTemplate.variables("{{ok_1}}"))
        assertEquals("{{1abc}}", SnippetTemplate.fill("{{1abc}}", emptyMap()))
    }

    @Test
    fun `fill replaces every occurrence`() {
        assertEquals("cp a.txt b.txt && ls a.txt", SnippetTemplate.fill("cp {{src}} {{dst}} && ls {{src}}", mapOf("src" to "a.txt", "dst" to "b.txt")))
    }

    @Test
    fun `missing values become empty rather than leaving a placeholder behind`() {
        assertEquals("echo ", SnippetTemplate.fill("echo {{name}}", emptyMap()))
    }

    @Test
    fun `a value cannot inject a second command through a line break or escape`() {
        val evil = "x\nrm -rf /\r\u001b[2J\u0000\t"
        val filled = SnippetTemplate.fill("echo {{v}}", mapOf("v" to evil))
        assertEquals("echo xrm -rf /[2J", filled)
        assertEquals(false, filled.any { it.code < 32 || it.code == 127 })
    }

    @Test
    fun `a value that looks like a placeholder is not expanded again`() {
        assertEquals("echo {{other}}", SnippetTemplate.fill("echo {{a}}", mapOf("a" to "{{other}}", "other" to "SECRET")))
    }

    @Test
    fun `values are length limited`() {
        val filled = SnippetTemplate.fill("{{v}}", mapOf("v" to "x".repeat(10_000)))
        assertEquals(SnippetTemplate.MAX_VALUE, filled.length)
    }

    @Test
    fun `values containing regex or replacement syntax are inserted literally`() {
        assertEquals("echo \$1 \\\\ \$&", SnippetTemplate.fill("echo {{v}}", mapOf("v" to "\$1 \\\\ \$&")))
    }

    @Test
    fun `payload only presses Enter when asked to`() {
        assertContentEquals("ls -la".toByteArray(), SnippetTemplate.payload("ls -la", emptyMap(), run = false))
        assertContentEquals("ls -la\r".toByteArray(), SnippetTemplate.payload("ls -la", emptyMap(), run = true))
    }

    @Test
    fun `payload goes through the same sanitiser as a paste`() {
        assertContentEquals("a\rb".toByteArray(), SnippetTemplate.payload("a\nb", emptyMap(), run = false))
        assertContentEquals("echo hi\r".toByteArray(), SnippetTemplate.payload("echo {{x}}", mapOf("x" to "hi"), run = true))
    }

    @Test
    fun `validation`() {
        assertNull(SnippetTemplate.problem("Deploy", "git pull && make"))
        assertNull(SnippetTemplate.problem("Multi", "a\nb\tc"))
        assertNotNull(SnippetTemplate.problem("", "ls"))
        assertNotNull(SnippetTemplate.problem("   ", "ls"))
        assertNotNull(SnippetTemplate.problem("x", ""))
        assertNotNull(SnippetTemplate.problem("x".repeat(61), "ls"))
        assertNotNull(SnippetTemplate.problem("x", "a".repeat(4001)))
        assertNotNull(SnippetTemplate.problem("x", "echo \u001b[31m"))
        assertNotNull(SnippetTemplate.problem("x", "echo \u0000"))
        assertNotNull(SnippetTemplate.problem("x", "echo \u007f"))
    }
}
