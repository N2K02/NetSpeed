package com.netspeed.app

import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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
        val summary = DataUsage.summary(today = 200, month = 100) { mobile, start -> if (mobile) start else start * 10 }!!
        assertEquals(DataUse(wifi = 2_000, mobile = 200), summary.today)
        assertEquals(1_100, summary.month.total)
    }

    @Test fun aMissingCounterIsZeroButNoCountersIsUnknown() {
        assertEquals(DataUse(5, 0), DataUsage.summary(1, 1) { mobile, _ -> if (mobile) null else 5L }!!.today)
        assertNull(DataUsage.summary(1, 1) { _, _ -> null })
    }
}
