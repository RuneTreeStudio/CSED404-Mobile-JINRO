package com.mobilecomputing.manual_data_logger.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface CrossingDao {
    /** Keeps existing rows, so seeding again never undoes a user confirmation. */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertMissing(crossings: List<Crossing>)

    @Query("SELECT * FROM crossings")
    fun getAllFlow(): Flow<List<Crossing>>

    @Query("UPDATE crossings SET signal = 'CONFIRMED' WHERE id = :id")
    suspend fun confirmSignal(id: String)

    @Insert
    suspend fun insertInferredGreen(green: InferredGreen)
}
