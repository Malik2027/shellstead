package com.shellstead.backup

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.IOException
import java.nio.ByteBuffer
import java.security.GeneralSecurityException
import java.security.SecureRandom
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/** Passphrase rules for new backups. */
object BackupPassphrase {
    const val MIN_LENGTH = 10

    fun problem(passphrase: String): String? = when {
        passphrase.length < MIN_LENGTH -> "Use at least $MIN_LENGTH characters."
        passphrase.isBlank() -> "The passphrase cannot be only spaces."
        passphrase.toSet().size < 4 -> "Use a passphrase with more variety."
        else -> null
    }
}

/**
 * File format (all integers big-endian):
 *
 *     "SHSTBK" | version=1 | kdf=1 (PBKDF2-HMAC-SHA256) | iterations:int | salt[16] | iv[12] | ciphertext+tag
 *
 * The 40-byte header is authenticated as AES-GCM additional data, so changing the iteration count
 * or anything else in it makes decryption fail. The key is derived from the passphrase and never stored.
 */
object BackupCodec {
    const val DEFAULT_ITERATIONS = 600_000
    const val MIN_ITERATIONS = 100_000
    const val MAX_ITERATIONS = 5_000_000
    const val MAX_FILE_BYTES = 8 * 1024 * 1024

    private val MAGIC = "SHSTBK".toByteArray(Charsets.US_ASCII)
    private const val VERSION: Byte = 1
    private const val KDF_PBKDF2_SHA256: Byte = 1
    private const val SALT_BYTES = 16
    private const val IV_BYTES = 12
    private const val TAG_BITS = 128
    private const val HEADER_BYTES = 6 + 1 + 1 + 4 + SALT_BYTES + IV_BYTES

    private const val MAX_ITEMS = 10_000
    private const val MAX_STRING_BYTES = 1 * 1024 * 1024

    private val random = SecureRandom()

