package com.netspeed.app

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Settings as SettingsIcon
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.ToggleOn
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Surface
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.RadioButton
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import dev.n2k02.theme.*
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import dev.n2k02.updater.hasPendingUpdate
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.runtime.SideEffect
import androidx.core.view.WindowInsetsControllerCompat
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** Settings screen (Material 3 Expressive, Compose). The meter itself runs on its own. */
class MainActivity : ComponentActivity() {

    // Compose state
    private var down by mutableStateOf(SpeedOverlay.lastDown)
    private var up by mutableStateOf(SpeedOverlay.lastUp)
    private var allowed by mutableStateOf(false)
    private var batteryOk by mutableStateOf(true)
    private var hPos by mutableFloatStateOf(Prefs.H_DEFAULT.toFloat())
    private var vPos by mutableFloatStateOf(0f)
    private var interval by mutableIntStateOf(1)
    private var textSize by mutableIntStateOf(11)
    private var whiteText by mutableStateOf(true)
    private var showingUpdates by mutableStateOf(false)
    private var showingSettings by mutableStateOf(false)
    private var showingNetworkRefresh by mutableStateOf(false)
    private var showingOverlayPosition by mutableStateOf(false)
    private var showingStartup by mutableStateOf(false)
    private var showingAppearance by mutableStateOf(false)
    private var byteUnits by mutableStateOf(false)
    private var automaticRefresh by mutableStateOf(true)
    private var readings by mutableStateOf(GraphSnapshot.EMPTY)
    private var totalBytes by mutableStateOf<Long?>(null)
    private var screenOff by mutableStateOf<ScreenOffPeriod?>(null)
    private var startOnBoot by mutableStateOf(true)
    private var inFront by mutableStateOf(false)
    private var dataAllowed by mutableStateOf(false)
    private var dataUse by mutableStateOf<DataUseSummary?>(null)

    private var foregroundTicket: AutoCloseable? = null
    private var admitted by mutableStateOf(false)
    private var initialEnablePending = true

    private fun enterForeground() {
        if (foregroundTicket == null) foregroundTicket = MeterUpdateAdmission.shared.begin("foreground")
        admitted = foregroundTicket != null
        if (admitted && initialEnablePending) {
            admitted = Prefs.setEnabled(this, true)
            if (admitted) {
                initialEnablePending = false
                loadPrefs()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        // Opening normally still enables the meter. A final reserved install
        // explicitly defers opening rather than racing process replacement.
        enterForeground()
        savedInstanceState?.let(::restorePage)
        setContent {
            NetSpeedTheme {
                val background = MaterialTheme.colorScheme.background
                SideEffect {
                    val argb = background.toArgb()
                    window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(argb))
                    window.decorView.setBackgroundColor(argb)
                    @Suppress("DEPRECATION")
                    window.navigationBarColor = argb
                    if (Build.VERSION.SDK_INT >= 29) window.isNavigationBarContrastEnforced = false
                    WindowInsetsControllerCompat(window, window.decorView).apply {
                        isAppearanceLightStatusBars = background.luminance() > .5f
                        isAppearanceLightNavigationBars = background.luminance() > .5f
                    }
                }
                if (admitted) SettingsScreen() else Text(MeterUpdateAdmission.WAIT_MESSAGE, Modifier.padding(24.dp))
            }
        }
    }

    /** Rotation and theme changes keep the open page. */
    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBooleanArray(PAGE_KEY, booleanArrayOf(
            showingSettings, showingUpdates, showingNetworkRefresh, showingOverlayPosition, showingStartup, showingAppearance,
        ))
    }

    private fun restorePage(state: Bundle) {
        val page = state.getBooleanArray(PAGE_KEY)?.takeIf { it.size == 6 } ?: return
        showingSettings = page[0]
        showingUpdates = page[1]
        showingNetworkRefresh = page[2]
        showingOverlayPosition = page[3]
        showingStartup = page[4]
        showingAppearance = page[5]
    }

    override fun onStart() { super.onStart(); enterForeground() }
    override fun onStop() {
        super.onStop()
        foregroundTicket?.close()
        foregroundTicket = null
    }
    override fun onDestroy() {
        foregroundTicket?.close()
        foregroundTicket = null
        super.onDestroy()
    }

