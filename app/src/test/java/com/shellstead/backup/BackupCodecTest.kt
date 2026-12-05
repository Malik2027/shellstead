package com.shellstead.backup

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BackupCodecTest {

    private val iterations = BackupCodec.MIN_ITERATIONS // fast enough for tests; the format allows more
    private val pass = "correct horse battery".toCharArray()

    private fun sample() = BackupData(
        createdAt = 1_700_000_000_000,
        keys = listOf(
            BackupKey(5, "Work key é中文", "ED25519", "-----BEGIN OPENSSH PRIVATE KEY-----\nSECRETSECRET\n-----END OPENSSH PRIVATE KEY-----\n",
                "ssh-ed25519 AAAA t", "c", "SHA256:abc", 11, true)
        ),
        connections = listOf(
            BackupConnection(1, "prod-bastion.example", "bastion.example.com", 22, "deploy", "KEY", 5, false, true, 10_000, 30, null, 1, 0),
            BackupConnection(2, "db", "10.0.0.5", 2222, "root", "PASSWORD", null, false, false, 5_000, 0, 1, 2, 3)
        ),
        forwards = listOf(BackupForward(2, "LOCAL", "127.0.0.1", 5432, "localhost", 5432)),
        knownHosts = listOf(BackupKnownHost("bastion.example.com", "ssh-ed25519", "AAAAC3Nz", "SHA256:xyz", 99))
    )

    private fun same(a: BackupData, b: BackupData) =
        assertContentEquals(BackupCodec.serialize(a), BackupCodec.serialize(b))

    @Test
    fun `a backup survives an encrypt and decrypt round trip, including unicode`() {
        val data = sample()
        same(data, BackupCodec.decrypt(BackupCodec.encrypt(data, pass, iterations), pass))
    }

    @Test
    fun `the production iteration count round trips and stays reasonably fast`() {
        val started = System.nanoTime()
        val file = BackupCodec.encrypt(sample(), pass)
        same(sample(), BackupCodec.decrypt(file, pass))
        val seconds = (System.nanoTime() - started) / 1e9
        assertTrue(seconds < 20, "encrypt+decrypt took ${seconds}s")
        println("backup encrypt+decrypt at ${BackupCodec.DEFAULT_ITERATIONS} iterations: ${"%.2f".format(seconds)}s on this machine")
    }

    @Test
    fun `an empty backup round trips`() {
        val empty = BackupData(1, emptyList(), emptyList(), emptyList(), emptyList())
        same(empty, BackupCodec.decrypt(BackupCodec.encrypt(empty, pass, iterations), pass))
    }

    @Test
    fun `the wrong passphrase is rejected`() {
        val file = BackupCodec.encrypt(sample(), pass, iterations)
        val e = assertFailsWith<BackupException> { BackupCodec.decrypt(file, "wrong passphrase!".toCharArray()) }
        assertEquals(BackupException.Kind.WRONG_PASSPHRASE_OR_CORRUPT, e.kind)
    }

    @Test
    fun `flipping any single byte after the magic makes decryption fail`() {
        val file = BackupCodec.encrypt(sample(), pass, iterations)
        // header (salt, iv), the middle of the ciphertext, and the final tag byte
        for (index in listOf(10, 14, 20, 30, 45, file.size / 2, file.size - 1)) {
            val tampered = file.copyOf().also { it[index] = (it[index].toInt() xor 0x01).toByte() }
            val e = assertFailsWith<BackupException>("byte $index") { BackupCodec.decrypt(tampered, pass) }
            assertTrue(
                e.kind == BackupException.Kind.WRONG_PASSPHRASE_OR_CORRUPT || e.kind == BackupException.Kind.MALFORMED,
                "byte $index gave ${e.kind}"
            )
        }
    }

    @Test
    fun `lowering the iteration count in the header is detected, not honoured`() {
        val file = BackupCodec.encrypt(sample(), pass, iterations + 50_000)
        // iterations live at offset 8..11; set them to the minimum so a downgrade would be tempting
        val downgraded = file.copyOf()
        val min = BackupCodec.MIN_ITERATIONS
        downgraded[8] = (min shr 24).toByte(); downgraded[9] = (min shr 16).toByte()
        downgraded[10] = (min shr 8).toByte(); downgraded[11] = min.toByte()
        assertFailsWith<BackupException> { BackupCodec.decrypt(downgraded, pass) }
    }

    @Test
    fun `an absurd iteration count is refused immediately instead of grinding`() {
        val file = BackupCodec.encrypt(sample(), pass, iterations)
        val hostile = file.copyOf()
        hostile[8] = 0x7F; hostile[9] = 0xFF.toByte(); hostile[10] = 0xFF.toByte(); hostile[11] = 0xFF.toByte()
        val started = System.nanoTime()
        val e = assertFailsWith<BackupException> { BackupCodec.decrypt(hostile, pass) }
        assertEquals(BackupException.Kind.MALFORMED, e.kind)
        assertTrue((System.nanoTime() - started) < 500_000_000, "must fail before deriving a key")
    }

    @Test
    fun `non backups and other versions give clear errors`() {
        assertEquals(BackupException.Kind.NOT_A_BACKUP, assertFailsWith<BackupException> { BackupCodec.decrypt(ByteArray(0), pass) }.kind)
        assertEquals(BackupException.Kind.NOT_A_BACKUP, assertFailsWith<BackupException> { BackupCodec.decrypt("just some text file".toByteArray().copyOf(200), pass) }.kind)

        val file = BackupCodec.encrypt(sample(), pass, iterations)
        val newer = file.copyOf().also { it[6] = 2 }
        assertEquals(BackupException.Kind.UNSUPPORTED_VERSION, assertFailsWith<BackupException> { BackupCodec.decrypt(newer, pass) }.kind)

        assertEquals(BackupException.Kind.TOO_LARGE, assertFailsWith<BackupException> { BackupCodec.decrypt(ByteArray(BackupCodec.MAX_FILE_BYTES + 1), pass) }.kind)
    }

    @Test
    fun `a truncated file fails cleanly`() {
        val file = BackupCodec.encrypt(sample(), pass, iterations)
        for (cut in listOf(file.size - 1, file.size - 20, 41, 40)) {
            assertFailsWith<BackupException>("cut at $cut") { BackupCodec.decrypt(file.copyOf(cut), pass) }
        }
    }

    @Test
    fun `the file reveals nothing and is different every time`() {
        val a = BackupCodec.encrypt(sample(), pass, iterations)
        val b = BackupCodec.encrypt(sample(), pass, iterations)
        assertFalse(a.contentEquals(b), "salt and iv are random")
        val text = String(a, Charsets.ISO_8859_1)
        for (secret in listOf("PRIVATE KEY", "SECRETSECRET", "bastion.example.com", "deploy", "ssh-ed25519")) {
            assertFalse(text.contains(secret), "plaintext '$secret' leaked into the file")
        }
    }

    @Test
    fun `hostile payloads cannot cause huge allocations`() {
        fun payload(block: DataOutputStream.() -> Unit) =
            ByteArrayOutputStream().also { DataOutputStream(it).use(block) }.toByteArray()

        // claims two billion keys
        assertFailsWith<BackupException> { BackupCodec.deserialize(payload { writeLong(1); writeInt(Int.MAX_VALUE) }) }
        // one key whose name claims to be 2 GB
        assertFailsWith<BackupException> {
            BackupCodec.deserialize(payload { writeLong(1); writeInt(1); writeLong(1); writeInt(Int.MAX_VALUE) })
        }
        // length longer than the data that follows
        assertFailsWith<BackupException> {
            BackupCodec.deserialize(payload { writeLong(1); writeInt(1); writeLong(1); writeInt(500_000); write(ByteArray(10)) })
        }
        // trailing garbage after a valid payload
        val valid = BackupCodec.serialize(sample())
        assertFailsWith<BackupException> { BackupCodec.deserialize(valid + byteArrayOf(1, 2, 3)) }
        // negative counts
        assertFailsWith<BackupException> { BackupCodec.deserialize(payload { writeLong(1); writeInt(-1) }) }
    }

    @Test
    fun `passphrase policy`() {
        assertNotNull(BackupPassphrase.problem("short"))
        assertNotNull(BackupPassphrase.problem("          "))
        assertNotNull(BackupPassphrase.problem("aaaaaaaaaaaa"))
        assertNotNull(BackupPassphrase.problem("abababababab"))
        assertNull(BackupPassphrase.problem("correct horse battery"))
        assertNull(BackupPassphrase.problem("P4ssw0rd!xyz"))
    }

    @Test
    fun `encrypt refuses weak iteration counts`() {
        assertFailsWith<IllegalArgumentException> { BackupCodec.encrypt(sample(), pass, 1_000) }
    }
}
