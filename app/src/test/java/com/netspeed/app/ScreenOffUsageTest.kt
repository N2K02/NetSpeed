package com.netspeed.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenOffUsageTest {
    private val hour = 3_600_000L
    private fun trained(times: Int = 12) = (0 until times).fold(ScreenOffModel()) { model, i ->
        model.learn(hour, 3_000_000L + i % 3 * 1_000_000L)
    }

    @Test fun pointsOutOnlyClearlyUnusualUse() {
        val model = trained()
        assertFalse(model.isUnusual(hour, 6_000_000L))
        assertFalse(model.isUnusual(8 * hour, 40_000_000L))
        assertTrue(model.isUnusual(hour, 400_000_000L))
    }

    @Test fun staysSilentWhileLearningAndForSmallAmounts() {
        assertFalse(trained(3).isUnusual(hour, 400_000_000L))
        assertFalse(trained().isUnusual(hour, 19_000_000L))
        assertFalse(trained().isUnusual(60_000L, 400_000_000L))
    }

    @Test fun adaptsWhenHeavyUseBecomesNormal() {
        var model = trained()
        repeat(30) { model = model.learn(hour, 300_000_000L) }
        assertFalse(model.isUnusual(hour, 320_000_000L))
    }

    @Test fun ignoresRestartedCountersAndDamagedData() {
        val model = trained()
        assertEquals(model, model.learn(hour, -5L))
        assertEquals(ScreenOffModel(), ScreenOffModel.restored(4, Float.NaN, 1f))
        assertEquals(ScreenOffModel(), ScreenOffModel.restored(4, 1f, -1f))
        assertEquals(4, ScreenOffModel.restored(4, 1f, 1f).count)
    }

    @Test fun aVpnSwitchedInBetweenMakesTheCountersIncomparable() {
        val before = SpeedMeter.Counter(1_000L, vpn = false)
        assertEquals(500L, SpeedMeter.Counter(1_500L, vpn = false).usedSince(before))
        assertEquals(250L, SpeedMeter.Counter(1_500L, vpn = true).usedSince(before.copy(vpn = true)))
        assertNull(SpeedMeter.Counter(1_500L, vpn = true).usedSince(before))
    }
}
