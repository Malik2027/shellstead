package com.shellstead.ssh

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class FingerprintsTest {

    private fun blob(type: String, payload: ByteArray = byteArrayOf(1, 2, 3)): ByteArray {
        val out = ByteArrayOutputStream()
        DataOutputStream(out).apply {
            writeInt(type.length)
            write(type.toByteArray())
            writeInt(payload.size)
            write(payload)
        }
        return out.toByteArray()
    }

    @Test
    fun `sha256 matches known OpenSSH-style vector`() {
        // SHA-256 of the empty input, base64 without padding
        assertEquals("SHA256:47DEQpj8HBSa+/TImW+5JCeuQeRkm5NMpJWZG3hSuFU", Fingerprints.sha256(ByteArray(0)))
    }

    @Test
    fun `sha256 has prefix and no padding`() {
        val fp = Fingerprints.sha256(blob("ssh-ed25519"))
        assertTrue(fp.startsWith("SHA256:"))
        assertTrue(!fp.endsWith("="))
    }

    @Test
    fun `keyType reads algorithm name`() {
        assertEquals("ssh-ed25519", Fingerprints.keyType(blob("ssh-ed25519")))
        assertEquals("ssh-rsa", Fingerprints.keyType(blob("ssh-rsa")))
    }

    @Test
    fun `keyType rejects malformed blobs`() {
        assertFailsWith<IllegalArgumentException> { Fingerprints.keyType(byteArrayOf(0, 0)) }
        assertFailsWith<IllegalArgumentException> { Fingerprints.keyType(byteArrayOf(0, 0, 0, 99, 1)) }
        assertFailsWith<IllegalArgumentException> { Fingerprints.keyType(byteArrayOf(0, 0, 0, 0)) }
    }
}
