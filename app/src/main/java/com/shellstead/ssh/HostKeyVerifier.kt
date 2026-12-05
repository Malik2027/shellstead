package com.shellstead.ssh

import com.jcraft.jsch.HostKey
import com.jcraft.jsch.HostKeyRepository
import com.jcraft.jsch.UserInfo
import java.util.Base64

data class KnownHost(
    val hostId: String,
    val keyType: String,
    val keyBase64: String,
    val fingerprint: String
)

/** Blocking store; always called from an I/O thread. */
interface KnownHostStore {
    fun find(hostId: String): List<KnownHost>
    fun save(host: KnownHost)
    fun remove(hostId: String)
}

data class HostKeyPrompt(val hostId: String, val keyType: String, val fingerprint: String)

/** Blocks until the user decides whether to trust a never-seen host key. */
fun interface HostKeyPromptHandler {
    fun confirm(prompt: HostKeyPrompt): Boolean
}

enum class HostKeyFailure { REJECTED_BY_USER, CHANGED }

class HostKeyException(
    val failure: HostKeyFailure,
    val hostId: String,
    message: String
) : Exception(message)

/**
 * Trust-on-first-use host key verification.
 * Unknown host: ask the user, persist on approval. Known host with a different key: refuse, never prompt.
 */
class HostKeyVerifier(
    private val store: KnownHostStore,
    private val prompt: HostKeyPromptHandler
) : HostKeyRepository {

    @Volatile
    var lastFailure: HostKeyException? = null
        private set

    fun resetFailure() {
        lastFailure = null
    }

    override fun check(host: String?, key: ByteArray?): Int {
        if (host == null || key == null) return HostKeyRepository.NOT_INCLUDED
        val hostId = host.lowercase()
        val type = Fingerprints.keyType(key)
        val encoded = Base64.getEncoder().encodeToString(key)
        val fingerprint = Fingerprints.sha256(key)

        val known = store.find(hostId)
        if (known.isNotEmpty()) {
            if (known.any { it.keyType == type && it.keyBase64 == encoded }) return HostKeyRepository.OK
            lastFailure = HostKeyException(
                HostKeyFailure.CHANGED,
                hostId,
                "HOST KEY CHANGED for $hostId. Expected ${known.first().fingerprint}, " +
                    "server presented $fingerprint. This could be a man-in-the-middle attack. " +
                    "Connection refused."
            )
            return HostKeyRepository.CHANGED
        }

        val trusted = prompt.confirm(HostKeyPrompt(hostId, type, fingerprint))
        if (!trusted) {
            lastFailure = HostKeyException(
                HostKeyFailure.REJECTED_BY_USER,
                hostId,
                "Host key for $hostId was not trusted. Connection cancelled."
            )
            return HostKeyRepository.NOT_INCLUDED
        }
        store.save(KnownHost(hostId, type, encoded, fingerprint))
        return HostKeyRepository.OK
    }

    // JSch only calls add() in "ask" mode, which we don't use; persistence happens in check().
    override fun add(hostkey: HostKey?, ui: UserInfo?) {}

    override fun remove(host: String?, type: String?) {
        host?.let { store.remove(it.lowercase()) }
    }

    override fun remove(host: String?, type: String?, key: ByteArray?) {
        host?.let { store.remove(it.lowercase()) }
    }

    override fun getKnownHostsRepositoryID(): String = "shellstead-room"

    override fun getHostKey(): Array<HostKey> = emptyArray()

    // Lets JSch prefer the key type we already trust when negotiating.
    override fun getHostKey(host: String?, type: String?): Array<HostKey> {
        if (host == null) return emptyArray()
        return store.find(host.lowercase())
            .filter { type == null || it.keyType == type }
            .mapNotNull {
                runCatching { HostKey(host, Base64.getDecoder().decode(it.keyBase64)) }.getOrNull()
            }
            .toTypedArray()
    }
}
