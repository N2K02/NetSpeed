package com.netspeed.app

import java.io.File
import org.junit.Assert.*
import org.junit.Test

class DashboardLayoutTest {
    private fun source(name: String): String {
        val path = "com/netspeed/app/$name"
        return listOf(File("src/main/java", path), File("app/src/main/java", path))
            .first { it.isFile }.readText()
    }

    @Test fun actualDashboardPreservesProductionStateAndNavigation() {
        val main = source("MainActivity.kt")
        val theme = source("Theme.kt")
        assertTrue(theme.contains("N2K02Theme {"))
        assertTrue(theme.contains("N2K02DashboardTheme {"))
        assertTrue(theme.contains("LocalSpeedGraphColors provides graph"))
        assertTrue(source("SpeedGraph.kt").contains("graph?.download"))
        assertTrue(source("SpeedGraph.kt").contains("graph?.upload"))
        assertTrue(main.contains("N2K02DashboardPanel("))
        assertTrue(main.contains("""SpeedRateTile("Download", down"""))
        assertTrue(main.contains("""SpeedRateTile("Upload", up"""))
        assertTrue(main.contains("SpeedGraph(readings, peakText)"))
        assertTrue(main.contains("DataText.total(use != null, use?.total)"))
    }

    @Test fun darkSurfacesDoNotFillWithWarningOrMetricAccentColors() {
        val main = source("MainActivity.kt")
        assertTrue(main.contains("if (unusual && light) scheme.errorContainer else scheme.surfaceContainerLow"))
        assertTrue(main.contains("if (error && light) scheme.errorContainer else scheme.surfaceContainer"))
        assertTrue(main.contains("Unusual background traffic"))
        assertTrue(main.contains("Permission required"))
        assertTrue(main.contains("else theme.onSurface"))
        val theme = source("Theme.kt")
        assertTrue(theme.contains("if (light) original.primary else Color(0xFF86B5FF), original.tertiary"))
        val night = listOf(File("src/main/res/values-night/themes.xml"), File("app/src/main/res/values-night/themes.xml")).first { it.isFile }.readText()
        assertTrue(night.contains("android:windowBackground\">@color/n2k02_window_background"))
    }

    @Test fun compactWidthsAndLargeFontsStackWithoutTruncation() {
        assertTrue(useSingleDashboardColumn(279f, 1f))
        assertFalse(useSingleDashboardColumn(280f, 1f))
        assertFalse(useSingleDashboardColumn(600f, 1.29f))
        assertTrue(useSingleDashboardColumn(600f, 1.3f))
        assertTrue(useSingleDashboardColumn(600f, 2f))
    }
}
