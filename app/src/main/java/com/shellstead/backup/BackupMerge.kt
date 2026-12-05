package com.shellstead.backup

import com.shellstead.crypto.KeyCipher
import com.shellstead.data.AuthType
import com.shellstead.data.ConnectionEntity
import com.shellstead.data.KeyEntity
import com.shellstead.data.KeyType
import com.shellstead.data.KnownHostEntity
import com.shellstead.data.PortForwardEntity
import com.shellstead.data.SnippetEntity
import com.shellstead.ui.common.ConnectionGroups
import com.shellstead.ssh.ForwardType

class ExistingState(
    val connections: List<ConnectionEntity>,
    val keys: List<KeyEntity>,
    val knownHosts: List<KnownHostEntity>,
    val snippets: List<SnippetEntity> = emptyList()
)

/** What importing will do. Nothing existing is ever overwritten or deleted. */
class MergePlan(
    val keysToAdd: List<BackupKey>,
    /** Backup key ref -> id of the identical key already on this device. */
    val reusedKeyIds: Map<Long, Long>,
    val connectionsToAdd: List<BackupConnection>,
    /** Backup connection ref -> id of the identical connection already on this device. */
    val reusedConnectionIds: Map<Long, Long>,
    /** Added connections whose jump host had to be dropped because the matching local one uses a jump host itself. */
    val droppedJumpRefs: Set<Long>,
    val forwardsToAdd: List<BackupForward>,
    val knownHostsToAdd: List<BackupKnownHost>,
    val knownHostConflicts: Int,
    val snippetsToAdd: List<BackupSnippet> = emptyList()
)

class ImportSummary(
    val keysAdded: Int,
    val keysReused: Int,
    val connectionsAdded: Int,
    val connectionsSkipped: Int,
    val forwardsAdded: Int,
    val knownHostsAdded: Int,
    val knownHostConflicts: Int,
    val jumpHostsDropped: Int,
    val snippetsAdded: Int = 0
) {
    fun describe(): String = buildString {
        append("Imported $connectionsAdded connection${plural(connectionsAdded)}, $keysAdded key${plural(keysAdded)}")
        if (forwardsAdded > 0) append(", $forwardsAdded port forward${plural(forwardsAdded)}")
        if (knownHostsAdded > 0) append(", $knownHostsAdded trusted host${plural(knownHostsAdded)}")
        if (snippetsAdded > 0) append(", $snippetsAdded snippet${plural(snippetsAdded)}")
        append(".")
        if (connectionsSkipped > 0) append(" $connectionsSkipped already existed and ${if (connectionsSkipped == 1) "was" else "were"} skipped.")
        if (knownHostConflicts > 0) {
            append(" $knownHostConflicts trusted host${plural(knownHostConflicts)} ${if (knownHostConflicts == 1) "has" else "have"} a different key than on this device; the existing ${if (knownHostConflicts == 1) "one was" else "ones were"} kept.")
        }
        if (jumpHostsDropped > 0) append(" $jumpHostsDropped jump host setting${plural(jumpHostsDropped)} could not be restored.")
    }

    private fun plural(n: Int) = if (n == 1) "" else "s"
}

object BackupMerge {

    fun plan(existing: ExistingState, data: BackupData): MergePlan {
        val keysByFingerprint = existing.keys.filter { it.fingerprint.isNotBlank() }.associateBy { it.fingerprint }
        val reusedKeys = mutableMapOf<Long, Long>()
        val keysToAdd = mutableListOf<BackupKey>()
        for (key in data.keys) {
            val match = key.fingerprint.takeIf { it.isNotBlank() }?.let { keysByFingerprint[it] }
            if (match != null) reusedKeys[key.ref] = match.id else keysToAdd.add(key)
        }

        val reusedConnections = mutableMapOf<Long, Long>()
        val connectionsToAdd = mutableListOf<BackupConnection>()
        for (c in data.connections) {
            val match = existing.connections.firstOrNull {
                it.name == c.name && it.host.equals(c.host, ignoreCase = true) && it.port == c.port && it.username == c.username
            }
            if (match != null) reusedConnections[c.ref] = match.id else connectionsToAdd.add(c)
        }

        val existingById = existing.connections.associateBy { it.id }
        val dropped = connectionsToAdd.filter { c ->
            val localJump = c.jumpRef?.let { reusedConnections[it] }?.let { existingById[it] }
            localJump?.jumpHostId != null
        }.map { it.ref }.toSet()

        val added = connectionsToAdd.map { it.ref }.toSet()
        val forwards = data.forwards.filter { it.connectionRef in added }

        val known = existing.knownHosts.associateBy { it.hostId to it.keyType }
        val hostsToAdd = mutableListOf<BackupKnownHost>()
        var conflicts = 0
        for (h in data.knownHosts) {
            val current = known[h.hostId to h.keyType]
            when {
                current == null -> hostsToAdd.add(h)
                current.keyBase64 != h.keyBase64 -> conflicts++
            }
        }
        val snippetsToAdd = data.snippets.filter { n -> existing.snippets.none { it.name == n.name && it.command == n.command } }
            .distinctBy { it.name to it.command }
        return MergePlan(keysToAdd, reusedKeys, connectionsToAdd, reusedConnections, dropped, forwards, hostsToAdd, conflicts, snippetsToAdd)
    }
}

/** Where restored rows go; Room in the app, an in-memory fake in tests. */
interface RestoreStore {
    suspend fun insertKey(key: KeyEntity): Long
    suspend fun insertConnection(connection: ConnectionEntity): Long
    suspend fun insertForwards(forwards: List<PortForwardEntity>)
    suspend fun insertKnownHost(host: KnownHostEntity)
    suspend fun insertSnippet(snippet: SnippetEntity)
}

