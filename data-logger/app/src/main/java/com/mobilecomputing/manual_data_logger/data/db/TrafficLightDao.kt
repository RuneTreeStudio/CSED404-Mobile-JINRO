package com.mobilecomputing.manual_data_logger.data.db

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface TrafficLightDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertPoint(point: TrafficLightPoint): Long

    @Query("SELECT * FROM traffic_light_points ORDER BY datetime DESC")
    fun getAllPointsFlow(): Flow<List<TrafficLightPoint>>

    @Query("SELECT * FROM traffic_light_points WHERE id = :id")
    suspend fun getPointById(id: Long): TrafficLightPoint?

    @Delete
    suspend fun deletePoint(point: TrafficLightPoint)

    @Query("DELETE FROM traffic_light_points WHERE id = :id")
    suspend fun deletePointById(id: Long)

    @Query("DELETE FROM traffic_light_points")
    suspend fun deleteAllPoints()

    @Insert
    suspend fun insertInferredGreen(green: InferredGreen)

    @Query("SELECT * FROM inferred_greens")
    fun getAllInferredGreensFlow(): Flow<List<InferredGreen>>

    @Delete
    suspend fun deleteInferredGreen(green: InferredGreen)

    @Query("DELETE FROM inferred_greens")
    suspend fun deleteAllInferredGreens()

    @Insert
    suspend fun insertLight(light: TrafficLight): Long

    @Query("SELECT COUNT(*) FROM traffic_light_points WHERE crossingId = :crossingId")
    suspend fun countPointsAt(crossingId: String): Int

    @Query("SELECT id FROM traffic_lights WHERE crossingId = :crossingId")
    suspend fun getLightNumber(crossingId: String): Long?

    @Query("SELECT * FROM traffic_lights")
    fun getAllLightsFlow(): Flow<List<TrafficLight>>
}
