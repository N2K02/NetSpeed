package com.netspeed.app

import dev.n2k02.networkcore.ArnePassiveMeter

/** One default-network capability snapshot: the accounting mode and route belong to the same read. */
internal data class TrafficRoute(val id: Long?, val online: Boolean, val vpn: Boolean)

/** Pure cumulative counter window. A different route or VPN mode needs a new baseline. */
internal class TrafficWindow(
    private val report: (ArnePassiveMeter.Reading) -> Unit = {},
) {
    private val window = ArnePassiveMeter.Window()

    fun reset() = window.reset()

    fun <T : Any> sample(route: TrafficRoute, rx: Long, tx: Long, now: Long, reading: (Double, Double) -> T): T? =
        window.sample(ArnePassiveMeter.Route(route.id, route.online, route.vpn), rx, tx, now)
            ?.let { sample ->
                report(sample)
                reading(sample.downBps, sample.upBps)
            }

    companion object {
        const val MIN_WINDOW_MS = ArnePassiveMeter.MIN_WINDOW_MS
        fun counted(rx: Long, tx: Long): Boolean = ArnePassiveMeter.counted(rx, tx)
        fun <T : Any> withoutMeasuring(online: Boolean, rx: Long, tx: Long, reading: (Double, Double) -> T): T? =
            ArnePassiveMeter.withoutMeasuring(online, rx, tx)?.let { reading(it.downBps,it.upBps) }
    }
}

/** Injected I/O for exact request-count regression tests. Offline has no traffic to measure. */
internal class TrafficSampler(
    private val route: () -> TrafficRoute,
    private val rx: () -> Long,
    private val tx: () -> Long,
    private val now: () -> Long,
    report: (ArnePassiveMeter.Reading) -> Unit = {},
) {
    private val window = TrafficWindow(report)
    fun reset() = window.reset()

    fun <T : Any> sample(reading: (Double, Double) -> T): T? {
        val snapshot = route()
        // Preserve existing offline zero semantics without extra TrafficStats reads.
        if (!snapshot.online) return window.sample(snapshot, -1L, -1L, now(), reading)
        val received = rx()
        val sent = tx()
        return window.sample(snapshot, received, sent, now(), reading)
    }
}

/** Changing appearance is not a new accounting window or cadence. */
internal data class MeterCadence(val intervalMs: Long, val automatic: Boolean) {
    fun needsReschedule(previous: MeterCadence?): Boolean = previous != this
}
