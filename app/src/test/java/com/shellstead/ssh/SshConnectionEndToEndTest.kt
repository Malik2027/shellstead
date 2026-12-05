package com.shellstead.ssh

import com.shellstead.crypto.AesGcmKeyCipher
import com.shellstead.data.AuthType
import com.shellstead.data.ConnectionEntity
import com.shellstead.data.KeyType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.apache.sshd.common.config.keys.PublicKeyEntry
import org.apache.sshd.common.keyprovider.KeyPairProvider
import org.apache.sshd.server.Environment
import org.apache.sshd.server.ExitCallback
import org.apache.sshd.server.SshServer
import org.apache.sshd.server.auth.password.PasswordAuthenticator
import org.apache.sshd.server.auth.pubkey.PublickeyAuthenticator
import org.apache.sshd.server.channel.ChannelSession
import org.apache.sshd.server.command.Command
import org.apache.sshd.server.shell.ShellFactory
import org.junit.After
import org.junit.Before
import org.junit.Test
import java.io.InputStream
import java.io.OutputStream
import java.security.KeyPair
import java.security.KeyPairGenerator
import javax.crypto.KeyGenerator
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * Drives the real [SshConnection] against an embedded Apache MINA sshd:
 * host-key TOFU, key auth with encrypted-at-rest keys, and bounded output delivery.
 */
class SshConnectionEndToEndTest {

    companion object {
        private const val USER = "e2e"
        private const val PASS = "e2e-pass"
        private const val FLOOD_BYTES = 3 * 1024 * 1024
    }

    /** Echoes everything it receives (stdin -> stdout). */
    private class EchoShell : Command {
        private lateinit var input: InputStream
        private lateinit var output: OutputStream
        private lateinit var callback: ExitCallback
        private var thread: Thread? = null

        override fun setInputStream(`in`: InputStream) { input = `in` }
        override fun setOutputStream(out: OutputStream) { output = out }
        override fun setErrorStream(err: OutputStream) {}
        override fun setExitCallback(callback: ExitCallback) { this.callback = callback }

        override fun start(channel: ChannelSession, env: Environment) {
            thread = Thread {
                try {
                    val buf = ByteArray(1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        output.write(buf, 0, n)
                        output.flush()
                    }
                } catch (_: Exception) {
                } finally {
                    callback.onExit(0)
                }
            }.apply { isDaemon = true; start() }
        }

        override fun destroy(channel: ChannelSession) { thread?.interrupt() }
    }

    /** Writes [FLOOD_BYTES] of 'x' as fast as the channel window allows, then exits. */
    private class FloodShell : Command {
        private lateinit var output: OutputStream
        private lateinit var callback: ExitCallback

        override fun setInputStream(`in`: InputStream) {}
        override fun setOutputStream(out: OutputStream) { output = out }
        override fun setErrorStream(err: OutputStream) {}
        override fun setExitCallback(callback: ExitCallback) { this.callback = callback }

        override fun start(channel: ChannelSession, env: Environment) {
            Thread {
                try {
                    val chunk = ByteArray(16 * 1024) { 'x'.code.toByte() }
                    var sent = 0
                    while (sent < FLOOD_BYTES) {
                        val n = minOf(chunk.size, FLOOD_BYTES - sent)
                        output.write(chunk, 0, n)
                        sent += n
                    }
                    output.flush()
                } catch (_: Exception) {
                } finally {
                    callback.onExit(0)
                }
            }.apply { isDaemon = true; start() }
        }

        override fun destroy(channel: ChannelSession) {}
    }

    private val servers = mutableListOf<SshServer>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private fun hostKeyPair(): KeyPair =
        KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()

