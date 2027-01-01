package com.netspeed.app

import java.io.File
import org.junit.Assert.*
import org.junit.Test

class MeterUpdateAdmissionTest {
    private fun source(name: String) = listOf(File("app/src/main/java/com/netspeed/app/$name"),
        File("src/main/java/com/netspeed/app/$name")).first { it.isFile }.readText()

    @Test fun manualUpdaterHasNoAutomaticInstallAdmission() {
        val updater = source("LiveUpdater.kt")
        assertFalse(updater.contains("configureAutoInstall"))
        assertFalse(updater.contains("autoInstallRunning"))
        assertTrue(updater.contains("UpdateInstallGuard"))
        assertTrue(updater.contains("onHostResume(activity, installGuard)"))
        for (name in listOf("Prefs.kt", "SpeedService.kt", "MainActivity.kt", "MeterTileService.kt", "NetSpeedApplication.kt")) {
            assertFalse(name, source(name).contains("MeterUpdateAdmission"))
        }
    }

    @Test fun foregroundServiceStillRequiresEnabledStateAndStopsOverlay() {
        val service = source("SpeedService.kt")
        assertTrue(service.contains("if (!Prefs.enabled(ctx)) return false"))
        assertTrue(service.contains("if (!Prefs.enabled(this))"))
        val start = service.substringAfter("override fun onStartCommand")
        assertTrue(start.indexOf("promoteToForeground()") in 0 until start.indexOf("if (!Prefs.enabled(this))"))
        val destroy = service.substringAfter("override fun onDestroy")
        assertTrue(destroy.indexOf("SpeedOverlay.stop()") in 0 until destroy.indexOf("super.onDestroy()"))
    }
}
