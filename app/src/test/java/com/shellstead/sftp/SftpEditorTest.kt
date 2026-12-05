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
import java.io.IOException
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import java.security.KeyPairGenerator
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class SftpEditorTest {
    private lateinit var sshd: SshServer
    private lateinit var serverRoot: File
    private lateinit var session: Session
    private lateinit var client: SftpClient
    private lateinit var editor: SftpEditor

    @Before
    fun setUp() {
        serverRoot = Files.createTempDirectory("edit-remote").toFile()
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
        editor = SftpEditor(client)
    }

    @After
    fun tearDown() {
        runCatching { client.disconnect() }; runCatching { session.disconnect() }; runCatching { sshd.stop(true) }
        serverRoot.deleteRecursively()
    }

    private fun load(path: String) = runBlocking { editor.load(path) }
    private fun save(path: String, doc: EditableText, text: String) = runBlocking { editor.save(path, doc, text) }

    @Test
    fun `a file is loaded, edited and saved`() {
        File(serverRoot, "notes.txt").writeText("line one\nline two\n")
        val doc = load("/notes.txt").getOrThrow()
        assertEquals("line one\nline two\n", doc.text)

        assertTrue(save("/notes.txt", doc, "line one\nline 2\nline three\n").isSuccess)
        assertEquals("line one\nline 2\nline three\n", File(serverRoot, "notes.txt").readText())
    }

    @Test
    fun `saving unchanged text leaves the file byte for byte identical`() {
        val original = "café\r\nsecond\r\n".toByteArray()
        File(serverRoot, "w.txt").writeBytes(original)
        val doc = load("/w.txt").getOrThrow()
        assertTrue(save("/w.txt", doc, doc.text).isSuccess)
        assertContentEquals(original, File(serverRoot, "w.txt").readBytes())
    }

    @Test
    fun `permissions survive an edit because the file is overwritten in place`() {
        val f = File(serverRoot, "script.sh").apply { writeText("#!/bin/sh\necho hi\n") }
        val perms = runCatching { Files.setPosixFilePermissions(f.toPath(), PosixFilePermissions.fromString("rwxr-x---")) }
        val doc = load("/script.sh").getOrThrow()
        assertTrue(save("/script.sh", doc, "#!/bin/sh\necho edited\n").isSuccess)
        assertEquals("#!/bin/sh\necho edited\n", f.readText())
        if (perms.isSuccess) assertEquals("rwxr-x---", PosixFilePermissions.toString(Files.getPosixFilePermissions(f.toPath())))
    }

    @Test
    fun `a file changed by someone else is not overwritten`() {
        val f = File(serverRoot, "shared.txt").apply { writeText("original\n") }
        val doc = load("/shared.txt").getOrThrow()
        f.writeText("someone else's longer change\n")                       // changes size

        val result = save("/shared.txt", doc, "my edit\n")
        assertIs<EditConflictException>(result.exceptionOrNull())
        assertEquals("someone else's longer change\n", f.readText(), "their change must survive")
    }

    @Test
    fun `binary invalid and oversized files are refused with a reason`() {
        File(serverRoot, "bin").writeBytes(byteArrayOf(1, 0, 2))
        File(serverRoot, "latin1.txt").writeBytes("café".toByteArray(Charsets.ISO_8859_1))
        File(serverRoot, "huge.txt").writeBytes(ByteArray(TextEdit.MAX_BYTES + 10) { 'a'.code.toByte() })
        File(serverRoot, "dir").mkdir()

        assertTrue(load("/bin").exceptionOrNull()!!.message!!.contains("binary"))
        assertTrue(load("/latin1.txt").exceptionOrNull()!!.message!!.contains("UTF-8"))
        assertTrue(load("/huge.txt").exceptionOrNull()!!.message!!.contains("256 KB"))
        assertTrue(load("/dir").exceptionOrNull()!!.message!!.contains("folder"))
        assertTrue(load("/missing.txt").isFailure)
    }

    @Test
    fun `an edit that grows past the limit is refused and the file is untouched`() {
        File(serverRoot, "g.txt").writeText("small\n")
        val doc = load("/g.txt").getOrThrow()
        val e = save("/g.txt", doc, "x".repeat(TextEdit.MAX_BYTES + 1)).exceptionOrNull()
        assertIs<IllegalArgumentException>(e)
        assertEquals("small\n", File(serverRoot, "g.txt").readText())
    }

    @Test
    fun `a read cannot be tricked past the limit by a server that lies about size`() {
        val sink = LimitedOutputStream(100)
        sink.write(ByteArray(100))
        assertIs<IOException>(runCatching { sink.write(1) }.exceptionOrNull())
        val sink2 = LimitedOutputStream(100)
        assertIs<IOException>(runCatching { sink2.write(ByteArray(101), 0, 101) }.exceptionOrNull())
        assertEquals(0, sink2.size, "nothing is kept from an oversized write")
    }
}