    private fun startServer(
        hostKey: KeyPair = hostKeyPair(),
        shell: ShellFactory = ShellFactory { EchoShell() },
        authorizedPublicKeyLine: String? = null
    ): SshServer {
        val sshd = SshServer.setUpDefaultServer()
        sshd.port = 0
        sshd.keyPairProvider = KeyPairProvider { listOf(hostKey) }
        sshd.passwordAuthenticator = PasswordAuthenticator { user, pass, _ -> user == USER && pass == PASS }
        sshd.publickeyAuthenticator = PublickeyAuthenticator { user, key, _ ->
            val presented = PublicKeyEntry.toString(key).split(" ").take(2)
            val allowed = authorizedPublicKeyLine?.split(" ")?.take(2)
            user == USER && allowed != null && presented == allowed
        }
        sshd.shellFactory = shell
        sshd.start()
        servers.add(sshd)
        return sshd
    }

    @After
    fun tearDown() {
        servers.forEach { runCatching { it.stop(true) } }
        scope.cancel()
    }

    private class Prompts(var answer: Boolean = true) {
        val seen = mutableListOf<HostKeyPrompt>()
        fun handler() = HostKeyPromptHandler { seen.add(it); answer }
    }

    private fun entity(port: Int, auth: AuthType) = ConnectionEntity(
        id = 1, name = "e2e", host = "127.0.0.1", port = port, username = USER,
        authType = auth, useCompression = false, connectionTimeout = 15_000
    )

    private fun passwordConn(port: Int, verifier: HostKeyVerifier, password: String = PASS) =
        SshConnection(entity(port, AuthType.PASSWORD), verifier, password = password)

    // ---------------------------------------------------------------- host keys

    @Test
    fun firstConnection_promptsThenPersistsHostKey() = runBlocking<Unit> {
        val sshd = startServer()
        val store = InMemoryKnownHostStore()
        val prompts = Prompts(true)

        val conn = passwordConn(sshd.port, HostKeyVerifier(store, prompts.handler()))
        val result = conn.connect(scope)

        assertTrue(result.isSuccess, "got: ${result.exceptionOrNull()}")
        assertTrue(conn.isConnected)
        assertEquals(1, prompts.seen.size)
        assertTrue(prompts.seen[0].fingerprint.startsWith("SHA256:"))
        assertEquals(1, store.all().size)
        conn.disconnect()
    }

    @Test
    fun slowUserApprovingHostKey_doesNotTriggerConnectionTimeout() = runBlocking<Unit> {
        val sshd = startServer()
        val slowHandler = HostKeyPromptHandler { Thread.sleep(13_000); true }
        val conn = SshConnection(
            entity(sshd.port, AuthType.PASSWORD).copy(connectionTimeout = 10_000),
            HostKeyVerifier(InMemoryKnownHostStore(), slowHandler),
            password = PASS
        )
        val result = conn.connect(scope)
        assertTrue(result.isSuccess, "a user taking 13s to approve must not time out: ${result.exceptionOrNull()}")
        conn.disconnect()
    }

    @Test
    fun secondConnection_withSameHostKey_doesNotPrompt() = runBlocking<Unit> {
        val sshd = startServer()
        val store = InMemoryKnownHostStore()
        val prompts = Prompts(true)

        passwordConn(sshd.port, HostKeyVerifier(store, prompts.handler())).also {
            assertTrue(it.connect(scope).isSuccess)
            it.disconnect()
        }
        passwordConn(sshd.port, HostKeyVerifier(store, prompts.handler())).also {
            assertTrue(it.connect(scope).isSuccess)
            it.disconnect()
        }

        assertEquals(1, prompts.seen.size, "known host must not be prompted again")
    }

    @Test
    fun rejectedHostKey_failsBeforeAnyCredentialIsSent() = runBlocking<Unit> {
        var authAttempts = 0
        val sshd = startServer()
        val original = sshd.passwordAuthenticator
        sshd.passwordAuthenticator = PasswordAuthenticator { u, p, s -> authAttempts++; original.authenticate(u, p, s) }
        val store = InMemoryKnownHostStore()

        val conn = passwordConn(sshd.port, HostKeyVerifier(store, Prompts(false).handler()))
        val result = conn.connect(scope)

        assertTrue(result.isFailure)
        val e = assertIs<HostKeyException>(result.exceptionOrNull())
        assertEquals(HostKeyFailure.REJECTED_BY_USER, e.failure)
        assertEquals(0, authAttempts, "password must not be sent to an untrusted host")
        assertTrue(store.all().isEmpty())
        assertFalse(conn.isConnected)
    }

