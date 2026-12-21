package com.mobilecomputing.manual_data_logger.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.withTransaction

@Database(
    entities = [
        TrafficLightPoint::class, Crossing::class, InferredGreen::class, TrafficLight::class, RunRoute::class,
        RunRecord::class
    ],
    version = 6,
    exportSchema = true
)
abstract class AppDatabase : RoomDatabase() {

    abstract fun trafficLightDao(): TrafficLightDao

    abstract fun crossingDao(): CrossingDao

    abstract fun runRouteDao(): RunRouteDao

    abstract fun runRecordDao(): RunRecordDao

    /** Saves or updates an observation. Returns the number of its light, if it has one. */
    /** Returns its id, and the number of its light if it has a crossing. */
    suspend fun savePoint(point: TrafficLightPoint): Pair<Long, Long?> = withTransaction {
        val id = trafficLightDao().insertPoint(point)
        id to point.crossingId?.let {
            crossingDao().setSignal(it, SignalStatus.CONFIRMED)
            lightNumber(it)
        }
    }

    /** Does not confirm the signal: walking across proves nothing about it. */
    suspend fun saveInferredGreen(green: InferredGreen) {
        withTransaction {
            trafficLightDao().insertInferredGreen(green)
            lightNumber(green.crossingId)
        }
    }

    /** Keeps a recorded run as a route, and the run itself, for its pace. */
    suspend fun saveRecordedRun(route: RunRoute, record: RunRecord) {
        withTransaction {
            val id = runRouteDao().insert(route)
            runRecordDao().insert(record.copy(routeId = id))
        }
    }

    private suspend fun lightNumber(crossingId: String): Long {
        val dao = trafficLightDao()
        return dao.getLightNumber(crossingId) ?: dao.insertLight(TrafficLight(crossingId = crossingId))
    }

    companion object {
        @Volatile
        private var INSTANCE: AppDatabase? = null

        fun getDatabase(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                val instance = Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "traffic_light_database"
                )
                    // Still in development: a schema change wipes the data instead of migrating it.
                    .fallbackToDestructiveMigration(dropAllTables = true)
                    .build()
                INSTANCE = instance
                instance
            }
        }
    }
}
