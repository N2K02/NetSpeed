package com.netspeed.app

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.TrafficStats
import android.os.SystemClock
import android.util.Log
import dev.n2k02.networkcore.ArnePassiveMeter
import dev.n2k02.networkcore.ArnePassiveDiagnostics
import kotlin.math.roundToLong

/**
 * Measures how much internet speed the whole phone is using right now.
 *
 * Every call to [sample] reads the phone's total bytes received / sent
 * (all apps, all networks) and divides the change since the last call by the
 * time that passed. Speeds are in bits per second.
 */
class SpeedMeter(context: Context) {
    private val cm = context.applicationContext
        .getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager

    private val diagnostics = ArnePassiveDiagnostics()
    private val sampler = TrafficSampler(::routeSnapshot,
        TrafficStats::getTotalRxBytes, TrafficStats::getTotalTxBytes, SystemClock::elapsedRealtime,
        diagnostics::record)

    /** Download / upload in bits per second. */
    data class Reading(val downBps: Double, val upBps: Double) {
        /** False when this phone doesn't count its traffic right now: that is no speed, not zero. */
        val available get() = downBps.isFinite() && upBps.isFinite()
    }

    /** Forget the previous sample, e.g. after the screen was off. */
    fun reset() = sampler.reset()

    /** A single consistent route/capability read; don't ask Binder twice for the same sample. */
    private fun routeSnapshot(): TrafficRoute {
        val network = cm.activeNetwork
        val caps = network?.let(cm::getNetworkCapabilities)
        // INTERNET rather than VALIDATED preserves captive-portal/company network behavior.
        return TrafficRoute(network?.networkHandle,
            caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true,
            caps?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true)
    }

    /** Raw counters and whether a VPN doubles them, for comparing two moments. */
    internal fun counter(): Counter? = rawBytes()?.let { Counter(it, routeSnapshot().vpn) }

    internal data class Counter(val bytes: Long, val vpn: Boolean) {
        /** Null when a VPN was switched in between: the two readings count differently. */
        fun usedSince(before: Counter): Long? =
            if (vpn != before.vpn) null else (bytes - before.bytes).let { if (vpn) it / 2 else it }
    }

    /** Bytes received and sent since the phone started, or null when Android doesn't count them. */
    fun totalBytes(): Long? = rawBytes()?.let { (it * share()).toLong() }

    private fun rawBytes(): Long? {
        val rx = TrafficStats.getTotalRxBytes()
        val tx = TrafficStats.getTotalTxBytes()
        return if (counted(rx, tx)) rx + tx else null
    }

    private fun share() = if (routeSnapshot().vpn) 0.5 else 1.0

    /**
     * Null when there is nothing to compare yet: right after [reset], or when the previous
     * reading is too recent to divide by. A few milliseconds would turn one packet into a
     * huge speed, or a busy connection into zero.
     */
    // Announce only symbol availability; the separate passive measurement event
    // proves real sampler output. No network IDs/counters beyond the rate log.
    private var reportedBackend = false

    fun sample(): Reading? {
        val result = sampler.sample(::Reading)
        if (result != null && !reportedBackend) {
            reportedBackend = true
            Log.d("NetworkCore-ARNE", "event=passive_backend native_symbol=" +
                (if (ArnePassiveMeter.Window.nativeAvailable()) "ready" else "fallback"))
        }
        return result
    }

    companion object {
        const val MIN_WINDOW_MS = TrafficWindow.MIN_WINDOW_MS

        /** Android answers -1 ([TrafficStats.UNSUPPORTED]) for a counter that it can't give. */
        internal fun counted(rx: Long, tx: Long) = TrafficWindow.counted(rx, tx)

        /** The answer when there is nothing to measure: zero offline, unknown without counters. */
        internal fun withoutMeasuring(online: Boolean, rx: Long, tx: Long): Reading? =
            TrafficWindow.withoutMeasuring(online, rx, tx, ::Reading)

        /**
         * Whole number with Kb or Mb next to it (kilobits / megabits per second).
         * Below 1000 Kb it shows Kb, from there on Mb. With [bytes] it shows KB and MB per
         * second, with one decimal below 10 MB because a megabyte is eight times coarser.
         */
        fun format(bitsPerSec: Double, bytes: Boolean = false): String {
            if (!bitsPerSec.isFinite()) return "–"
            if (bytes) {
                val kilobytes = (bitsPerSec / 8_000.0).roundToLong()
                if (kilobytes < 1000) return "$kilobytes KB"
                val tenths = (bitsPerSec / 800_000.0).roundToLong()
                return if (tenths < 100) "${tenths / 10}.${tenths % 10} MB" else "${(tenths / 10.0).roundToLong()} MB"
            }
            val kb = (bitsPerSec / 1000.0).roundToLong()
            if (kb < 1000) return "$kb Kb"
            return "${(bitsPerSec / 1_000_000.0).roundToLong()} Mb"
        }
    }
}
