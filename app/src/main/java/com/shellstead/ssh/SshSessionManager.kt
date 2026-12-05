package com.shellstead.ssh

import android.util.Log
import com.shellstead.data.AuthType
import com.shellstead.data.ConnectionEntity
import java.util.concurrent.ConcurrentHashMap

/**
 * Registry of active SSH connections shared across the app.
 * Callers pass the already-decrypted private key; this class never touches stored secrets.
 */
class SshSessionManager {
    companion object {
        private const val TAG = "SshSessionManager"

        @Volatile
        private var INSTANCE: SshSessionManager? = null

        fun getInstance(): SshSessionManager {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: SshSessionManager().also { INSTANCE = it }
            }
        }
    }

    private val activeConnections = ConcurrentHashMap<Long, SshConnection>()

    fun connectWithPassword(
        connection: ConnectionEntity,
        password: String,
        hostKeyVerifier: HostKeyVerifier
    ): SshConnection = register(connection, SshConnection(connection, hostKeyVerifier, password = password))

    fun connectWithKey(
        connection: ConnectionEntity,
        privateKeyPem: String,
        hostKeyVerifier: HostKeyVerifier,
        passphrase: String? = null
    ): SshConnection = register(
        connection,
        SshConnection(connection, hostKeyVerifier, privateKeyPem = privateKeyPem, keyPassphrase = passphrase)
    )

    /** Full form: any credentials, an optional jump host, and port forwards to start once connected. */
    fun open(
        connection: ConnectionEntity,
        credentials: Credentials,
        hostKeyVerifier: HostKeyVerifier,
        jump: JumpSpec? = null,
        forwards: List<ForwardRule> = emptyList()
    ): SshConnection = register(
        connection,
        SshConnection(
            connection, hostKeyVerifier,
            privateKeyPem = credentials.privateKeyPem,
            keyPassphrase = credentials.keyPassphrase,
            password = credentials.password,
            jump = jump,
            forwards = forwards
        )
    )

    fun connect(
        connection: ConnectionEntity,
        hostKeyVerifier: HostKeyVerifier,
        password: String? = null,
        privateKeyPem: String? = null,
        keyPassphrase: String? = null
    ): SshConnection = when (connection.authType) {
        AuthType.KEY -> connectWithKey(
            connection,
            privateKeyPem ?: throw IllegalArgumentException("Key required for key auth"),
            hostKeyVerifier,
            keyPassphrase
        )
        AuthType.PASSWORD -> connectWithPassword(
            connection,
            password ?: throw IllegalArgumentException("Password required"),
            hostKeyVerifier
        )
        AuthType.AGENT -> throw IllegalArgumentException("Agent authentication is not supported")
    }

    private fun register(connection: ConnectionEntity, sshConn: SshConnection): SshConnection {
        activeConnections.put(connection.id, sshConn)?.disconnect()
        return sshConn
    }

    fun getActiveConnection(connectionId: Long): SshConnection? = activeConnections[connectionId]

    fun disconnect(connectionId: Long) {
        activeConnections.remove(connectionId)?.disconnect()
        Log.d(TAG, "Disconnected connection #$connectionId")
    }

    fun disconnectAll() {
        activeConnections.keys.toList().forEach { disconnect(it) }
        Log.d(TAG, "All connections disconnected")
    }

    fun getActiveConnectionCount(): Int = activeConnections.size

    /** Call only when the process is going away. */
    fun cleanup() {
        disconnectAll()
        INSTANCE = null
    }
}
