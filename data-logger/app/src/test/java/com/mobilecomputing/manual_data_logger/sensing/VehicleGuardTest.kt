package com.mobilecomputing.manual_data_logger.sensing

import com.mobilecomputing.manual_data_logger.data.db.CrossingDirection
import com.mobilecomputing.manual_data_logger.geo.Vec
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VehicleGuardTest {
    private val light = crossing("light", Vec(0.0, 2.0), Vec(0.0, 16.0))

    /** One fix a second at these speeds, from [startMs], with steps felt or not. */
    private fun VehicleGuard.ride(startMs: Long, speeds: List<Float>, shaking: Shaking?) =
        speeds.forEachIndexed { i, v -> onFix(fix(0.0, 0.0, ms = startMs + i * 1_000L, speed = v), shaking) }

    private fun crossedAt(startedMs: Long, waitMs: Long) =
        Crossed(light, CrossingDirection.A_TO_B, startedMs, startedMs + 10_000, waitMs, 0.8)

    @Test
    fun busStoppingAtALight_isARide() {
        val guard = VehicleGuard()
        guard.ride(0, List(30) { 10f }, Shaking.OTHER) // driving
        guard.ride(30_000, List(40) { 0f }, Shaking.NONE) // red light
        guard.ride(70_000, listOf(1f, 2f, 3f, 4f, 5f, 6f), Shaking.OTHER) // setting off
        assertTrue(guard.byVehicle(crossedAt(70_000, 40_000)))
    }

    @Test
    fun scooterSettingOffWithoutSteps_isARide() {
        val guard = VehicleGuard()
        guard.ride(0, List(40) { 0f }, Shaking.NONE)
        guard.ride(40_000, List(20) { 5f }, Shaking.OTHER)
        assertTrue(guard.byVehicle(crossedAt(40_000, 40_000)))
    }

    @Test
    fun walkerAfterGettingOffTheBus_isOnFoot() {
        val guard = VehicleGuard()
        guard.ride(0, List(20) { 10f }, Shaking.OTHER) // the bus
        guard.ride(20_000, List(60) { 1.3f }, Shaking.STEPS) // walking to the light
        guard.ride(80_000, List(45) { 0f }, Shaking.NONE) // waiting
        guard.ride(125_000, List(20) { 1.3f }, Shaking.STEPS) // crossing
        assertFalse(guard.byVehicle(crossedAt(125_000, 45_000)))
        assertFalse(guard.inVehicle(145_000))
    }

    @Test
    fun runnerWithSteps_isOnFoot() {
        val guard = VehicleGuard()
        guard.ride(0, List(30) { 0f }, Shaking.NONE)
        guard.ride(30_000, List(20) { 3.5f }, Shaking.STEPS)
        assertFalse(guard.byVehicle(crossedAt(30_000, 30_000)))
    }

    @Test
    fun withoutTheAccelerometer_onlySpeedCounts() {
        val guard = VehicleGuard()
        guard.ride(0, List(30) { 0f }, null)
        guard.ride(30_000, List(20) { 3.5f }, null)
        assertFalse(guard.byVehicle(crossedAt(30_000, 30_000)))
    }

    @Test
    fun inVehicle_untilStepsOrLongAfter() {
        val guard = VehicleGuard()
        guard.ride(0, List(10) { 10f }, Shaking.OTHER)
        guard.ride(10_000, List(60) { 0f }, Shaking.NONE) // stuck in traffic
        assertTrue(guard.inVehicle(70_000))
        guard.ride(70_000, listOf(1.2f), Shaking.STEPS)
        assertFalse(guard.inVehicle(71_000))
    }
}
