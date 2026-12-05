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
import kotlin.test.assertTrue
import java.io.File
import java.nio.file.Files
import java.security.KeyPairGenerator
import java.util.Random

/**
 * Full end-to-end tests for [SftpClient]: the client under test connects over the real
 * SFTP wire protocol to an embedded Apache MINA sshd server, so transfers, progress
 * accounting and cancellation are exercised against an actual SSH server, not mocks.
 */
class SftpClientEndToEndTest {

    companion object {
        private const val TEST_USER = "e2euser"
        private const val TEST_PASS = "e2epass"
    }

    private lateinit var sshd: SshServer
    private lateinit var serverRoot: File
    private lateinit var localTmp: File
    private lateinit var jschSession: Session
    private lateinit var client: SftpClient

    @Before
    fun setUpServerAndClient() {
        // --- Server-side filesystem root ---
        serverRoot = Files.createTempDirectory("sftp-e2e-root").toFile()
        localTmp = Files.createTempDirectory("sftp-e2e-local").toFile()

        // --- Embedded SSH server with SFTP subsystem ---
        sshd = SshServer.setUpDefaultServer()
        sshd.port = 0 // auto-assign
        sshd.keyPairProvider = KeyPairProvider {
            val kpg = KeyPairGenerator.getInstance("RSA")
            kpg.initialize(2048)
            listOf(kpg.generateKeyPair())
        }
        sshd.passwordAuthenticator = PasswordAuthenticator { user, pass, _ ->
            user == TEST_USER && pass == TEST_PASS
        }
        sshd.subsystemFactories = listOf(SftpSubsystemFactory())
        sshd.fileSystemFactory = VirtualFileSystemFactory(serverRoot.toPath())
        sshd.start()

        // --- Client under test over real wire protocol ---
        val jsch = JSch()
        jschSession = jsch.getSession(TEST_USER, "127.0.0.1", sshd.port).apply {
            setPassword(TEST_PASS)
            setConfig("StrictHostKeyChecking", "no")
            connect(10_000)
        }
        client = SftpClient(jschSession)
        val connectResult = runBlocking { client.connect() }
        assertTrue(connectResult.isSuccess, "SFTP channel must open against the embedded server")
        assertTrue(client.isConnected)
    }

    @After
    fun tearDown() {
        runCatching { client.disconnect() }
        runCatching { jschSession.disconnect() }
        runCatching { sshd.stop(true) }
        runCatching { serverRoot.deleteRecursively() }
        runCatching { localTmp.deleteRecursively() }
    }

    private fun seedRemote(vararg files: Pair<String, ByteArray>) {
        files.forEach { (relPath, content) ->
            val target = File(serverRoot, relPath)
            if (content.isEmpty() && relPath.endsWith("/")) {
                target.mkdirs()
            } else {
                target.parentFile?.mkdirs()
                target.writeBytes(content)
            }
        }
    }

    private fun randomBytes(size: Int): ByteArray = ByteArray(size).also { Random(42).nextBytes(it) }

    // ------------------------------------------------------------------
    // Lifecycle
    // ------------------------------------------------------------------

    @Test
    fun connect_list_navigate_fullLifecycle() = runBlocking {
        seedRemote(
            "docs/" to ByteArray(0),
            "docs/a.txt" to "alpha".toByteArray(),
            "b.bin" to randomBytes(512 * 1024),
            "c.log" to "log-line".toByteArray()
        )

        // pwd is "/" (virtual root)
        val pwd = client.getCurrentDirectory()
        assertTrue(pwd.isSuccess)
        assertTrue(pwd.getOrThrow().endsWith("/") || pwd.getOrThrow() == "/")

        // Listing contains seeded entries; directories sort first.
        // (".." presence is server-dependent: OpenSSH synthesizes it, MINA's virtual FS doesn't.)
        val listing = client.listFiles("/").getOrThrow()
        val names = listing.map { it.filename }
        assertTrue(names.containsAll(listOf("docs", "b.bin", "c.log")), "got: $names")
        assertTrue(listing.first().isDirectory, "directories must sort before files")
        val bBin = listing.first { it.filename == "b.bin" }
        assertTrue(bBin.size == 512L * 1024, "listing must report real file size")
        assertTrue(!bBin.isDirectory)
        val docs = listing.first { it.filename == "docs" }
        assertTrue(docs.isDirectory)

        // Navigate into subdir and back up
        assertTrue(client.changeDirectory("/docs").isSuccess)
        val pwd2 = client.getCurrentDirectory().getOrThrow()
        assertTrue(pwd2.endsWith("/docs"), "pwd after cd: $pwd2")
        val subListing = client.listFiles(".").getOrThrow()
        assertTrue(subListing.map { it.filename }.contains("a.txt"))

        assertTrue(client.changeDirectory("..").isSuccess)

        // stat
        val info = client.getFileInfo("/b.bin").getOrThrow()
        assertTrue(info.size == 512L * 1024 && !info.isDirectory)
    }

