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
 * usage access first. Scheduled reads only collect totals. UID breakdowns require an explicit tap.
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


    /** Explicit, foreground-only snapshot. Never saved or added to the periodic meter. */
    @Suppress("DEPRECATION")
    fun topUsage(now: ZonedDateTime = ZonedDateTime.now()): LongArray? {
        if (!NativeMeter.AVAILABLE) return null
        return try {
            if (!allowed()) return null
            val service = app.getSystemService(NetworkStatsManager::class.java) ?: return null
            val rows = LongArray(8192 * 3)
            var size = 0
            val start = DataPeriods.startOfToday(now)
            val end = now.toInstant().toEpochMilli()
            val bucket = android.app.usage.NetworkStats.Bucket()
            for (type in listOf(ConnectivityManager.TYPE_WIFI, ConnectivityManager.TYPE_MOBILE)) {
                val mobile = type == ConnectivityManager.TYPE_MOBILE
                if (mobile && !app.packageManager.hasSystemFeature(PackageManager.FEATURE_TELEPHONY)) continue
                val stats = service.querySummary(type, null, start, end) ?: return null
                try {
                    while (stats.hasNextBucket()) {
                        if (size == rows.size || !stats.getNextBucket(bucket)) return null
                        rows[size++] = bucket.uid.toLong()
                        val bytes = CounterAccounting.total(bucket.rxBytes, bucket.txBytes) ?: return null
                        rows[size++] = if (mobile) 0L else bytes
                        rows[size++] = if (mobile) bytes else 0L
                    }
                } finally {
                    stats.close()
                }
            }
            if (allowed()) NativeMeter.topUsageNative(rows.copyOf(size)) else null
        } catch (_: RuntimeException) { null }
          catch (_: LinkageError) { null }
    }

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
