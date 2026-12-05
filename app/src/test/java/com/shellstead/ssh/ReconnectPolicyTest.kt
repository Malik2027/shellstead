package com.shellstead.ssh

import com.jcraft.jsch.JSchException
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ReconnectPolicyTest {

    private val policy = ReconnectPolicy(baseDelayMillis = 1_000, maxDelayMillis = 30_000, maxAttempts = 5)

    @Test
    fun `delay doubles then caps`() {
        assertEquals(1_000, policy.delayMillis(1))
        assertEquals(2_000, policy.delayMillis(2))
        assertEquals(4_000, policy.delayMillis(3))
        assertEquals(8_000, policy.delayMillis(4))
        assertEquals(16_000, policy.delayMillis(5))
        assertEquals(30_000, policy.delayMillis(6))
        assertEquals(30_000, policy.delayMillis(500))
    }

    @Test
    fun `attempt numbers start at one`() {
        assertFailsWith<IllegalArgumentException> { policy.delayMillis(0) }
    }

    @Test
    fun `network failures are retried until the attempt limit`() {
        val timeout = JSchException("timeout: socket is not established", SocketTimeoutException())
        assertTrue(policy.shouldRetry(timeout, attemptsMade = 1))
        assertTrue(policy.shouldRetry(timeout, attemptsMade = 4))
        assertFalse(policy.shouldRetry(timeout, attemptsMade = 5))
    }

    @Test
    fun `typical transient errors are retriable`() {
        assertTrue(ReconnectPolicy.isRetriable(ConnectException("Connection refused")))
        assertTrue(ReconnectPolicy.isRetriable(IOException("Connection reset")))
        assertTrue(ReconnectPolicy.isRetriable(JSchException("Session.connect: java.net.ConnectException", ConnectException())))
        assertTrue(ReconnectPolicy.isRetriable(JSchException("connection is closed by foreign host")))
    }

    @Test
    fun `credential and host key problems are never retried`() {
        assertFalse(ReconnectPolicy.isRetriable(JSchException("Auth fail for methods 'password'")))
        assertFalse(ReconnectPolicy.isRetriable(JSchException("USERAUTH fail")))
        assertFalse(ReconnectPolicy.isRetriable(JSchException("Auth cancel")))
        assertFalse(ReconnectPolicy.isRetriable(JSchException("invalid privatekey: [B@1")))
        assertFalse(ReconnectPolicy.isRetriable(JSchException("Algorithm negotiation fail")))
        assertFalse(ReconnectPolicy.isRetriable(HostKeyException(HostKeyFailure.CHANGED, "h", "changed")))
        assertFalse(ReconnectPolicy.isRetriable(IllegalArgumentException("Wrong passphrase.")))
    }

    @Test
    fun `a permanent cause hidden behind a wrapper is still permanent`() {
        val wrapped = RuntimeException("outer", HostKeyException(HostKeyFailure.REJECTED_BY_USER, "h", "no"))
        assertFalse(ReconnectPolicy.isRetriable(wrapped))
    }
}
