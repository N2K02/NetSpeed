package com.netspeed.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AdaptiveRefreshTest {
    private val refresh = AdaptiveRefresh()
    private var now = 0L
    private fun next(bps: Double, chosen: Long = 2_000L, saver: Boolean = false, automatic: Boolean = true): Long =
        refresh.nextDelayMs(chosen, bps, saver, automatic, now).also { now += it }

    @Test fun slowsDownStepByStepWhileQuietAndReturnsAtOnce() {
        assertEquals(listOf(2_000L, 2_000L, 2_000L, 3_000L, 4_000L, 6_000L, 6_000L, 6_000L), List(8) { next(0.0) })
        assertEquals(2_000L, next(5_000_000.0))
    }

    @Test fun neverGoesFasterThanTheChosenInterval() {
        repeat(20) { assertEquals(10_000L, next(0.0, chosen = 10_000L)) }
        assertEquals(10_000L, next(5_000_000.0, chosen = 10_000L, saver = true))
    }

    @Test fun batterySaverStartsSlower() {
        assertEquals(4_000L, next(5_000_000.0, saver = true))
    }

    @Test fun switchedOffKeepsTheChosenInterval() {
        repeat(20) { assertEquals(1_000L, next(0.0, chosen = 1_000L, saver = true, automatic = false)) }
    }

    @Test fun aQuietHourNeedsAThirdOfTheReadings() {
        var time = 0L
        var readings = 0
        while (time < 3_600_000L) { time += next(0.0); readings++ }
        assertTrue("$readings readings", readings <= 3_600 / 2 * 0.35)
    }
    @Test fun quietBackoffDependsOnElapsedTimeNotSamplingCadence() {
        fun at(cadence: Long): Long {
            val p = AdaptiveRefresh()
            for (time in 0L until 6_000L step cadence) p.nextDelayMs(cadence, 0.0, false, true, time)
            return p.nextDelayMs(2_000L, 0.0, false, true, 6_000)
        }
        assertEquals(3_000L, at(1_000))
        assertEquals(3_000L, at(3_000))
    }

    @Test fun unknownIsNotQuietAndBusyImmediatelyResets() {
        repeat(10) { next(Double.NaN) }
        assertEquals(2_000L, next(0.0))
        repeat(10) { next(0.0) }
        assertEquals(2_000L, next(Double.NaN))
        assertEquals(2_000L, next(5_000_000.0))
    }

    @Test fun rollbackAndLongSuspensionResetConfidence() {
        repeat(10) { next(0.0) }
        now += 40_000
        assertEquals(2_000L, next(0.0))
        repeat(10) { next(0.0) }
        now = 1
        assertEquals(2_000L, next(0.0))
        repeat(10) { next(0.0) }
        assertEquals(2_000L, next(0.0, automatic=false))
        assertEquals(2_000L, next(0.0))
    }

}
