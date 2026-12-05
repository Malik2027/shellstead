package com.shellstead.ssh

import com.jcraft.jsch.Session

/** Applies [ForwardRule]s to a connected session. One bad rule never stops the others. */
class PortForwarder(private val session: Session) {
    private val socksServers = mutableListOf<Socks5Server>()

    /** Starts every rule and returns one human-readable message per rule that could not start. */
    fun apply(rules: List<ForwardRule>): List<String> {
        val failures = mutableListOf<String>()
        for (rule in rules) {
            val problem = ForwardRules.validate(rule)
            if (problem != null) {
                failures.add("${ForwardRules.describe(rule)}: $problem")
                continue
            }
            try {
                when (rule.type) {
                    ForwardType.LOCAL ->
                        session.setPortForwardingL(rule.bindHost, rule.bindPort, rule.destHost, rule.destPort)
                    ForwardType.REMOTE ->
                        session.setPortForwardingR(rule.bindHost, rule.bindPort, rule.destHost, rule.destPort)
                    ForwardType.DYNAMIC ->
                        Socks5Server(session, rule.bindHost, rule.bindPort).also {
                            it.start()
                            socksServers.add(it)
                        }
                }
            } catch (e: Exception) {
                failures.add("${ForwardRules.describe(rule)}: ${friendly(rule, e)}")
            }
        }
        return failures
    }

    fun close() {
        socksServers.forEach { it.close() }
        socksServers.clear()
    }

    private fun friendly(rule: ForwardRule, e: Exception): String {
        val message = e.message ?: e.javaClass.simpleName
        return when {
            message.contains("Address already in use", true) || message.contains("BindException", true) ||
                message.contains("cannot be bound", true) ->
                "port ${rule.bindPort} is already in use"
            rule.type == ForwardType.REMOTE && message.contains("remote port forwarding failed", true) ->
                "the server refused to listen on port ${rule.bindPort} (AllowTcpForwarding or the port may be blocked)"
            else -> message
        }
    }
}
