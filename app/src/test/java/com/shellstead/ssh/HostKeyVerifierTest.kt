package com.shellstead.ssh

import com.jcraft.jsch.HostKeyRepository
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class HostKeyVerifierTest {

    private fun blob(type: String, payload: Int): ByteArray {
        val out = ByteArrayOutputStream()
        DataOutputStream(out).apply {
            writeInt(type.length)
            write(type.toByteArray())
            writeInt(4)
            writeInt(payload)
        }
        return out.toByteArray()
    }

    private class Harness(var answer: Boolean) {
        val store = InMemoryKnownHostStore()
        val prompts = mutableListOf<HostKeyPrompt>()
        val verifier = HostKeyVerifier(store) { prompt ->
            prompts.add(prompt)
            answer
        }
    }

    @Test
    fun `unknown host trusted by user is accepted and persisted`() {
        val h = Harness(answer = true)
        val key = blob("ssh-ed25519", 1)

        assertEquals(HostKeyRepository.OK, h.verifier.check("server.example", key))

        assertEquals(1, h.prompts.size)
        assertEquals("server.example", h.prompts[0].hostId)
        assertEquals("ssh-ed25519", h.prompts[0].keyType)
        assertEquals(Fingerprints.sha256(key), h.prompts[0].fingerprint)
        assertEquals(1, h.store.find("server.example").size)
        assertNull(h.verifier.lastFailure)
    }

    @Test
    fun `unknown host rejected by user is refused and not persisted`() {
        val h = Harness(answer = false)

        assertEquals(HostKeyRepository.NOT_INCLUDED, h.verifier.check("server.example", blob("ssh-ed25519", 1)))

        assertTrue(h.store.all().isEmpty())
        assertEquals(HostKeyFailure.REJECTED_BY_USER, h.verifier.lastFailure?.failure)
    }

    @Test
    fun `known host with same key is accepted without prompting`() {
        val h = Harness(answer = true)
        val key = blob("ssh-ed25519", 1)
        h.verifier.check("server.example", key)
        h.prompts.clear()

        assertEquals(HostKeyRepository.OK, h.verifier.check("server.example", key))
        assertTrue(h.prompts.isEmpty())
    }

    @Test
    fun `known host with different key is refused without prompting`() {
        val h = Harness(answer = true)
        h.verifier.check("server.example", blob("ssh-ed25519", 1))
        h.prompts.clear()

        val result = h.verifier.check("server.example", blob("ssh-ed25519", 2))

        assertEquals(HostKeyRepository.CHANGED, result)
        assertTrue(h.prompts.isEmpty(), "a changed key must never be offered for one-tap trust")
        val failure = assertNotNull(h.verifier.lastFailure)
        assertEquals(HostKeyFailure.CHANGED, failure.failure)
        assertTrue(failure.message!!.contains("MAN-IN-THE-MIDDLE", ignoreCase = true))
        assertEquals(1, h.store.find("server.example").size, "stored key must not be overwritten")
    }

    @Test
    fun `known host presented with a different key type is refused`() {
        val h = Harness(answer = true)
        h.verifier.check("server.example", blob("ssh-ed25519", 1))
        h.prompts.clear()

        assertEquals(HostKeyRepository.CHANGED, h.verifier.check("server.example", blob("ssh-rsa", 1)))
        assertTrue(h.prompts.isEmpty())
    }

    @Test
    fun `host ids are case-insensitive`() {
        val h = Harness(answer = true)
        val key = blob("ssh-ed25519", 1)
        h.verifier.check("Server.Example", key)
        h.prompts.clear()

        assertEquals(HostKeyRepository.OK, h.verifier.check("SERVER.example", key))
        assertTrue(h.prompts.isEmpty())
    }

    @Test
    fun `different ports are different hosts`() {
        val h = Harness(answer = true)
        val key = blob("ssh-ed25519", 1)
        h.verifier.check("[server.example]:2222", key)

        h.verifier.check("server.example", key)
        assertEquals(2, h.prompts.size)
    }

    @Test
    fun `null inputs are refused`() {
        val h = Harness(answer = true)
        assertEquals(HostKeyRepository.NOT_INCLUDED, h.verifier.check(null, blob("ssh-ed25519", 1)))
        assertEquals(HostKeyRepository.NOT_INCLUDED, h.verifier.check("x", null))
        assertTrue(h.prompts.isEmpty())
    }

    @Test
    fun `resetFailure clears previous failure`() {
        val h = Harness(answer = false)
        h.verifier.check("server.example", blob("ssh-ed25519", 1))
        assertNotNull(h.verifier.lastFailure)
        h.verifier.resetFailure()
        assertNull(h.verifier.lastFailure)
    }

    @Test
    fun `getHostKey exposes trusted keys so JSch can prefer their type`() {
        val h = Harness(answer = true)
        h.verifier.check("server.example", blob("ssh-ed25519", 1))

        assertEquals(1, h.verifier.getHostKey("server.example", null).size)
        assertEquals(1, h.verifier.getHostKey("server.example", "ssh-ed25519").size)
        assertEquals(0, h.verifier.getHostKey("server.example", "ssh-rsa").size)
        assertEquals(0, h.verifier.getHostKey("other.example", null).size)
    }

    @Test
    fun `remove forgets the host`() {
        val h = Harness(answer = true)
        h.verifier.check("server.example", blob("ssh-ed25519", 1))
        h.verifier.remove("server.example", null)
        assertTrue(h.store.all().isEmpty())
    }
}
