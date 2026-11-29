package com.mobilecomputing.manual_data_logger.data.db

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "traffic_light_points")
data class TrafficLightPoint(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val latitude: Double,
    val longitude: Double,
    val orientation: Float, // compass heading in degrees (0 - 360)
    val datetime: Long, // timestamp when typing started or button pressed
    val counterValue: String?, // nullable counter value (String / Int)
    val isRed: Boolean // true for red, false for green
)
