package com.shellstead.ssh

import com.jcraft.jsch.JSch
import com.jcraft.jsch.KeyPair
import com.shellstead.data.KeyType
import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class SshKeyGeneratorTest {

    private val expectedAlgorithm = mapOf(
        KeyType.ED25519 to "ssh-ed25519",
        KeyType.RSA_2048 to "ssh-rsa",
        KeyType.ECDSA_256 to "ecdsa-sha2-nistp256",
        KeyType.ECDSA_384 to "ecdsa-sha2-nistp384",
        KeyType.ECDSA_521 to "ecdsa-sha2-nistp521"
    )

    @Test
    fun `every supported key type generates a loadable key with a consistent public key and fingerprint`() {
        for ((type, algorithm) in expectedAlgorithm) {
            val key = SshKeyGenerator.generate(type, comment = "unit@test")

            val loaded = KeyPair.load(JSch(), key.privateKeyPem.toByteArray(), null)
            assertTrue(loaded.decrypt(null as ByteArray?) || !loaded.isEncrypted, "$type must be unencrypted")

            val parts = key.publicKeyLine.split(" ")
            assertEquals(algorithm, parts[0], "$type public key algorithm")
            assertEquals("unit@test", parts[2])
            val blob = Base64.getDecoder().decode(parts[1])
            assertEquals(algorithm, Fingerprints.keyType(blob))
            assertEquals(Fingerprints.sha256(blob), key.fingerprint, "$type fingerprint must match the public key")
            assertEquals(Fingerprints.sha256(loaded.publicKeyBlob), key.fingerprint, "$type loaded key must match")
            loaded.dispose()
        }
    }

    @Test
    fun `private key is in PEM or OpenSSH armor`() {
        assertTrue(SshKeyGenerator.generate(KeyType.ED25519).privateKeyPem.startsWith("-----BEGIN OPENSSH PRIVATE KEY-----"))
        assertTrue(SshKeyGenerator.generate(KeyType.RSA_2048).privateKeyPem.startsWith("-----BEGIN RSA PRIVATE KEY-----"))
    }

    @Test
    fun `generated keys are unique`() {
        val a = SshKeyGenerator.generate(KeyType.ED25519)
        val b = SshKeyGenerator.generate(KeyType.ED25519)
        assertNotEquals(a.fingerprint, b.fingerprint)
        assertNotEquals(a.privateKeyPem, b.privateKeyPem)
    }

    @Test
    fun `ed25519 private key signs data that verifies against the published public key`() {
        val key = SshKeyGenerator.generate(KeyType.ED25519)
        val loaded = KeyPair.load(JSch(), key.privateKeyPem.toByteArray(), null)
        val data = "challenge".toByteArray()

        val blob = java.nio.ByteBuffer.wrap(loaded.getSignature(data))
        fun readString(): ByteArray = ByteArray(blob.int).also { blob.get(it) }
        assertEquals("ssh-ed25519", String(readString()))
        val signature = readString()

        val pub = Base64.getDecoder().decode(key.publicKeyLine.split(" ")[1])
        val raw = pub.takeLast(32).toByteArray()
        val x509 = byteArrayOf(0x30, 0x2a, 0x30, 0x05, 0x06, 0x03, 0x2b, 0x65, 0x70, 0x03, 0x21, 0x00) + raw
        val publicKey = java.security.KeyFactory.getInstance("Ed25519")
            .generatePublic(java.security.spec.X509EncodedKeySpec(x509))
        val verifier = java.security.Signature.getInstance("Ed25519").apply {
            initVerify(publicKey)
            update(data)
        }
        assertTrue(verifier.verify(signature), "signature must verify with the advertised public key")
        loaded.dispose()
    }
}
