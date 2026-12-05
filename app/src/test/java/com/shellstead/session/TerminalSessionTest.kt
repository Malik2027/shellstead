package com.shellstead.session

import com.jcraft.jsch.JSch
import com.jcraft.jsch.KeyPair as JschKeyPair
import com.shellstead.data.AuthType
import com.shellstead.data.ConnectionEntity
import com.shellstead.ssh.ForwardRule
import com.shellstead.ssh.ForwardType
import com.shellstead.ssh.InMemoryKnownHostStore
import com.shellstead.ssh.ReconnectPolicy
import com.shellstead.ssh.SshSessionManager
import com.shellstead.terminal.TerminalInput
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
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
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.security.KeyPairGenerator
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotSame
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.test.fail

class TerminalSessionTest {

    private class EchoShell : Command {
        private lateinit var input: InputStream
        private lateinit var output: OutputStream
        private lateinit var callback: ExitCallback

        override fun setInputStream(`in`: InputStream) { input = `in` }
        override fun setOutputStream(out: OutputStream) { output = out }
        override fun setErrorStream(err: OutputStream) {}
        override fun setExitCallback(callback: ExitCallback) { this.callback = callback }

        override fun start(channel: ChannelSession, env: Environment) {
            Thread {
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

        override fun destroy(channel: ChannelSession) {}
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val servers = mutableListOf<SshServer>()
    private val hostKey = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
    private val knownHosts = InMemoryKnownHostStore()
    private val fast = ReconnectPolicy(baseDelayMillis = 100, maxDelayMillis = 300, maxAttempts = 10)

    @After
    fun tearDown() {
        servers.forEach { runCatching { it.stop(true) } }
        scope.cancel()
    }

    private fun startServer(port: Int = 0, authorizedKeyLine: String? = null): SshServer {
        val sshd = SshServer.setUpDefaultServer()
        sshd.port = port
        sshd.keyPairProvider = KeyPairProvider { listOf(hostKey) }
        sshd.passwordAuthenticator = PasswordAuthenticator { _, pass, _ -> pass == "secret" }
        sshd.publickeyAuthenticator = PublickeyAuthenticator { _, key, _ ->
            authorizedKeyLine != null &&
                PublicKeyEntry.toString(key).split(" ").take(2) == authorizedKeyLine.split(" ").take(2)
        }
        sshd.forwardingFilter = org.apache.sshd.server.forward.AcceptAllForwardingFilter.INSTANCE
        sshd.shellFactory = ShellFactory { EchoShell() }
        sshd.start()
        servers.add(sshd)
        return sshd
    }

    private fun entity(port: Int, auth: AuthType = AuthType.PASSWORD, id: Long = 1, keyId: Long? = null) = ConnectionEntity(
        id = id, name = "srv-$id", host = "127.0.0.1", port = port, username = "u",
        authType = auth, keyId = keyId, useCompression = false, connectionTimeout = 3_000
    )

    private fun session(
        connection: ConnectionEntity,
        jump: ConnectionEntity? = null,
        forwards: List<ForwardRule> = emptyList(),
        keyLoader: suspend (Long) -> UnlockedKey? = { null }
    ) = TerminalSession(
        connection, scope, SshSessionManager(), knownHosts, keyLoader, fast,
        jumpLoader = { jump }, forwardLoader = { forwards }
    )

    /** Trusts every host-key prompt until the session is connected (a jump setup asks twice). */
    private suspend fun TerminalSession.approveHostKeysUntilConnected() {
        withTimeout(25_000) {
            while (state.value !is TerminalConnectionState.Connected) {
                if (state.value is TerminalConnectionState.ConfirmHostKey) resolveHostKey(true)
                if (state.value is TerminalConnectionState.Error) fail("unexpected error: ${(state.value as TerminalConnectionState.Error).message}")
                delay(20)
            }
        }
    }

    private suspend fun TerminalSession.await(timeoutMs: Long = 20_000, predicate: (TerminalConnectionState) -> Boolean) {
        withTimeout(timeoutMs) { state.first(predicate) }
    }

    private suspend fun TerminalSession.awaitScreen(text: String, timeoutMs: Long = 10_000) {
        withTimeout(timeoutMs) {
            while (!TerminalInput.extractText(screen.value, 0..60).contains(text)) delay(25)
        }
    }

    @Test
    fun passwordSession_asksThenConnectsAndShowsOutput() = runBlocking<Unit> {
        val s = session(entity(startServer().port))
        s.startOrRestart()
        s.await { it is TerminalConnectionState.NeedPassword }

        s.setPassword("secret")
        s.startOrRestart()
        s.await { it is TerminalConnectionState.ConfirmHostKey }
        s.resolveHostKey(true)
        s.await { it is TerminalConnectionState.Connected }

        s.sendText("hello-terminal\n")
        s.awaitScreen("hello-terminal")
        s.disconnect()
        s.await { it is TerminalConnectionState.Disconnected }
        assertIs<TerminalConnectionState.Disconnected>(s.state.value)
    }

    @Test
    fun rejectingTheHostKey_failsAndAllowsRetry() = runBlocking<Unit> {
        val s = session(entity(startServer().port))
        s.setPassword("secret")
        s.startOrRestart()
        s.await { it is TerminalConnectionState.ConfirmHostKey }
        s.resolveHostKey(false)
        s.await { it is TerminalConnectionState.Error }

        s.startOrRestart()
        s.await { it is TerminalConnectionState.ConfirmHostKey }
        s.resolveHostKey(true)
        s.await { it is TerminalConnectionState.Connected }
        s.disconnect()
    }

    @Test
    fun wrongPassword_isForgottenSoRetryAsksAgain() = runBlocking<Unit> {
        knownHosts.save(com.shellstead.ssh.KnownHost("x", "x", "x", "x")) // keep store non-empty; irrelevant host
        val s = session(entity(startServer().port))
        s.setPassword("nope")
        s.startOrRestart()
        s.await { it is TerminalConnectionState.ConfirmHostKey }
        s.resolveHostKey(true)
        s.await { it is TerminalConnectionState.Error }

        s.startOrRestart()
        s.await { it is TerminalConnectionState.NeedPassword }
    }

    @Test
    fun dropAndRecovery_keepsScreenAndPrintsNotice() = runBlocking<Unit> {
        val server = startServer()
        val port = server.port
        val s = session(entity(port))
        s.setPassword("secret")
        s.startOrRestart()
        s.await { it is TerminalConnectionState.ConfirmHostKey }
        s.resolveHostKey(true)
        s.await { it is TerminalConnectionState.Connected }
        s.sendText("before-drop\n")
        s.awaitScreen("before-drop")

        server.stop(true)
        s.await { it is TerminalConnectionState.Reconnecting }
        s.awaitScreen("before-drop") // history is still visible while reconnecting
        s.awaitScreen("Reconnecting")

        startServer(port)
        s.await { it is TerminalConnectionState.Connected }
        s.sendText("after-drop\n")
        s.awaitScreen("after-drop")
        s.disconnect()
    }

    @Test
    fun passphraseProtectedKey_asksForPassphraseThenConnects() = runBlocking<Unit> {
        val kp = JschKeyPair.genKeyPair(JSch(), JschKeyPair.RSA, 2048)
        val pem = ByteArrayOutputStream().also { kp.writePrivateKey(it, "pp".toByteArray()) }.toString("UTF-8")
        val pub = ByteArrayOutputStream().also { kp.writePublicKey(it, "t") }.toString("UTF-8").trim()
        val server = startServer(authorizedKeyLine = pub)

        val s = session(entity(server.port, AuthType.KEY, keyId = 7)) { UnlockedKey(pem, passphraseProtected = true) }
        s.startOrRestart()
        s.await { it is TerminalConnectionState.NeedPassphrase }

        s.setKeyPassphrase("pp")
        s.startOrRestart()
        s.await { it is TerminalConnectionState.ConfirmHostKey }
        s.resolveHostKey(true)
        s.await { it is TerminalConnectionState.Connected }
        s.disconnect()
    }

    @Test
    fun missingKey_reportsAClearError() = runBlocking<Unit> {
        val s = session(entity(startServer().port, AuthType.KEY, keyId = 99)) { null }
        s.startOrRestart()
        s.await { it is TerminalConnectionState.Error }
        assertTrue((s.state.value as TerminalConnectionState.Error).message.contains("no longer exists"))
    }

    // ---------------------------------------------------------------- jump hosts and forwards

    private fun startPasswordServer(password: String): SshServer {
        val sshd = startServer()
        sshd.passwordAuthenticator = PasswordAuthenticator { _, pass, _ -> pass == password }
        return sshd
    }

    @Test
    fun jumpSession_asksForTheTargetThenTheJumpPassword_andConnects() = runBlocking<Unit> {
        val jumpServer = startPasswordServer("jump-pw")
        val targetServer = startPasswordServer("target-pw")
        val jump = entity(jumpServer.port, id = 10).copy(name = "bastion")
        val s = session(entity(targetServer.port, id = 1).copy(jumpHostId = 10), jump = jump)

        s.startOrRestart()
        s.await { it is TerminalConnectionState.NeedPassword }
        s.setPassword("target-pw")
        s.startOrRestart()
        s.await { it is TerminalConnectionState.NeedJumpPassword }
        assertEquals("bastion", (s.state.value as TerminalConnectionState.NeedJumpPassword).hostName)

        s.setJumpPassword("jump-pw")
        s.startOrRestart()
        s.approveHostKeysUntilConnected()
        s.sendText("via-bastion\n")
        s.awaitScreen("via-bastion")
        s.disconnect()
    }

    @Test
    fun wrongJumpPassword_isForgotten_andOnlyTheJumpIsAskedAgain() = runBlocking<Unit> {
        val jumpServer = startPasswordServer("right")
        val targetServer = startPasswordServer("target-pw")
        val s = session(
            entity(targetServer.port, id = 1).copy(jumpHostId = 10),
            jump = entity(jumpServer.port, id = 10).copy(name = "bastion")
        )
        s.setPassword("target-pw")
        s.setJumpPassword("wrong")
        s.startOrRestart()
        withTimeout(20_000) {
            while (s.state.value !is TerminalConnectionState.Error) {
                if (s.state.value is TerminalConnectionState.ConfirmHostKey) s.resolveHostKey(true)
                delay(20)
            }
        }
        assertTrue((s.state.value as TerminalConnectionState.Error).message.contains("bastion"))

        s.startOrRestart()
        s.await { it is TerminalConnectionState.NeedJumpPassword }
    }

    @Test
    fun passphraseProtectedJumpKey_asksForItsPassphrase() = runBlocking<Unit> {
        val kp = JschKeyPair.genKeyPair(JSch(), JschKeyPair.RSA, 2048)
        val pem = ByteArrayOutputStream().also { kp.writePrivateKey(it, "pp".toByteArray()) }.toString("UTF-8")
        val pub = ByteArrayOutputStream().also { kp.writePublicKey(it, "t") }.toString("UTF-8").trim()
        val jumpServer = startServer(authorizedKeyLine = pub)
        val targetServer = startPasswordServer("target-pw")
        val jump = entity(jumpServer.port, AuthType.KEY, id = 10, keyId = 7).copy(name = "bastion")
        val s = session(entity(targetServer.port, id = 1).copy(jumpHostId = 10), jump = jump) {
            UnlockedKey(pem, passphraseProtected = true)
        }
        s.setPassword("target-pw")
        s.startOrRestart()
        s.await { it is TerminalConnectionState.NeedJumpPassphrase }

        s.setJumpPassphrase("pp")
        s.startOrRestart()
        s.approveHostKeysUntilConnected()
        s.disconnect()
    }

    @Test
    fun missingJumpHost_andChainedJumpHost_reportClearErrors() = runBlocking<Unit> {
        val target = entity(startServer().port, id = 1).copy(jumpHostId = 10)
        val missing = session(target, jump = null)
        missing.setPassword("secret")
        missing.startOrRestart()
        missing.await { it is TerminalConnectionState.Error }
        assertTrue((missing.state.value as TerminalConnectionState.Error).message.contains("no longer exists"))

        val chained = session(target, jump = entity(22, id = 10).copy(jumpHostId = 99, name = "mid"))
        chained.setPassword("secret")
        chained.startOrRestart()
        chained.await { it is TerminalConnectionState.Error }
        assertTrue((chained.state.value as TerminalConnectionState.Error).message.contains("uses a jump host itself"))
    }

    @Test
    fun portForwards_areStartedAndReportedOnTheTerminal() = runBlocking<Unit> {
        val server = startServer()
        val port = java.net.ServerSocket(0).use { it.localPort }
        val s = session(
            entity(server.port),
            forwards = listOf(ForwardRule(ForwardType.LOCAL, "127.0.0.1", port, "127.0.0.1", 9))
        )
        s.setPassword("secret")
        s.startOrRestart()
        s.approveHostKeysUntilConnected()
        s.awaitScreen("1 port forward active")
        // the forwarded port really is listening
        java.net.Socket().use { it.connect(java.net.InetSocketAddress("127.0.0.1", port), 2_000) }
        s.disconnect()
    }

    @Test
    fun anInvalidSavedForward_isRefusedBeforeConnecting() = runBlocking<Unit> {
        val s = session(
            entity(startServer().port),
            forwards = listOf(ForwardRule(ForwardType.LOCAL, "0.0.0.0", 9000, "x", 1))
        )
        s.setPassword("secret")
        s.startOrRestart()
        s.await { it is TerminalConnectionState.Error }
        assertTrue((s.state.value as TerminalConnectionState.Error).message.startsWith("Invalid port forward"))
    }

    @Test
    fun registry_reusesLiveSessionsAndReplacesClosedOnes() {
        val created = mutableListOf<TerminalSession>()
        var lastCount = -1
        val registry = SessionRegistry(
            createSession = { c -> session(c).also { created.add(it) } },
            onCountChanged = { lastCount = it }
        )
        val a = registry.open(entity(22, id = 1))
        assertSame(a, registry.open(entity(22, id = 1)), "same connection must return the same tab")
        val b = registry.open(entity(22, id = 2))
        assertEquals(2, registry.sessions.value.size)
        assertEquals(2, lastCount)

        registry.close(1)
        assertTrue(a.isClosed)
        assertEquals(listOf(b), registry.sessions.value)
        assertEquals(1, lastCount)

        val a2 = registry.open(entity(22, id = 1))
        assertNotSame(a, a2)
        registry.closeAll()
        assertEquals(0, registry.sessions.value.size)
        assertEquals(0, lastCount)
    }
}
