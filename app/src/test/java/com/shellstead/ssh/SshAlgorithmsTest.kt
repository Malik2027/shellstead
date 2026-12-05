package com.shellstead.ssh

import java.util.Properties
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SshAlgorithmsTest {

    private val all = listOf(
        SshAlgorithms.KEX, SshAlgorithms.CIPHERS, SshAlgorithms.MACS, SshAlgorithms.HOST_KEYS
    ).flatMap { it.split(",") }

    @Test
    fun `no weak algorithms are offered`() {
        val banned = listOf("sha1", "cbc", "3des", "md5", "arcfour", "blowfish")
        for (alg in all) {
            for (b in banned) assertFalse(alg.contains(b), "weak algorithm offered: $alg")
            assertFalse(alg == "diffie-hellman-group1-sha1" || alg.startsWith("diffie-hellman-group1-"), "group1 offered")
        }
        assertFalse(SshAlgorithms.HOST_KEYS.split(",").contains("ssh-rsa"), "SHA-1 ssh-rsa signatures must be off")
        assertFalse(SshAlgorithms.HOST_KEYS.split(",").contains("ssh-dss"))
    }

    @Test
    fun `modern defaults are present`() {
        assertTrue(SshAlgorithms.KEX.contains("curve25519-sha256"))
        assertTrue(SshAlgorithms.CIPHERS.contains("aes256-gcm@openssh.com"))
        assertTrue(SshAlgorithms.HOST_KEYS.contains("ssh-ed25519"))
        assertTrue(SshAlgorithms.HOST_KEYS.contains("rsa-sha2-512"))
    }

    @Test
    fun `applyTo sets every algorithm family`() {
        val props = Properties()
        SshAlgorithms.applyTo(props)
        assertEquals(SshAlgorithms.KEX, props["kex"])
        assertEquals(SshAlgorithms.CIPHERS, props["cipher.s2c"])
        assertEquals(SshAlgorithms.CIPHERS, props["cipher.c2s"])
        assertEquals(SshAlgorithms.MACS, props["mac.s2c"])
        assertEquals(SshAlgorithms.MACS, props["mac.c2s"])
        assertEquals(SshAlgorithms.HOST_KEYS, props["server_host_key"])
        assertEquals(SshAlgorithms.HOST_KEYS, props["PubkeyAcceptedAlgorithms"])
    }
}
