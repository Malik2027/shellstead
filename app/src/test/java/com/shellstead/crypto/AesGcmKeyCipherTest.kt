package com.shellstead.crypto

import java.util.Base64
import javax.crypto.AEADBadTagException
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class AesGcmKeyCipherTest {

    private fun newKey(): SecretKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

    private val pem = "-----BEGIN OPENSSH PRIVATE KEY-----\nb3BlbnNzaC1rZXktdjEAAAAA\n-----END OPENSSH PRIVATE KEY-----\n"

    @Test
    fun `round trip returns the original key`() {
        val key = newKey()
        val cipher = AesGcmKeyCipher { key }
        assertEquals(pem, cipher.decrypt(cipher.encrypt(pem)))
    }

    @Test
    fun `stored value does not contain the plaintext or its base64`() {
        val cipher = AesGcmKeyCipher(newKey().let { k -> { k } })
        val stored = cipher.encrypt(pem)
        assertFalse(stored.contains("BEGIN OPENSSH"))
        assertFalse(stored.contains(Base64.getEncoder().encodeToString(pem.toByteArray())))
        assertTrue(cipher.isEncrypted(stored))
    }

    @Test
    fun `same plaintext encrypts differently each time`() {
        val cipher = AesGcmKeyCipher(newKey().let { k -> { k } })
        assertNotEquals(cipher.encrypt(pem), cipher.encrypt(pem))
    }

    @Test
    fun `tampered ciphertext is rejected`() {
        val cipher = AesGcmKeyCipher(newKey().let { k -> { k } })
        val stored = cipher.encrypt(pem)
        val (iv, ct) = stored.removePrefix("v1:").split(":")
        val bytes = Base64.getDecoder().decode(ct)
        bytes[0] = (bytes[0].toInt() xor 1).toByte()
        val tampered = "v1:$iv:" + Base64.getEncoder().encodeToString(bytes)
        assertFailsWith<AEADBadTagException> { cipher.decrypt(tampered) }
    }

    @Test
    fun `a different key cannot decrypt`() {
        val a = AesGcmKeyCipher(newKey().let { k -> { k } })
        val b = AesGcmKeyCipher(newKey().let { k -> { k } })
        assertFailsWith<AEADBadTagException> { b.decrypt(a.encrypt(pem)) }
    }

    @Test
    fun `legacy base64 values are readable but reported as not encrypted`() {
        val cipher = AesGcmKeyCipher(newKey().let { k -> { k } })
        val legacy = Base64.getEncoder().encodeToString(pem.toByteArray())
        assertFalse(cipher.isEncrypted(legacy))
        assertEquals(pem, cipher.decrypt(legacy))
    }

    @Test
    fun `malformed envelope is rejected`() {
        val cipher = AesGcmKeyCipher(newKey().let { k -> { k } })
        assertFailsWith<IllegalArgumentException> { cipher.decrypt("v1:onlyonepart") }
    }

    @Test
    fun `unicode comments survive`() {
        val cipher = AesGcmKeyCipher(newKey().let { k -> { k } })
        val text = "key for сервер ✓\n$pem"
        assertEquals(text, cipher.decrypt(cipher.encrypt(text)))
    }
}
