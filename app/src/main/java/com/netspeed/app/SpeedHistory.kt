package com.netspeed.app

import kotlin.math.roundToInt
import kotlin.math.roundToLong

/** The last readings for the graph on Home; fixed size, no allocation while the app is closed. */
internal class SpeedHistory(private val size: Int = 60) {
    private val down = DoubleArray(size)
    private val up = DoubleArray(size)
    private var next = 0
    private var count = 0

    @Synchronized
    fun add(downBps: Double, upBps: Double) {
        down[next] = downBps
        up[next] = upBps
        next = (next + 1) % size
        if (count < size) count++
    }

    /** Oldest first. */
    @Synchronized
    fun snapshot(): List<SpeedMeter.Reading> = List(count) { i ->
        val at = Math.floorMod(next - count + i, size)
        SpeedMeter.Reading(down[at], up[at])
    }
}

internal object DataText {
    /** "850 MB", "3.2 GB". */
    fun bytes(value: Long): String = when {
        value < 1_000_000L -> "${(value.coerceAtLeast(0L) / 1_000.0).roundToLong()} KB"
        value < 1_000_000_000L -> "${(value / 1_000_000.0).roundToLong()} MB"
        else -> "${(value / 100_000_000.0).roundToInt() / 10.0} GB"
    }

    const val UNAVAILABLE = "Unavailable"

    /** A dash until the first reading, then the total, or a plain word when Android can't tell. */
    fun total(read: Boolean, value: Long?): String = when {
        !read -> "–"
        value == null -> UNAVAILABLE
        else -> bytes(value)
    }

    /** "45 min", "3 h 5 min". */
    fun duration(ms: Long): String {
        val minutes = (ms / 60_000L).coerceAtLeast(0L)
        val hours = minutes / 60
        return when {
            hours == 0L -> "$minutes min"
            minutes % 60 == 0L -> "$hours h"
            else -> "$hours h ${minutes % 60} min"
        }
    }
}
