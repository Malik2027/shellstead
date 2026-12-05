package com.shellstead.ssh

class InMemoryKnownHostStore : KnownHostStore {
    private val hosts = mutableListOf<KnownHost>()

    override fun find(hostId: String): List<KnownHost> = synchronized(hosts) { hosts.filter { it.hostId == hostId } }

    override fun save(host: KnownHost) = synchronized(hosts) {
        hosts.removeAll { it.hostId == host.hostId && it.keyType == host.keyType }
        hosts.add(host)
        Unit
    }

    override fun remove(hostId: String) = synchronized(hosts) {
        hosts.removeAll { it.hostId == hostId }
        Unit
    }

    fun all(): List<KnownHost> = synchronized(hosts) { hosts.toList() }
}