    // ------------------------------------------------------------------
    // Upload — content integrity + progress correctness
    // ------------------------------------------------------------------

    @Test
    fun upload_transfersExactBytes_andReportsCumulativeProgress() = runBlocking {
        val payload = randomBytes(2 * 1024 * 1024)
        val local = File(localTmp, "upload-src.bin")
        local.writeBytes(payload)

        val samples = mutableListOf<Pair<Long, Long>>()
        val result = client.uploadFile(local.absolutePath, "/uploaded.bin") { sent, total ->
            synchronized(samples) { samples.add(sent to total) }
        }

        assertTrue(result.isSuccess, "upload failed: ${result.exceptionOrNull()}")

        // Integrity: server-side bytes identical to local source
        val remoteBytes = File(serverRoot, "uploaded.bin").readBytes()
        assertTrue(remoteBytes.contentEquals(payload), "uploaded file must match source byte-for-byte")

        // Progress: cumulative, monotonic, ends exactly at file size
        assertTrue(samples.isNotEmpty(), "progress callbacks must fire")
        val ordered = synchronized(samples) { samples.toList() }
        assertTrue(ordered.all { (sent, total) -> sent >= 0 && total == payload.size.toLong() },
            "total must equal file size, got: ${ordered.firstOrNull()}")
        assertTrue(ordered.zipWithNext().all { (a, b) -> b.first >= a.first },
            "cumulative progress must be monotonic: ${ordered.take(5)}...")
        assertTrue(ordered.last().first == payload.size.toLong(),
            "final progress must equal file size, got ${ordered.last()}")
    }

    // ------------------------------------------------------------------
    // Download — content integrity + progress correctness
    // (regression test for the delta-vs-cumulative progress bug)
    // ------------------------------------------------------------------

    @Test
    fun download_transfersExactBytes_andReportsCumulativeProgress() = runBlocking {
        val payload = randomBytes(2 * 1024 * 1024)
        seedRemote("dl.bin" to payload)

        val dest = File(localTmp, "downloaded.bin")
        val samples = mutableListOf<Pair<Long, Long>>()
        val result = client.downloadFile("/dl.bin", dest.absolutePath) { received, total ->
            synchronized(samples) { samples.add(received to total) }
        }

        assertTrue(result.isSuccess, "download failed: ${result.exceptionOrNull()}")

        // Integrity: local bytes identical to what the server held
        assertTrue(dest.readBytes().contentEquals(payload), "downloaded file must match remote byte-for-byte")

        // Progress: cumulative & monotonic — with the old delta-as-total bug the bar
        // would never pass one chunk size (~32KB of 2MB) and the last sample != total.
        assertTrue(samples.isNotEmpty(), "progress callbacks must fire")
        val ordered = synchronized(samples) { samples.toList() }
        assertTrue(ordered.all { (received, total) -> received <= total },
            "cumulative received must never exceed total: ${ordered.take(5)}...")
        assertTrue(ordered.zipWithNext().all { (a, b) -> b.first >= a.first },
            "cumulative progress must be monotonic")
        assertTrue(ordered.last().first == payload.size.toLong(),
            "final progress must equal file size (regression check), got ${ordered.last()}")
        assertTrue(ordered.last().first > 512 * 1024,
            "progress must accumulate beyond a single chunk (delta-bug regression)")
    }

    @Test
    fun download_toOutputStream_streamsExactBytes() = runBlocking {
        val payload = "stream-target-content".repeat(100_000).toByteArray()
        seedRemote("stream.bin" to payload)

        val sink = java.io.ByteArrayOutputStream()
        val result = client.downloadFile("/stream.bin", sink)
        assertTrue(result.isSuccess)
        assertTrue(sink.toByteArray().contentEquals(payload))
    }

    // ------------------------------------------------------------------
    // Round-trip
    // ------------------------------------------------------------------

    @Test
    fun uploadThenDownload_roundTripPreservesBytes() = runBlocking {
        val payload = randomBytes(1024 * 1024 + 12345) // non-chunk-aligned size
        val src = File(localTmp, "roundtrip.bin")
        src.writeBytes(payload)

        assertTrue(client.uploadFile(src.absolutePath, "/roundtrip.bin").isSuccess)
        val dst = File(localTmp, "roundtrip-back.bin")
        val samples = mutableListOf<Pair<Long, Long>>()
        assertTrue(client.downloadFile("/roundtrip.bin", dst.absolutePath) { r, t ->
            synchronized(samples) { samples.add(r to t) }
        }.isSuccess)

        assertTrue(dst.readBytes().contentEquals(payload))
        assertTrue(samples.last().first == samples.last().second)
    }

