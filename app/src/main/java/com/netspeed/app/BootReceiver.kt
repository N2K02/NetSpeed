package com.netspeed.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Brings the meter back after a reboot or an app update. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED -> {
                if (Prefs.startOnBoot(context)) {
                    Prefs.setEnabled(context, true)
                    start(context)
                } else {
                    // The recovery job survives a reboot; it must not start the meter either.
                    Prefs.setEnabled(context, false)
                    PowerRecovery.cancel(context)
                }
            }
            // An update keeps the meter as it was: running stays running, Quit stays Quit.
            Intent.ACTION_MY_PACKAGE_REPLACED -> if (Prefs.enabled(context)) start(context)
        }
    }

    private fun start(context: Context) {
        PowerRecovery.schedule(context)
        SpeedService.start(context)
    }
}
