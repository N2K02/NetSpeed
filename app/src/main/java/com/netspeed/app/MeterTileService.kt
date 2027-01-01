package com.netspeed.app

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.app.StatusBarManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.widget.Toast

/** What a tap on the tile does. */
internal enum class MeterTileAction {
    TURN_ON, TURN_OFF, OPEN_APP;

    companion object {
        fun forTap(running: Boolean, allowed: Boolean) = when {
            running -> TURN_OFF
            allowed -> TURN_ON
            else -> OPEN_APP // Home asks for the missing permission.
        }
    }
}

/** Quick Settings tile that turns the status bar meter on or off without opening NetSpeed. */
class MeterTileService : TileService() {
    private val handler = Handler(Looper.getMainLooper())
    private val renderAgain = Runnable { render() }

    override fun onStartListening() {
        super.onStartListening()
        render()
    }

    override fun onStopListening() {
        handler.removeCallbacks(renderAgain)
        super.onStopListening()
    }

    override fun onClick() {
        super.onClick()
        when (MeterTileAction.forTap(SpeedOverlay.isRunning, Settings.canDrawOverlays(this))) {
            // The same steps as Quit, so the recovery job and an app update leave it off too.
            MeterTileAction.TURN_OFF -> {
                Prefs.setEnabled(this, false)
                SpeedService.stop(this)
            }
            MeterTileAction.TURN_ON -> {
                if (!Prefs.setEnabled(this, true)) {
                    android.widget.Toast.makeText(this, MeterUpdateAdmission.WAIT_MESSAGE, android.widget.Toast.LENGTH_SHORT).show()
                    return
                }
                if (SpeedService.start(this)) PowerRecovery.schedule(this) else openApp()
            }
            MeterTileAction.OPEN_APP -> openApp()
        }
        render()
        // Android can still refuse the background service a moment later; show what is true then.
        handler.removeCallbacks(renderAgain)
        handler.postDelayed(renderAgain, 1_000L)
    }

    private fun render() {
        val tile = qsTile ?: return
        val on = SpeedOverlay.isRunning
        tile.state = if (on) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.label = LABEL
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) tile.subtitle = when {
            on -> "On"
            Settings.canDrawOverlays(this) -> "Off"
            else -> "Tap to set up"
        }
        tile.updateTile()
    }

    @SuppressLint("StartActivityAndCollapseDeprecated")
    private fun openApp() {
        val intent = Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= 34) {
            startActivityAndCollapse(PendingIntent.getActivity(this, 0, intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }

    companion object {
        const val LABEL = "Speed meter"

        /** Android's own "Add tile" question, so the tile needn't be dragged in by hand. */
        fun requestAdd(context: Context) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
            context.getSystemService(StatusBarManager::class.java).requestAddTileService(
                ComponentName(context, MeterTileService::class.java), LABEL,
                Icon.createWithResource(context, R.drawable.ic_stat_app), context.mainExecutor,
            ) { result ->
                if (result == StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED) {
                    Toast.makeText(context, "The tile is already in Quick Settings", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }
}
