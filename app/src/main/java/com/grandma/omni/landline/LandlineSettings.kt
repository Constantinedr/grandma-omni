package com.grandma.omni.landline

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** Result of the last router check, shown on the screen and in the service notification. */
enum class LandlineStatusCode {
    OK,
    NO_PASSWORD,
    NOT_ON_WIFI,
    /** On Wi-Fi, but 192.168.1.1 is not a Speedport (e.g. away from home) or does not answer like one. */
    NOT_SPEEDPORT,
    WRONG_PASSWORD,
    /** Too many wrong passwords: the router refuses logins for a while. */
    LOCKED,
    NETWORK_ERROR,
    BAD_RESPONSE,
}

data class LandlineStatus(val code: LandlineStatusCode, val timeMillis: Long, val detail: String? = null)

/** SharedPreferences of the landline feature (file "landline"). */
internal object LandlineSettings {

    private const val NAME = "landline"
    private const val KEY_ENABLED = "enabled"
    private const val KEY_PASSWORD = "router_password"
    private const val KEY_SEEN = "seen_keys"
    private const val KEY_CALLS = "recent_calls"
    private const val KEY_STATUS_CODE = "status_code"
    private const val KEY_STATUS_TIME = "status_time"
    private const val KEY_STATUS_DETAIL = "status_detail"

    /** How many incoming calls the screen keeps. */
    const val CACHE_SIZE = 40

    private fun prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(NAME, Context.MODE_PRIVATE)

    fun isEnabled(context: Context): Boolean = prefs(context).getBoolean(KEY_ENABLED, false)

    fun setEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_ENABLED, enabled).apply()
    }

    fun password(context: Context): String? =
        prefs(context).getString(KEY_PASSWORD, null)?.takeIf { it.isNotEmpty() }

    fun setPassword(context: Context, password: String) {
        prefs(context).edit().putString(KEY_PASSWORD, password).apply()
    }

    /** Keys of the calls seen in the last successful check, or null before the first one. */
    fun seenKeys(context: Context): Set<String>? {
        val text = prefs(context).getString(KEY_SEEN, null) ?: return null
        return text.split('\n').filter { it.isNotEmpty() }.toSet()
    }

    fun setSeenKeys(context: Context, keys: Set<String>) {
        prefs(context).edit().putString(KEY_SEEN, keys.joinToString("\n")).apply()
    }

    /** Recent incoming calls from the last successful check, newest first. */
    fun cachedCalls(context: Context): List<LandlineCall> {
        val text = prefs(context).getString(KEY_CALLS, null) ?: return emptyList()
        return try {
            val array = JSONArray(text)
            (0 until array.length()).mapNotNull { i ->
                val o = array.optJSONObject(i) ?: return@mapNotNull null
                val kind = LandlineCallKind.entries.firstOrNull { it.name == o.optString("k") } ?: return@mapNotNull null
                LandlineCall(
                    kind = kind,
                    date = o.optString("d"),
                    time = o.optString("t"),
                    number = o.optString("n"),
                    durationSeconds = o.optInt("s", -1).takeIf { it >= 0 },
                )
            }
        } catch (e: JSONException) {
            emptyList()
        }
    }

    fun setCachedCalls(context: Context, calls: List<LandlineCall>) {
        val array = JSONArray()
        for (call in calls) {
            array.put(
                JSONObject()
                    .put("k", call.kind.name)
                    .put("d", call.date)
                    .put("t", call.time)
                    .put("n", call.number)
                    .put("s", call.durationSeconds ?: -1)
            )
        }
        prefs(context).edit().putString(KEY_CALLS, array.toString()).apply()
    }

    fun status(context: Context): LandlineStatus? {
        val p = prefs(context)
        val name = p.getString(KEY_STATUS_CODE, null) ?: return null
        val code = LandlineStatusCode.entries.firstOrNull { it.name == name } ?: return null
        return LandlineStatus(code, p.getLong(KEY_STATUS_TIME, 0L), p.getString(KEY_STATUS_DETAIL, null))
    }

    fun setStatus(context: Context, status: LandlineStatus) {
        prefs(context).edit()
            .putString(KEY_STATUS_CODE, status.code.name)
            .putLong(KEY_STATUS_TIME, status.timeMillis)
            .putString(KEY_STATUS_DETAIL, status.detail)
            .apply()
    }

    /** Forget the call history and status (after the password changes, a new router, ...). */
    fun clearHistory(context: Context) {
        prefs(context).edit()
            .remove(KEY_SEEN)
            .remove(KEY_CALLS)
            .remove(KEY_STATUS_CODE)
            .remove(KEY_STATUS_TIME)
            .remove(KEY_STATUS_DETAIL)
            .apply()
    }
}
