package com.shellstead.ssh

import com.jcraft.jsch.JSch
import com.jcraft.jsch.KeyPair
import com.shellstead.data.KeyType
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer

class ImportedKey(
    val privateKeyPem: String,
    val publicKeyLine: String,
    val fingerprint: String,
    val keyType: KeyType,
    val passphraseProtected: Boolean
)

/** Validates a user-supplied private key file. The key is kept in its original form, so protected keys stay protected. */
object SshKeyImporter {

    const val MAX_CHARS = 64 * 1024
    private const val MIN_RSA_BITS = 2048

    /** True if the key needs a passphrase; failure carries a user-readable reason. */
    fun requiresPassphrase(text: String): Result<Boolean> = runCatching {
        val kp = load(text)
        try {
            kp.isEncrypted
        } finally {
            kp.dispose()
        }
    }

    fun import(text: String, passphrase: String?, comment: String = "imported"): Result<ImportedKey> = runCatching {
        val kp = load(text)
        try {
            val protected = kp.isEncrypted
            if (protected) {
                require(!passphrase.isNullOrEmpty()) { "This key is passphrase-protected. Enter its passphrase." }
                val unlocked = try {
                    kp.decrypt(passphrase.toByteArray(Charsets.UTF_8))
                } catch (e: OutOfMemoryError) {
                    false // wrong passphrase makes JSch parse garbage
                } catch (e: Exception) {
                    false
                }
                require(unlocked) { "Wrong passphrase." }
            }
            val blob = kp.publicKeyBlob ?: throw IllegalArgumentException("Could not read the public key.")
            requireConsistent(kp)
            val publicLine = ByteArrayOutputStream().also { kp.writePublicKey(it, comment) }
                .toString("UTF-8").trim()
            ImportedKey(
                privateKeyPem = text.trim() + "\n",
                publicKeyLine = publicLine,
                fingerprint = Fingerprints.sha256(blob),
                keyType = keyTypeOf(blob),
                passphraseProtected = protected
            )
        } finally {
            kp.dispose()
        }
    }

    private fun load(text: String): KeyPair {
        require(text.length <= MAX_CHARS) { "File is too large to be an SSH key." }
        require(text.contains("PRIVATE KEY")) {
            "This is not a private key file. Choose the private key (for example id_ed25519), not the .pub file."
        }
        return try {
            KeyPair.load(JSch(), text.trim().toByteArray(Charsets.UTF_8), null)
        } catch (e: Exception) {
            throw IllegalArgumentException("Unsupported or corrupted private key.", e)
        }
    }

    // JSch parses damaged keys without complaint; signing and verifying proves the private and public halves match.
    private fun requireConsistent(kp: KeyPair) {
        val corrupted = IllegalArgumentException("The private key is corrupted or incomplete.")
        val ok = try {
            val data = "shellstead-key-check".toByteArray()
            val signature = kp.getSignature(data) ?: throw corrupted
            kp.verifier.run {
                update(data)
                verify(signature)
            }
        } catch (e: Exception) {
            throw corrupted
        }
        if (!ok) throw corrupted
    }

    private fun keyTypeOf(blob: ByteArray): KeyType = when (val alg = Fingerprints.keyType(blob)) {
        "ssh-ed25519" -> KeyType.ED25519
        "ecdsa-sha2-nistp256" -> KeyType.ECDSA_256
        "ecdsa-sha2-nistp384" -> KeyType.ECDSA_384
        "ecdsa-sha2-nistp521" -> KeyType.ECDSA_521
        "ssh-rsa" -> {
            val bits = rsaBits(blob)
            require(bits >= MIN_RSA_BITS) { "RSA keys shorter than $MIN_RSA_BITS bits are not accepted ($bits-bit key)." }
            if (bits >= 3500) KeyType.RSA_4096 else KeyType.RSA_2048
        }
        else -> throw IllegalArgumentException("Key type $alg is not supported.")
    }

    private fun rsaBits(blob: ByteArray): Int {
        val buf = ByteBuffer.wrap(blob)
        fun next(): ByteArray = ByteArray(buf.int).also { buf.get(it) }
        next() // algorithm name
        next() // public exponent
        val modulus = next()
        val firstNonZero = modulus.indexOfFirst { it.toInt() != 0 }
        return (modulus.size - firstNonZero) * 8
    }
}
