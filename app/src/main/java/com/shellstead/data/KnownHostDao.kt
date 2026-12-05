package com.shellstead.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

/** Blocking methods on purpose: called from the SSH I/O thread inside JSch's host-key callback. */
@Dao
interface KnownHostDao {

    @Query("SELECT * FROM known_hosts WHERE hostId = :hostId")
    fun find(hostId: String): List<KnownHostEntity>

    @Query("SELECT * FROM known_hosts")
    fun getAll(): List<KnownHostEntity>

    @Query("SELECT * FROM known_hosts ORDER BY hostId, keyType")
    fun observeAll(): Flow<List<KnownHostEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun upsert(host: KnownHostEntity)

    @Query("DELETE FROM known_hosts WHERE hostId = :hostId")
    fun deleteByHost(hostId: String)
}