    override fun onResume() {
        super.onResume()
        if (!admitted) return
        LiveUpdater.onResume(this)
        // Coming back from the permission screen: start automatically if allowed.
        if (Prefs.enabled(this) && Settings.canDrawOverlays(this)) {
            PowerRecovery.schedule(this)
            SpeedService.start(this)
        }
        SpeedOverlay.listener = { d, u -> if (homeVisible()) { down = d; up = u } }
        SpeedOverlay.onReading = { if (homeVisible()) readings = SpeedOverlay.history.graphSnapshot() }
        refresh()
        inFront = true
    }

    override fun onPause() {
        SpeedOverlay.listener = null
        SpeedOverlay.onReading = null
        inFront = false
        super.onPause()
    }

    private fun loadPrefs() {
        hPos = Prefs.position(this).toFloat().coerceIn(H_MIN, 1000f)
        vPos = Prefs.verticalDp(this).toFloat()
        interval = Prefs.intervalSec(this)
        textSize = Prefs.textSize(this)
        whiteText = Prefs.whiteText(this)
        startOnBoot = Prefs.startOnBoot(this)
        byteUnits = Prefs.byteUnits(this)
        automaticRefresh = Prefs.automaticRefresh(this)
    }

    private fun homeVisible() = !showingSettings && !showingUpdates && !showingNetworkRefresh &&
        !showingOverlayPosition && !showingStartup && !showingAppearance

    private fun refreshVisibleMeter() {
        down = SpeedOverlay.lastDown
        up = SpeedOverlay.lastUp
        readings = SpeedOverlay.history.graphSnapshot()
    }

