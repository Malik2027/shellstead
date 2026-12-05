package com.shellstead.backup

/**
 * The contents of a backup. Ids are file-local references ("ref"), not database ids, so a backup
 * can be restored into any database. Passwords are never stored anywhere in the app, so they are
 * not here. Private keys are in plain PEM form because the whole file is encrypted.
 */
class BackupData(
    val createdAt: Long,
    val keys: List<BackupKey>,
    val connections: List<BackupConnection>,
    val forwards: List<BackupForward>,
    val knownHosts: List<BackupKnownHost>,
    val snippets: List<BackupSnippet> = emptyList()
)

class BackupSnippet(
    val name: String,
    val command: String,
    val runImmediately: Boolean,
    val sortOrder: Int
)

class BackupKey(
    val ref: Long,
    val name: String,
    val keyType: String,
    val privateKeyPem: String,
    val publicKey: String,
    val comment: String,
    val fingerprint: String,
    val createdAt: Long,
    val passphraseProtected: Boolean
)

class BackupConnection(
    val ref: Long,
    val name: String,
    val host: String,
    val port: Int,
    val username: String,
    val authType: String,
    val keyRef: Long?,
    val useAgentForwarding: Boolean,
    val useCompression: Boolean,
    val connectionTimeout: Int,
    val keepAliveInterval: Int,
    val jumpRef: Long?,
    val createdAt: Long,
    val sortOrder: Int,
    val groupName: String? = null,
    val tags: String = ""
)

class BackupForward(
    val connectionRef: Long,
    val type: String,
    val bindHost: String,
    val bindPort: Int,
    val destHost: String,
    val destPort: Int
)

class BackupKnownHost(
    val hostId: String,
    val keyType: String,
    val keyBase64: String,
    val fingerprint: String,
    val firstSeenAt: Long
)

class BackupException(val kind: Kind, message: String) : Exception(message) {
    enum class Kind { NOT_A_BACKUP, UNSUPPORTED_VERSION, WRONG_PASSPHRASE_OR_CORRUPT, MALFORMED, TOO_LARGE }
}
