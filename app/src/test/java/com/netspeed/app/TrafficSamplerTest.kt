package com.netspeed.app

import org.junit.Assert.*
import org.junit.Test
import java.io.File

class TrafficSamplerTest {
    private val wifi = TrafficRoute(1L, true, false)
    private val vpn = TrafficRoute(2L, true, true)
    private val offline = TrafficRoute(null, false, false)
    private fun reading(down: Double, up: Double) = down to up

    @Test fun sameRouteRateAndExactTimingAreUnchanged() {
        val window = TrafficWindow()
        assertNull(window.sample(wifi, 100L, 100L, 0L, ::reading))
        assertNull(window.sample(wifi, 250L, 500L, 200L, ::reading))
        assertEquals(8000.0 to 16000.0, window.sample(wifi, 1100L, 2100L, 1000L, ::reading))
        assertEquals(4000.0 to 8000.0, window.sample(wifi, 2100L, 4100L, 3000L, ::reading))
    }

    @Test fun vpnAndNetworkTransitionsDiscardMixedAccountingWindow() {
        val window = TrafficWindow()
        assertNull(window.sample(wifi, 100L, 100L, 0L, ::reading))
        assertNull(window.sample(vpn, 2100L, 3100L, 1000L, ::reading))
        assertEquals(4000.0 to 8000.0, window.sample(vpn, 3100L, 5100L, 2000L, ::reading))
        assertNull(window.sample(vpn.copy(vpn = false), 5000L, 7000L, 3000L, ::reading))
        assertEquals(8000.0 to 16000.0, window.sample(vpn.copy(vpn = false), 6000L, 9000L, 4000L, ::reading))
        assertNull(window.sample(wifi, 6001L, 9001L, 4500L, ::reading))
    }

    @Test fun offlineUnknownResetAndMonotonicRollbackNeverProduceSpikes() {
        val window = TrafficWindow()
        window.sample(wifi, 100L, 100L, 2000L, ::reading)
        assertNull(window.sample(wifi, 5L, 5L, 2500L, ::reading))
        assertNull(window.sample(wifi, 1000L, 1000L, 1000L, ::reading))
        val unknown = window.sample(wifi, -1L, 100L, 2000L, ::reading)!!
        assertTrue(unknown.first.isNaN())
        assertEquals(0.0 to 0.0, window.sample(offline, -1L, -1L, 3000L, ::reading))
        assertNull(window.sample(wifi, 100L, 100L, 4000L, ::reading))
        window.reset()
        assertNull(window.sample(wifi, 1000L, 1000L, 5000L, ::reading))
    }

    @Test fun oneRouteReadPerSampleAndNoOfflineCounterReads() {
        var route = wifi
        var routeReads = 0
        var rxReads = 0
        var txReads = 0
        var now = 0L
        val sampler = TrafficSampler({ routeReads++; route }, { rxReads++; rxReads * 1000L },
            { txReads++; txReads * 500L }, { now })
        repeat(40) { now += 1000L; sampler.sample(::reading) }
        route = offline
        repeat(40) { now += 1000L; assertEquals(0.0 to 0.0, sampler.sample(::reading)) }
        assertEquals(80, routeReads)
        assertEquals(40, rxReads)
        assertEquals(40, txReads)
    }

    @Test fun appearanceIsNotACadenceChangeAndHistorySnapshotsAreHomeOnly() {
        val initial = MeterCadence(2000L, true)
        assertFalse(initial.copy().needsReschedule(initial))
        assertTrue(initial.copy(intervalMs = 3000L).needsReschedule(initial))
        assertTrue(initial.copy(automatic = false).needsReschedule(initial))
        val root = listOf(File("src/main/java/com/netspeed/app"), File("app/src/main/java/com/netspeed/app")).first { it.isDirectory }
        val overlay = File(root, "SpeedOverlay.kt").readText()
        val appearance = overlay.substringAfter("fun applySettings()").substringBefore("private fun readCadence")
        assertFalse(appearance.contains("handler.post(tick)"))
        assertFalse(appearance.contains("refresh.reset()"))
        assertTrue(overlay.contains("handler.postDelayed(tick, next.intervalMs)"))
        val main = File(root, "MainActivity.kt").readText()
        assertTrue(main.contains("onReading = { if (homeVisible())"))
        assertTrue(main.contains("onValueChangeFinished = { SpeedOverlay.applyRefreshSettings() }"))
    }
    @Test fun passiveDiagnosticsObserveOnlyExistingReadings() {
        var now = 0L
        var counterReads = 0
        var route = wifi
        val reports = mutableListOf<dev.n2k02.networkcore.ArnePassiveMeter.Reading>()
        val sampler = TrafficSampler({ route }, { counterReads++; 1000L },
            { counterReads++; 500L }, { now }, reports::add)
        assertNull(sampler.sample(::reading))
        now += 200
        assertNull(sampler.sample(::reading))
        now += 800
        assertEquals(0.0 to 0.0, sampler.sample(::reading))
        route = offline
        now += 1000
        assertEquals(0.0 to 0.0, sampler.sample(::reading))
        assertEquals(6, counterReads)
        assertEquals(listOf(
            dev.n2k02.networkcore.ArnePassiveMeter.State.RATE,
            dev.n2k02.networkcore.ArnePassiveMeter.State.OFFLINE), reports.map { it.state })
    }
}
