package com.mobilecomputing.manual_data_logger.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface RunRecordDao {
    /** Newest first, without the traces. */
    @Query("SELECT id, kind, routeId, routeName, startedAt, metres, durationMs, arrived FROM run_records ORDER BY startedAt DESC")
    fun summariesFlow(): Flow<List<RunSummary>>

    @Query("SELECT * FROM run_records WHERE id = :id")
    suspend fun get(id: Long): RunRecord?

    @Insert
    suspend fun insert(record: RunRecord): Long

    @Query("DELETE FROM run_records WHERE id = :id")
    suspend fun delete(id: Long)
}
