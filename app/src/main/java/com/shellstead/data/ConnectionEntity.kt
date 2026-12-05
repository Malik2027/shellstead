package com.shellstead.data

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * Room entity representing a saved SSH server connection.
 */
@Entity(tableName = "connections")
data class ConnectionEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val name: String,                       // Display name for the connection
    val host: String,                       // Hostname or IP address
    val port: Int = 22,                     // SSH port
    val username: String,                   // SSH username
    val authType: AuthType = AuthType.PASSWORD, // Authentication method
    val keyId: Long? = null,                // Reference to saved key (if key auth)
    val useAgentForwarding: Boolean = false,
    val useCompression: Boolean = true,
    val connectionTimeout: Int = 10000,     // Connection timeout in ms
    val keepAliveInterval: Int = 30,        // Keepalive interval in seconds
    val jumpHostId: Long? = null,           // Saved connection to tunnel through (ssh -J), one hop
    val groupName: String? = null,          // Folder shown as a section in the list
    @ColumnInfo(defaultValue = "''")
    val tags: String = "",                  // Comma-separated lowercase tags
    val createdAt: Long = System.currentTimeMillis(),
    @ColumnInfo(name = "last_used_at")
    val lastUsedAt: Long? = null,
    @ColumnInfo(name = "sort_order")
    val sortOrder: Int = 0
)

enum class AuthType {
    PASSWORD,
    KEY,
    AGENT
}
