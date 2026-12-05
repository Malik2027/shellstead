package com.shellstead.data

import androidx.room.Entity

@Entity(tableName = "known_hosts", primaryKeys = ["hostId", "keyType"])
data class KnownHostEntity(
    val hostId: String,
    val keyType: String,
    val keyBase64: String,
    val fingerprint: String,
    val firstSeenAt: Long = System.currentTimeMillis()
)
