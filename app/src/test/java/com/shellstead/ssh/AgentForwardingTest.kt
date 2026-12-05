package com.shellstead.ssh

import com.shellstead.data.AuthType
import com.shellstead.data.ConnectionEntity
import com.shellstead.data.KeyType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.apache.sshd.common.config.keys.PublicKeyEntry
import org.apache.sshd.common.keyprovider.KeyPairProvider
import org.apache.sshd.common.session.Session
import org.apache.sshd.common.util.net.SshdSocketAddress
import org.apache.sshd.server.Environment
import org.apache.sshd.server.ExitCallback
import org.apache.sshd.server.SshServer
import org.apache.sshd.server.auth.password.PasswordAuthenticator
import org.apache.sshd.server.auth.pubkey.PublickeyAuthenticator
import org.apache.sshd.server.channel.ChannelSession
import org.apache.sshd.server.command.Command
import org.apache.sshd.server.forward.ForwardingFilter
import org.apache.sshd.server.shell.ShellFactory
import org.junit.After
import org.junit.Test
import java.io.InputStream
import java.io.OutputStream
import java.security.KeyPairGenerator
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AgentForwardingTest {

    // ---------------------------------------------------------------- pure rules
    @Test
    fun `forwarding is only valid with key authentication`() {
        assertNull(AgentForwardingRules.problem(AuthType.KEY, true))
        assertNull(AgentForwardingRules.problem(AuthType.PASSWORD, false))
        assertNull(AgentForwardingRules.problem(AuthType.KEY, false))
        assertNotNull(AgentForwardingRules.problem(AuthType.PASSWORD, true))
        assertNotNull(AgentForwardingRules.problem(AuthType.AGENT, true))
    }

    @Test
    fun `a connection forwards only when enabled, key based, and a key is loaded`() {
        for (enabled in listOf(true, false)) for (auth in AuthType.entries) for (loaded in listOf(true, false)) {
            val expected = enabled && auth == AuthType.KEY && loaded
            assertEquals(expected, AgentForwardingRules.shouldForward(enabled, auth, loaded), "enabled=$enabled auth=$auth loaded=$loaded")
        }
    }

    @Test
    fun `the warning names the risk`() {
        assertTrue(AgentForwardingRules.WARNING.contains("admin"))
        assertTrue(AgentForwardingRules.WARNING.contains("trust"))
    }

    // ---------------------------------------------------------------- against a real server
    private val servers = mutableListOf<SshServer>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @After
    fun tearDown() {
        servers.forEach { runCatching { it.stop(true) } }
        scope.cancel()
    }

    private class IdleShell : Command {
        private lateinit var callback: ExitCallback
        override fun setInputStream(`in`: InputStream) {}
        override fun setOutputStream(out: OutputStream) {}
        override fun setErrorStream(err: OutputStream) {}
        override fun setExitCallback(callback: ExitCallback) { this.callback = callback }
        override fun start(channel: ChannelSession, env: Environment) {}
        override fun destroy(channel: ChannelSession) {}
    }

    /** Counts how often a client asks to forward its agent. */
    private class CountingFilter(val asked: AtomicInteger) : ForwardingFilter {
        override fun canForwardAgent(session: Session, requestType: String): Boolean { asked.incrementAndGet(); return false }
        override fun canForwardX11(session: Session, requestType: String) = false
        override fun canListen(address: SshdSocketAddress, session: Session) = false
        override fun canConnect(type: org.apache.sshd.server.forward.TcpForwardingFilter.Type, address: SshdSocketAddress, session: Session) = false
    }

    private fun startServer(authorizedKeyLine: String, asked: AtomicInteger): SshServer {
        val hostKey = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        return SshServer.setUpDefaultServer().apply {
            port = 0
            keyPairProvider = KeyPairProvider { listOf(hostKey) }
            passwordAuthenticator = PasswordAuthenticator { u, p, _ -> u == "u" && p == "p" }
            publickeyAuthenticator = PublickeyAuthenticator { u, key, _ ->
                u == "u" && PublicKeyEntry.toString(key).split(" ").take(2) == authorizedKeyLine.split(" ").take(2)
            }
            shellFactory = ShellFactory { IdleShell() }
            forwardingFilter = CountingFilter(asked)
            // Without an agent factory the server never even consults the filter, which would make
            // every "not asked" assertion here pass whatever the client does.
            agentFactory = org.apache.sshd.agent.local.ProxyAgentFactory()
            start()
            servers.add(this)
        }
    }

    private fun entity(port: Int, auth: AuthType, forward: Boolean) = ConnectionEntity(
        id = 1, name = "t", host = "127.0.0.1", port = port, username = "u",
        authType = auth, useAgentForwarding = forward, useCompression = false, connectionTimeout = 15_000
    )

    private fun connect(conn: SshConnection): Result<Unit> {
        val result = runBlocking { conn.connect(scope) }
        result.exceptionOrNull()?.let { throw AssertionError("connect failed: $it", it) }
        Thread.sleep(1000)   // give the server a moment to process the channel request
        return result
    }

    private val trustAll = { HostKeyVerifier(InMemoryKnownHostStore(), HostKeyPromptHandler { true }) }

    @Test
    fun `a key connection with forwarding on asks the server to forward the agent`() {
        val key = SshKeyGenerator.generate(KeyType.ECDSA_256)
        val asked = AtomicInteger()
        val sshd = startServer(key.publicKeyLine, asked)
        val conn = SshConnection(entity(sshd.port, AuthType.KEY, forward = true), trustAll(), privateKeyPem = key.privateKeyPem)
        assertTrue(connect(conn).isSuccess)
        assertEquals(1, asked.get(), "the server must have been asked to forward the agent")
        conn.disconnect()
    }

    @Test
    fun `forwarding off means the server is never asked`() {
        val key = SshKeyGenerator.generate(KeyType.ECDSA_256)
        val asked = AtomicInteger()
        val sshd = startServer(key.publicKeyLine, asked)
        val conn = SshConnection(entity(sshd.port, AuthType.KEY, forward = false), trustAll(), privateKeyPem = key.privateKeyPem)
        assertTrue(connect(conn).isSuccess)
        assertEquals(0, asked.get())
        conn.disconnect()
    }

    @Test
    fun `a password connection never forwards even if the flag is set`() {
        val key = SshKeyGenerator.generate(KeyType.ECDSA_256)
        val asked = AtomicInteger()
        val sshd = startServer(key.publicKeyLine, asked)
        val conn = SshConnection(entity(sshd.port, AuthType.PASSWORD, forward = true), trustAll(), password = "p")
        assertTrue(connect(conn).isSuccess)
        assertEquals(0, asked.get(), "no key is loaded, so there is nothing to forward")
        conn.disconnect()
    }
}
