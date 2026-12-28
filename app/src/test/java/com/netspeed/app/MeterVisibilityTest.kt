package com.netspeed.app

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MeterVisibilityTest {
    private val overlay = listOf(
        File("src/main/java/com/netspeed/app/SpeedOverlay.kt"),
        File("app/src/main/java/com/netspeed/app/SpeedOverlay.kt"),
    ).first { it.isFile }.readText()

    @Test fun meterFollowsTheStatusBarAndShowsWhenUnknown() {
        assertTrue(MeterVisibility.statusBarVisible(true))
        assertFalse(MeterVisibility.statusBarVisible(false))
        assertTrue(MeterVisibility.statusBarVisible(null))
        assertEquals(1f, MeterVisibility.windowAlpha(true), 0f)
        assertEquals(0f, MeterVisibility.windowAlpha(false), 0f)
    }

    /** An invisible window loses its surface and is never told that the status bar came back. */
    @Test fun fullScreenNeverTakesTheWindowsSurfaceAway() {
        assertFalse(overlay.contains("View.INVISIBLE"))
        assertFalse(overlay.contains("View.GONE"))
        assertFalse(overlay.contains(".visibility ="))
        assertTrue(overlay.contains("params?.alpha = MeterVisibility.windowAlpha(visible)"))
    }

    @Test fun screenOnSettingsAndOpeningTheAppReadTheStatusBarAgain() {
        assertTrue(overlay.substringAfter("Intent.ACTION_SCREEN_ON ->").substringBefore("handler.post(tick)")
            .contains("readStatusBar()"))
        assertTrue(overlay.substringAfter("fun applySettings()").substringBefore("applyStyle()")
            .contains("readStatusBar()"))
        assertTrue(overlay.substringAfter("if (view != null) {").substringBefore("return true")
            .contains("readStatusBar()"))
    }
}
