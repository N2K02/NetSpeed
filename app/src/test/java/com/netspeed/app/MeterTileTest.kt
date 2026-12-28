package com.netspeed.app

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MeterTileTest {
    private fun source(path: String) = listOf(File(path), File("../$path")).first { it.isFile }.readText()

    @Test fun aTapSwitchesTheMeter() {
        assertEquals(MeterTileAction.TURN_OFF, MeterTileAction.forTap(running = true, allowed = true))
        assertEquals(MeterTileAction.TURN_ON, MeterTileAction.forTap(running = false, allowed = true))
    }

    @Test fun withoutThePermissionTheAppOpens() {
        assertEquals(MeterTileAction.OPEN_APP, MeterTileAction.forTap(running = false, allowed = false))
    }

    @Test fun offMeansOffLikeQuit() {
        val off = source("app/src/main/java/com/netspeed/app/MeterTileService.kt")
            .substringAfter("MeterTileAction.TURN_OFF -> {").substringBefore("}")
        assertTrue(off.contains("Prefs.setEnabled(this, false)"))
        assertTrue(off.contains("SpeedService.stop(this)"))
    }

    @Test fun onlyAndroidMayBindTheTile() {
        val tile = source("app/src/main/AndroidManifest.xml").substringAfter(".MeterTileService").substringBefore("</service>")
        assertTrue(tile.contains("android.permission.BIND_QUICK_SETTINGS_TILE"))
        assertTrue(tile.contains("android.service.quicksettings.action.QS_TILE"))
    }
}
