package com.shellstead.session

import com.shellstead.data.ConnectionEntity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Open terminal sessions (the tabs). One session per saved connection. */
class SessionRegistry(
    private val createSession: (ConnectionEntity) -> TerminalSession,
    private val onCountChanged: (Int) -> Unit = {}
) {
    private val byConnection = LinkedHashMap<Long, TerminalSession>()
    private val _sessions = MutableStateFlow<List<TerminalSession>>(emptyList())
    val sessions: StateFlow<List<TerminalSession>> = _sessions.asStateFlow()

    /** Returns the live session for this connection, or creates a new one if there is none or it was closed. */
    @Synchronized
    fun open(connection: ConnectionEntity): TerminalSession {
        val existing = byConnection[connection.id]
        if (existing != null && !existing.isClosed) return existing
        existing?.disconnect()
        val session = createSession(connection)
        byConnection[connection.id] = session
        publish()
        return session
    }

    @Synchronized
    fun get(connectionId: Long): TerminalSession? = byConnection[connectionId]

    @Synchronized
    fun close(connectionId: Long) {
        byConnection.remove(connectionId)?.disconnect()
        publish()
    }

    @Synchronized
    fun closeAll() {
        byConnection.values.toList().forEach { it.disconnect() }
        byConnection.clear()
        publish()
    }

    /** Called when the network comes back: skip any backoff wait. */
    @Synchronized
    fun retryAll() {
        byConnection.values.forEach { it.retryNow() }
    }

    private fun publish() {
        _sessions.value = byConnection.values.toList()
        onCountChanged(byConnection.size)
    }
}
