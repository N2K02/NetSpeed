package com.netspeed.app

import android.app.Application

class NetSpeedApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        MeterUpdateAdmission.init(this)
        LiveUpdater.init(this)
    }
}
