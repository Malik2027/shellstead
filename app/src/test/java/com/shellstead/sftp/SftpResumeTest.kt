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
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.security.KeyPairGenerator
import java.util.Random
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** Resuming transfers against a real SFTP server. */
class SftpResumeTest {
    private lateinit var sshd: SshServer
    private lateinit var serverRoot: File
    private lateinit var session: Session
    private lateinit var client: SftpClient

    @Before
    fun setUp() {
        serverRoot = Files.createTempDirectory("resume-remote").toFile()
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
        serverRoot.deleteRecursively()
    }

    private fun bytes(size: Int, seed: Long = 5) = ByteArray(size).also { Random(seed).nextBytes(it) }

    @Test
    fun `a download continues from the bytes already saved and the result is identical`() {
        val data = bytes(500_000)
        File(serverRoot, "big.bin").writeBytes(data)
        val firstPart = data.copyOfRange(0, 180_000)

        val rest = ByteArrayOutputStream()
        val seen = mutableListOf<Long>()
        val result = runBlocking { client.downloadFile("/big.bin", rest, resumeAt = 180_000) { done, total -> seen.add(done); assertEquals(500_000, total) } }

        assertTrue(result.isSuccess, "resume failed: ${result.exceptionOrNull()}")
        assertContentEquals(data, firstPart + rest.toByteArray())
        assertEquals(320_000, rest.size(), "only the missing part is fetched")
        assertTrue(seen.first() >= 180_000, "progress continues from the saved bytes, not from zero: ${seen.first()}")
        assertEquals(500_000, seen.last())
        assertEquals(seen.sorted(), seen)
    }

    @Test
    fun `resuming at the very end fetches nothing and resuming past the end is refused`() {
        File(serverRoot, "f").writeBytes(bytes(1000))
        val none = ByteArrayOutputStream()
        assertTrue(runBlocking { client.downloadFile("/f", none, resumeAt = 1000) }.isSuccess)
        assertEquals(0, none.size())

        val e = runBlocking { client.downloadFile("/f", ByteArrayOutputStream(), resumeAt = 1001) }.exceptionOrNull()
        assertIs<IllegalArgumentException>(e)
    }

    @Test
    fun `a negative resume offset is refused`() {
        File(serverRoot, "f").writeBytes(bytes(10))
        assertIs<IllegalArgumentException>(runBlocking { client.downloadFile("/f", ByteArrayOutputStream(), resumeAt = -1) }.exceptionOrNull())
    }

    @Test
    fun `an upload continues after what the server already has`() {
        val data = bytes(400_000, 9)
        File(serverRoot, "up.bin").writeBytes(data.copyOfRange(0, 150_000))   // left behind by a failed upload

        val seen = mutableListOf<Long>()
        val result = runBlocking { client.uploadFile(data.inputStream(), "/up.bin", data.size.toLong(), resume = true) { done, _ -> seen.add(done) } }

        assertTrue(result.isSuccess, "resume failed: ${result.exceptionOrNull()}")
        assertContentEquals(data, File(serverRoot, "up.bin").readBytes())
        assertTrue(seen.first() > 150_000, "progress continues from the existing bytes: ${seen.first()}")
        assertEquals(400_000, seen.last())
    }

    @Test
    fun `an upload refuses to resume onto a remote file longer than the local one`() {
        File(serverRoot, "up.bin").writeBytes(bytes(5000))
        val small = bytes(100)
        val e = runBlocking { client.uploadFile(small.inputStream(), "/up.bin", 100, resume = true) }.exceptionOrNull()
        assertIs<IllegalArgumentException>(e)
        assertEquals(5000, File(serverRoot, "up.bin").length(), "the remote file must be left alone")
    }

    @Test
    fun `without resume an upload still overwrites completely`() {
        File(serverRoot, "o.bin").writeBytes(bytes(9000, 1))
        val fresh = bytes(2000, 2)
        assertTrue(runBlocking { client.uploadFile(fresh.inputStream(), "/o.bin", 2000) }.isSuccess)
        assertContentEquals(fresh, File(serverRoot, "o.bin").readBytes())
    }

    @Test
    fun `a cancelled resumed download reports cancellation`() {
        File(serverRoot, "c.bin").writeBytes(bytes(2_000_000))
        var n = 0
        val result = runBlocking {
            client.downloadFile("/c.bin", ByteArrayOutputStream(), resumeAt = 100_000) { _, _ -> if (++n == 2) client.cancelTransfer() }
        }
        assertIs<TransferCancelledException>(result.exceptionOrNull())
    }

    @Test
    fun `a queue of real uploads carries on past a failing one`() {
        val files = mapOf("a.bin" to bytes(30_000, 1), "b.bin" to bytes(20_000, 2), "c.bin" to bytes(10_000, 3))
        val items = listOf("a.bin", "missing-dir/b.bin", "c.bin").map { TransferQueue.Item(it) }
        val started = mutableListOf<Int>()

        val outcome = runBlocking {
            TransferQueue.run(items, { false }, { i, _ -> started.add(i) }) { item ->
                val data = files.getValue(item.name.substringAfterLast('/'))
                client.uploadFile(data.inputStream(), "/${item.name}", data.size.toLong())
            }
        }

        assertEquals(listOf(0, 1, 2), started)
        assertEquals(2, outcome.completed)
        assertEquals(1, outcome.failed.size)
        assertTrue(outcome.failed.single().startsWith("missing-dir/b.bin"))
        assertContentEquals(files["a.bin"], File(serverRoot, "a.bin").readBytes())
        assertContentEquals(files["c.bin"], File(serverRoot, "c.bin").readBytes())
        assertTrue(outcome.problem()!!.contains("1 file failed"))
    }
}
