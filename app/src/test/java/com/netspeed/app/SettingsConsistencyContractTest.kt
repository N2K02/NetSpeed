package com.netspeed.app

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/** Guard the mRadio-aligned Settings layout. Home and app functionality stay independent. */
class SettingsConsistencyContractTest {
    @Test fun settingsUsesConsistentRowsAndUpdatePlacement() {
        val relative = "app/src/main/java/com/netspeed/app/MainActivity.kt"
        val source = listOf(File(relative), File("../$relative"))
            .firstOrNull { it.isFile }?.readText() ?: error("Missing $relative")
        val menu = source.substringAfter("} else if (showingSettings) {", "")
        assertTrue("Settings menu section must exist", menu.isNotBlank())
        assertTrue(menu.contains("""N2K02SettingsGroup(title = "Network")"""))
        assertTrue(menu.contains("""N2K02SettingsGroup(title = "App information")"""))
        assertTrue(menu.contains("N2K02SettingsDivider()"))
        assertTrue("Settings must have mRadio-style section heading", menu.contains("App information"))
        assertTrue("Settings should have aligned shared rows", menu.contains("title = \"About & updates\""))
        assertTrue("Updates must remain available", menu.contains("title = \"About & updates\""))
        // A single-item Settings page intentionally needs no diagnostic divider.
    }
    @Test fun groupedSettingsRetainExistingActions() {
        val relative = "app/src/main/java/com/netspeed/app/MainActivity.kt"
        val source = listOf(File(relative), File("../$relative")).first { it.isFile }.readText()
        assertTrue(source.contains("N2K02SettingsToggleRow(title = \"Start on boot\""))
        assertTrue(source.contains("Prefs.setStartOnBoot(this@MainActivity, it)"))
        assertTrue(source.contains("N2K02SettingsToggleRow(title = \"Save battery automatically\""))
        assertTrue(source.contains("onCheckedChange = ::changeAutomaticRefresh"))
        assertTrue(source.contains("MeterTileService.requestAdd(this@MainActivity)"))
        assertTrue(source.contains("useSingleDashboardColumn(maxWidth.value, LocalDensity.current.fontScale)"))
        assertTrue(source.contains("onClick = { onPick(value) }"))
    }
}
