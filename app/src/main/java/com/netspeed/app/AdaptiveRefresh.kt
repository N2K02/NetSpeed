package com.netspeed.app

/**
 * Decides by itself when to read the traffic counters next.
 *
 * The chosen interval is used while data flows. When the network has been quiet for a few
 * readings the wait grows step by step, and the first busy reading brings it straight back.
 * Battery Saver starts from a slower pace. Fewer readings mean fewer wake-ups of the phone.
 */
internal class AdaptiveRefresh {
    private var quietReadings = 0

    fun reset() {
        quietReadings = 0
    }

    fun nextDelayMs(chosenMs: Long, bitsPerSecond: Double, batterySaver: Boolean, automatic: Boolean): Long {
        if (!automatic) return chosenMs
        quietReadings = if (bitsPerSecond < QUIET_BPS) (quietReadings + 1).coerceAtMost(QUIET_CAP) else 0
        val base = if (batterySaver) maxOf(chosenMs, SAVER_MS) else chosenMs
        val steps = (quietReadings - QUIET_BEFORE_SLOWING).coerceAtLeast(0)
        return maxOf(base, minOf(base + steps * STEP_MS, SLOWEST_MS))
    }

    companion object {
        /** Keep-alive traffic stays below this; it does not count as activity. */
        const val QUIET_BPS = 16_000.0
        const val SLOWEST_MS = 6_000L
        const val SAVER_MS = 4_000L
        private const val STEP_MS = 1_000L
        private const val QUIET_BEFORE_SLOWING = 3
        private const val QUIET_CAP = 100
    }
}
