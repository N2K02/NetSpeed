package com.netspeed.app

import android.app.Application

class NetSpeedApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        LiveUpdater.init(this)
    }
}
