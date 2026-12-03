package com.grandma.omni.calls

import android.content.Context
import android.content.SharedPreferences

/** SharedPreferences file shared by the call-protection feature. */
internal object CallsPrefs {
    const val NAME = "calls"

    fun get(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(NAME, Context.MODE_PRIVATE)
}
