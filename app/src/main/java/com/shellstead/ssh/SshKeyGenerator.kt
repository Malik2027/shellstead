package com.shellstead.ssh

import com.jcraft.jsch.JSch
import com.jcraft.jsch.KeyPair
import com.shellstead.data.KeyType
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.security.KeyPairGenerator
import java.security.SecureRandom
import java.util.Base64

class GeneratedKey(
    val privateKeyPem: String,
    val publicKeyLine: String,
    val fingerprint: String
)

object SshKeyGenerator {

    fun generate(type: KeyType, comment: String = "shellstead@android"): GeneratedKey {
        if (type == KeyType.ED25519) return generateEd25519(comment)
        val jsch = JSch()
        val kpair = when (type) {
            KeyType.ED25519 -> error("handled above")
            KeyType.RSA_2048 -> KeyPair.genKeyPair(jsch, KeyPair.RSA, 2048)
            KeyType.RSA_4096 -> KeyPair.genKeyPair(jsch, KeyPair.RSA, 4096)
            KeyType.ECDSA_256 -> KeyPair.genKeyPair(jsch, KeyPair.ECDSA, 256)
            KeyType.ECDSA_384 -> KeyPair.genKeyPair(jsch, KeyPair.ECDSA, 384)
            KeyType.ECDSA_521 -> KeyPair.genKeyPair(jsch, KeyPair.ECDSA, 521)
        }
        try {
            val priv = ByteArrayOutputStream().also { kpair.writePrivateKey(it) }
            val pub = ByteArrayOutputStream().also { kpair.writePublicKey(it, comment) }
            return GeneratedKey(
                privateKeyPem = priv.toString("UTF-8"),
                publicKeyLine = pub.toString("UTF-8").trim(),
                fingerprint = Fingerprints.sha256(kpair.publicKeyBlob)
            )
        } finally {
            kpair.dispose()
        }
    }

    // JSch 0.2.x cannot serialize Ed25519 private keys, so the key is generated with the JDK
    // (Android 13+/JDK 15+) and written in the OpenSSH v1 format that JSch can load.
    private fun generateEd25519(comment: String): GeneratedKey {
        val pair = try {
            KeyPairGenerator.getInstance("Ed25519").generateKeyPair()
        } catch (e: java.security.NoSuchAlgorithmException) {
            throw UnsupportedOperationException("Ed25519 needs Android 13 or newer. Choose ECDSA or RSA instead.", e)
        }
        val seed = pair.private.encoded.takeLast(32).toByteArray()
        val pub = pair.public.encoded.takeLast(32).toByteArray()

        val pubBlob = sshBlob { writeString("ssh-ed25519".toByteArray()); writeString(pub) }

        val check = ByteArray(4).also { SecureRandom().nextBytes(it) }
        val priv = ByteArrayOutputStream()
        priv.write(check); priv.write(check)
        priv.write(sshBlob {
            writeString("ssh-ed25519".toByteArray())
            writeString(pub)
            writeString(seed + pub)
            writeString(comment.toByteArray())
        })
        var pad = 1
        while (priv.size() % 8 != 0) priv.write(pad++)

        val body = ByteArrayOutputStream()
        body.write("openssh-key-v1\u0000".toByteArray(Charsets.US_ASCII))
        body.write(sshBlob {
            writeString("none".toByteArray())
            writeString("none".toByteArray())
            writeString(ByteArray(0))
            writeInt(1)
            writeString(pubBlob)
            writeString(priv.toByteArray())
        })

        val b64 = Base64.getMimeEncoder(70, "\n".toByteArray()).encodeToString(body.toByteArray())
        return GeneratedKey(
            privateKeyPem = "-----BEGIN OPENSSH PRIVATE KEY-----\n$b64\n-----END OPENSSH PRIVATE KEY-----\n",
            publicKeyLine = "ssh-ed25519 ${Base64.getEncoder().encodeToString(pubBlob)} $comment",
            fingerprint = Fingerprints.sha256(pubBlob)
        )
    }

    private fun sshBlob(block: DataOutputStream.() -> Unit): ByteArray {
        val out = ByteArrayOutputStream()
        DataOutputStream(out).block()
        return out.toByteArray()
    }

    private fun DataOutputStream.writeString(bytes: ByteArray) {
        writeInt(bytes.size)
        write(bytes)
    }
}
