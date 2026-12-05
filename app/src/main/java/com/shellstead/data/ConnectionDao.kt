package com.shellstead.data

import androidx.room.*
import kotlinx.coroutines.flow.Flow

@Dao
interface ConnectionDao {

    @Query("SELECT * FROM connections ORDER BY sort_order ASC, last_used_at DESC")
    fun getAllConnections(): Flow<List<ConnectionEntity>>

    @Query("SELECT * FROM connections WHERE id = :id")
    suspend fun getConnectionById(id: Long): ConnectionEntity?

    @Query("SELECT * FROM connections ORDER BY last_used_at DESC LIMIT 5")
    fun getRecentConnections(): Flow<List<ConnectionEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(connection: ConnectionEntity): Long

    @Update
    suspend fun update(connection: ConnectionEntity)

    @Delete
    suspend fun delete(connection: ConnectionEntity)

    @Query("DELETE FROM connections WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("UPDATE connections SET last_used_at = :timestamp WHERE id = :id")
    suspend fun updateLastUsed(id: Long, timestamp: Long = System.currentTimeMillis())

    @Query("SELECT * FROM connections")
    suspend fun getAllOnce(): List<ConnectionEntity>

    /** Connections that tunnel through [jumpHostId]. */
    @Query("SELECT COUNT(*) FROM connections WHERE jumpHostId = :jumpHostId")
    suspend fun countUsingAsJump(jumpHostId: Long): Int

    /** Used when a jump host is deleted, so nothing points at a missing connection. */
    @Query("UPDATE connections SET jumpHostId = NULL WHERE jumpHostId = :jumpHostId")
    suspend fun clearJumpHost(jumpHostId: Long)

    @Query("SELECT COUNT(*) FROM connections")
    suspend fun getConnectionCount(): Int
}
