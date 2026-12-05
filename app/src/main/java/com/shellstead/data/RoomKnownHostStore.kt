package com.shellstead.data

import com.shellstead.ssh.KnownHost
import com.shellstead.ssh.KnownHostStore

class RoomKnownHostStore(private val dao: KnownHostDao) : KnownHostStore {

    override fun find(hostId: String): List<KnownHost> =
        dao.find(hostId).map { KnownHost(it.hostId, it.keyType, it.keyBase64, it.fingerprint) }

    override fun save(host: KnownHost) {
        dao.upsert(KnownHostEntity(host.hostId, host.keyType, host.keyBase64, host.fingerprint))
    }

    override fun remove(hostId: String) = dao.deleteByHost(hostId)
}
