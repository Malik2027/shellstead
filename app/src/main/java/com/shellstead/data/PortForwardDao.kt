package com.shellstead.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Transaction

@Dao
interface PortForwardDao {

    @Query("SELECT * FROM port_forwards")
    suspend fun getAll(): List<PortForwardEntity>

    @Query("SELECT * FROM port_forwards WHERE connectionId = :connectionId ORDER BY id")
    suspend fun forConnection(connectionId: Long): List<PortForwardEntity>

    @Query("DELETE FROM port_forwards WHERE connectionId = :connectionId")
    suspend fun deleteForConnection(connectionId: Long)

    @Insert
    suspend fun insertAll(forwards: List<PortForwardEntity>)

    /** Replaces the whole set atomically, so a crash never leaves half a configuration. */
    @Transaction
    suspend fun replaceForConnection(connectionId: Long, forwards: List<PortForwardEntity>) {
        deleteForConnection(connectionId)
        insertAll(forwards.map { it.copy(id = 0, connectionId = connectionId) })
    }
}