object BackupRestore {

    suspend fun apply(plan: MergePlan, store: RestoreStore, cipher: KeyCipher): ImportSummary {
        val keyIds = plan.reusedKeyIds.toMutableMap()
        for (k in plan.keysToAdd) {
            keyIds[k.ref] = store.insertKey(
                KeyEntity(
                    name = k.name, keyType = KeyType.valueOf(k.keyType),
                    encryptedPrivateKey = cipher.encrypt(k.privateKeyPem),
                    publicKey = k.publicKey, comment = k.comment, fingerprint = k.fingerprint,
                    createdAt = k.createdAt, passphraseProtected = k.passphraseProtected
                )
            )
        }

        val connectionIds = plan.reusedConnectionIds.toMutableMap()
        // Jump hosts first, so every connection can point at an id that already exists.
        val ordered = plan.connectionsToAdd.sortedBy { if (it.jumpRef == null) 0 else 1 }
        for (c in ordered) {
            connectionIds[c.ref] = store.insertConnection(
                ConnectionEntity(
                    name = c.name, host = c.host, port = c.port, username = c.username,
                    authType = AuthType.valueOf(c.authType),
                    keyId = c.keyRef?.let { keyIds[it] },
                    useAgentForwarding = c.useAgentForwarding, useCompression = c.useCompression,
                    connectionTimeout = c.connectionTimeout, keepAliveInterval = c.keepAliveInterval,
                    jumpHostId = if (c.ref in plan.droppedJumpRefs) null else c.jumpRef?.let { connectionIds[it] },
                    createdAt = c.createdAt, lastUsedAt = null, sortOrder = c.sortOrder,
                    groupName = ConnectionGroups.normalizeGroup(c.groupName),
                    tags = ConnectionGroups.encodeTags(ConnectionGroups.parseTags(c.tags))
                )
            )
        }

        val forwardRows = plan.forwardsToAdd.mapNotNull { f ->
            connectionIds[f.connectionRef]?.let { id ->
                PortForwardEntity(
                    connectionId = id, type = ForwardType.valueOf(f.type),
                    bindHost = f.bindHost, bindPort = f.bindPort, destHost = f.destHost, destPort = f.destPort
                )
            }
        }
        if (forwardRows.isNotEmpty()) store.insertForwards(forwardRows)

        plan.knownHostsToAdd.forEach {
            store.insertKnownHost(KnownHostEntity(it.hostId, it.keyType, it.keyBase64, it.fingerprint, it.firstSeenAt))
        }

        plan.snippetsToAdd.forEach {
            store.insertSnippet(SnippetEntity(name = it.name, command = it.command, runImmediately = it.runImmediately, sortOrder = it.sortOrder))
        }

        return ImportSummary(
            snippetsAdded = plan.snippetsToAdd.size,
            keysAdded = plan.keysToAdd.size,
            keysReused = plan.reusedKeyIds.size,
            connectionsAdded = plan.connectionsToAdd.size,
            connectionsSkipped = plan.reusedConnectionIds.size,
            forwardsAdded = forwardRows.size,
            knownHostsAdded = plan.knownHostsToAdd.size,
            knownHostConflicts = plan.knownHostConflicts,
            jumpHostsDropped = plan.droppedJumpRefs.size
        )
    }
}

object BackupBuilder {

    /** Snapshots the database into a backup, decrypting stored keys with [cipher]. */
    fun build(
        connections: List<ConnectionEntity>,
        keys: List<KeyEntity>,
        forwards: List<PortForwardEntity>,
        knownHosts: List<KnownHostEntity>,
        cipher: KeyCipher,
        now: Long = System.currentTimeMillis(),
        snippets: List<SnippetEntity> = emptyList()
    ): BackupData {
        val keyIds = keys.map { it.id }.toSet()
        val byId = connections.associateBy { it.id }
        return BackupData(
            createdAt = now,
            keys = keys.map {
                BackupKey(
                    ref = it.id, name = it.name, keyType = it.keyType.name,
                    privateKeyPem = cipher.decrypt(it.encryptedPrivateKey), publicKey = it.publicKey,
                    comment = it.comment, fingerprint = it.fingerprint, createdAt = it.createdAt,
                    passphraseProtected = it.passphraseProtected
                )
            },
            connections = connections.map { c ->
                val jump = c.jumpHostId?.let { byId[it] }
                BackupConnection(
                    ref = c.id, name = c.name, host = c.host, port = c.port, username = c.username,
                    authType = c.authType.name, keyRef = c.keyId?.takeIf { it in keyIds },
                    useAgentForwarding = c.useAgentForwarding, useCompression = c.useCompression,
                    connectionTimeout = c.connectionTimeout, keepAliveInterval = c.keepAliveInterval,
                    // Never write a chain or self-reference: the importer would refuse the whole file.
                    jumpRef = jump?.takeIf { it.id != c.id && it.jumpHostId == null }?.id,
                    createdAt = c.createdAt, sortOrder = c.sortOrder,
                    groupName = c.groupName, tags = c.tags
                )
            },
            forwards = forwards.filter { it.connectionId in byId }.map {
                BackupForward(it.connectionId, it.type.name, it.bindHost, it.bindPort, it.destHost, it.destPort)
            },
            knownHosts = knownHosts.map { BackupKnownHost(it.hostId, it.keyType, it.keyBase64, it.fingerprint, it.firstSeenAt) },
            snippets = snippets.map { BackupSnippet(it.name, it.command, it.runImmediately, it.sortOrder) }
        )
    }
}