    fun encrypt(data: BackupData, passphrase: CharArray, iterations: Int = DEFAULT_ITERATIONS): ByteArray {
        require(iterations in MIN_ITERATIONS..MAX_ITERATIONS) { "iterations out of range" }
        val salt = ByteArray(SALT_BYTES).also(random::nextBytes)
        val iv = ByteArray(IV_BYTES).also(random::nextBytes)
        val header = ByteBuffer.allocate(HEADER_BYTES)
            .put(MAGIC).put(VERSION).put(KDF_PBKDF2_SHA256).putInt(iterations).put(salt).put(iv).array()

        val plain = serialize(data)
        val key = deriveKey(passphrase, salt, iterations)
        try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BITS, iv))
            cipher.updateAAD(header)
            return header + cipher.doFinal(plain)
        } finally {
            key.fill(0)
            plain.fill(0)
        }
    }

    fun decrypt(file: ByteArray, passphrase: CharArray): BackupData {
        if (file.size > MAX_FILE_BYTES) throw BackupException(BackupException.Kind.TOO_LARGE, "This file is too large to be a Shellstead backup.")
        if (file.size < HEADER_BYTES + TAG_BITS / 8 || !file.copyOfRange(0, MAGIC.size).contentEquals(MAGIC)) {
            throw BackupException(BackupException.Kind.NOT_A_BACKUP, "This is not a Shellstead backup file.")
        }
        val buf = ByteBuffer.wrap(file, MAGIC.size, HEADER_BYTES - MAGIC.size)
        val version = buf.get()
        val kdf = buf.get()
        if (version != VERSION || kdf != KDF_PBKDF2_SHA256) {
            throw BackupException(BackupException.Kind.UNSUPPORTED_VERSION, "This backup was made by a newer version of Shellstead. Update the app and try again.")
        }
        val iterations = buf.getInt()
        // Checked before any work is done so a hostile file cannot make the phone grind for minutes.
        if (iterations !in MIN_ITERATIONS..MAX_ITERATIONS) {
            throw BackupException(BackupException.Kind.MALFORMED, "This backup file is damaged.")
        }
        val salt = ByteArray(SALT_BYTES).also { buf.get(it) }
        val iv = ByteArray(IV_BYTES).also { buf.get(it) }

        val key = deriveKey(passphrase, salt, iterations)
        val plain = try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BITS, iv))
            cipher.updateAAD(file, 0, HEADER_BYTES)
            cipher.doFinal(file, HEADER_BYTES, file.size - HEADER_BYTES)
        } catch (e: AEADBadTagException) {
            throw BackupException(BackupException.Kind.WRONG_PASSPHRASE_OR_CORRUPT, "Wrong passphrase, or the backup file is damaged.")
        } catch (e: GeneralSecurityException) {
            throw BackupException(BackupException.Kind.WRONG_PASSPHRASE_OR_CORRUPT, "Wrong passphrase, or the backup file is damaged.")
        } finally {
            key.fill(0)
        }
        try {
            return deserialize(plain)
        } finally {
            plain.fill(0)
        }
    }

    private fun deriveKey(passphrase: CharArray, salt: ByteArray, iterations: Int): ByteArray {
        val spec = PBEKeySpec(passphrase, salt, iterations, 256)
        try {
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }

    // ------------------------------------------------------------------ payload

    internal fun serialize(data: BackupData): ByteArray {
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).use { out ->
            out.writeLong(data.createdAt)
            out.writeInt(data.keys.size)
            data.keys.forEach {
                out.writeLong(it.ref); out.str(it.name); out.str(it.keyType); out.str(it.privateKeyPem)
                out.str(it.publicKey); out.str(it.comment); out.str(it.fingerprint)
                out.writeLong(it.createdAt); out.writeBoolean(it.passphraseProtected)
            }
            out.writeInt(data.connections.size)
            data.connections.forEach {
                out.writeLong(it.ref); out.str(it.name); out.str(it.host); out.writeInt(it.port); out.str(it.username)
                out.str(it.authType); out.optLong(it.keyRef); out.writeBoolean(it.useAgentForwarding)
                out.writeBoolean(it.useCompression); out.writeInt(it.connectionTimeout); out.writeInt(it.keepAliveInterval)
                out.optLong(it.jumpRef); out.writeLong(it.createdAt); out.writeInt(it.sortOrder)
                out.writeBoolean(it.groupName != null); if (it.groupName != null) out.str(it.groupName); out.str(it.tags)
            }
            out.writeInt(data.forwards.size)
            data.forwards.forEach {
                out.writeLong(it.connectionRef); out.str(it.type); out.str(it.bindHost); out.writeInt(it.bindPort)
                out.str(it.destHost); out.writeInt(it.destPort)
            }
            out.writeInt(data.knownHosts.size)
            data.knownHosts.forEach {
                out.str(it.hostId); out.str(it.keyType); out.str(it.keyBase64); out.str(it.fingerprint); out.writeLong(it.firstSeenAt)
            }
            out.writeInt(data.snippets.size)
            data.snippets.forEach {
                out.str(it.name); out.str(it.command); out.writeBoolean(it.runImmediately); out.writeInt(it.sortOrder)
            }
        }
        return bytes.toByteArray()
    }

    internal fun deserialize(plain: ByteArray): BackupData {
        try {
            val input = DataInputStream(ByteArrayInputStream(plain))
            val createdAt = input.readLong()
            val keys = List(input.count()) {
                BackupKey(
                    ref = input.readLong(), name = input.str(), keyType = input.str(), privateKeyPem = input.str(),
                    publicKey = input.str(), comment = input.str(), fingerprint = input.str(),
                    createdAt = input.readLong(), passphraseProtected = input.readBoolean()
                )
            }
            val connections = List(input.count()) {
                BackupConnection(
                    ref = input.readLong(), name = input.str(), host = input.str(), port = input.readInt(),
                    username = input.str(), authType = input.str(), keyRef = input.optLong(),
                    useAgentForwarding = input.readBoolean(), useCompression = input.readBoolean(),
                    connectionTimeout = input.readInt(), keepAliveInterval = input.readInt(),
                    jumpRef = input.optLong(), createdAt = input.readLong(), sortOrder = input.readInt(),
                    groupName = if (input.readBoolean()) input.str() else null, tags = input.str()
                )
            }
            val forwards = List(input.count()) {
                BackupForward(
                    connectionRef = input.readLong(), type = input.str(), bindHost = input.str(),
                    bindPort = input.readInt(), destHost = input.str(), destPort = input.readInt()
                )
            }
            val knownHosts = List(input.count()) {
                BackupKnownHost(
                    hostId = input.str(), keyType = input.str(), keyBase64 = input.str(),
                    fingerprint = input.str(), firstSeenAt = input.readLong()
                )
            }
            val snippets = List(input.count()) {
                BackupSnippet(input.str(), input.str(), input.readBoolean(), input.readInt())
            }
            if (input.available() != 0) throw malformed()
            return BackupData(createdAt, keys, connections, forwards, knownHosts, snippets)
        } catch (e: EOFException) {
            throw malformed()
        } catch (e: IOException) {
            throw malformed()
        } catch (e: IllegalArgumentException) {
            throw malformed()
        }
    }

    private fun malformed() = BackupException(BackupException.Kind.MALFORMED, "This backup file is damaged.")

    private fun DataOutputStream.str(value: String) {
        val bytes = value.toByteArray(Charsets.UTF_8)
        writeInt(bytes.size)
        write(bytes)
    }

    private fun DataOutputStream.optLong(value: Long?) {
        writeBoolean(value != null)
        if (value != null) writeLong(value)
    }

    private fun DataInputStream.count(): Int = readInt().also { require(it in 0..MAX_ITEMS) }

    private fun DataInputStream.str(): String {
        val length = readInt()
        require(length in 0..MAX_STRING_BYTES && length <= available())
        return ByteArray(length).also { readFully(it) }.toString(Charsets.UTF_8)
    }

    private fun DataInputStream.optLong(): Long? = if (readBoolean()) readLong() else null
}
