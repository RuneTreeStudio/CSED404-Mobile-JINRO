package com.mobilecomputing.manual_data_logger.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface RunRouteDao {
    @Query("SELECT * FROM run_routes ORDER BY createdAt DESC")
    fun getAllFlow(): Flow<List<RunRoute>>

    @Insert
    suspend fun insert(route: RunRoute): Long

    @Query("UPDATE run_routes SET name = :name WHERE id = :id")
    suspend fun rename(id: Long, name: String)

    @Query("DELETE FROM run_routes WHERE id = :id")
    suspend fun delete(id: Long)
}
