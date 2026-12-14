package com.mobilecomputing.manual_data_logger.sensing

import kotlin.math.sqrt

private const val SLOT_MS = 40L
private const val KEPT = 200 // slots: 8 s
private const val MAX_MISSED = 5 // slots the sensor may skip before it counts as having been off
private const val RHYTHM_SLOTS = 75 // 3 s: shorter, and handling the phone can look like steps
private const val STRENGTH_SLOTS = 50
private const val EDGE_SLOTS = 12 // 0.5 s
private const val MAX_PAUSE_SLOTS = 15 // within one walk
private val STEP_LAGS = 10..32 // a step to a slow stride, 0.4 to 1.3 s

enum class Shaking {
    NONE,
    STEPS,
    OTHER // e.g. taking the phone out, or tapping on it
}

/**
 * Tells steps from other movement by their rhythm, and finds when they started.
 *
 * GPS takes seconds to notice that the user set off, and up to 20 with the phone in a pocket.
 */
class Gait {
    /** Mean acceleration over each slot, the latest last. Evenly spaced, whatever the sensor does. */
    private val slots = ArrayDeque<Float>()
    private var lastSlot = 0L
    private var inLastSlot = 0

    fun onSample(elapsedMs: Long, magnitude: Float) {
        val slot = elapsedMs / SLOT_MS
        val ahead = slot - lastSlot
        when {
            slots.isEmpty() || ahead !in 0..MAX_MISSED -> {
                slots.clear()
                inLastSlot = 0
                slots.addLast(magnitude)
            }
            ahead == 0L -> slots[slots.lastIndex] = (slots.last() * inLastSlot + magnitude) / (inLastSlot + 1)
            else -> {
                inLastSlot = 0
                repeat(ahead.toInt() - 1) { slots.addLast(slots.last()) }
                slots.addLast(magnitude)
            }
        }
        inLastSlot++
        lastSlot = slot
        while (slots.size > KEPT) slots.removeFirst()
    }

    /** Null if the sensor is off or has only just started. */
    fun state(nowMs: Long): Shaking? {
        if (slots.size < RHYTHM_SLOTS || nowMs - lastSlot * SLOT_MS > SensingConfig.ACCEL_MAX_AGE_MS) return null
        val strength = deviation(slots.size, STRENGTH_SLOTS)
        return when {
            strength <= SensingConfig.STILL_ACCEL_STD -> Shaking.NONE
            strength >= SensingConfig.MOVING_ACCEL_STD && rhythm() >= SensingConfig.STEP_RHYTHM -> Shaking.STEPS
            else -> Shaking.OTHER
        }
    }

    /** When the user's present movement, or rest, began. No earlier than what is kept. */
    fun since(moving: Boolean): Long {
        var first = slots.size
        var end = slots.size
        while (end >= EDGE_SLOTS) {
            val shaken = deviation(end, EDGE_SLOTS) >= SensingConfig.EDGE_ACCEL_STD
            if (shaken == moving) first = end else if (first - end >= MAX_PAUSE_SLOTS) break
            end--
        }
        // Shaking shows as soon as it enters the window, rest only once it fills it.
        val slotsAgo = slots.size - first + if (moving) 0 else EDGE_SLOTS
        return (lastSlot - slotsAgo) * SLOT_MS
    }

    /** Standard deviation of the [length] slots before [end]. */
    private fun deviation(end: Int, length: Int): Double {
        var sum = 0.0
        for (i in end - length until end) sum += slots[i]
        val mean = sum / length
        var squares = 0.0
        for (i in end - length until end) squares += (slots[i] - mean) * (slots[i] - mean)
        return sqrt(squares / length)
    }

    /** How well the movement repeats itself one step or stride later: 1 perfectly, 0 not at all. */
    private fun rhythm(): Double {
        val start = slots.size - RHYTHM_SLOTS
        var mean = 0.0
        for (i in start until slots.size) mean += slots[i]
        mean /= RHYTHM_SLOTS
        return STEP_LAGS.maxOf { lag ->
            var product = 0.0
            var before = 0.0
            var after = 0.0
            for (i in start until slots.size - lag) {
                val a = slots[i] - mean
                val b = slots[i + lag] - mean
                product += a * b
                before += a * a
                after += b * b
            }
            if (before > 0 && after > 0) product / sqrt(before * after) else 0.0
        }
    }
}
