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

/** Bytes received and sent, per kind of network. Null when Android could not tell. */
internal data class DataUse(val wifi: Long?, val mobile: Long?) {
    /** Only known when every part is: a sum without one of them would look like the whole. */
    val total: Long? get() = if (wifi == null || mobile == null) null else CounterAccounting.total(wifi,mobile)
}

/** [dayStart] and [monthStart] say which day and month the totals belong to. */
internal data class DataUseSummary(
    val today: DataUse, val month: DataUse, val dayStart: Long, val monthStart: Long,
) {
    /** False from midnight on: yesterday's totals must not stand under "Used today". */
    fun isFor(now: ZonedDateTime): Boolean =
        dayStart == DataPeriods.startOfToday(now) && monthStart == DataPeriods.startOfMonth(now)
}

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

    /** Reads the disk: keep it off the main thread. */
    fun read(now: ZonedDateTime = ZonedDateTime.now()): DataUseSummary {
        val end = now.toInstant().toEpochMilli()
        val hasMobile = app.packageManager.hasSystemFeature(PackageManager.FEATURE_TELEPHONY)
        return summary(DataPeriods.startOfToday(now), DataPeriods.startOfMonth(now), hasMobile) { mobile, start ->
            bytes(mobile, start, end)
        }
    }

    @Suppress("DEPRECATION") // The query takes these constants on every Android version.
    private fun bytes(mobile: Boolean, start: Long, end: Long): Long? = runCatching {
        app.getSystemService(NetworkStatsManager::class.java).querySummaryForDevice(
            if (mobile) ConnectivityManager.TYPE_MOBILE else ConnectivityManager.TYPE_WIFI, null, start, end,
        )?.let { CounterAccounting.total(it.rxBytes,it.txBytes) }
    }.getOrNull()

    companion object {
        /**
         * A counter that can't be read stays unknown. Only a tablet without mobile network has a
         * mobile total of zero for sure.
         */
        fun summary(
            today: Long, month: Long, hasMobile: Boolean, bytes: (mobile: Boolean, start: Long) -> Long?,
        ): DataUseSummary {
            fun use(start: Long) = DataUse(bytes(false, start), if (hasMobile) bytes(true, start) else 0L)
            val todayUse = use(today)
            // Day and month starts coincide on the first: exact same query window.
            val monthUse = if (today == month) todayUse else use(month)
            return DataUseSummary(todayUse, monthUse, today, month)
        }
    }
}
