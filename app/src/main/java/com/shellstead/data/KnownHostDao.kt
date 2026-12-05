package com.shellstead.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

/** Blocking methods on purpose: called from the SSH I/O thread inside JSch's host-key callback. */
@Dao
interface KnownHostDao {

    @Query("SELECT * FROM known_hosts WHERE hostId = :hostId")
    fun find(hostId: String): List<KnownHostEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun upsert(host: KnownHostEntity)

    @Query("DELETE FROM known_hosts WHERE hostId = :hostId")
    fun deleteByHost(hostId: String)
}
