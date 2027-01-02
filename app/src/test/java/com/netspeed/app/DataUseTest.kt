package com.netspeed.app

import java.io.File
import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DataUseTest {
    private val mauritius = ZoneId.of("Indian/Mauritius")
    private fun at(text: String, zone: ZoneId = mauritius) = java.time.LocalDateTime.parse(text).atZone(zone)
    private fun ZonedDateTime.ms() = toInstant().toEpochMilli()

    @Test fun periodsStartAtLocalMidnight() {
        val now = at("2026-12-28T10:42:31")
        assertEquals(at("2026-12-28T00:00:00").ms(), DataPeriods.startOfToday(now))
        assertEquals(at("2026-12-01T00:00:00").ms(), DataPeriods.startOfMonth(now))
    }

    @Test fun onTheFirstBothPeriodsAreTheSame() {
        val now = at("2027-01-01T00:00:05")
        assertEquals(DataPeriods.startOfToday(now), DataPeriods.startOfMonth(now))
    }

    @Test fun aDayWithoutMidnightStartsAtItsFirstMoment() {
        // Clocks in Beirut jump from 00:00 to 01:00 on this day.
        val zone = ZoneId.of("Asia/Beirut")
        assertEquals(at("2026-03-29T01:00:00", zone).ms(), DataPeriods.startOfToday(at("2026-03-29T12:00:00", zone)))
    }

    @Test fun addsWifiAndMobilePerPeriod() {
        val summary = DataUsage.summary(today = 200, month = 100, hasMobile = true) { mobile, start -> if (mobile) start else start * 10 }
        assertEquals(DataUse(wifi = 2_000, mobile = 200), summary.today)
        assertEquals(1_100L, summary.month.total)
    }

    @Test fun identicalDayAndMonthUsesOneQueryPerTransport() {
        val calls = mutableListOf<Pair<Boolean, Long>>()
        val summary = DataUsage.summary(100L, 100L, true) { mobile, start ->
            calls += mobile to start
            if (mobile) null else 5L
        }
        assertEquals(listOf(false to 100L, true to 100L), calls)
        assertEquals(summary.today, summary.month)
        assertNull(summary.today.total)
    }

    @Test fun aCounterThatCannotBeReadIsUnknownAndNotZero() {
        val today = DataUsage.summary(1, 1, hasMobile = true) { mobile, _ -> if (mobile) null else 5L }.today
        assertEquals(DataUse(wifi = 5, mobile = null), today)
        assertNull("A sum without the mobile part would look complete", today.total)
        assertEquals("Unavailable", DataText.total(read = true, today.total))
        assertEquals("5 KB", DataText.total(read = true, 5_000L))
        assertEquals("0 KB", DataText.total(read = true, 0L))
        assertEquals("–", DataText.total(read = false, null))
    }

    @Test fun aTabletWithoutMobileNetworkHasUsedNone() {
        val asked = mutableListOf<Boolean>()
        val today = DataUsage.summary(1, 1, hasMobile = false) { mobile, _ -> asked += mobile; if (mobile) null else 5L }.today
        assertEquals(DataUse(5, 0), today)
        assertEquals(5L, today.total)
        assertFalse(true in asked)
    }

    /** Android can fail for a moment, for example right after midnight or while it is still starting. */
    @Test fun aFailedReadingReplacesTheOldTotals() {
        val failed = DataUsage.summary(1, 1, hasMobile = true) { _, _ -> null }
        assertNull(failed.today.total)
        assertNull(failed.month.total)
        val main = listOf(File("src/main"), File("app/src/main")).first { it.isDirectory }
            .resolve("java/com/netspeed/app/MainActivity.kt").readText()
        assertTrue(main.contains("dataUse = withContext(Dispatchers.IO) { DataUsage(this@MainActivity).read() }"))
        assertTrue(main.substringAfter("private fun refresh()").substringBefore("private fun quitNetSpeed")
            .contains("dataUse?.isFor(java.time.ZonedDateTime.now()) == false"))
    }

    @Test fun totalsBelongToTheirOwnDayAndMonth() {
        fun readAt(text: String) = at(text).let { now ->
            DataUsage.summary(DataPeriods.startOfToday(now), DataPeriods.startOfMonth(now), true) { _, _ -> 9L }
        }
        val evening = readAt("2026-12-31T23:59:30")
        assertTrue(evening.isFor(at("2026-12-31T23:59:59")))
        assertFalse("New day, new month", evening.isFor(at("2027-01-01T00:00:01")))
        assertFalse("New day only", readAt("2026-12-28T23:00:00").isFor(at("2026-12-29T06:00:00")))
    }

    @Test fun aLiveSpeedWithoutCountersIsNotZero() {
        assertEquals(SpeedMeter.Reading(0.0, 0.0), SpeedMeter.withoutMeasuring(online = false, rx = -1, tx = -1))
        assertNull(SpeedMeter.withoutMeasuring(online = true, rx = 0, tx = 0))
        val unknown = SpeedMeter.withoutMeasuring(online = true, rx = -1, tx = 10)!!
        assertFalse(unknown.available)
        assertEquals("–", SpeedMeter.format(unknown.downBps))
        assertEquals("–", SpeedMeter.format(unknown.upBps, bytes = true))
    }
}
