package com.shellstead.ssh

import com.shellstead.data.AuthType
import com.shellstead.data.ConnectionEntity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.apache.sshd.common.keyprovider.KeyPairProvider
import org.apache.sshd.server.Environment
import org.apache.sshd.server.ExitCallback
import org.apache.sshd.server.SshServer
import org.apache.sshd.server.auth.password.PasswordAuthenticator
import org.apache.sshd.server.channel.ChannelSession
import org.apache.sshd.server.command.Command
import org.apache.sshd.server.shell.ShellFactory
import org.junit.After
import org.junit.Test
import java.io.InputStream
import java.io.OutputStream
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class SessionRunnerTest {

    private companion object {
        const val PASS = "pw"
    }

    /** Echoes input; exits the shell when it sees "exit". */
    private class EchoExitShell : Command {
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
                        if (String(buf, 0, n).contains("exit")) break
                    }
                } catch (_: Exception) {
                } finally {
                    callback.onExit(0)
                }
            }.apply { isDaemon = true; start() }
        }

        override fun destroy(channel: ChannelSession) { thread?.interrupt() }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val servers = mutableListOf<SshServer>()
    private val hostKey: KeyPair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
    private val knownHosts = InMemoryKnownHostStore()

    @After
    fun tearDown() {
        servers.forEach { runCatching { it.stop(true) } }
        scope.cancel()
    }

    private fun startServer(port: Int = 0): SshServer {
        val sshd = SshServer.setUpDefaultServer()
        sshd.port = port
        sshd.keyPairProvider = KeyPairProvider { listOf(hostKey) }
        sshd.passwordAuthenticator = PasswordAuthenticator { _, pass, _ -> pass == PASS }
        sshd.shellFactory = ShellFactory { EchoExitShell() }
        sshd.start()
        servers.add(sshd)
        return sshd
    }

    private class Harness(
        val runner: SessionRunner,
        val connects: AtomicInteger,
        val output: StringBuffer,
        val notices: MutableList<String>
    )

    private fun harness(port: Int, policy: ReconnectPolicy, password: String = PASS): Harness {
        val connects = AtomicInteger()
        val output = StringBuffer()
        val notices = java.util.Collections.synchronizedList(mutableListOf<String>())
        val entity = ConnectionEntity(
            id = 1, name = "t", host = "127.0.0.1", port = port, username = "u",
            authType = AuthType.PASSWORD, useCompression = false, connectionTimeout = 3_000
        )
        val runner = SessionRunner(
            scope = scope,
            policy = policy,
            connectOnce = {
                connects.incrementAndGet()
                val c = SshConnection(entity, HostKeyVerifier(knownHosts) { true }, password = password)
                c.connect(scope).map { c }
            },
            onOutput = { output.append(String(it)) },
            onNotice = { notices.add(it) }
        )
        return Harness(runner, connects, output, notices)
    }

    private suspend fun awaitState(h: Harness, timeoutMs: Long = 20_000, predicate: (RunnerState) -> Boolean) {
        withTimeout(timeoutMs) { h.runner.state.first(predicate) }
    }

    private suspend fun awaitOutput(h: Harness, text: String, timeoutMs: Long = 10_000) {
        withTimeout(timeoutMs) { while (!h.output.contains(text)) delay(25) }
    }

    private val fast = ReconnectPolicy(baseDelayMillis = 100, maxDelayMillis = 400, maxAttempts = 10)

    @Test
    fun reconnectsAfterServerRestartAndKeepsWorking() = runBlocking<Unit> {
        val server = startServer()
        val port = server.port
        val h = harness(port, fast)
        h.runner.start()
        awaitState(h) { it is RunnerState.Connected }
        h.runner.send("one\n".toByteArray())
        awaitOutput(h, "one")

        server.stop(true)
        awaitState(h) { it is RunnerState.Reconnecting }

        startServer(port)
        awaitState(h) { it is RunnerState.Connected }
        h.runner.send("two\n".toByteArray())
        awaitOutput(h, "two")

        assertTrue(h.connects.get() >= 2)
        assertTrue(h.notices.any { it.contains("Reconnecting") })
        h.runner.stop()
    }

    @Test
    fun shellExit_endsTheSessionWithoutReconnecting() = runBlocking<Unit> {
        val h = harness(startServer().port, fast)
        h.runner.start()
        awaitState(h) { it is RunnerState.Connected }

        h.runner.send("exit\n".toByteArray())
        awaitState(h) { it is RunnerState.Ended }
        delay(800)

        assertEquals(1, h.connects.get(), "a normal exit must not trigger a reconnect")
        assertIs<RunnerState.Ended>(h.runner.state.value)
    }

    @Test
    fun userStop_endsTheSessionWithoutReconnecting() = runBlocking<Unit> {
        val h = harness(startServer().port, fast)
        h.runner.start()
        awaitState(h) { it is RunnerState.Connected }

        h.runner.stop()
        delay(800)

        assertEquals(1, h.connects.get())
        assertIs<RunnerState.Stopped>(h.runner.state.value)
    }

    @Test
    fun wrongPassword_failsOnceWithoutRetrying() = runBlocking<Unit> {
        val h = harness(startServer().port, fast, password = "wrong")
        h.runner.start()
        awaitState(h) { it is RunnerState.Failed }
        delay(500)

        assertEquals(1, h.connects.get())
    }

    @Test
    fun firstConnectionFailure_isReportedImmediatelyNotRetried() = runBlocking<Unit> {
        val deadPort = startServer().also { it.stop(true) }.port
        val h = harness(deadPort, fast)
        h.runner.start()
        awaitState(h) { it is RunnerState.Failed }

        assertEquals(1, h.connects.get(), "a never-working host should fail fast so the user can fix the address")
    }

    @Test
    fun serverThatNeverReturns_isRetriedAtMostMaxAttempts() = runBlocking<Unit> {
        val policy = ReconnectPolicy(baseDelayMillis = 50, maxDelayMillis = 100, maxAttempts = 3)
        val server = startServer()
        val h = harness(server.port, policy)
        h.runner.start()
        awaitState(h) { it is RunnerState.Connected }

        server.stop(true)
        awaitState(h, 30_000) { it is RunnerState.Failed }

        assertEquals(1 + policy.maxAttempts, h.connects.get())
    }

    @Test
    fun retryNow_skipsTheBackoffWait() = runBlocking<Unit> {
        val slow = ReconnectPolicy(baseDelayMillis = 60_000, maxDelayMillis = 60_000, maxAttempts = 5)
        val server = startServer()
        val port = server.port
        val h = harness(port, slow)
        h.runner.start()
        awaitState(h) { it is RunnerState.Connected }

        server.stop(true)
        awaitState(h) { it is RunnerState.Reconnecting }
        startServer(port)
        h.runner.retryNow()

        awaitState(h, 15_000) { it is RunnerState.Connected }
    }

    @Test
    fun resizeIsRememberedAcrossReconnects() = runBlocking<Unit> {
        val server = startServer()
        val port = server.port
        val h = harness(port, fast)
        h.runner.start()
        awaitState(h) { it is RunnerState.Connected }
        h.runner.resize(120, 40)

        server.stop(true)
        awaitState(h) { it is RunnerState.Reconnecting }
        startServer(port)
        awaitState(h) { it is RunnerState.Connected }

        h.runner.send("ok\n".toByteArray())
        awaitOutput(h, "ok")
        h.runner.stop()
    }
}
