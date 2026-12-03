package com.grandma.omni

import android.app.Application
import com.grandma.omni.calls.CallsFeature

class OmniApp : Application() {
    override fun onCreate() {
        super.onCreate()
        CallsFeature.init(this)
    }
}
