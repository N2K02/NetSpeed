package com.netspeed.app

/** One default-network capability snapshot: the accounting mode and route belong to the same read. */
internal data class TrafficRoute(val id: Long?, val online: Boolean, val vpn: Boolean)

/** Pure cumulative counter window. A different route or VPN mode needs a new baseline. */
internal class TrafficWindow {
    private var lastRoute: TrafficRoute? = null
    private var lastRx = -1L
    private var lastTx = -1L
    private var lastTime = 0L

    fun reset() { lastRoute = null; lastRx = -1L; lastTx = -1L }

    fun <T : Any> sample(route: TrafficRoute, rx: Long, tx: Long, now: Long, reading: (Double, Double) -> T): T? {
        withoutMeasuring(route.online, rx, tx, reading)?.let { reset(); return it }
        fun baseline() {
            lastRoute = route
            lastRx = rx
            lastTx = tx
            lastTime = now
        }
        if (lastRoute != route || now < lastTime || rx < lastRx || tx < lastTx) {
            baseline()
            return null
        }
        val elapsed = now - lastTime
        if (elapsed < MIN_WINDOW_MS) return null
        val seconds = elapsed / 1000.0
        val dRx = rx - lastRx
        val dTx = tx - lastTx
        baseline()
        val share = if (route.vpn) 0.5 else 1.0
        return reading(dRx * 8.0 / seconds * share, dTx * 8.0 / seconds * share)
    }

    companion object {
        const val MIN_WINDOW_MS = 500L
        fun counted(rx: Long, tx: Long): Boolean = rx >= 0L && tx >= 0L
        fun <T : Any> withoutMeasuring(online: Boolean, rx: Long, tx: Long, reading: (Double, Double) -> T): T? = when {
            !online -> reading(0.0, 0.0)
            !counted(rx, tx) -> reading(Double.NaN, Double.NaN)
            else -> null
        }
    }
}

/** Injected I/O for exact request-count regression tests. Offline has no traffic to measure. */
internal class TrafficSampler(
    private val route: () -> TrafficRoute,
    private val rx: () -> Long,
    private val tx: () -> Long,
    private val now: () -> Long,
) {
    private val window = TrafficWindow()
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
