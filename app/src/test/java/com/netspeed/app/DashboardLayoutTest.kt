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
        assertTrue(source("Theme.kt").contains("N2K02Theme { N2K02DashboardTheme(content = content) }"))
        assertTrue(main.contains("N2K02DashboardPanel("))
        assertTrue(main.contains("""SpeedRateTile("Download", down"""))
        assertTrue(main.contains("""SpeedRateTile("Upload", up"""))
        assertTrue(main.contains("SpeedGraph(readings, peakText)"))
        assertTrue(main.contains("DataText.total(use != null, use?.total)"))
    }

    @Test fun compactWidthsAndLargeFontsStackWithoutTruncation() {
        assertTrue(useSingleDashboardColumn(279f, 1f))
        assertFalse(useSingleDashboardColumn(280f, 1f))
        assertFalse(useSingleDashboardColumn(600f, 1.29f))
        assertTrue(useSingleDashboardColumn(600f, 1.3f))
        assertTrue(useSingleDashboardColumn(600f, 2f))
    }
}
