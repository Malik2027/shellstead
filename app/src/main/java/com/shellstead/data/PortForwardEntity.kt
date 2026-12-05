package com.shellstead.data

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import com.shellstead.ssh.ForwardRule
import com.shellstead.ssh.ForwardType

/** A port forward saved with a connection; removed automatically when the connection is deleted. */
@Entity(
    tableName = "port_forwards",
    foreignKeys = [
        ForeignKey(
            entity = ConnectionEntity::class,
            parentColumns = ["id"],
            childColumns = ["connectionId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("connectionId")]
)
data class PortForwardEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val connectionId: Long,
    val type: ForwardType,
    val bindHost: String,
    val bindPort: Int,
    val destHost: String,
    val destPort: Int
) {
    fun toRule() = ForwardRule(type, bindHost, bindPort, destHost, destPort)

    companion object {
        fun from(connectionId: Long, rule: ForwardRule) = PortForwardEntity(
            connectionId = connectionId,
            type = rule.type,
            bindHost = rule.bindHost,
            bindPort = rule.bindPort,
            destHost = rule.destHost,
            destPort = rule.destPort
        )
    }
}
