package com.callassist.g85

import android.app.Application
import com.callassist.g85.service.NotificationHelper

class CallAssistApp : Application() {
    override fun onCreate() {
        super.onCreate()
        NotificationHelper.createChannels(this)
    }
}
