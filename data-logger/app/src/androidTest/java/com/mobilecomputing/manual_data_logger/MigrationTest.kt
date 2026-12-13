package com.mobilecomputing.manual_data_logger

import androidx.room.testing.MigrationTestHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.mobilecomputing.manual_data_logger.data.db.AppDatabase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MigrationTest {
    // Its own file, never the app's real database.
    private val testDb = "migration-test"

    @get:Rule
    val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        AppDatabase::class.java
    )

    @Test
    fun migrate1To2_keepsEveryPoint() {
        helper.createDatabase(testDb, 1).use { db ->
            db.execSQL(
                "INSERT INTO traffic_light_points VALUES " +
                    "(1, 36.0145, 129.3255, 12.5, 1700000000000, '86', 0), " +
                    "(2, 0.0, 0.0, 359.0, 1700000001000, NULL, 1)"
            )
        }

        helper.runMigrationsAndValidate(testDb, 2, true, AppDatabase.MIGRATION_1_2).use { db ->
            db.query("SELECT * FROM traffic_light_points ORDER BY id").use { c ->
                assertEquals(2, c.count)
                c.moveToFirst()
                assertEquals(36.0145, c.getDouble(1), 0.0)
                assertEquals(129.3255, c.getDouble(2), 0.0)
                assertEquals(12.5, c.getDouble(3), 0.0)
                assertEquals(1700000000000, c.getLong(4))
                assertEquals("86", c.getString(5))
                assertEquals(0, c.getInt(6))
                c.moveToNext()
                assertTrue(c.isNull(5))
                assertEquals(1, c.getInt(6))
                for (column in 7..10) assertTrue(c.isNull(column))
            }
        }
    }
}
