package com.mobilecomputing.manual_data_logger.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [TrafficLightPoint::class, Crossing::class, InferredGreen::class],
    version = 2,
    exportSchema = true
)
abstract class AppDatabase : RoomDatabase() {

    abstract fun trafficLightDao(): TrafficLightDao

    abstract fun crossingDao(): CrossingDao

    companion object {
        @Volatile
        private var INSTANCE: AppDatabase? = null

        /** Adds crossings and inferred greens, and links points to crossings. */
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `traffic_light_points` ADD COLUMN `crossingId` TEXT")
                db.execSQL("ALTER TABLE `traffic_light_points` ADD COLUMN `crossingDirection` TEXT")
                db.execSQL("ALTER TABLE `traffic_light_points` ADD COLUMN `matchConfidence` REAL")
                db.execSQL("ALTER TABLE `traffic_light_points` ADD COLUMN `locationAccuracy` REAL")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `crossings` (`id` TEXT NOT NULL, " +
                        "`latA` REAL NOT NULL, `lonA` REAL NOT NULL, `latB` REAL NOT NULL, " +
                        "`lonB` REAL NOT NULL, `signal` TEXT NOT NULL, `geometry` TEXT NOT NULL, " +
                        "PRIMARY KEY(`id`))"
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `inferred_greens` " +
                        "(`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`crossingId` TEXT NOT NULL, `crossingDirection` TEXT NOT NULL, " +
                        "`datetime` INTEGER NOT NULL, `waitDurationMs` INTEGER NOT NULL, " +
                        "`confidence` REAL NOT NULL)"
                )
            }
        }

        fun getDatabase(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                val instance = Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "traffic_light_database"
                ).addMigrations(MIGRATION_1_2).build()
                INSTANCE = instance
                instance
            }
        }
    }
}
