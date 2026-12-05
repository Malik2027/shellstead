package com.shellstead.data

import androidx.room.*
import kotlinx.coroutines.flow.Flow

@Dao
interface KeyDao {

    @Query("SELECT * FROM ssh_keys ORDER BY name ASC")
    fun getAllKeys(): Flow<List<KeyEntity>>

    @Query("SELECT * FROM ssh_keys")
    suspend fun getAllOnce(): List<KeyEntity>

    @Query("SELECT * FROM ssh_keys WHERE id = :id")
    suspend fun getKeyById(id: Long): KeyEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(key: KeyEntity): Long

    @Update
    suspend fun update(key: KeyEntity)

    @Delete
    suspend fun delete(key: KeyEntity)

    @Query("DELETE FROM ssh_keys WHERE id = :id")
    suspend fun deleteById(id: Long)
}
