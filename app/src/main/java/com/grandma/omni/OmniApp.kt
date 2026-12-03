package com.grandma.omni

import android.app.Application
import com.grandma.omni.calls.CallsFeature
import com.grandma.omni.update.AppUpdater

class OmniApp : Application() {
    override fun onCreate() {
        super.onCreate()
        CallsFeature.init(this)
        // Runs in the background: removes an update APK that has already been installed.
        AppUpdater.cleanUpOldDownload(this)
    }
}
