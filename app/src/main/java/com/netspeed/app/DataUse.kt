package com.netspeed.app

import android.Manifest
import android.app.AppOpsManager
import android.app.usage.NetworkStatsManager
import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.os.Build
import android.os.Process
import java.time.ZonedDateTime

/** Bytes received and sent, per kind of network. */
internal data class DataUse(val wifi: Long, val mobile: Long) {
    val total get() = wifi + mobile
}

internal data class DataUseSummary(val today: DataUse, val month: DataUse)

/** Where today and this month begin on the phone's own calendar. */
internal object DataPeriods {
    fun startOfToday(now: ZonedDateTime): Long = startOf(now, now.dayOfMonth)
    fun startOfMonth(now: ZonedDateTime): Long = startOf(now, 1)

    // atStartOfDay also copes with places where clocks change at midnight.
    private fun startOf(now: ZonedDateTime, day: Int): Long =
        now.toLocalDate().withDayOfMonth(day).atStartOfDay(now.zone).toInstant().toEpochMilli()
}

/**
 * Today's and this month's totals from the counters Android keeps anyway, so NetSpeed needs no
 * background work for them and they are right from the first day. Android asks the user for
 * usage access first. Only totals are read, never which apps used them.
 */
internal class DataUsage(context: Context) {
    private val app = context.applicationContext

    @Suppress("DEPRECATION") // Both ways to ask are deprecated; Android offers no newer one.
    fun allowed(): Boolean {
        val ops = app.getSystemService(AppOpsManager::class.java)
        val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), app.packageName)
        } else {
            ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), app.packageName)
        }
        return mode == AppOpsManager.MODE_ALLOWED || mode == AppOpsManager.MODE_DEFAULT &&
            app.checkSelfPermission(Manifest.permission.PACKAGE_USAGE_STATS) == PackageManager.PERMISSION_GRANTED
    }

    /** Null when Android can't tell. Reads the disk: keep it off the main thread. */
    fun read(now: ZonedDateTime = ZonedDateTime.now()): DataUseSummary? {
        val end = now.toInstant().toEpochMilli()
        return summary(DataPeriods.startOfToday(now), DataPeriods.startOfMonth(now)) { mobile, start ->
            bytes(mobile, start, end)
        }
    }

    @Suppress("DEPRECATION") // The query takes these constants on every Android version.
    private fun bytes(mobile: Boolean, start: Long, end: Long): Long? = runCatching {
        app.getSystemService(NetworkStatsManager::class.java).querySummaryForDevice(
            if (mobile) ConnectivityManager.TYPE_MOBILE else ConnectivityManager.TYPE_WIFI, null, start, end,
        )?.let { it.rxBytes + it.txBytes }
    }.getOrNull()

    companion object {
        /** A phone without a SIM slot has no mobile counter; that is zero, not a failure. */
        fun summary(today: Long, month: Long, bytes: (mobile: Boolean, start: Long) -> Long?): DataUseSummary? {
            fun use(start: Long): DataUse? {
                val wifi = bytes(false, start)
                val mobile = bytes(true, start)
                return if (wifi == null && mobile == null) null else DataUse(wifi ?: 0L, mobile ?: 0L)
            }
            return DataUseSummary(use(today) ?: return null, use(month) ?: return null)
        }
    }
}
