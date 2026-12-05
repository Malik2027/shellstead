package com.shellstead.ssh

import java.security.MessageDigest
import java.util.Base64

object Fingerprints {

    /** OpenSSH-style fingerprint: "SHA256:" + unpadded base64 of the SHA-256 of the key blob. */
    fun sha256(keyBlob: ByteArray): String =
        "SHA256:" + Base64.getEncoder().withoutPadding()
            .encodeToString(MessageDigest.getInstance("SHA-256").digest(keyBlob))

    /** Reads the algorithm name ("ssh-ed25519", "ssh-rsa", ...) from the head of an SSH public key blob. */
    fun keyType(keyBlob: ByteArray): String {
        require(keyBlob.size >= 4) { "Key blob too short" }
        val len = ((keyBlob[0].toInt() and 0xff) shl 24) or
            ((keyBlob[1].toInt() and 0xff) shl 16) or
            ((keyBlob[2].toInt() and 0xff) shl 8) or
            (keyBlob[3].toInt() and 0xff)
        require(len in 1..(keyBlob.size - 4)) { "Malformed key blob" }
        return String(keyBlob, 4, len, Charsets.US_ASCII)
    }
}
