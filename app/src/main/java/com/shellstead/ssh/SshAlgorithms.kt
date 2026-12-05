package com.shellstead.ssh

import java.util.Properties

/** Explicit modern-only algorithm policy: no SHA-1 kex/MACs/signatures, no CBC, no 3DES, no group1. */
object SshAlgorithms {
    const val KEX = "curve25519-sha256,curve25519-sha256@libssh.org," +
        "ecdh-sha2-nistp256,ecdh-sha2-nistp384,ecdh-sha2-nistp521," +
        "diffie-hellman-group-exchange-sha256,diffie-hellman-group16-sha512,diffie-hellman-group18-sha512"

    const val CIPHERS = "chacha20-poly1305@openssh.com,aes256-gcm@openssh.com,aes128-gcm@openssh.com," +
        "aes256-ctr,aes192-ctr,aes128-ctr"

    const val MACS = "hmac-sha2-256-etm@openssh.com,hmac-sha2-512-etm@openssh.com,hmac-sha2-256,hmac-sha2-512"

    const val HOST_KEYS = "ssh-ed25519,ecdsa-sha2-nistp256,ecdsa-sha2-nistp384,ecdsa-sha2-nistp521," +
        "rsa-sha2-512,rsa-sha2-256"

    fun applyTo(config: Properties) {
        config["kex"] = KEX
        config["cipher.s2c"] = CIPHERS
        config["cipher.c2s"] = CIPHERS
        config["mac.s2c"] = MACS
        config["mac.c2s"] = MACS
        config["server_host_key"] = HOST_KEYS
        config["PubkeyAcceptedAlgorithms"] = HOST_KEYS
    }
}