    private fun refresh() {
        allowed = Settings.canDrawOverlays(this)
        if (homeVisible()) refreshVisibleMeter()
        totalBytes = SpeedMeter(this).totalBytes()
        // Back the next day: show nothing until the new day's totals are read.
        if (dataUse?.isFor(java.time.ZonedDateTime.now()) == false) dataUse = null
        screenOff = Prefs.lastScreenOff(this)
        dataAllowed = DataUsage(this).allowed()
        batteryOk = getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)
    }

    private fun quitNetSpeed() {
        Prefs.setEnabled(this, false)
        SpeedService.stop(this)
        finishAndRemoveTask()
    }

    private fun openOverlayPermission() = startActivity(
        Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))
    )

    private fun openBatterySetting() {
        runCatching {
            startActivity(
                Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName"))
            )
        }
    }

    private fun openUsageAccess() {
        runCatching { startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS, Uri.parse("package:$packageName"))) }
            .recoverCatching { startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) }
    }

    private fun openDataUsage() {
        runCatching { startActivity(Intent(Settings.ACTION_DATA_USAGE_SETTINGS)) }
            .recoverCatching { startActivity(Intent(Settings.ACTION_WIRELESS_SETTINGS)) }
    }

    @OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
    @Composable
    private fun SettingsScreen() {
        val updateStatus by LiveUpdater.controller.status.collectAsState()
        LaunchedEffect(homeVisible(), inFront) {
            if (homeVisible() && inFront) refreshVisibleMeter()
        }
        BackHandler(enabled = showingUpdates) { showingUpdates = false; showingSettings = true }
        BackHandler(enabled = showingStartup) { showingStartup = false; showingSettings = true }
        BackHandler(enabled = showingAppearance) { showingAppearance = false; showingSettings = true }
        BackHandler(enabled = showingNetworkRefresh) { showingNetworkRefresh = false; showingSettings = true }
        BackHandler(enabled = showingOverlayPosition) { showingOverlayPosition = false; showingSettings = true }
        BackHandler(enabled = showingSettings && !showingUpdates && !showingNetworkRefresh && !showingOverlayPosition && !showingStartup && !showingAppearance) { showingSettings = false }
        Scaffold(
            topBar = {
                TopAppBar(
                    title = {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Icon(
                                when {
                                    showingUpdates -> Icons.Rounded.SystemUpdate
                                    showingNetworkRefresh -> Icons.Rounded.Refresh
                                    showingOverlayPosition -> Icons.Rounded.Tune
                                    showingStartup -> Icons.Rounded.RestartAlt
                                    showingAppearance -> Icons.Rounded.Palette
                                    showingSettings -> Icons.Rounded.SettingsIcon
                                    else -> Icons.Rounded.Home
                                },
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(24.dp),
                            )
                            Text(when {
                                showingUpdates -> "About & updates"
                                showingNetworkRefresh -> "Network refresh"
                                showingOverlayPosition -> "Overlay position"
                                showingStartup -> "Startup"
                                showingAppearance -> "Appearance"
                                showingSettings -> "Settings"
                                else -> "Home"
                            })
                        }
                    },
                    actions = {
                        dev.n2k02.updater.N2K02AppIcon(Modifier.size(28.dp))
                        Text("NetSpeed", modifier = Modifier.padding(start = 8.dp, end = 12.dp),
                            style = MaterialTheme.typography.titleMedium)
                    },
                    navigationIcon = {},
                )
            },
            bottomBar = {
                Surface(
                    color = MaterialTheme.colorScheme.surface,
                    tonalElevation = if (MaterialTheme.colorScheme.surface.luminance() > 0.5f) 4.dp else 0.dp,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(Modifier.navigationBarsPadding()) {
                        androidx.compose.material3.HorizontalDivider(
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f),
                        )
                        NavigationBar(
                            modifier = Modifier.fillMaxWidth(),
                            containerColor = MaterialTheme.colorScheme.surface,
                            tonalElevation = 0.dp,
                        ) {
                            NavigationBarItem(
                                selected = !showingUpdates && !showingSettings && !showingNetworkRefresh && !showingOverlayPosition && !showingStartup && !showingAppearance,
                                onClick = { showingUpdates = false; showingNetworkRefresh = false; showingOverlayPosition = false; showingStartup = false; showingAppearance = false; showingSettings = false },
                                icon = { Icon(Icons.Rounded.Home, contentDescription = "Home") },
                                label = { Text("Home") },
                                alwaysShowLabel = true,
                            )
                            NavigationBarItem(
                                selected = showingSettings || showingUpdates || showingNetworkRefresh || showingOverlayPosition || showingStartup || showingAppearance,
                                onClick = { showingUpdates = false; showingNetworkRefresh = false; showingOverlayPosition = false; showingStartup = false; showingAppearance = false; showingSettings = true },
                                icon = { dev.n2k02.updater.N2K02UpdateBadgedIcon(updateStatus) { Icon(Icons.Rounded.SettingsIcon, contentDescription = "Settings") } },
                                label = { Text("Settings") },
                                alwaysShowLabel = true,
                            )
                            NavigationBarItem(
                                selected = false,
                                onClick = ::quitNetSpeed,
                                icon = { Icon(Icons.Rounded.PowerSettingsNew, contentDescription = "Quit") },
                                label = { Text("Quit") },
                                alwaysShowLabel = true,
                            )
                        }
                    }
                }
            },
        ) { padding ->
            if (showingUpdates) {
                UpdatesPage(modifier = Modifier.padding(padding))
            } else if (showingStartup) {
                LazyColumn(
                    contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = padding.calculateTopPadding() + 8.dp, bottom = padding.calculateBottomPadding() + 24.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    item {
                        N2K02SettingsGroup(title = "Automatic startup") {
                            N2K02SettingsToggleRow(title = "Start on boot", icon = Icons.Rounded.RestartAlt,
                                subtitle = "Automatically restart the network meter after your phone restarts",
                                checked = startOnBoot, onCheckedChange = { startOnBoot = it; Prefs.setStartOnBoot(this@MainActivity, it) })
                        }
                    }
                    if (!batteryOk) item {
                        ActionCard(
                            title = "Keep running in the background",
                            text = "Your phone may stop the meter to save battery. Let NetSpeed run without battery limits so it stays on.",
                            onClick = ::openBatterySetting,
                        )
                    }
                }
            } else if (showingAppearance) {
                LazyColumn(
                    contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = padding.calculateTopPadding() + 8.dp, bottom = padding.calculateBottomPadding() + 24.dp),
                ) {
                    item { LookCard() }
                }
            } else if (showingNetworkRefresh) {
                LazyColumn(
                    contentPadding = PaddingValues(
                        start = 12.dp, end = 12.dp,
                        top = padding.calculateTopPadding() + 8.dp,
                        bottom = padding.calculateBottomPadding() + 24.dp,
                    ),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    item { NetworkRefreshCard() }
                }
            } else if (showingOverlayPosition) {
                LazyColumn(
                    contentPadding = PaddingValues(
                        start = 12.dp, end = 12.dp,
                        top = padding.calculateTopPadding() + 8.dp,
                        bottom = padding.calculateBottomPadding() + 24.dp,
                    ),
                ) {
                    item { PositionCard() }
                }
            } else if (showingSettings) {
                LazyColumn(
                    contentPadding = PaddingValues(start = 12.dp, end = 12.dp,
                        top = padding.calculateTopPadding() + 8.dp, bottom = padding.calculateBottomPadding() + 24.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    item {
                        N2K02SettingsGroup(title = "Network") {
                            N2K02SettingsRow(title = "Network refresh", icon = Icons.Rounded.Refresh,
                                subtitle = "Update download and upload every $interval sec",
                                trailing = { Text("${interval}s", color = MaterialTheme.colorScheme.primary) },
                                onClick = { showingNetworkRefresh = true; showingStartup = false; showingSettings = false })
                            N2K02SettingsDivider()
                            N2K02SettingsRow(title = "Overlay position", icon = Icons.Rounded.Tune,
                                subtitle = "Adjust the horizontal and vertical position of the speed meter",
                                onClick = { showingOverlayPosition = true; showingNetworkRefresh = false; showingStartup = false; showingSettings = false })
                            N2K02SettingsDivider()
                            N2K02SettingsRow(title = "Appearance", icon = Icons.Rounded.Palette,
                                subtitle = "Text size, text colour and speed units",
                                onClick = { showingAppearance = true; showingSettings = false })
                            N2K02SettingsDivider()
                            N2K02SettingsRow(title = "Startup", icon = Icons.Rounded.RestartAlt,
                                subtitle = if (startOnBoot) "Starts automatically after reboot" else "Manual start after reboot",
                                onClick = { showingStartup = true; showingSettings = false })
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                N2K02SettingsDivider()
                                N2K02SettingsRow(title = "Quick Settings tile", icon = Icons.Rounded.ToggleOn,
                                    subtitle = "Add a tile that turns the meter on or off",
                                    onClick = { MeterTileService.requestAdd(this@MainActivity) })
                            }
                        }
                    }
                    item {
                        N2K02SettingsGroup(title = "App information") {
                            N2K02SettingsRow(title = "About & updates", icon = Icons.Rounded.SystemUpdate,
                                subtitle = if (updateStatus.hasPendingUpdate()) "A new update is available" else "Version and update checks",
                                trailing = { dev.n2k02.updater.N2K02UpdateBadge(updateStatus) },
                                onClick = { showingUpdates = true })
                        }
                    }
                }
            } else {
                LazyColumn(
                    contentPadding = PaddingValues(
                        start = 16.dp, end = 16.dp,
                        top = padding.calculateTopPadding() + 8.dp,
                        bottom = padding.calculateBottomPadding() + 24.dp,
                    ),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    item { SpeedCard() }
                    // First-run permission must remain accessible without a Settings shortcut.
                    item {
                        AnimatedVisibility(visible = !allowed) {
                            ActionCard(
                                text = "Allow NetSpeed to display over other apps so it can show the speed in the status bar.",
                                onClick = ::openOverlayPermission,
                                error = true,
                            )
                        }
                    }
                    item { DataUseCard() }
                    if (totalBytes != null || screenOff != null) item { DataCard() }
                }
            }
        }
    }

    @Composable
    private fun SettingCard(
        containerColor: Color = MaterialTheme.colorScheme.surfaceContainerLow,
        content: @Composable () -> Unit,
    ) {
        if (containerColor == MaterialTheme.colorScheme.surfaceContainerLow) {
            N2K02DashboardPanel(Modifier.fillMaxWidth()) { Column { content() } }
        } else Card(
            colors = CardDefaults.cardColors(containerColor = containerColor),
            shape = RoundedCornerShape(24.dp),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(Modifier.padding(16.dp)) { content() }
        }
    }

    @Composable
    private fun SpeedCard() = SettingCard {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            if (useSingleDashboardColumn(maxWidth.value, LocalDensity.current.fontScale)) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SpeedRateTile("Download", down, Icons.Default.ArrowDownward, N2K02DashboardTone.INFO, Modifier.fillMaxWidth())
                    SpeedRateTile("Upload", up, Icons.Default.ArrowUpward, N2K02DashboardTone.GOOD, Modifier.fillMaxWidth())
                }
            } else Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SpeedRateTile("Download", down, Icons.Default.ArrowDownward, N2K02DashboardTone.INFO, Modifier.weight(1f))
                SpeedRateTile("Upload", up, Icons.Default.ArrowUpward, N2K02DashboardTone.GOOD, Modifier.weight(1f))
            }
        }
        if (readings.size > 1) {
            val peakText = SpeedMeter.format(readings.peak, byteUnits)
            LaunchedEffect(readings.usedRust) {
                AppLog.add("METER", "GRAPH_ENGINE " + if (readings.usedRust) "rust" else "fallback")
            }
            Spacer(Modifier.height(16.dp))
            SpeedGraph(readings, peakText)
            Spacer(Modifier.height(6.dp))
            LabelWithValue("Recent peak", peakText)
        }
    }

    @Composable
    private fun SpeedRateTile(label: String, value: String,
                              icon: androidx.compose.ui.graphics.vector.ImageVector,
                              tone: N2K02DashboardTone, modifier: Modifier) {
        val theme = MaterialTheme.colorScheme
        Surface(
            modifier = modifier,
            color = theme.surfaceContainerHigh,
            shape = RoundedCornerShape(14.dp),
            border = BorderStroke(1.dp, theme.outlineVariant),
        ) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(icon, null, tint = tone.colorsFor(theme.surfaceContainerHigh).surfaceInk,
                        modifier = Modifier.size(18.dp))
                    Text(label, style = MaterialTheme.typography.labelLarge)
                }
                Text(value, style = MaterialTheme.typography.headlineSmall,
                    color = if (theme.surface.luminance() > 0.5f) tone.colorsFor(theme.surfaceContainerHigh).surfaceInk else theme.onSurface)
            }
        }
    }

    /** Today and this month. Read again while Home is open, never in the background. */
    @Composable
    private fun DataUseCard() {
        if (!dataAllowed) {
            ActionCard(
                title = "Data used today and this month",
                text = "Android keeps these totals. Allow usage access so NetSpeed can show them here. Nothing leaves your phone.",
                onClick = ::openUsageAccess,
            )
            return
        }
        LaunchedEffect(inFront) {
            while (inFront) {
                // Always replaced, also by "unavailable": an old total would pass for the current one.
                val admission = MeterUpdateAdmission.shared.begin("usage-summary") ?: break
                try { dataUse = withContext(Dispatchers.IO) { DataUsage(this@MainActivity).read() } }
                finally { admission.close() }
                delay(DATA_REFRESH_MS)
            }
        }
        SettingCard {
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                if (useSingleDashboardColumn(maxWidth.value, LocalDensity.current.fontScale)) {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        DataPeriod("Used today", dataUse?.today, Modifier.fillMaxWidth())
                        DataPeriod("Used this month", dataUse?.month, Modifier.fillMaxWidth())
                    }
                } else Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    DataPeriod("Used today", dataUse?.today, Modifier.weight(1f))
                    DataPeriod("Used this month", dataUse?.month, Modifier.weight(1f))
                }
            }
            if (inFront && NativeMeter.AVAILABLE) {
                var show by androidx.compose.runtime.remember { mutableStateOf(false) }
                FilledTonalButton(onClick = { show = !show }) {
                    Text(if (show) "Hide usage by UID" else "Show top UIDs today")
                }
                if (show) {
                    var result by androidx.compose.runtime.remember { mutableStateOf<LongArray?>(null) }
                    var loading by androidx.compose.runtime.remember { mutableStateOf(true) }
                    LaunchedEffect(Unit) {
                        val admission = MeterUpdateAdmission.shared.begin("uid-reading") ?: run {
                            loading = false
                            return@LaunchedEffect
                        }
                        try { result = withContext(Dispatchers.IO) { DataUsage(this@MainActivity).topUsage() } }
                        finally { loading = false; admission.close() }
                    }
                    val rows = result
                    when {
                        loading -> Text("Reading usage…")
                        rows == null -> Text("Usage by UID unavailable")
                        rows.isEmpty() -> Text("No UID usage reported")
                        else -> {
                            Text("Snapshot from Android. Apps can share a UID.", style = MaterialTheme.typography.bodySmall)
                            for (i in rows.indices step 3) {
                                Text("UID ${rows[i]} · Wi-Fi ${DataText.bytes(rows[i+1])} · Mobile ${DataText.bytes(rows[i+2])}",
                                    style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                    }
                }
            }
        }
    }

    @Composable
    private fun DataPeriod(label: String, use: DataUse?, modifier: Modifier) = Column(modifier) {
        val quiet = MaterialTheme.colorScheme.onSurfaceVariant
        Text(label, style = MaterialTheme.typography.labelLarge)
        Text(
            DataText.total(use != null, use?.total),
            style = if (use != null && use.total == null) MaterialTheme.typography.titleLarge
                else MaterialTheme.typography.headlineMedium,
            color = MaterialTheme.colorScheme.primary,
        )
        Text("Wi-Fi ${DataText.total(use != null, use?.wifi)}", style = MaterialTheme.typography.bodyMedium, color = quiet)
        Text("Mobile ${DataText.total(use != null, use?.mobile)}", style = MaterialTheme.typography.bodyMedium, color = quiet)
    }

    /** What the counters say, and whether the last screen-off stretch was out of the ordinary. */
    @Composable
    private fun DataCard() {
        val period = screenOff
        val unusual = period?.unusual == true
        val scheme = MaterialTheme.colorScheme
        val light = scheme.surface.luminance() > 0.5f
        SettingCard(containerColor = if (unusual && light) scheme.errorContainer else scheme.surfaceContainerLow) {
            totalBytes?.let { LabelWithValue("Data since your phone started", DataText.bytes(it)) }
            if (period != null) {
                Spacer(Modifier.height(8.dp))
                LabelWithValue(
                    "Last time the screen was off",
                    "${DataText.bytes(period.bytes)} in ${DataText.duration(period.durationMs)}",
                )
            }
            if (unusual) {
                Spacer(Modifier.height(8.dp))
                if (!light) N2K02DashboardStatusChip("Unusual background traffic", N2K02DashboardTone.WARN)
                Text(
                    "That is far more than usual. An app may be busy in the background, which also uses battery.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (light) scheme.onErrorContainer else scheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(12.dp))
                FilledTonalButton(onClick = ::openDataUsage) { Text("See which apps") }
            }
        }
    }

    @OptIn(ExperimentalMaterial3ExpressiveApi::class)
    @Composable
    private fun ActionCard(text: String, onClick: () -> Unit, title: String? = null, error: Boolean = false) {
        val scheme = MaterialTheme.colorScheme
        val light = scheme.surface.luminance() > 0.5f
        SettingCard(containerColor = if (error && light) scheme.errorContainer else scheme.surfaceContainer) {
            if (error && !light) N2K02DashboardStatusChip("Permission required", N2K02DashboardTone.WARN)
            if (title != null) Text(title, style = MaterialTheme.typography.titleMedium)
            Text(
                text,
                style = if (error) MaterialTheme.typography.bodyLarge else MaterialTheme.typography.bodyMedium,
                color = if (error && light) scheme.onErrorContainer else scheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(12.dp))
            Button(onClick = onClick, shapes = ButtonDefaults.shapes()) { Text("Allow") }
        }
    }

    @OptIn(ExperimentalMaterial3ExpressiveApi::class)
    @Composable
    private fun PositionCard() = SettingCard {
        Text("Position", style = MaterialTheme.typography.titleMedium)
        Text(
            "Line the speed up just left of your clock.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(16.dp))
        LabelWithValue("Horizontal", "${(hPos / 10).toInt()}%")
        Slider(
            value = hPos,
            onValueChange = {
                val changed = hPos.toInt() != it.toInt()
                hPos = it
                if (changed) {
                    Prefs.setPosition(this@MainActivity, it.toInt())
                    SpeedOverlay.applyPositionSettings()
                }
            },
            valueRange = H_MIN..1000f,
        )
        LabelWithValue("Vertical", vPos.toInt().let { if (it > 0) "+$it dp" else "$it dp" })
        Slider(
            value = vPos,
            onValueChange = {
                val changed = vPos.toInt() != it.toInt()
                vPos = it
                if (changed) {
                    Prefs.setVerticalDp(this@MainActivity, it.toInt())
                    SpeedOverlay.applyPositionSettings()
                }
            },
            valueRange = Prefs.V_MIN.toFloat()..Prefs.V_MAX.toFloat(),
        )
        Spacer(Modifier.height(8.dp))
        FilledTonalButton(
            onClick = {
                Prefs.resetPosition(this@MainActivity)
                SpeedOverlay.applyPositionSettings()
                hPos = Prefs.position(this@MainActivity).toFloat()
                vPos = Prefs.verticalDp(this@MainActivity).toFloat()
            },
            shapes = ButtonDefaults.shapes(),
        ) { Text("Reset position") }
    }

    @Composable
    private fun LabelWithValue(label: String, value: String) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            if (useSingleDashboardColumn(maxWidth.value, LocalDensity.current.fontScale)) {
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(label, style = MaterialTheme.typography.labelLarge)
                    Text(value, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                }
            } else Row {
                Text(label, style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
                Text(value, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            }
        }
    }

    @Composable
    private fun NetworkRefreshCard() = Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SettingCard {
        Text("Sampling interval", style = MaterialTheme.typography.titleMedium)
        Text(
            "Choose how often download and upload speeds are sampled and shown in the status bar.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(16.dp))
        LabelWithValue("Refresh interval", "$interval sec")
        Slider(
            value = interval.toFloat(),
            onValueChange = { value ->
                val next = value.toInt().coerceIn(1, 10)
                if (interval != next) {
                    interval = next
                    Prefs.setIntervalSec(this@MainActivity, interval)
                }
            },
            onValueChangeFinished = { SpeedOverlay.applyRefreshSettings() },
            valueRange = 1f..10f,
            steps = 8,
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("1 sec", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text("10 sec", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        }
        N2K02SettingsGroup(title = "Automatic refresh") {
            N2K02SettingsToggleRow(title = "Save battery automatically", icon = Icons.Rounded.Refresh,
                subtitle = "Checks less often while the network is quiet or Battery Saver is on, and returns to your interval as soon as data flows.",
                checked = automaticRefresh, onCheckedChange = ::changeAutomaticRefresh)
        }
    }

    private fun changeAutomaticRefresh(enabled: Boolean) {
        automaticRefresh = enabled
        Prefs.setAutomaticRefresh(this, enabled)
        SpeedOverlay.applyRefreshSettings()
    }

    @Composable
    private fun LookCard() = SettingCard {
        Text("Text size", style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(8.dp))
        Choice(listOf(10 to "Small", 11 to "Medium", 13 to "Large"), textSize) {
            textSize = it; Prefs.setTextSize(this@MainActivity, it); SpeedOverlay.applySettings()
        }
        Spacer(Modifier.height(20.dp))
        Text("Text colour", style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(8.dp))
        Choice(listOf(1 to "White", 0 to "Black"), if (whiteText) 1 else 0) {
            whiteText = it == 1; Prefs.setWhiteText(this@MainActivity, it == 1); SpeedOverlay.applySettings()
        }
        Spacer(Modifier.height(20.dp))
        Text("Speed units", style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(8.dp))
        Choice(listOf(0 to "Bits (Mb)", 1 to "Bytes (MB)"), if (byteUnits) 1 else 0) {
            byteUnits = it == 1; Prefs.setByteUnits(this@MainActivity, it == 1); SpeedOverlay.applySettings()
        }
    }

    @Composable
    private fun Choice(options: List<Pair<Int, String>>, current: Int, onPick: (Int) -> Unit) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            if (useSingleDashboardColumn(maxWidth.value, LocalDensity.current.fontScale)) {
                Column {
                    options.forEach { (value, label) ->
                        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
                            .selectable(selected = value == current, role = Role.RadioButton, onClick = { onPick(value) }),
                            verticalAlignment = Alignment.CenterVertically) {
                            Text(label, Modifier.weight(1f))
                            RadioButton(selected = value == current, onClick = null)
                        }
                    }
                }
            } else SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                options.forEachIndexed { i, (value, label) ->
                    SegmentedButton(selected = value == current, onClick = { onPick(value) },
                        shape = SegmentedButtonDefaults.itemShape(index = i, count = options.size),
                        modifier = Modifier.heightIn(min = 48.dp), label = { Text(label) })
                }
            }
        }
    }

    private companion object {
        const val H_MIN = 0f
        const val PAGE_KEY = "page"
        const val DATA_REFRESH_MS = 30_000L
    }
}
