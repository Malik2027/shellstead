package com.shellstead.ssh

enum class ForwardType {
    /** Listen on this device, connect to [ForwardRule.destHost] from the server (ssh -L). */
    LOCAL,

    /** Listen on the server, connect to [ForwardRule.destHost] from this device (ssh -R). */
    REMOTE,

    /** Listen on this device as a SOCKS5 proxy that exits from the server (ssh -D). */
    DYNAMIC
}

data class ForwardRule(
    val type: ForwardType,
    val bindHost: String,
    val bindPort: Int,
    val destHost: String = "",
    val destPort: Int = 0
)

object ForwardRules {
    private val LOOPBACK = setOf("127.0.0.1", "localhost", "::1")
    private val HOSTNAME = Regex("^[A-Za-z0-9]([A-Za-z0-9._-]{0,251}[A-Za-z0-9])?$")
    private val IPV6 = Regex("^[0-9A-Fa-f:]{2,45}$")

    /** Android apps cannot bind ports below this. */
    const val MIN_LOCAL_PORT = 1024

    fun isLoopback(host: String) = host.lowercase() in LOOPBACK

    fun isValidHost(host: String) = host.isNotEmpty() && host.length <= 253 &&
        (HOSTNAME.matches(host) || (host.contains(':') && IPV6.matches(host)))

    /** Returns a user-facing problem with the rule, or null when it is usable. */
    fun validate(rule: ForwardRule): String? {
        when (rule.type) {
            ForwardType.LOCAL, ForwardType.DYNAMIC -> {
                // Never expose a forward to the local network: it would be an open door into the server's network.
                if (!isLoopback(rule.bindHost)) {
                    return "Listen address must be 127.0.0.1, localhost or ::1 so other devices cannot use the forward."
                }
                if (rule.bindPort !in MIN_LOCAL_PORT..65535) {
                    return "Listen port must be between $MIN_LOCAL_PORT and 65535 (Android cannot use lower ports)."
                }
            }
            ForwardType.REMOTE -> {
                if (!isValidHost(rule.bindHost)) return "Enter a valid listen address on the server (for example localhost)."
                if (rule.bindPort !in 1..65535) return "Server port must be between 1 and 65535."
            }
        }
        if (rule.type != ForwardType.DYNAMIC) {
            if (!isValidHost(rule.destHost)) return "Enter a valid destination host."
            if (rule.destPort !in 1..65535) return "Destination port must be between 1 and 65535."
        }
        return null
    }

    /** Validates every rule and checks that no two rules compete for the same listening port. */
    fun validateAll(rules: List<ForwardRule>): String? {
        rules.forEach { validate(it)?.let { problem -> return problem } }
        val local = rules.filter { it.type != ForwardType.REMOTE }.groupBy { it.bindPort }
        local.entries.firstOrNull { it.value.size > 1 }?.let {
            return "Port ${it.key} is used by more than one local forward."
        }
        val remote = rules.filter { it.type == ForwardType.REMOTE }.groupBy { it.bindPort }
        remote.entries.firstOrNull { it.value.size > 1 }?.let {
            return "Server port ${it.key} is used by more than one remote forward."
        }
        return null
    }

    fun describe(rule: ForwardRule): String = when (rule.type) {
        ForwardType.LOCAL -> "Local  ${rule.bindHost}:${rule.bindPort} → ${rule.destHost}:${rule.destPort}"
        ForwardType.REMOTE -> "Remote  server ${rule.bindHost}:${rule.bindPort} → ${rule.destHost}:${rule.destPort}"
        ForwardType.DYNAMIC -> "SOCKS5  ${rule.bindHost}:${rule.bindPort}"
    }
}
