package com.shellstead.backup

import com.shellstead.data.AuthType
import com.shellstead.data.KeyType
import com.shellstead.ssh.ForwardRule
import com.shellstead.ssh.ForwardRules
import com.shellstead.snippets.SnippetTemplate
import com.shellstead.ssh.ForwardType

/**
 * Checks a decrypted backup before anything touches the database. A backup is trusted only as far
 * as its passphrase: this still refuses structurally unsafe content (dangling references, jump-host
 * chains, forwards that would listen beyond loopback) so a doctored file cannot plant them.
 */
object BackupValidator {

    /** A user-facing problem, or null when the backup is safe to merge. */
    fun problem(data: BackupData): String? {
        val keyRefs = data.keys.map { it.ref }.toSet()
        if (keyRefs.size != data.keys.size) return "The backup lists the same key twice."
        val connections = data.connections.associateBy { it.ref }
        if (connections.size != data.connections.size) return "The backup lists the same connection twice."

        for (key in data.keys) {
            if (key.name.isBlank()) return "A key in the backup has no name."
            if (key.keyType !in KEY_TYPES) return "A key in the backup has an unknown type."
            if (!key.privateKeyPem.contains("PRIVATE KEY")) return "Key \"${key.name}\" in the backup is not a private key."
        }

        for (c in data.connections) {
            val label = "Connection \"${c.name}\""
            if (c.name.isBlank() || c.host.isBlank() || c.username.isBlank()) return "$label is missing its name, host or user."
            if (c.port !in 1..65535) return "$label has an invalid port."
            if (c.authType !in AUTH_TYPES) return "$label has an unknown authentication type."
            if (c.connectionTimeout !in 1_000..300_000) return "$label has an invalid timeout."
            if (c.keepAliveInterval !in 0..3_600) return "$label has an invalid keep-alive interval."
            if (c.keyRef != null && c.keyRef !in keyRefs) return "$label refers to a key that is not in the backup."
            val jump = c.jumpRef
            if (jump != null) {
                if (jump == c.ref) return "$label uses itself as its jump host."
                val target = connections[jump] ?: return "$label refers to a jump host that is not in the backup."
                if (target.jumpRef != null) return "$label uses a jump host that itself uses a jump host."
            }
        }

        val forwardsByConnection = data.forwards.groupBy { it.connectionRef }
        for ((ref, forwards) in forwardsByConnection) {
            val owner = connections[ref] ?: return "The backup has port forwards for a connection that is not in it."
            val rules = forwards.map { f ->
                if (f.type !in FORWARD_TYPES) return "A port forward on \"${owner.name}\" has an unknown type."
                ForwardRule(ForwardType.valueOf(f.type), f.bindHost, f.bindPort, f.destHost, f.destPort)
            }
            ForwardRules.validateAll(rules)?.let { return "Port forwards on \"${owner.name}\": $it" }
        }

        for (h in data.knownHosts) {
            if (h.hostId.isBlank() || h.keyType.isBlank() || h.keyBase64.isBlank()) return "A trusted host entry in the backup is incomplete."
        }
        for (sn in data.snippets) {
            SnippetTemplate.problem(sn.name, sn.command)?.let { return "Snippet \"${sn.name}\": $it" }
        }
        return null
    }

    private val KEY_TYPES = KeyType.values().map { it.name }.toSet()
    private val AUTH_TYPES = AuthType.values().map { it.name }.toSet()
    private val FORWARD_TYPES = ForwardType.values().map { it.name }.toSet()
}
