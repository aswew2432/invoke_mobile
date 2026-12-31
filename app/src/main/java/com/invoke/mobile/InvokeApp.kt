package com.invoke.mobile

import android.app.Application
import com.invoke.mobile.notifications.Notifier

class InvokeApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Notifier.ensureChannels(this)
    }
}
