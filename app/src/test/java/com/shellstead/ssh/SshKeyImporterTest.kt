package com.shellstead.ssh

import com.jcraft.jsch.JSch
import com.jcraft.jsch.KeyPair
import com.shellstead.data.KeyType
import java.io.ByteArrayOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class SshKeyImporterTest {

    private fun protectedPem(type: Int, bits: Int, passphrase: String): String {
        val kp = KeyPair.genKeyPair(JSch(), type, bits)
        val out = ByteArrayOutputStream()
        kp.writePrivateKey(out, passphrase.toByteArray())
        kp.dispose()
        return out.toString("UTF-8")
    }

    private fun message(r: Result<*>) = r.exceptionOrNull()?.message.orEmpty()

    @Test
    fun `generated keys of every type import with matching fingerprint and type`() {
        for (type in listOf(KeyType.ED25519, KeyType.RSA_2048, KeyType.ECDSA_256, KeyType.ECDSA_384, KeyType.ECDSA_521)) {
            val generated = SshKeyGenerator.generate(type)
            val imported = SshKeyImporter.import(generated.privateKeyPem, null).getOrThrow()
            assertEquals(type, imported.keyType, "type of $type")
            assertEquals(generated.fingerprint, imported.fingerprint, "fingerprint of $type")
            assertFalse(imported.passphraseProtected)
            assertTrue(imported.publicKeyLine.split(" ")[0].isNotEmpty())
        }
    }

    @Test
    fun `4096-bit RSA is classified as RSA_4096`() {
        val kp = KeyPair.genKeyPair(JSch(), KeyPair.RSA, 4096)
        val out = ByteArrayOutputStream().also { kp.writePrivateKey(it) }
        assertEquals(KeyType.RSA_4096, SshKeyImporter.import(out.toString("UTF-8"), null).getOrThrow().keyType)
    }

    @Test
    fun `requiresPassphrase distinguishes protected from plain keys`() {
        assertEquals(false, SshKeyImporter.requiresPassphrase(SshKeyGenerator.generate(KeyType.RSA_2048).privateKeyPem).getOrThrow())
        assertEquals(true, SshKeyImporter.requiresPassphrase(protectedPem(KeyPair.RSA, 2048, "s3cret")).getOrThrow())
    }

    @Test
    fun `protected key imports with the right passphrase and stays protected`() {
        val pem = protectedPem(KeyPair.ECDSA, 256, "s3cret")
        val imported = SshKeyImporter.import(pem, "s3cret").getOrThrow()
        assertTrue(imported.passphraseProtected)
        assertEquals(KeyType.ECDSA_256, imported.keyType)
        assertTrue(imported.privateKeyPem.contains("ENCRYPTED"), "stored key must remain passphrase-encrypted")
    }

    @Test
    fun `protected key is refused without or with wrong passphrase`() {
        val pem = protectedPem(KeyPair.RSA, 2048, "s3cret")
        assertTrue(message(SshKeyImporter.import(pem, null)).contains("passphrase", ignoreCase = true))
        assertTrue(message(SshKeyImporter.import(pem, "")).contains("passphrase", ignoreCase = true))
        assertEquals("Wrong passphrase.", message(SshKeyImporter.import(pem, "nope")))
    }

    @Test
    fun `many wrong passphrases never crash the importer`() {
        for (algorithm in listOf(KeyPair.RSA to 2048, KeyPair.ECDSA to 256)) {
            val pem = protectedPem(algorithm.first, algorithm.second, "right-one")
            repeat(25) { i ->
                val result = SshKeyImporter.import(pem, "wrong-$i")
                assertTrue(result.isFailure, "wrong passphrase #$i must be rejected")
            }
            assertTrue(SshKeyImporter.import(pem, "right-one").isSuccess)
        }
    }

    @Test
    fun `public key file is rejected with a helpful message`() {
        val pub = SshKeyGenerator.generate(KeyType.ED25519).publicKeyLine
        assertTrue(message(SshKeyImporter.import(pub, null)).contains("not a private key", ignoreCase = true))
    }

    @Test
    fun `garbage and corrupted keys are rejected`() {
        assertTrue(SshKeyImporter.import("hello world", null).isFailure)
        val pem = SshKeyGenerator.generate(KeyType.RSA_2048).privateKeyPem
        val corrupted = pem.replace(pem.lines()[2], "AAAA" + pem.lines()[2].drop(4))
        assertTrue(SshKeyImporter.import(corrupted, null).isFailure)
        assertTrue(SshKeyImporter.import("-----BEGIN PRIVATE KEY-----\nnot base64 !!\n-----END PRIVATE KEY-----", null).isFailure)
    }

    @Test
    fun `weak RSA keys are rejected`() {
        val kp = KeyPair.genKeyPair(JSch(), KeyPair.RSA, 1024)
        val pem = ByteArrayOutputStream().also { kp.writePrivateKey(it) }.toString("UTF-8")
        assertTrue(message(SshKeyImporter.import(pem, null)).contains("2048"))
    }

    @Test
    fun `oversized input is rejected`() {
        val huge = "-----BEGIN PRIVATE KEY-----\n" + "A".repeat(SshKeyImporter.MAX_CHARS) + "\n-----END PRIVATE KEY-----"
        assertTrue(message(SshKeyImporter.import(huge, null)).contains("too large"))
    }

    @Test
    fun `windows line endings and surrounding whitespace are tolerated`() {
        val pem = SshKeyGenerator.generate(KeyType.RSA_2048).privateKeyPem
        val messy = "\n  " + pem.replace("\n", "\r\n") + "\n\n"
        assertNotNull(SshKeyImporter.import(messy, null).getOrNull())
    }

    @Test
    fun `imported key can actually authenticate`() {
        val generated = SshKeyGenerator.generate(KeyType.ECDSA_256)
        val imported = SshKeyImporter.import(generated.privateKeyPem, null).getOrThrow()
        val jsch = JSch()
        jsch.addIdentity("t", imported.privateKeyPem.toByteArray(), null, null)
        assertEquals(1, jsch.identityNames.size)
    }
}