    // ------------------------------------------------------------------
    // Mutation ops
    // ------------------------------------------------------------------

    @Test
    fun mkdir_rename_delete_entries() = runBlocking {
        seedRemote("one.txt" to "111".toByteArray())

        // mkdir
        assertTrue(client.createDirectory("/made").isSuccess)
        assertTrue(File(serverRoot, "made").isDirectory)
        assertTrue(client.createDirectory("/made").isFailure, "duplicate mkdir must fail")

        // rename file
        assertTrue(client.rename("/one.txt", "/two.txt").isSuccess)
        assertTrue(!File(serverRoot, "one.txt").exists() && File(serverRoot, "two.txt").exists())

        // rename into dir
        assertTrue(client.rename("/two.txt", "/made/two.txt").isSuccess)
        assertTrue(File(serverRoot, "made/two.txt").exists())

        // delete file + dir
        assertTrue(client.deleteFile("/made/two.txt").isSuccess)
        assertTrue(client.removeDirectory("/made").isSuccess)
        assertTrue(!File(serverRoot, "made").exists())

        val listing = client.listFiles("/").getOrThrow().map { it.filename }
        assertTrue(!listing.contains("made") && !listing.contains("two.txt"))
    }

    // ------------------------------------------------------------------
    // Cancellation
    // ------------------------------------------------------------------

    @Test
    fun upload_cancelMidTransfer_failsWithTransferCancelled() = runBlocking {
        val payload = randomBytes(8 * 1024 * 1024)
        val local = File(localTmp, "cancel-src.bin")
        local.writeBytes(payload)

        var cancelRequested = false
        val result = client.uploadFile(local.absolutePath, "/cancel.bin") { sent, _ ->
            if (!cancelRequested && sent > 0) {
                cancelRequested = true
                client.cancelTransfer()
            }
        }

        assertTrue(result.isFailure, "cancelled upload must fail")
        val err = result.exceptionOrNull()
        assertTrue(err is TransferCancelledException, "expected TransferCancelledException, got $err")
        assertTrue(!File(serverRoot, "cancel.bin").exists() || File(serverRoot, "cancel.bin").length() < payload.size.toLong())

        // A fresh transfer must work after a cancellation
        val retry = client.uploadFile(local.absolutePath, "/cancel-retry.bin")
        assertTrue(retry.isSuccess, "transfer after cancel must succeed: ${retry.exceptionOrNull()}")
        assertTrue(File(serverRoot, "cancel-retry.bin").length() == payload.size.toLong())
    }

    @Test
    fun download_cancelMidTransfer_failsWithTransferCancelled() = runBlocking {
        val payload = randomBytes(8 * 1024 * 1024)
        seedRemote("cancel-dl.bin" to payload)

        val dest = File(localTmp, "cancel-dl.bin")
        var cancelRequested = false
        val result = client.downloadFile("/cancel-dl.bin", dest.absolutePath) { received, _ ->
            if (!cancelRequested && received > 0) {
                cancelRequested = true
                client.cancelTransfer()
            }
        }

        assertTrue(result.isFailure, "cancelled download must fail")
        assertTrue(result.exceptionOrNull() is TransferCancelledException)
        assertTrue(dest.length() < payload.size.toLong(), "partial file should be smaller than source")
        assertTrue(!dest.exists() || dest.length() < payload.size.toLong(),
            "partial local file must be cleaned up after failed download")
    }

    // ------------------------------------------------------------------
    // Error paths
    // ------------------------------------------------------------------

    @Test
    fun errorPaths_failGracefully_notCrash() = runBlocking {
        // stat / download / list of a missing file
        assertTrue(client.getFileInfo("/no-such-file").isFailure)
        assertTrue(client.downloadFile("/no-such-file", File(localTmp, "x.bin").absolutePath).isFailure)
        assertTrue(client.listFiles("/no-such-dir").isFailure)

        // upload of a missing local file
        val missing = File(localTmp, "does-not-exist.bin")
        assertTrue(client.uploadFile(missing.absolutePath, "/nope.bin").isFailure)

        // cd into a file is an error
        seedRemote("plain.txt" to "hi".toByteArray())
        assertTrue(client.changeDirectory("/plain.txt").isFailure)

        // client still usable after all those errors
        assertTrue(client.listFiles("/").isSuccess)
    }

    @Test
    fun upload_nonExistentLocalFile_failsWithFileNotFound() = runBlocking {
        val result = client.uploadFile("/nonexistent/path.bin", "/dest.bin")
        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull() is java.io.FileNotFoundException)
    }
}
