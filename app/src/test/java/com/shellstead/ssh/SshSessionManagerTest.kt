package com.shellstead.ssh

import com.shellstead.data.AuthType
import com.shellstead.data.ConnectionEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Tests the connection-registry logic of SshSessionManager (pooling, connect dispatch,
 * disconnect) without touching the network. JSch calls inside SshConnection
 * would need a real server, so only non-blocking paths are exercised.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SshSessionManagerTest {

    private lateinit var client: SshSessionManager
    private val dispatcher = StandardTestDispatcher()

    private fun conn(
        id: Long,
        authType: AuthType = AuthType.PASSWORD
    ) = ConnectionEntity(
        id = id,
        name = "test-$id",
        host = "example.com",
        port = 22,
        username = "user",
        authType = authType
    )

    private val pem = "-----BEGIN PRIVATE KEY-----\nstub\n-----END PRIVATE KEY-----"

    private fun verifier() = HostKeyVerifier(InMemoryKnownHostStore()) { false }

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        client = SshSessionManager()
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `connectWithPassword registers connection in pool`() {
        val c = conn(1)
        val sshConn = client.connectWithPassword(c, "secret", verifier())
        assertNotNull(sshConn)
        assertEquals(sshConn, client.getActiveConnection(1))
        assertEquals(1, client.getActiveConnectionCount())
        assertFalse(sshConn.isConnected) // not yet connected over network
    }

    @Test
    fun `connectWithKey registers connection in pool`() {
        val sshConn = client.connectWithKey(conn(2), pem, verifier())
        assertEquals(sshConn, client.getActiveConnection(2))
    }

    @Test
    fun `connectWithKey passes passphrase through`() {
        val sshConn = client.connectWithKey(conn(3), pem, verifier(), passphrase = "topsecret")
        assertEquals(sshConn, client.getActiveConnection(3))
    }

    @Test
    fun `connect dispatches to password auth`() {
        val sshConn = client.connect(conn(4), verifier(), password = "pw")
        assertEquals(sshConn, client.getActiveConnection(4))
    }

    @Test
    fun `connect dispatches to key auth`() {
        val sshConn = client.connect(conn(5, AuthType.KEY), verifier(), privateKeyPem = pem)
        assertEquals(sshConn, client.getActiveConnection(5))
    }

    @Test
    fun `connect with key auth and no key throws`() {
        assertThrows(IllegalArgumentException::class.java) {
            client.connect(conn(6, AuthType.KEY), verifier())
        }
    }

    @Test
    fun `connect with password auth and no password throws`() {
        assertThrows(IllegalArgumentException::class.java) {
            client.connect(conn(7, AuthType.PASSWORD), verifier())
        }
    }

    @Test
    fun `connect with agent auth is rejected as unsupported`() {
        assertThrows(IllegalArgumentException::class.java) {
            client.connect(conn(8, AuthType.AGENT), verifier())
        }
        assertEquals(0, client.getActiveConnectionCount())
    }

    @Test
    fun `getActiveConnection returns null for unknown id`() {
        assertNull(client.getActiveConnection(999))
    }

    @Test
    fun `disconnect removes connection from pool`() {
        client.connectWithPassword(conn(9), "pw", verifier())
        client.disconnect(9)
        assertNull(client.getActiveConnection(9))
        assertEquals(0, client.getActiveConnectionCount())
    }

    @Test
    fun `disconnect with unknown id does not throw`() {
        client.disconnect(4242)
        assertEquals(0, client.getActiveConnectionCount())
    }

    @Test
    fun `disconnectAll clears the entire pool`() {
        client.connectWithPassword(conn(10), "pw", verifier())
        client.connectWithKey(conn(11), pem, verifier())
        assertEquals(2, client.getActiveConnectionCount())
        client.disconnectAll()
        assertEquals(0, client.getActiveConnectionCount())
    }

    @Test
    fun `multiple connections tracked independently`() {
        client.connectWithPassword(conn(12), "pw", verifier())
        client.connectWithPassword(conn(13), "pw2", verifier())
        client.connectWithKey(conn(14), pem, verifier())
        assertEquals(3, client.getActiveConnectionCount())
        assertNotNull(client.getActiveConnection(12))
        assertNotNull(client.getActiveConnection(13))
        assertNotNull(client.getActiveConnection(14))
        client.disconnect(13)
        assertEquals(2, client.getActiveConnectionCount())
        assertNull(client.getActiveConnection(13))
        assertNotNull(client.getActiveConnection(12))
    }

    @Test
    fun `reconnecting same connection id replaces old entry`() {
        val first = client.connectWithPassword(conn(15), "pw", verifier())
        val second = client.connectWithPassword(conn(15), "pw", verifier())
        assertEquals(1, client.getActiveConnectionCount())
        assertEquals(second, client.getActiveConnection(15))
        assertTrue(first !== second)
        assertFalse(first.isConnected)
    }

    @Test
    fun `singleton returns the same instance`() {
        val a = SshSessionManager.getInstance()
        val b = SshSessionManager.getInstance()
        assertTrue(a === b)
    }

    @Test
    fun `sendCommand without network does not mark connected`() = runTest(dispatcher) {
        val sshConn = client.connectWithPassword(conn(16), "pw", verifier())
        // Should not throw even though channel is not open (queue-based input)
        val job = launch { sshConn.sendCommand("ls\n") }
        job.cancel()
        assertFalse(sshConn.isConnected)
    }
}
