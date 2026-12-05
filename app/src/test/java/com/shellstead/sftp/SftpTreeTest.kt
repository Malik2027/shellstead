package com.shellstead.sftp

import kotlinx.coroutines.runBlocking
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class SftpTreeTest {

    private fun file(name: String, size: Long = 10) = SftpFileEntry(filename = name, size = size)
    private fun dir(name: String) = SftpFileEntry(filename = name, isDirectory = true)
    private fun link(name: String) = SftpFileEntry(filename = name, isSymlink = true)

    /** A fake server: path -> entries. Unknown paths fail like a missing directory. */
    private fun server(tree: Map<String, List<SftpFileEntry>>): suspend (String) -> Result<List<SftpFileEntry>> = { path ->
        tree[path]?.let { Result.success(it) } ?: Result.failure(Exception("No such directory: $path"))
    }

    private fun plan(tree: Map<String, List<SftpFileEntry>>, limits: TreeLimits = TreeLimits()) =
        runBlocking { SftpTree.plan("/root", server(tree), limits) }

    @Test
    fun `names that could escape the chosen folder are never safe`() {
        for (bad in listOf("", ".", "..", "../x", "a/b", "/abs", "a\\b", "x\u0000y", "tab\there", "nl\nx", "esc\u001b", "del\u007f", "x".repeat(256))) {
            assertFalse(SafeNames.isSafeComponent(bad), "should be unsafe: ${bad.take(20).replace("\u0000", "\\0")}")
        }
        for (good in listOf("file.txt", ".hidden", "..hidden", "a b", "café", "中文", "x".repeat(255), "...", "name.")) {
            assertTrue(SafeNames.isSafeComponent(good), "should be safe: $good")
        }
    }

    @Test
    fun `a tree is planned parents first with correct paths and totals`() {
        val result = plan(mapOf(
            "/root" to listOf(dir("docs"), file("a.txt", 5), dir("empty")),
            "/root/docs" to listOf(file("b.md", 7), dir("deep")),
            "/root/docs/deep" to listOf(file("c.bin", 100)),
            "/root/empty" to emptyList()
        )).getOrThrow()

        val paths = result.nodes.map { it.path.joinToString("/") + if (it.isDirectory) "/" else "" }
        assertEquals(listOf("docs/", "a.txt", "empty/", "docs/b.md", "docs/deep/", "docs/deep/c.bin"), paths.sortedBy { paths.indexOf(it) })
        // every node's parent folder was planned before it
        val seen = mutableSetOf<List<String>>(emptyList())
        for (n in result.nodes) {
            assertTrue(n.parent in seen, "parent of ${n.path} must come first")
            if (n.isDirectory) seen.add(n.path)
        }
        assertEquals(112, result.totalBytes)
        assertEquals(3, result.fileCount)
        assertEquals(3, result.folderCount)
        assertTrue(result.skipped.isEmpty())
    }

    @Test
    fun `dot entries from the server listing are ignored`() {
        val result = plan(mapOf("/root" to listOf(dir("."), dir(".."), file("real.txt")))).getOrThrow()
        assertEquals(listOf("real.txt"), result.nodes.map { it.name })
    }

    @Test
    fun `symbolic links are skipped, never followed`() {
        val result = plan(mapOf(
            "/root" to listOf(link("loop"), link("etc"), file("ok.txt")),
            "/root/loop" to listOf(file("should-not-be-read"))
        )).getOrThrow()
        assertEquals(listOf("ok.txt"), result.nodes.map { it.name })
        assertEquals(2, result.skipped.size)
        assertTrue(result.skipped.all { it.contains("symbolic link") })
    }

    @Test
    fun `a hostile server cannot plant entries outside the folder`() {
        val result = plan(mapOf(
            "/root" to listOf(file("../../etc/passwd"), file("sub/dir"), file("ok.txt"), dir(".."), file("")),
        )).getOrThrow()
        assertEquals(listOf("ok.txt"), result.nodes.map { it.name })
        assertTrue(result.nodes.none { n -> n.path.any { !SafeNames.isSafeComponent(it) } })
        assertEquals(3, result.skipped.size)
        assertTrue(result.skipped.all { it.contains("unsafe name") })
    }

    @Test
    fun `too many entries is refused instead of exhausting memory`() {
        val many = (1..50).map { file("f$it") }
        val e = plan(mapOf("/root" to many), TreeLimits(maxEntries = 10)).exceptionOrNull()
        assertIs<TreeTooLargeException>(e)
    }

    @Test
    fun `excessive nesting is refused`() {
        val tree = mutableMapOf<String, List<SftpFileEntry>>()
        var path = "/root"
        for (i in 1..50) { tree[path] = listOf(dir("d")); path = "$path/d" }
        tree[path] = emptyList()
        assertIs<TreeTooLargeException>(plan(tree, TreeLimits(maxDepth = 10)).exceptionOrNull())
    }

    @Test
    fun `a total size limit is enforced`() {
        val tree = mapOf("/root" to listOf(file("a", 600), file("b", 600)))
        assertIs<TreeTooLargeException>(plan(tree, TreeLimits(maxBytes = 1000)).exceptionOrNull())
        assertTrue(plan(tree, TreeLimits(maxBytes = 1200)).isSuccess)
    }

    @Test
    fun `a listing failure anywhere fails the whole plan`() {
        val e = plan(mapOf("/root" to listOf(dir("gone")))).exceptionOrNull()
        assertTrue(e!!.message!!.contains("/root/gone"))
    }

    @Test
    fun `remote paths join correctly at the root`() {
        assertEquals("/a", SftpTree.joinRemote("/", "a"))
        assertEquals("/a/b", SftpTree.joinRemote("/a", "b"))
        assertEquals("/a/b", SftpTree.joinRemote("/a/", "b"))
    }

    @Test
    fun `an empty folder plans to nothing`() {
        val result = plan(mapOf("/root" to emptyList())).getOrThrow()
        assertEquals(0, result.nodes.size); assertEquals(0, result.totalBytes)
    }
}

class TreeSummaryTest {
    private fun node(name: String) = RemoteNode(listOf(name), false, 1)
    private fun plan(skipped: List<String> = emptyList()) = TreePlan(listOf(node("a"), node("b"), node("c")), skipped)

    @Test
    fun `a clean download has nothing to report`() {
        kotlin.test.assertNull(TreeSummary.describe("f", plan(), TreeResult(3, 3, emptyList(), false)))
    }

    @Test
    fun `failures skips and cancellation are all mentioned`() {
        val msg = TreeSummary.describe("proj", plan(listOf("l: symbolic link")), TreeResult(1, 1, listOf("b: denied", "c: gone"), true))!!
        assertTrue(msg.contains("cancelled after 1 of 3"))
        assertTrue(msg.contains("2 files could not be downloaded: b: denied (and 1 more)"))
        assertTrue(msg.contains("1 item was skipped"))
    }

    @Test
    fun `singular wording`() {
        val msg = TreeSummary.describe("f", plan(), TreeResult(2, 2, listOf("x: no"), false))!!
        assertTrue(msg.contains("1 file could not be downloaded: x: no."))
    }
}
