package com.shellstead.sftp

import com.jcraft.jsch.JSch
import com.jcraft.jsch.Session
import kotlinx.coroutines.runBlocking
import org.apache.sshd.common.file.virtualfs.VirtualFileSystemFactory
import org.apache.sshd.common.keyprovider.KeyPairProvider
import org.apache.sshd.server.SshServer
import org.apache.sshd.server.auth.password.PasswordAuthenticator
import org.apache.sshd.sftp.server.SftpSubsystemFactory
import org.junit.After
import org.junit.Before
import org.junit.Test
import java.io.File
import java.io.OutputStream
import java.nio.file.Files
import java.security.KeyPairGenerator
import java.util.Random
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Folder download end to end: real SFTP server, real files, a plain-file [TreeSink]. */
class SftpFolderDownloadTest {

    private lateinit var sshd: SshServer
    private lateinit var serverRoot: File
    private lateinit var localRoot: File
    private lateinit var session: Session
    private lateinit var client: SftpClient

    @Before
    fun setUp() {
        serverRoot = Files.createTempDirectory("tree-remote").toFile()
        localRoot = Files.createTempDirectory("tree-local").toFile()
        sshd = SshServer.setUpDefaultServer().apply {
            port = 0
            keyPairProvider = KeyPairProvider { listOf(KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()) }
            passwordAuthenticator = PasswordAuthenticator { u, p, _ -> u == "u" && p == "p" }
            subsystemFactories = listOf(SftpSubsystemFactory())
            fileSystemFactory = VirtualFileSystemFactory(serverRoot.toPath())
            start()
        }
        session = JSch().getSession("u", "127.0.0.1", sshd.port).apply {
            setPassword("p"); setConfig("StrictHostKeyChecking", "no"); connect(10_000)
        }
        client = SftpClient(session)
        assertTrue(runBlocking { client.connect() }.isSuccess)
    }

    @After
    fun tearDown() {
        runCatching { client.disconnect() }; runCatching { session.disconnect() }; runCatching { sshd.stop(true) }
        serverRoot.deleteRecursively(); localRoot.deleteRecursively()
    }

    private fun bytes(size: Int, seed: Long = 1) = ByteArray(size).also { Random(seed).nextBytes(it) }
    private fun remote(path: String, content: ByteArray) = File(serverRoot, path).also { it.parentFile.mkdirs() }.writeBytes(content)

    private class FileSink(private val root: File, private val failOpen: Set<String> = emptySet()) : TreeSink {
        val discarded = mutableListOf<String>()
        override fun createDirectory(path: List<String>) = File(root, path.joinToString("/")).mkdirs() || File(root, path.joinToString("/")).isDirectory
        override fun openFile(path: List<String>): OutputStream? =
            if (path.joinToString("/") in failOpen) null else File(root, path.joinToString("/")).outputStream()
        override fun discard(path: List<String>) { discarded.add(path.joinToString("/")); File(root, path.joinToString("/")).delete() }
    }

    private fun plan() = runBlocking { SftpTree.plan("/", { client.listFiles(it) }) }.getOrThrow()

    private fun download(plan: TreePlan, sink: TreeSink, cancel: () -> Boolean = { false }, progress: (Long, Long, String) -> Unit = { _, _, _ -> }) =
        runBlocking { SftpTree.download(client, "/", plan, sink, cancel, progress) }

    @Test
    fun `a nested folder downloads byte for byte, including empty files and folders`() {
        val big = bytes(300_000, 7)
        remote("a.txt", "hello".toByteArray())
        remote("docs/b.bin", big)
        remote("docs/deep/c.txt", bytes(1000, 3))
        remote("docs/café 中文.txt", "unicode".toByteArray())
        remote("empty.txt", ByteArray(0))
        File(serverRoot, "emptydir").mkdirs()

        val result = download(plan(), FileSink(localRoot))

        assertEquals(emptyList(), result.failed); assertFalse(result.cancelled)
        assertEquals(5, result.filesDownloaded)
        assertContentEquals("hello".toByteArray(), File(localRoot, "a.txt").readBytes())
        assertContentEquals(big, File(localRoot, "docs/b.bin").readBytes())
        assertContentEquals(bytes(1000, 3), File(localRoot, "docs/deep/c.txt").readBytes())
        assertContentEquals("unicode".toByteArray(), File(localRoot, "docs/café 中文.txt").readBytes())
        assertEquals(0, File(localRoot, "empty.txt").length())
        assertTrue(File(localRoot, "emptydir").isDirectory)
    }

