package com.netspeed.app

import org.junit.Assert.assertEquals
import org.junit.Test

class SpeedTextTest {
    @Test fun formatsBits() {
        assertEquals("0 Kb", SpeedMeter.format(0.0))
        assertEquals("999 Kb", SpeedMeter.format(999_000.0))
        assertEquals("1 Mb", SpeedMeter.format(1_000_000.0))
        assertEquals("25 Mb", SpeedMeter.format(25_000_000.0))
    }

    @Test fun formatsBytes() {
        assertEquals("125 KB", SpeedMeter.format(1_000_000.0, bytes = true))
        assertEquals("3.1 MB", SpeedMeter.format(25_000_000.0, bytes = true))
        assertEquals("1.0 MB", SpeedMeter.format(8_000_000.0, bytes = true))
        assertEquals("13 MB", SpeedMeter.format(100_000_000.0, bytes = true))
    }

    @Test fun formatsAmountsAndTimes() {
        assertEquals("0 KB", DataText.bytes(-1L))
        assertEquals("850 MB", DataText.bytes(850_000_000L))
        assertEquals("3.2 GB", DataText.bytes(3_200_000_000L))
        assertEquals("45 min", DataText.duration(45 * 60_000L))
        assertEquals("3 h", DataText.duration(180 * 60_000L))
        assertEquals("3 h 5 min", DataText.duration(185 * 60_000L))
    }

    @Test fun historyKeepsTheLatestReadingsInOrder() {
        val history = SpeedHistory(3)
        assertEquals(emptyList<SpeedMeter.Reading>(), history.snapshot())
        (1..5).forEach { history.add(it.toDouble(), it * 10.0) }
        assertEquals(listOf(3.0, 4.0, 5.0), history.snapshot().map { it.downBps })
        assertEquals(listOf(30.0, 40.0, 50.0), history.snapshot().map { it.upBps })
    }
}