    @Test
    fun changedHostKey_isRefusedWithoutPromptAndWithoutSendingPassword() = runBlocking<Unit> {
        val first = startServer()
        val store = InMemoryKnownHostStore()
        passwordConn(first.port, HostKeyVerifier(store, Prompts(true).handler())).also {
            assertTrue(it.connect(scope).isSuccess)
            it.disconnect()
        }
        // Same host:port identity is simulated by re-keying the stored entry onto a new server's port.
        val trusted = store.all().single()
        first.stop(true)
        val impostor = startServer(hostKey = hostKeyPair())
        store.remove(trusted.hostId)
        store.save(trusted.copy(hostId = "[127.0.0.1]:${impostor.port}"))

        var authAttempts = 0
        val original = impostor.passwordAuthenticator
        impostor.passwordAuthenticator = PasswordAuthenticator { u, p, s -> authAttempts++; original.authenticate(u, p, s) }
        val prompts = Prompts(true)

        val result = passwordConn(impostor.port, HostKeyVerifier(store, prompts.handler())).connect(scope)

        assertTrue(result.isFailure)
        val e = assertIs<HostKeyException>(result.exceptionOrNull())
        assertEquals(HostKeyFailure.CHANGED, e.failure)
        assertTrue(prompts.seen.isEmpty(), "must not offer to trust a changed key")
        assertEquals(0, authAttempts)
    }

    // ---------------------------------------------------------------- auth

    @Test
    fun wrongPassword_fails() = runBlocking<Unit> {
        val sshd = startServer()
        val result = passwordConn(
            sshd.port, HostKeyVerifier(InMemoryKnownHostStore(), Prompts(true).handler()), password = "nope"
        ).connect(scope)
        assertTrue(result.isFailure)
        assertFalse(result.exceptionOrNull() is HostKeyException)
    }

    @Test
    fun keyAuth_withEncryptedAtRestKey_connects_forEveryKeyType() = runBlocking<Unit> {
        val aes = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val cipher = AesGcmKeyCipher { aes }

        val failures = mutableListOf<String>()
        // Ed25519 is covered in SshKeyGeneratorTest: the embedded sshd has no EdDSA support to verify against.
        for (type in listOf(KeyType.RSA_2048, KeyType.ECDSA_256)) {
            val generated = SshKeyGenerator.generate(type)
            val storedBlob = cipher.encrypt(generated.privateKeyPem)
            assertFalse(storedBlob.contains("PRIVATE KEY"), "$type: stored form must be opaque")

            val sshd = startServer(authorizedPublicKeyLine = generated.publicKeyLine)
            val conn = SshConnection(
                entity(sshd.port, AuthType.KEY),
                HostKeyVerifier(InMemoryKnownHostStore(), Prompts(true).handler()),
                privateKeyPem = cipher.decrypt(storedBlob)
            )
            val result = conn.connect(scope)
            if (result.isFailure) failures.add("$type: ${result.exceptionOrNull()}")
            conn.disconnect()
        }
        assertTrue(failures.isEmpty(), "key auth failed for: $failures")
    }

