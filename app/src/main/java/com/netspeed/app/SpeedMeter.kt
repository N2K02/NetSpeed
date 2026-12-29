package com.netspeed.app

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.TrafficStats
import android.os.SystemClock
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

    private var lastRx = -1L
    private var lastTx = -1L
    private var lastTime = 0L

    /** Download / upload in bits per second. */
    data class Reading(val downBps: Double, val upBps: Double) {
        /** False when this phone doesn't count its traffic right now: that is no speed, not zero. */
        val available get() = downBps.isFinite() && upBps.isFinite()
    }

    /** Forget the previous sample, e.g. after the screen was off. */
    fun reset() {
        lastRx = -1L
        lastTx = -1L
    }

    /**
     * True when a network is connected. Android's "validated" check isn't required: some networks
     * never pass it (captive portals, some company Wi-Fi) while data still flows.
     */
    fun hasInternet(): Boolean {
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    /**
     * With a VPN on, Android's totals count every byte twice: once on the VPN interface and once on
     * the real network carrying it. Halving gives a close estimate (VPN overhead aside).
     */
    private fun vpnActive(): Boolean =
        cm.getNetworkCapabilities(cm.activeNetwork)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true

    /** Raw counters and whether a VPN doubles them, for comparing two moments. */
    internal fun counter(): Counter? = rawBytes()?.let { Counter(it, vpnActive()) }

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

    private fun share() = if (vpnActive()) 0.5 else 1.0

    /**
     * Null when there is nothing to compare yet: right after [reset], or when the previous
     * reading is too recent to divide by. A few milliseconds would turn one packet into a
     * huge speed, or a busy connection into zero.
     */
    fun sample(): Reading? {
        val rx = TrafficStats.getTotalRxBytes()
        val tx = TrafficStats.getTotalTxBytes()
        val now = SystemClock.elapsedRealtime()

        val idle = withoutMeasuring(online = hasInternet(), rx = rx, tx = tx)
        if (idle != null) {
            reset()
            return idle
        }

        if (lastRx >= 0 && now - lastTime < MIN_WINDOW_MS) return null
        val first = lastRx < 0 || lastTx < 0
        val seconds = (now - lastTime) / 1000.0
        val dRx = rx - lastRx
        val dTx = tx - lastTx
        lastRx = rx
        lastTx = tx
        lastTime = now

        // First sample, or counters were reset (network switch): nothing to compare yet.
        if (first || seconds <= 0.0 || dRx < 0 || dTx < 0) return null

        val share = share()
        return Reading(dRx * 8.0 / seconds * share, dTx * 8.0 / seconds * share)
    }

    companion object {
        const val MIN_WINDOW_MS = 500L
        private val UNKNOWN = Reading(Double.NaN, Double.NaN)

        /** Android answers -1 ([TrafficStats.UNSUPPORTED]) for a counter that it can't give. */
        internal fun counted(rx: Long, tx: Long) = rx >= 0L && tx >= 0L

        /** The answer when there is nothing to measure: zero offline, unknown without counters. */
        internal fun withoutMeasuring(online: Boolean, rx: Long, tx: Long): Reading? = when {
            !online -> Reading(0.0, 0.0)
            !counted(rx, tx) -> UNKNOWN
            else -> null
        }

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
