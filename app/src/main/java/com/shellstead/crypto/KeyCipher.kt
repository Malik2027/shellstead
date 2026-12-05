package com.shellstead.crypto

import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

interface KeyCipher {
    fun encrypt(plain: String): String
    fun decrypt(stored: String): String
    fun isEncrypted(stored: String): Boolean
}

/**
 * AES-256-GCM envelope: "v1:" + base64(iv) + ":" + base64(ciphertext+tag).
 * Values without the prefix are legacy plain-Base64 entries: decrypt() still reads them so
 * callers can re-encrypt, and isEncrypted() reports false for them.
 */
class AesGcmKeyCipher(private val keyProvider: () -> SecretKey) : KeyCipher {

    companion object {
        private const val PREFIX = "v1:"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val TAG_BITS = 128
    }

    override fun encrypt(plain: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, keyProvider())
        val ct = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        val enc = Base64.getEncoder()
        return PREFIX + enc.encodeToString(cipher.iv) + ":" + enc.encodeToString(ct)
    }

    override fun decrypt(stored: String): String {
        if (!isEncrypted(stored)) {
            return String(Base64.getDecoder().decode(stored), Charsets.UTF_8)
        }
        val parts = stored.removePrefix(PREFIX).split(":")
        require(parts.size == 2) { "Malformed encrypted value" }
        val dec = Base64.getDecoder()
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, keyProvider(), GCMParameterSpec(TAG_BITS, dec.decode(parts[0])))
        return String(cipher.doFinal(dec.decode(parts[1])), Charsets.UTF_8)
    }

    override fun isEncrypted(stored: String): Boolean = stored.startsWith(PREFIX)
}