    @Test
    fun keyAuth_withImportedPassphraseProtectedKey_connectsOnlyWithCorrectPassphrase() = runBlocking<Unit> {
        val kp = com.jcraft.jsch.KeyPair.genKeyPair(com.jcraft.jsch.JSch(), com.jcraft.jsch.KeyPair.RSA, 2048)
        val pem = java.io.ByteArrayOutputStream().also { kp.writePrivateKey(it, "s3cret".toByteArray()) }.toString("UTF-8")
        val publicLine = java.io.ByteArrayOutputStream().also { kp.writePublicKey(it, "t") }.toString("UTF-8").trim()
        val imported = SshKeyImporter.import(pem, "s3cret").getOrThrow()
        assertTrue(imported.passphraseProtected)
        val sshd = startServer(authorizedPublicKeyLine = publicLine)

        fun conn(passphrase: String?) = SshConnection(
            entity(sshd.port, AuthType.KEY),
            HostKeyVerifier(InMemoryKnownHostStore(), Prompts(true).handler()),
            privateKeyPem = imported.privateKeyPem,
            keyPassphrase = passphrase
        )

        assertTrue(conn(null).connect(scope).isFailure, "protected key without passphrase must fail")
        assertTrue(conn("wrong").connect(scope).isFailure, "wrong passphrase must fail")
        repeat(20) { i ->
            val result = conn("wrong-$i").connect(scope)
            assertTrue(result.isFailure, "wrong passphrase attempt $i must fail without crashing")
        }
        val ok = conn("s3cret")
        assertTrue(ok.connect(scope).isSuccess)
        ok.disconnect()
    }

    @Test
    fun keyAuth_withUnauthorizedKey_fails() = runBlocking<Unit> {
        val authorized = SshKeyGenerator.generate(KeyType.ED25519)
        val other = SshKeyGenerator.generate(KeyType.ED25519)
        val sshd = startServer(authorizedPublicKeyLine = authorized.publicKeyLine)

        val result = SshConnection(
            entity(sshd.port, AuthType.KEY),
            HostKeyVerifier(InMemoryKnownHostStore(), Prompts(true).handler()),
            privateKeyPem = other.privateKeyPem
        ).connect(scope)

        assertTrue(result.isFailure)
    }

    @Test
    fun keyAuth_withoutPrivateKey_failsCleanly() = runBlocking<Unit> {
        val sshd = startServer()
        val result = SshConnection(
            entity(sshd.port, AuthType.KEY),
            HostKeyVerifier(InMemoryKnownHostStore(), Prompts(true).handler())
        ).connect(scope)
        assertIs<IllegalArgumentException>(result.exceptionOrNull())
    }

    @Test
    fun agentAuth_isRejected() = runBlocking<Unit> {
        val sshd = startServer()
        val result = SshConnection(
            entity(sshd.port, AuthType.AGENT),
            HostKeyVerifier(InMemoryKnownHostStore(), Prompts(true).handler())
        ).connect(scope)
        assertIs<IllegalArgumentException>(result.exceptionOrNull())
    }

    // ---------------------------------------------------------------- I/O

    @Test
    fun shell_roundTripsInputToOutput() = runBlocking<Unit> {
        val sshd = startServer()
        val conn = passwordConn(sshd.port, HostKeyVerifier(InMemoryKnownHostStore(), Prompts(true).handler()))
        assertTrue(conn.connect(scope).isSuccess)

        conn.sendCommand("hello-world\n")

        val received = StringBuilder()
        withTimeout(10_000) {
            conn.observeOutput().first {
                received.append(String(it))
                received.contains("hello-world")
            }
        }
        conn.disconnect()
    }

    @Test
    fun largeOutput_isDeliveredCompletelyThroughBoundedChannel() = runBlocking<Unit> {
        val sshd = startServer(shell = ShellFactory { FloodShell() })
        val conn = passwordConn(sshd.port, HostKeyVerifier(InMemoryKnownHostStore(), Prompts(true).handler()))
        assertTrue(conn.connect(scope).isSuccess)

        val chunks = withTimeout(60_000) { conn.observeOutput().toList() }

        assertEquals(FLOOD_BYTES, chunks.sumOf { it.size }, "no bytes may be dropped under backpressure")
        assertFalse(conn.isConnected)
    }

    @Test
    fun disconnect_completesTheOutputFlow() = runBlocking<Unit> {
        val sshd = startServer()
        val conn = passwordConn(sshd.port, HostKeyVerifier(InMemoryKnownHostStore(), Prompts(true).handler()))
        assertTrue(conn.connect(scope).isSuccess)

        conn.disconnect()

        withTimeout(5_000) { conn.observeOutput().toList() }
        assertFalse(conn.isConnected)
    }
}
