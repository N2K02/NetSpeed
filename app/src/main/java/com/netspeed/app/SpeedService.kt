package com.netspeed.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.IntentFilter
import android.os.PowerManager
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder

/** Foreground host for the enabled speed overlay; sticky restarts re-check the saved setting. */
class SpeedService : Service() {
    private var powerReceiverRegistered = false
    private var serviceTicket: AutoCloseable? = null

    override fun onCreate() {
        super.onCreate()
        serviceTicket = MeterUpdateAdmission.shared.begin("foreground-service")
    }
    private val powerReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            // Charge connected or battery saver disabled: restore a missing/stalled overlay.
            if (PowerRecovery.shouldRestore(this@SpeedService)) {
                val accepted = PowerRecovery.restore(this@SpeedService)
                AppLog.add("RECOVERY", if (accepted) "RESTORE_REQUESTED" else "RESTORE_REJECTED")
            }
        }
    }

    private fun watchPowerState() {
        if (powerReceiverRegistered) return
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_POWER_CONNECTED)
            addAction(Intent.ACTION_BATTERY_OKAY)
            addAction(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED)
        }
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(powerReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        else @Suppress("UnspecifiedRegisterReceiverFlag") registerReceiver(powerReceiver, filter)
        powerReceiverRegistered = true
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        AppLog.init(applicationContext)
        // onCreate reserves actual service lifetime before consuming a pending start.
        intent?.getLongExtra(EXTRA_START_ADMISSION, -1L)?.let(MeterUpdateAdmission.shared::finishStart)
        // Android stops the whole app when a service started for the foreground ends before it
        // was promoted, so promote first and check the setting afterwards.
        try {
            promoteToForeground()
        } catch (error: Exception) {
            AppLog.add("SERVICE", "FOREGROUND_START_FAILED")
            SpeedOverlay.stop()
            stopSelf()
            return START_NOT_STICKY
        }
        if (serviceTicket == null || !Prefs.enabled(this)) {
            AppLog.add("SERVICE", "METER_START_REJECTED")
            SpeedOverlay.stop()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        if (!SpeedOverlay.start(this)) {
            AppLog.add("SERVICE", "METER_START_REJECTED")
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        PowerRecovery.schedule(this)
        runCatching { watchPowerState() }.onFailure { AppLog.add("SERVICE", "POWER_RECEIVER_FAILED") }
        AppLog.add("SERVICE", "METER_RUNNING")
        return START_STICKY
    }

    override fun onDestroy() {
        if (powerReceiverRegistered) runCatching { unregisterReceiver(powerReceiver) }
        powerReceiverRegistered = false
        stopForeground(STOP_FOREGROUND_REMOVE)
        // A stopped foreground host must not leave an orphan polling overlay.
        // START_STICKY recreates and reattaches it when Android restarts us.
        SpeedOverlay.stop()
        serviceTicket?.close()
        serviceTicket = null
        super.onDestroy()
    }

    private fun promoteToForeground() {
        val manager = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(NotificationChannel(CHANNEL_ID, "NetSpeed", NotificationManager.IMPORTANCE_LOW))
        }
        val pending = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
        val notification = builder.setSmallIcon(com.netspeed.app.R.drawable.ic_stat_app)
            .setContentTitle("NetSpeed is active")
            .setContentText("Showing live network speed")
            .setContentIntent(pending)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    companion object {
        private const val CHANNEL_ID = "netspeed_service"
        private const val NOTIFICATION_ID = 4101
        private const val EXTRA_START_ADMISSION = "meter_start_admission"

        fun start(context: Context): Boolean {
            val ctx = context.applicationContext
            val admission = MeterUpdateAdmission.shared.beginStart() ?: return false
            AppLog.init(ctx)
            if (!SpeedOverlay.start(ctx)) {
                AppLog.add("SERVICE", "OVERLAY_PERMISSION_OR_START_FAILED")
                MeterUpdateAdmission.shared.finishStart(admission)
                return false
            }
            val started = runCatching { ctx.startForegroundService(Intent(ctx, SpeedService::class.java).putExtra(EXTRA_START_ADMISSION, admission)) }
                .onFailure { AppLog.add("SERVICE", "FOREGROUND_START_REJECTED") }.isSuccess
            if (!started) {
                SpeedOverlay.stop()
                MeterUpdateAdmission.shared.finishStart(admission)
            }
            return started
        }

        fun stop(context: Context) {
            val ctx = context.applicationContext
            AppLog.add("SERVICE", "METER_STOP_REQUESTED")
            PowerRecovery.cancel(ctx)
            SpeedOverlay.stop()
            runCatching { ctx.stopService(Intent(ctx, SpeedService::class.java)) }
                .onSuccess { stopped -> if (stopped) MeterUpdateAdmission.shared.stoppedRequests() }
                .onFailure { AppLog.add("SERVICE", "METER_STOP_FAILED") }
        }
    }
}