    @Test
    fun `progress rises monotonically and ends at the total`() {
        remote("one", bytes(100_000, 1)); remote("two/x", bytes(50_000, 2))
        val p = plan()
        val seen = mutableListOf<Long>()
        val result = download(p, FileSink(localRoot)) { done, total, _ ->
            assertEquals(150_000, total); seen.add(done)
        }
        assertTrue(seen.isNotEmpty())
        assertEquals(seen.sorted(), seen, "progress must never go backwards")
        assertEquals(150_000, result.bytesDownloaded)
        assertEquals(150_000, p.totalBytes)
    }

    @Test
    fun `symbolic links on the server are not followed`() {
        remote("real/secret.txt", "data".toByteArray())
        val link = File(serverRoot, "link")
        val made = runCatching { Files.createSymbolicLink(link.toPath(), File(serverRoot, "real").toPath()) }.isSuccess
        if (!made) return // filesystem without symlink support
        val p = plan()
        val result = download(p, FileSink(localRoot))
        assertEquals(emptyList(), result.failed)
        assertTrue(File(localRoot, "real/secret.txt").exists())
        // the link must never become a second copy of the folder it points to
        assertFalse(File(localRoot, "link/secret.txt").exists(), "link target must not be duplicated")
        assertTrue(p.skipped.any { it.startsWith("link") && it.contains("symbolic link") }, "skipped: ${p.skipped}")
    }

    @Test
    fun `cancelling stops the download and removes the incomplete file`() {
        remote("a", bytes(40_000, 1)); remote("b", bytes(40_000, 2)); remote("c", bytes(40_000, 3))
        val sink = FileSink(localRoot)
        var chunks = 0
        val result = download(plan(), sink, cancel = { chunks >= 1 }) { _, _, _ -> chunks++ }

        assertTrue(result.cancelled)
        assertTrue(result.filesDownloaded < 3)
        assertTrue(File(localRoot, "c").exists().not() || result.filesDownloaded == 3, "files after the cancel point are not written")
        // anything that was in flight when cancelled has been removed
        sink.discarded.forEach { assertFalse(File(localRoot, it).exists(), "$it should have been deleted") }
    }

    @Test
    fun `a file that cannot be created is reported and the rest still download`() {
        remote("good.txt", "ok".toByteArray()); remote("blocked.txt", "no".toByteArray()); remote("also-good.txt", "ok2".toByteArray())
        val result = download(plan(), FileSink(localRoot, failOpen = setOf("blocked.txt")))

        assertEquals(2, result.filesDownloaded)
        assertEquals(1, result.failed.size)
        assertTrue(result.failed.single().startsWith("blocked.txt"))
        assertTrue(File(localRoot, "good.txt").exists() && File(localRoot, "also-good.txt").exists())
    }

    @Test
    fun `a file deleted after planning fails alone and leaves no partial file`() {
        remote("keep.txt", "k".toByteArray()); remote("vanish.txt", "v".toByteArray())
        val p = plan()
        File(serverRoot, "vanish.txt").delete()

        val sink = FileSink(localRoot)
        val result = download(p, sink)
        assertEquals(1, result.filesDownloaded)
        assertEquals(1, result.failed.size)
        assertTrue(result.failed.single().startsWith("vanish.txt"))
        assertFalse(File(localRoot, "vanish.txt").exists())
        assertTrue(File(localRoot, "keep.txt").exists())
    }

    @Test
    fun `downloading a subfolder uses paths relative to it`() {
        remote("proj/src/main.c", "int main(){}".toByteArray()); remote("proj/README", "r".toByteArray()); remote("other.txt", "x".toByteArray())
        val p = runBlocking { SftpTree.plan("/proj", { client.listFiles(it) }) }.getOrThrow()
        val result = runBlocking { SftpTree.download(client, "/proj", p, FileSink(localRoot), { false }, { _, _, _ -> }) }

        assertEquals(2, result.filesDownloaded)
        assertTrue(File(localRoot, "src/main.c").exists() && File(localRoot, "README").exists())
        assertFalse(File(localRoot, "other.txt").exists())
        assertFalse(File(localRoot, "proj").exists(), "the folder's own name is not repeated inside it")
    }
}
