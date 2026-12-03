package com.grandma.omni.calls

import android.content.Context
import android.util.Log

/** Called from `OmniApp.onCreate()`. Cheap: reads two prefs and (un)schedules the daily update. */
object CallsFeature {

    fun init(context: Context) {
        try {
            // Internet lists are ON by default, so on first launch this schedules the daily work.
            BlocklistSync.applySchedule(context.applicationContext)
            // Resumes the white-pages.gr number checks if some are waiting (no-op if already queued).
            BlocklistSync.kickNumberChecks(context.applicationContext)
        } catch (t: Throwable) {
            Log.w("OmniCalls", "Could not schedule block list updates", t)
        }
    }
}
