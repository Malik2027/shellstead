package com.shellstead.backup

import com.shellstead.crypto.AesGcmKeyCipher
import com.shellstead.data.AuthType
import com.shellstead.data.ConnectionEntity
import com.shellstead.data.KeyEntity
import com.shellstead.data.KeyType
import com.shellstead.data.KnownHostEntity
import com.shellstead.data.PortForwardEntity
import com.shellstead.data.SnippetEntity
import com.shellstead.ssh.ForwardType
import kotlinx.coroutines.runBlocking
import java.util.Base64
import javax.crypto.spec.SecretKeySpec
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BackupFlowTest {

    private val cipher = AesGcmKeyCipher { SecretKeySpec(ByteArray(32) { it.toByte() }, "AES") }
    private val otherCipher = AesGcmKeyCipher { SecretKeySpec(ByteArray(32) { (it + 7).toByte() }, "AES") }
    private val pass = "correct horse battery".toCharArray()
    private val pem = "-----BEGIN OPENSSH PRIVATE KEY-----\nAAAA\n-----END OPENSSH PRIVATE KEY-----\n"

    /** In-memory stand-in for the database that hands out ids like Room does. */
    private class FakeStore(start: Long = 100) : RestoreStore {
        private var next = start
        val keys = mutableListOf<KeyEntity>()
        val connections = mutableListOf<ConnectionEntity>()
        val forwards = mutableListOf<PortForwardEntity>()
        val hosts = mutableListOf<KnownHostEntity>()
        val snippets = mutableListOf<SnippetEntity>()
        override suspend fun insertSnippet(snippet: SnippetEntity) { snippets.add(snippet.copy(id = next++)) }
        override suspend fun insertKey(key: KeyEntity) = (next++).also { keys.add(key.copy(id = it)) }
        override suspend fun insertConnection(connection: ConnectionEntity) = (next++).also { connections.add(connection.copy(id = it)) }
        override suspend fun insertForwards(forwards: List<PortForwardEntity>) { this.forwards.addAll(forwards) }
        override suspend fun insertKnownHost(host: KnownHostEntity) { hosts.add(host) }
        fun state() = ExistingState(connections.toList(), keys.toList(), hosts.toList(), snippets.toList())
    }

    private fun key(id: Long = 5, fp: String = "SHA256:k1") = KeyEntity(
        id = id, name = "Work", keyType = KeyType.ED25519, encryptedPrivateKey = cipher.encrypt(pem),
        publicKey = "ssh-ed25519 AAAA", comment = "c", fingerprint = fp, createdAt = 7, passphraseProtected = true
    )

    private fun conn(id: Long, name: String, jump: Long? = null, keyId: Long? = null, host: String = "h$id") = ConnectionEntity(
        id = id, name = name, host = host, port = 22, username = "u", authType = if (keyId != null) AuthType.KEY else AuthType.PASSWORD,
        keyId = keyId, jumpHostId = jump, lastUsedAt = 12345, createdAt = 9, sortOrder = 2
    )

    private val forward = PortForwardEntity(connectionId = 2, type = ForwardType.LOCAL, bindHost = "127.0.0.1", bindPort = 5432, destHost = "db", destPort = 5432)
    private val host = KnownHostEntity("h1", "ssh-ed25519", "AAAAKEY", "SHA256:h1", 77)

    private fun source() = BackupBuilder.build(
        connections = listOf(conn(1, "bastion", keyId = 5), conn(2, "db", jump = 1), conn(3, "other")),
        keys = listOf(key()),
        forwards = listOf(forward),
        knownHosts = listOf(host),
        cipher = cipher,
        snippets = listOf(
            SnippetEntity(1, "Restart nginx", "sudo systemctl restart nginx", runImmediately = false, sortOrder = 1),
            SnippetEntity(2, "Tail log", "tail -f {{file}}", runImmediately = true, sortOrder = 2)
        )
    )

    private fun roundTrip(data: BackupData) =
        BackupCodec.decrypt(BackupCodec.encrypt(data, pass, BackupCodec.MIN_ITERATIONS), pass)

    private fun restore(data: BackupData, store: FakeStore, existing: ExistingState = store.state(), into: AesGcmKeyCipher = otherCipher): ImportSummary {
        assertNull(BackupValidator.problem(data), "backup should validate")
        return runBlocking { BackupRestore.apply(BackupMerge.plan(existing, data), store, into) }
    }

    // ------------------------------------------------------------------ round trip

    @Test
    fun `export then import into an empty device restores everything with remapped ids`() {
        val store = FakeStore()
        val summary = restore(roundTrip(source()), store)

        assertEquals(3, summary.connectionsAdded); assertEquals(1, summary.keysAdded)
        assertEquals(1, summary.forwardsAdded); assertEquals(1, summary.knownHostsAdded)

        val bastion = store.connections.single { it.name == "bastion" }
        val db = store.connections.single { it.name == "db" }
        assertEquals(bastion.id, db.jumpHostId, "the jump host reference must follow the new id")
        assertEquals(store.keys.single().id, bastion.keyId, "the key reference must follow the new id")
        assertEquals(db.id, store.forwards.single().connectionId, "forwards must follow their connection")
        assertNull(db.lastUsedAt, "usage history is not restored")
        assertEquals(2, db.sortOrder); assertEquals(9, db.createdAt)

        val restored = store.keys.single()
        assertEquals(pem, otherCipher.decrypt(restored.encryptedPrivateKey), "private key is re-encrypted for this device")
        assertTrue(otherCipher.isEncrypted(restored.encryptedPrivateKey))
        assertEquals("SHA256:k1", restored.fingerprint); assertTrue(restored.passphraseProtected)
        assertEquals(host.keyBase64, store.hosts.single().keyBase64)
    }

    @Test
    fun `importing the same backup twice adds nothing the second time`() {
        val store = FakeStore()
        restore(roundTrip(source()), store)
        val before = store.connections.size to store.keys.size

        val again = restore(roundTrip(source()), store)
        assertEquals(before, store.connections.size to store.keys.size)
        assertEquals(0, again.connectionsAdded); assertEquals(3, again.connectionsSkipped)
        assertEquals(0, again.keysAdded); assertEquals(1, again.keysReused)
        assertEquals(0, again.forwardsAdded); assertEquals(0, again.knownHostsAdded)
        assertEquals(1, store.forwards.size)
    }

    @Test
    fun `a legacy base64 stored key is exported as a real pem`() {
        val legacy = key().copy(encryptedPrivateKey = Base64.getEncoder().encodeToString(pem.toByteArray()))
        val data = BackupBuilder.build(emptyList(), listOf(legacy), emptyList(), emptyList(), cipher)
        assertEquals(pem, data.keys.single().privateKeyPem)
    }

    // ------------------------------------------------------------------ merging

    @Test
    fun `existing connections are skipped and imported ones can jump through them`() {
        val store = FakeStore()
        val existingBastion = store.insertConnectionBlocking(conn(0, "bastion", host = "h1"))
        val summary = restore(roundTrip(source()), store)

        assertEquals(1, summary.connectionsSkipped)
        assertEquals(2, summary.connectionsAdded)
        assertEquals(1, store.connections.count { it.name == "bastion" }, "no duplicate bastion")
        assertEquals(existingBastion, store.connections.single { it.name == "db" }.jumpHostId)
    }

    @Test
    fun `a jump host that already uses a jump host locally is dropped instead of creating a chain`() {
        val store = FakeStore()
        val outer = store.insertConnectionBlocking(conn(0, "outer"))
        store.insertConnectionBlocking(conn(0, "bastion", jump = outer, host = "h1")) // local bastion has its own jump
        val summary = restore(roundTrip(source()), store)

        assertEquals(1, summary.jumpHostsDropped)
        assertNull(store.connections.single { it.name == "db" }.jumpHostId)
        assertTrue(summary.describe().contains("jump host"))
    }

    @Test
    fun `an existing trusted host key is never replaced by a backup`() {
        val store = FakeStore()
        runBlocking { store.insertKnownHost(KnownHostEntity("h1", "ssh-ed25519", "LOCALKEY", "SHA256:local", 1)) }
        val summary = restore(roundTrip(source()), store)

        assertEquals(1, summary.knownHostConflicts)
        assertEquals(0, summary.knownHostsAdded)
        assertEquals("LOCALKEY", store.hosts.single().keyBase64)
        assertTrue(summary.describe().contains("existing one was kept"))
    }

    @Test
    fun `an identical trusted host is not duplicated and a new one is added`() {
        val store = FakeStore()
        runBlocking { store.insertKnownHost(host) }
        val data = BackupData(1, emptyList(), emptyList(), emptyList(),
            listOf(BackupKnownHost("h1", "ssh-ed25519", "AAAAKEY", "SHA256:h1", 77), BackupKnownHost("h2", "ssh-rsa", "RSAKEY", "SHA256:h2", 78)))
        val summary = restore(data, store)
        assertEquals(1, summary.knownHostsAdded); assertEquals(0, summary.knownHostConflicts)
        assertEquals(2, store.hosts.size)
    }

    @Test
    fun `keys match by fingerprint so an already imported key is reused`() {
        val store = FakeStore()
        val existingKeyId = runBlocking { store.insertKey(key(id = 0, fp = "SHA256:k1")) }
        restore(roundTrip(source()), store)
        assertEquals(1, store.keys.size)
        assertEquals(existingKeyId, store.connections.single { it.name == "bastion" }.keyId)
    }

    @Test
    fun `groups and tags survive a round trip and are re-normalised on the way in`() {
        val data = BackupBuilder.build(
            connections = listOf(conn(1, "a").copy(groupName = "Clients", tags = "prod,db"), conn(2, "b")),
            keys = emptyList(), forwards = emptyList(), knownHosts = emptyList(), cipher = cipher
        )
        val store = FakeStore()
        restore(roundTrip(data), store)
        val a = store.connections.single { it.name == "a" }
        assertEquals("Clients", a.groupName); assertEquals("prod,db", a.tags)
        assertNull(store.connections.single { it.name == "b" }.groupName)
        assertEquals("", store.connections.single { it.name == "b" }.tags)

        // a doctored backup cannot plant odd group names or tag syntax
        val hostile = BackupData(1, emptyList(), listOf(
            BackupConnection(1, "x", "h", 22, "u", "PASSWORD", null, false, true, 10_000, 30, null, 1, 0,
                groupName = "  ev   il\u0000  ", tags = "A,B <b>,\"q\"")), emptyList(), emptyList())
        val store2 = FakeStore()
        restore(roundTrip(hostile), store2)
        val x = store2.connections.single()
        assertEquals("ev il", x.groupName)
        assertEquals("a,b,q", x.tags)
    }

    @Test
    fun `snippets survive a round trip, are not duplicated on re-import, and keep their run flag`() {
        val store = FakeStore()
        val first = restore(roundTrip(source()), store)
        assertEquals(2, first.snippetsAdded)
        assertEquals(setOf("Restart nginx", "Tail log"), store.snippets.map { it.name }.toSet())
        assertEquals(true, store.snippets.single { it.name == "Tail log" }.runImmediately)
        assertEquals(false, store.snippets.single { it.name == "Restart nginx" }.runImmediately)
        assertEquals("tail -f {{file}}", store.snippets.single { it.name == "Tail log" }.command)
        assertTrue(first.describe().contains("2 snippets"))

        val again = restore(roundTrip(source()), store)
        assertEquals(0, again.snippetsAdded)
        assertEquals(2, store.snippets.size)
    }

    @Test
    fun `a snippet with the same name but a different command is kept as a separate one`() {
        val store = FakeStore()
        runBlocking { store.insertSnippet(SnippetEntity(0, "Tail log", "tail -n 100 /var/log/syslog")) }
        restore(roundTrip(source()), store)
        assertEquals(1, store.snippets.count { it.command == "tail -n 100 /var/log/syslog" })
        assertEquals(1, store.snippets.count { it.command == "tail -f {{file}}" })
    }

    @Test
    fun `the validator rejects unsafe snippets from a backup`() {
        fun withSnippet(name: String, command: String) =
            BackupData(1, emptyList(), emptyList(), emptyList(), emptyList(), listOf(BackupSnippet(name, command, true, 0)))
        assertNotNull(BackupValidator.problem(withSnippet("", "ls")))
        assertNotNull(BackupValidator.problem(withSnippet("x", "")))
        assertNotNull(BackupValidator.problem(withSnippet("x", "echo \u001b[2J")), "escape sequences are refused")
        assertNotNull(BackupValidator.problem(withSnippet("x", "a".repeat(5000))))
        assertNull(BackupValidator.problem(withSnippet("ok", "echo hi\nls")))
    }

    // ------------------------------------------------------------------ building

    @Test
    fun `the builder never writes a chain or a dangling reference`() {
        val data = BackupBuilder.build(
            connections = listOf(conn(1, "a", jump = 2), conn(2, "b", jump = 3), conn(3, "c"), conn(4, "self", jump = 4), conn(5, "orphan", jump = 99, keyId = 42)),
            keys = emptyList(), forwards = listOf(forward.copy(connectionId = 77)), knownHosts = emptyList(), cipher = cipher
        )
        assertNull(BackupValidator.problem(data))
        val byRef = data.connections.associateBy { it.ref }
        assertNull(byRef.getValue(1).jumpRef, "a -> b -> c is a chain, so a's jump is dropped")
        assertEquals(3L, byRef.getValue(2).jumpRef)
        assertNull(byRef.getValue(4).jumpRef); assertNull(byRef.getValue(5).jumpRef); assertNull(byRef.getValue(5).keyRef)
        assertTrue(data.forwards.isEmpty(), "forwards for a missing connection are not exported")
    }

    // ------------------------------------------------------------------ validation of untrusted content

    private fun base() = source()

    private fun withConn(vararg c: BackupConnection, forwards: List<BackupForward> = emptyList(), keys: List<BackupKey> = base().keys) =
        BackupData(1, keys, c.toList(), forwards, emptyList())

    private fun bc(ref: Long, name: String = "n$ref", port: Int = 22, auth: String = "PASSWORD", keyRef: Long? = null, jump: Long? = null,
                   timeout: Int = 10_000, keepAlive: Int = 30, host: String = "h", user: String = "u") =
        BackupConnection(ref, name, host, port, user, auth, keyRef, false, true, timeout, keepAlive, jump, 1, 0)

    @Test
    fun `the validator accepts a real backup`() {
        assertNull(BackupValidator.problem(source()))
    }

    @Test
    fun `the validator rejects structurally unsafe or broken content`() {
        val cases = mapOf(
            "dangling key" to withConn(bc(1, auth = "KEY", keyRef = 999)),
            "dangling jump" to withConn(bc(1, jump = 999)),
            "self jump" to withConn(bc(1, jump = 1)),
            "chain" to withConn(bc(1), bc(2, jump = 1), bc(3, jump = 2)),
            "bad port" to withConn(bc(1, port = 70000)),
            "port zero" to withConn(bc(1, port = 0)),
            "bad auth" to withConn(bc(1, auth = "TELEPATHY")),
            "bad timeout" to withConn(bc(1, timeout = 0)),
            "bad keepalive" to withConn(bc(1, keepAlive = -5)),
            "blank host" to withConn(bc(1, host = " ")),
            "blank user" to withConn(bc(1, user = "")),
            "duplicate refs" to withConn(bc(1), bc(1, name = "again")),
            "forward to nowhere" to withConn(bc(1), forwards = listOf(BackupForward(9, "LOCAL", "127.0.0.1", 8080, "db", 5432))),
            "forward exposed to the LAN" to withConn(bc(1), forwards = listOf(BackupForward(1, "LOCAL", "0.0.0.0", 8080, "db", 5432))),
            "forward bad type" to withConn(bc(1), forwards = listOf(BackupForward(1, "TELEPORT", "127.0.0.1", 8080, "db", 5432))),
            "forward port clash" to withConn(bc(1), forwards = listOf(
                BackupForward(1, "LOCAL", "127.0.0.1", 8080, "a", 1), BackupForward(1, "LOCAL", "127.0.0.1", 8080, "b", 2))),
            "not a private key" to withConn(bc(1), keys = listOf(base().keys[0].let { BackupKey(it.ref, it.name, it.keyType, "ssh-ed25519 AAAA", it.publicKey, "", "", 0, false) })),
            "bad key type" to withConn(bc(1), keys = listOf(base().keys[0].let { BackupKey(it.ref, it.name, "QUANTUM", it.privateKeyPem, it.publicKey, "", "", 0, false) })),
            "duplicate keys" to withConn(bc(1), keys = base().keys + base().keys)
        )
        for ((label, data) in cases) assertNotNull(BackupValidator.problem(data), "should reject: $label")
    }

    @Test
    fun `an end to end hostile edit is stopped by validation after a correct decrypt`() {
        // someone who knows the passphrase (or a bug) produces a backup with a forward open to the LAN
        val evil = BackupData(1, emptyList(), listOf(bc(1)), listOf(BackupForward(1, "DYNAMIC", "0.0.0.0", 1080, "", 0)), emptyList())
        assertNotNull(BackupValidator.problem(roundTrip(evil)))
    }

    private fun FakeStore.insertConnectionBlocking(c: ConnectionEntity): Long = runBlocking { insertConnection(c) }
}
