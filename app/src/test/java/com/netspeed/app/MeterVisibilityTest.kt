package com.netspeed.app

import java.io.File
import org.junit.Assert.*
import org.junit.Test

class MeterVisibilityTest {
    private val overlay = listOf(
        File("src/main/java/com/netspeed/app/SpeedOverlay.kt"),
        File("app/src/main/java/com/netspeed/app/SpeedOverlay.kt"),
    ).first { it.isFile }.readText()

    @Test fun opacityRespectsVerifiedPlatformLimitAndNeverHidesForFullscreen() {
        assertEquals(1f, MeterVisibility.windowAlpha(30, null)!!, 0f)
        assertEquals(.8f, MeterVisibility.windowAlpha(31, .8f)!!, 0f)
        assertEquals(.4f, MeterVisibility.windowAlpha(37, .4f)!!, 0f)
        assertEquals(.8f, MeterVisibility.windowAlpha(37, 1f)!!, 0f)
        for (invalid in listOf(null, Float.NaN, Float.POSITIVE_INFINITY, -1f, 0f, 1.1f)) {
            assertNull(MeterVisibility.windowAlpha(31, invalid))
        }
        assertTrue(overlay.contains("maximumObscuringOpacityForTouch"))
        assertTrue(overlay.contains("alpha = opacity"))
        assertTrue(overlay.contains("FLAG_NOT_TOUCHABLE"))
        assertTrue(overlay.contains("FLAG_NOT_FOCUSABLE"))
        assertFalse(overlay.contains("statusBarVisible"))
        assertFalse(overlay.contains("View.INVISIBLE"))
        assertFalse(overlay.contains("View.GONE"))
    }

    @Test fun meterAtBothEdgesStaysInsideScreenAndInsets() {
        assertEquals(MeterVisibility.Placement(820, 0),
            MeterVisibility.placement(1000, 2000, 130, 40, 0, 0, 50, 60))
        assertEquals(MeterVisibility.Placement(60, 10),
            MeterVisibility.placement(1000, 2000, 130, 40, 1000, 10, 50, 60))
        assertEquals(MeterVisibility.Placement(500, 1960),
            MeterVisibility.placement(1000, 2000, 130, 40, 500, 10000, 0, 0))
    }

    @Test fun extremeGeometryRetainsCheckedBoundsWithoutNative() {
        assertEquals(MeterVisibility.Placement(0,0),MeterVisibility.placement(0,1,1,1,0,0,0,0))
        assertEquals(MeterVisibility.Placement(0,0),MeterVisibility.placement(1,-1,1,1,0,0,0,0))
        assertEquals(MeterVisibility.Placement(0,Int.MAX_VALUE-1),
            MeterVisibility.placement(Int.MAX_VALUE,Int.MAX_VALUE,1,1,1000,Int.MAX_VALUE,0,0))
        assertEquals(MeterVisibility.Placement(0,0),
            MeterVisibility.placement(1,1,Int.MIN_VALUE,Int.MIN_VALUE,Int.MIN_VALUE,Int.MIN_VALUE,Int.MAX_VALUE,Int.MAX_VALUE))
    }

    @Test fun centerNotchMovesOnlyOverlappingMeterBelowCutout() {
        assertEquals(MeterVisibility.Placement(440, 60),
            MeterVisibility.placement(1000, 2000, 130, 40, 560, 0, 0, 0, 450, 550, 60))
        assertEquals(MeterVisibility.Placement(200, 0),
            MeterVisibility.placement(1000, 2000, 130, 40, 800, 0, 0, 0, 450, 550, 60))
        assertEquals(MeterVisibility.Placement(0, 0),
            MeterVisibility.placement(0, 0, 0, 0, 500, 0, 0, 0))
        for (width in listOf(320, 1080, 2400)) for (position in 0..1000 step 10) {
            val p = MeterVisibility.placement(width, 800, 500, 50, position, -50, 20, 30)
            assertTrue(p.xFromRight in 30..(width - 20))
            assertTrue(p.y in 0..750)
        }
    }
}
