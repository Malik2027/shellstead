package com.shellstead.ssh

import com.jcraft.jsch.JSch
import com.jcraft.jsch.KeyPair as JschKeyPair
import com.shellstead.data.AuthType
import com.shellstead.data.ConnectionEntity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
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
import org.apache.sshd.server.forward.AcceptAllForwardingFilter
import org.apache.sshd.server.forward.ForwardingFilter
import org.apache.sshd.server.forward.RejectAllForwardingFilter
import org.apache.sshd.server.shell.ShellFactory
import org.junit.After
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.util.Collections
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlin.test.fail

class TunnelingEndToEndTest {

    private class EchoShell(private val tag: String) : Command {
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
                    output.write("hello from $tag\n".toByteArray()); output.flush()
                    val buf = ByteArray(1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        output.write(buf, 0, n); output.flush()
                    }
                } catch (_: Exception) {
                } finally {
                    callback.onExit(0)
                }
            }.apply { isDaemon = true; start() }
        }
        override fun destroy(channel: ChannelSession) {}
    }

    /** Records every direct-tcpip destination the server was asked to open. */
    private class RecordingFilter : ForwardingFilter {
        val connects: MutableList<String> = Collections.synchronizedList(mutableListOf())
        override fun canForwardAgent(session: Session, requestType: String) = false
        override fun canForwardX11(session: Session, requestType: String) = false
        override fun canListen(address: SshdSocketAddress, session: Session) = true
        override fun canConnect(type: org.apache.sshd.server.forward.TcpForwardingFilter.Type, address: SshdSocketAddress, session: Session): Boolean {
            connects.add("${address.hostName}:${address.port}")
            return true
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val closeables = mutableListOf<AutoCloseable>()
    private val servers = mutableListOf<SshServer>()
    private val knownHosts = InMemoryKnownHostStore()

    private fun newHostKey(): KeyPair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()

    @After
    fun tearDown() {
        closeables.forEach { runCatching { it.close() } }
        servers.forEach { runCatching { it.stop(true) } }
        scope.cancel()
    }

    private fun startServer(
        tag: String,
        password: String = "pw",
        filter: ForwardingFilter = AcceptAllForwardingFilter.INSTANCE,
        hostKey: KeyPair = newHostKey(),
        port: Int = 0,
        authorizedKeyLine: String? = null
    ): SshServer {
        val sshd = SshServer.setUpDefaultServer()
        sshd.port = port
        sshd.keyPairProvider = KeyPairProvider { listOf(hostKey) }
        sshd.passwordAuthenticator = PasswordAuthenticator { _, p, _ -> p == password }
        sshd.publickeyAuthenticator = PublickeyAuthenticator { _, key, _ ->
            authorizedKeyLine != null &&
                PublicKeyEntry.toString(key).split(" ").take(2) == authorizedKeyLine.split(" ").take(2)
        }
        sshd.forwardingFilter = filter
        sshd.shellFactory = ShellFactory { EchoShell(tag) }
        sshd.start()
        servers.add(sshd)
        return sshd
    }

    /** A plain TCP echo server standing in for "the database behind the bastion". */
    private fun startEcho(): Int {
        val server = ServerSocket(0)
        closeables.add(server)
        Thread {
            while (true) {
                val c = try { server.accept() } catch (_: Exception) { break }
                Thread {
                    try {
                        val i = c.getInputStream(); val o = c.getOutputStream()
                        val buf = ByteArray(1024)
                        while (true) {
                            val n = i.read(buf)
                            if (n < 0) break
                            o.write(buf, 0, n); o.flush()
                        }
                    } catch (_: Exception) {
                    } finally { runCatching { c.close() } }
                }.apply { isDaemon = true; start() }
            }
        }.apply { isDaemon = true; start() }
        return server.localPort
    }

    private fun freePort(): Int = ServerSocket(0).use { it.localPort }

    private fun entity(port: Int, id: Long = 1, name: String = "t", jumpHostId: Long? = null, auth: AuthType = AuthType.PASSWORD) =
        ConnectionEntity(
            id = id, name = name, host = "127.0.0.1", port = port, username = "u", authType = auth,
            jumpHostId = jumpHostId, useCompression = false, connectionTimeout = 4_000
        )

    private fun verifier() = HostKeyVerifier(knownHosts) { true }

    private suspend fun connect(
        target: ConnectionEntity,
        password: String = "pw",
        jump: JumpSpec? = null,
        forwards: List<ForwardRule> = emptyList()
    ): Pair<SshConnection, Result<Unit>> {
        val c = SshConnection(target, verifier(), password = password, jump = jump, forwards = forwards)
        closeables.add(AutoCloseable { c.disconnect() })
        return c to c.connect(scope)
    }

    /** Reads one echoed round trip over [socket]. */
    private fun roundTrip(socket: Socket, text: String): String {
        socket.soTimeout = 5_000
        socket.getOutputStream().write(text.toByteArray()); socket.getOutputStream().flush()
        val buf = ByteArray(text.length)
        DataInputStream(socket.getInputStream()).readFully(buf)
        return String(buf)
    }

    private fun connectWithRetry(port: Int): Socket {
        repeat(40) {
            try {
                return Socket().also { it.connect(InetSocketAddress("127.0.0.1", port), 1_000) }
            } catch (_: Exception) {
                Thread.sleep(50)
            }
        }
        fail("could not connect to 127.0.0.1:$port")
    }

    // ---------------------------------------------------------------- port forwarding

    @Test
    fun localForward_reachesTheDestinationThroughTheServer() = runBlocking<Unit> {
        val filter = RecordingFilter()
        val sshd = startServer("srv", filter = filter)
        val echo = startEcho()
        val local = freePort()

        val (_, result) = connect(entity(sshd.port), forwards = listOf(
            ForwardRule(ForwardType.LOCAL, "127.0.0.1", local, "127.0.0.1", echo)
        ))
        assertTrue(result.isSuccess, result.exceptionOrNull()?.message)

        connectWithRetry(local).use { assertEquals("ping-through-tunnel", roundTrip(it, "ping-through-tunnel")) }
        assertTrue(filter.connects.contains("127.0.0.1:$echo"), "the server must have opened the connection: ${filter.connects}")
    }

    @Test
    fun remoteForward_exposesALocalServiceOnTheServer() = runBlocking<Unit> {
        val sshd = startServer("srv")
        val echo = startEcho()
        val serverPort = freePort()

        val (_, result) = connect(entity(sshd.port), forwards = listOf(
            ForwardRule(ForwardType.REMOTE, "127.0.0.1", serverPort, "127.0.0.1", echo)
        ))
        assertTrue(result.isSuccess, result.exceptionOrNull()?.message)

        connectWithRetry(serverPort).use { assertEquals("from-the-server-side", roundTrip(it, "from-the-server-side")) }
    }

    @Test
    fun remoteForward_isReportedWhenTheServerForbidsIt_andTheShellStillWorks() = runBlocking<Unit> {
        val sshd = startServer("srv", filter = RejectAllForwardingFilter.INSTANCE)
        val (conn, result) = connect(entity(sshd.port), forwards = listOf(
            ForwardRule(ForwardType.REMOTE, "127.0.0.1", freePort(), "127.0.0.1", 9)
        ))
        assertTrue(result.isSuccess, "a refused forward must not break the session")
        assertTrue(conn.isConnected)
        assertEquals(1, conn.forwardFailures.size)
        assertTrue(conn.forwardFailures[0].startsWith("Remote"), conn.forwardFailures[0])
    }

    @Test
    fun oneBadRuleDoesNotStopTheOthers() = runBlocking<Unit> {
        val sshd = startServer("srv")
        val echo = startEcho()
        val good = freePort()
        val taken = ServerSocket(0, 1, java.net.InetAddress.getByName("127.0.0.1")).also { closeables.add(it) }

        val (conn, result) = connect(entity(sshd.port), forwards = listOf(
            ForwardRule(ForwardType.LOCAL, "127.0.0.1", taken.localPort, "127.0.0.1", echo), // port already in use
            ForwardRule(ForwardType.LOCAL, "0.0.0.0", freePort(), "127.0.0.1", echo),         // not loopback
            ForwardRule(ForwardType.LOCAL, "127.0.0.1", good, "127.0.0.1", echo)              // fine
        ))
        assertTrue(result.isSuccess)
        assertEquals(2, conn.forwardFailures.size, conn.forwardFailures.toString())
        assertTrue(conn.forwardFailures.any { it.contains("already in use") }, conn.forwardFailures.toString())
        assertTrue(conn.forwardFailures.any { it.contains("127.0.0.1") && it.contains("other devices") }, conn.forwardFailures.toString())
        connectWithRetry(good).use { assertEquals("ok", roundTrip(it, "ok")) }
    }

    @Test
    fun disconnect_closesTheForwardedPorts() = runBlocking<Unit> {
        val sshd = startServer("srv")
        val echo = startEcho()
        val local = freePort()
        val (conn, result) = connect(entity(sshd.port), forwards = listOf(
            ForwardRule(ForwardType.LOCAL, "127.0.0.1", local, "127.0.0.1", echo),
            ForwardRule(ForwardType.DYNAMIC, "127.0.0.1", freePort())
        ))
        assertTrue(result.isSuccess)
        connectWithRetry(local).use { assertEquals("a", roundTrip(it, "a")) }

        conn.disconnect()
        delay(300)
        try {
            Socket().use { it.connect(InetSocketAddress("127.0.0.1", local), 500) }
            fail("the local forward must stop listening after disconnect")
        } catch (_: java.io.IOException) {
            // expected: connection refused
        }
    }

    // ---------------------------------------------------------------- SOCKS5

    private class Socks(val socket: Socket) {
        val input = DataInputStream(socket.getInputStream())
        val output = socket.getOutputStream()

        init { socket.soTimeout = 5_000 }

        fun greet(vararg methods: Int): Pair<Int, Int> {
            output.write(byteArrayOf(5, methods.size.toByte()) + methods.map { it.toByte() }.toByteArray()); output.flush()
            return input.readUnsignedByte() to input.readUnsignedByte()
        }

        fun request(command: Int, atyp: Int, address: ByteArray, port: Int): Int {
            val out = ByteArrayOutputStream()
            out.write(byteArrayOf(5, command.toByte(), 0, atyp.toByte())); out.write(address)
            out.write(port shr 8); out.write(port and 0xFF)
            output.write(out.toByteArray()); output.flush()
            val reply = ByteArray(10); input.readFully(reply)
            return reply[1].toInt()
        }
    }

    private fun socksPort(sshdPort: Int): Int {
        val port = freePort()
        runBlocking {
            val (_, result) = connect(entity(sshdPort), forwards = listOf(ForwardRule(ForwardType.DYNAMIC, "127.0.0.1", port)))
            assertTrue(result.isSuccess, result.exceptionOrNull()?.message)
        }
        return port
    }

    @Test
    fun socks5_connectsByIpv4AndByDomainName() {
        val sshd = startServer("srv")
        val echo = startEcho()
        val proxy = socksPort(sshd.port)

        Socks(connectWithRetry(proxy)).use { s ->
            assertEquals(5 to 0, s.greet(0))
            assertEquals(0, s.request(1, 1, byteArrayOf(127, 0, 0, 1), echo))
            assertEquals("via-ip", roundTrip(s.socket, "via-ip"))
        }
        Socks(connectWithRetry(proxy)).use { s ->
            assertEquals(5 to 0, s.greet(0))
            val name = "localhost".toByteArray()
            assertEquals(0, s.request(1, 3, byteArrayOf(name.size.toByte()) + name, echo))
            assertEquals("via-name", roundTrip(s.socket, "via-name"))
        }
    }

    @Test
    fun socks5_reportsAClosedPortAndRefusesUnsupportedRequests() {
        val sshd = startServer("srv")
        val proxy = socksPort(sshd.port)
        val closedPort = freePort()

        Socks(connectWithRetry(proxy)).use { s ->
            s.greet(0)
            assertNotEquals(0, s.request(1, 1, byteArrayOf(127, 0, 0, 1), closedPort), "closed port must not report success")
        }
        Socks(connectWithRetry(proxy)).use { s ->
            s.greet(0)
            assertEquals(7, s.request(2, 1, byteArrayOf(127, 0, 0, 1), 80), "BIND is not supported")
        }
        Socks(connectWithRetry(proxy)).use { s ->
            assertEquals(5 to 0xFF, s.greet(2), "username/password-only clients get 'no acceptable method'")
        }
    }

    @Test
    fun socks5_survivesGarbageClientsAndKeepsServing() {
        val sshd = startServer("srv")
        val echo = startEcho()
        val proxy = socksPort(sshd.port)

        connectWithRetry(proxy).use { it.getOutputStream().write(byteArrayOf(4, 1, 0, 80)) } // SOCKS4 hello
        connectWithRetry(proxy).use { it.getOutputStream().write(ByteArray(300) { 0x41 }) }
        connectWithRetry(proxy).use { /* connect and hang up */ }

        Socks(connectWithRetry(proxy)).use { s ->
            s.greet(0)
            assertEquals(0, s.request(1, 1, byteArrayOf(127, 0, 0, 1), echo))
            assertEquals("still-alive", roundTrip(s.socket, "still-alive"))
        }
    }

    @Test
    fun socks5_refusesToListenBeyondLoopback() {
        val sshd = startServer("srv")
        val (conn, _) = runBlocking { connect(entity(sshd.port), forwards = listOf(ForwardRule(ForwardType.DYNAMIC, "0.0.0.0", freePort()))) }
        assertEquals(1, conn.forwardFailures.size)
    }

    private fun Socks.use(block: (Socks) -> Unit) = socket.use { block(this) }

    // ---------------------------------------------------------------- jump hosts

    @Test
    fun jumpHost_carriesTheSessionToTheTarget() = runBlocking<Unit> {
        val jumpFilter = RecordingFilter()
        val jumpServer = startServer("jump", password = "jump-pw", filter = jumpFilter)
        val targetServer = startServer("target", password = "target-pw")

        val jumpEntity = entity(jumpServer.port, id = 10, name = "bastion")
        val (conn, result) = connect(
            entity(targetServer.port, id = 1, name = "inside", jumpHostId = 10),
            password = "target-pw",
            jump = JumpSpec(jumpEntity, Credentials(password = "jump-pw"))
        )
        assertTrue(result.isSuccess, result.exceptionOrNull()?.message)

        val output = StringBuilder()
        val collector = scope.launch { conn.observeOutput().collect { output.append(String(it)) } }
        withTimeout(10_000) { while (!output.contains("hello from target")) delay(25) }
        assertFalse(output.contains("hello from jump"), "the shell must be the target's, not the jump host's")

        conn.sendCommand("through-the-jump\n")
        withTimeout(10_000) { while (!output.contains("through-the-jump")) delay(25) }
        assertTrue(
            jumpFilter.connects.contains("127.0.0.1:${targetServer.port}"),
            "the jump host must have opened the connection to the target: ${jumpFilter.connects}"
        )
        collector.cancel()
    }

    @Test
    fun jumpHost_mixedAuth_keyOnTheJumpAndPasswordOnTheTarget() = runBlocking<Unit> {
        val kp = JschKeyPair.genKeyPair(JSch(), JschKeyPair.RSA, 2048)
        val pem = ByteArrayOutputStream().also { kp.writePrivateKey(it) }.toString("UTF-8")
        val pub = ByteArrayOutputStream().also { kp.writePublicKey(it, "t") }.toString("UTF-8").trim()
        val jumpServer = startServer("jump", authorizedKeyLine = pub)
        val targetServer = startServer("target", password = "target-pw")

        val (conn, result) = connect(
            entity(targetServer.port, id = 1, jumpHostId = 10), password = "target-pw",
            jump = JumpSpec(entity(jumpServer.port, id = 10, name = "bastion", auth = AuthType.KEY), Credentials(privateKeyPem = pem))
        )
        assertTrue(result.isSuccess, result.exceptionOrNull()?.message)
        assertTrue(conn.isConnected)
    }

    @Test
    fun jumpHost_wrongJumpPassword_failsClearlyAndIsNeverRetried() = runBlocking<Unit> {
        val jumpServer = startServer("jump", password = "right")
        val targetServer = startServer("target")

        val (_, result) = connect(
            entity(targetServer.port, jumpHostId = 10),
            jump = JumpSpec(entity(jumpServer.port, id = 10, name = "bastion"), Credentials(password = "wrong"))
        )
        val error = result.exceptionOrNull()
        assertIs<JumpHostException>(error)
        assertTrue(error.message!!.contains("bastion"), error.message)
        assertFalse(ReconnectPolicy.isRetriable(error), "bad jump credentials must not be retried")
    }

    @Test
    fun jumpHost_wrongTargetPassword_isNotBlamedOnTheJump() = runBlocking<Unit> {
        val jumpServer = startServer("jump")
        val targetServer = startServer("target", password = "right")

        val (_, result) = connect(
            entity(targetServer.port, jumpHostId = 10), password = "wrong",
            jump = JumpSpec(entity(jumpServer.port, id = 10, name = "bastion"), Credentials(password = "pw"))
        )
        val error = result.exceptionOrNull()
        assertTrue(error != null && error !is JumpHostException, "target auth failure must not be reported as a jump failure: $error")
        assertFalse(ReconnectPolicy.isRetriable(error!!))
    }

    @Test
    fun jumpHost_forbiddingForwarding_givesAReadableError() = runBlocking<Unit> {
        val jumpServer = startServer("jump", filter = RejectAllForwardingFilter.INSTANCE)
        val targetServer = startServer("target")

        val (_, result) = connect(
            entity(targetServer.port, jumpHostId = 10),
            jump = JumpSpec(entity(jumpServer.port, id = 10, name = "bastion"), Credentials(password = "pw"))
        )
        val error = result.exceptionOrNull()
        assertTrue(error != null, "connecting through a jump that forbids forwarding must fail")
        assertTrue(error.message!!.contains("jump host", ignoreCase = true), error.message)
    }

    @Test
    fun jumpHost_unreachableTarget_failsInsteadOfHanging() = runBlocking<Unit> {
        val jumpServer = startServer("jump")
        val deadPort = freePort()

        val started = System.currentTimeMillis()
        val (_, result) = connect(
            entity(deadPort, jumpHostId = 10),
            jump = JumpSpec(entity(jumpServer.port, id = 10, name = "bastion"), Credentials(password = "pw"))
        )
        assertTrue(result.isFailure)
        assertTrue(System.currentTimeMillis() - started < 15_000, "must give up within the timeout window")
    }

    @Test
    fun jumpHost_chainsAreRefused() = runBlocking<Unit> {
        val jumpServer = startServer("jump")
        val targetServer = startServer("target")
        val jumpThatHasItsOwnJump = entity(jumpServer.port, id = 10, name = "bastion", jumpHostId = 99)

        val (_, result) = connect(
            entity(targetServer.port, jumpHostId = 10),
            jump = JumpSpec(jumpThatHasItsOwnJump, Credentials(password = "pw"))
        )
        assertIs<IllegalArgumentException>(result.exceptionOrNull())
        assertFalse(ReconnectPolicy.isRetriable(result.exceptionOrNull()!!))
    }

    @Test
    fun jumpHost_aChangedJumpHostKeyIsRefused() = runBlocking<Unit> {
        val originalKey = newHostKey()
        val jumpServer = startServer("jump", hostKey = originalKey)
        val port = jumpServer.port
        val targetServer = startServer("target")
        val jumpEntity = entity(port, id = 10, name = "bastion")

        val (first, firstResult) = connect(
            entity(targetServer.port, jumpHostId = 10), jump = JumpSpec(jumpEntity, Credentials(password = "pw"))
        )
        assertTrue(firstResult.isSuccess, firstResult.exceptionOrNull()?.message)
        first.disconnect()

        jumpServer.stop(true)
        startServer("jump", hostKey = newHostKey(), port = port)

        val (_, second) = connect(
            entity(targetServer.port, jumpHostId = 10), jump = JumpSpec(jumpEntity, Credentials(password = "pw"))
        )
        val error = second.exceptionOrNull()
        assertIs<HostKeyException>(error)
        assertEquals(HostKeyFailure.CHANGED, error.failure)
    }

    @Test
    fun jumpHost_andPortForwardsWorkTogether() = runBlocking<Unit> {
        val jumpFilter = RecordingFilter()
        val jumpServer = startServer("jump", filter = jumpFilter)
        val targetFilter = RecordingFilter()
        val targetServer = startServer("target", filter = targetFilter)
        val echo = startEcho()
        val local = freePort()

        val (_, result) = connect(
            entity(targetServer.port, jumpHostId = 10),
            jump = JumpSpec(entity(jumpServer.port, id = 10, name = "bastion"), Credentials(password = "pw")),
            forwards = listOf(ForwardRule(ForwardType.LOCAL, "127.0.0.1", local, "127.0.0.1", echo))
        )
        assertTrue(result.isSuccess, result.exceptionOrNull()?.message)

        connectWithRetry(local).use { assertEquals("two-hops", roundTrip(it, "two-hops")) }
        assertTrue(targetFilter.connects.contains("127.0.0.1:$echo"), "the target server opens the final connection")
        assertTrue(jumpFilter.connects.contains("127.0.0.1:${targetServer.port}"), "and the jump host carried the SSH session")
    }
}
