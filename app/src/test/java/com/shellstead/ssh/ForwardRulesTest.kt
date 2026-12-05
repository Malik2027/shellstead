package com.shellstead.ssh

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ForwardRulesTest {

    private fun local(bind: String = "127.0.0.1", bindPort: Int = 8080, dest: String = "db.internal", destPort: Int = 5432) =
        ForwardRule(ForwardType.LOCAL, bind, bindPort, dest, destPort)

    @Test
    fun `a normal local forward is valid`() {
        assertNull(ForwardRules.validate(local()))
        assertNull(ForwardRules.validate(local(bind = "localhost")))
        assertNull(ForwardRules.validate(local(bind = "::1", dest = "10.0.0.5")))
    }

    @Test
    fun `local and dynamic forwards must listen on loopback only`() {
        assertNotNull(ForwardRules.validate(local(bind = "0.0.0.0")))
        assertNotNull(ForwardRules.validate(local(bind = "192.168.1.5")))
        assertNotNull(ForwardRules.validate(local(bind = "")))
        assertNotNull(ForwardRules.validate(ForwardRule(ForwardType.DYNAMIC, "0.0.0.0", 1080)))
    }

    @Test
    fun `android cannot bind privileged local ports`() {
        assertNotNull(ForwardRules.validate(local(bindPort = 80)))
        assertNotNull(ForwardRules.validate(local(bindPort = 1023)))
        assertNull(ForwardRules.validate(local(bindPort = 1024)))
        assertNotNull(ForwardRules.validate(local(bindPort = 65536)))
        assertNotNull(ForwardRules.validate(local(bindPort = 0)))
    }

    @Test
    fun `destination must be a sane host and port`() {
        assertNotNull(ForwardRules.validate(local(dest = "")))
        assertNotNull(ForwardRules.validate(local(dest = "bad host")))
        assertNotNull(ForwardRules.validate(local(dest = "a;rm -rf /")))
        assertNotNull(ForwardRules.validate(local(dest = "host\nname")))
        assertNotNull(ForwardRules.validate(local(dest = "-leading-dash")))
        assertNotNull(ForwardRules.validate(local(destPort = 0)))
        assertNotNull(ForwardRules.validate(local(destPort = 70000)))
        assertNotNull(ForwardRules.validate(local(dest = "a".repeat(300))))
    }

    @Test
    fun `remote forwards may use low server ports and any valid server address`() {
        assertNull(ForwardRules.validate(ForwardRule(ForwardType.REMOTE, "localhost", 80, "localhost", 3000)))
        assertNull(ForwardRules.validate(ForwardRule(ForwardType.REMOTE, "0.0.0.0", 9000, "127.0.0.1", 3000)))
        assertNotNull(ForwardRules.validate(ForwardRule(ForwardType.REMOTE, "localhost", 0, "localhost", 3000)))
        assertNotNull(ForwardRules.validate(ForwardRule(ForwardType.REMOTE, "bad host", 9000, "localhost", 3000)))
        assertNotNull(ForwardRules.validate(ForwardRule(ForwardType.REMOTE, "localhost", 9000, "", 3000)))
    }

    @Test
    fun `dynamic forwards need no destination`() {
        assertNull(ForwardRules.validate(ForwardRule(ForwardType.DYNAMIC, "127.0.0.1", 1080)))
    }

    @Test
    fun `two local or dynamic rules cannot share a port`() {
        val a = local(bindPort = 9000)
        val b = ForwardRule(ForwardType.DYNAMIC, "127.0.0.1", 9000)
        assertNotNull(ForwardRules.validateAll(listOf(a, b)))
        assertNotNull(ForwardRules.validateAll(listOf(a, a)))
        assertNull(ForwardRules.validateAll(listOf(a, local(bindPort = 9001), ForwardRule(ForwardType.DYNAMIC, "127.0.0.1", 1080))))
    }

    @Test
    fun `a remote port may equal a local port because they listen on different machines`() {
        val l = local(bindPort = 9000)
        val r = ForwardRule(ForwardType.REMOTE, "localhost", 9000, "localhost", 3000)
        assertNull(ForwardRules.validateAll(listOf(l, r)))
        assertNotNull(ForwardRules.validateAll(listOf(r, r)))
    }

    @Test
    fun `validateAll reports the first invalid rule`() {
        assertNotNull(ForwardRules.validateAll(listOf(local(), local(bind = "0.0.0.0", bindPort = 9100))))
    }

    @Test
    fun `descriptions are readable`() {
        assertEquals("Local  127.0.0.1:8080 → db.internal:5432", ForwardRules.describe(local()))
        assertEquals("SOCKS5  127.0.0.1:1080", ForwardRules.describe(ForwardRule(ForwardType.DYNAMIC, "127.0.0.1", 1080)))
        assertTrue(ForwardRules.describe(ForwardRule(ForwardType.REMOTE, "localhost", 9000, "localhost", 3000)).startsWith("Remote"))
    }

    @Test
    fun `loopback detection is case insensitive and strict`() {
        assertTrue(ForwardRules.isLoopback("LOCALHOST"))
        assertFalse(ForwardRules.isLoopback("127.0.0.2"))
        assertFalse(ForwardRules.isLoopback("localhost.evil.com"))
    }
}
