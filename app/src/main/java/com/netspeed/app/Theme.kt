package com.netspeed.app

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import dev.n2k02.theme.N2K02Theme
import dev.n2k02.theme.N2K02DashboardTheme

internal data class SpeedGraphColors(val download: Color, val upload: Color)
internal val LocalSpeedGraphColors = staticCompositionLocalOf<SpeedGraphColors?> { null }

/** Shared Material 3 Expressive design system used by all N2K02 apps. */
@Composable
fun NetSpeedTheme(content: @Composable () -> Unit) {
    N2K02Theme {
        // Chart lines encode the two actual data series; keep the old
        // dashboard download color and platform tertiary in dark mode, and
        // retain the original dynamic light colors. Chrome stays neutral.
        val original = MaterialTheme.colorScheme
        val light = original.surface.luminance() > 0.5f
        val graph = SpeedGraphColors(if (light) original.primary else Color(0xFF86B5FF), original.tertiary)
        N2K02DashboardTheme {
            CompositionLocalProvider(LocalSpeedGraphColors provides graph, content = content)
        }
    }
}
