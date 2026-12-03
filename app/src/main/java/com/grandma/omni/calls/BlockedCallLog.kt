package com.grandma.omni.calls

import android.content.Context
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject

/** One call rejected by [BlockerService]. */
data class BlockedCall(
    val rawNumber: String,
    val normalized: String,
    val timeMillis: Long,
    val source: BlockSource,
)

/** Last [MAX_ENTRIES] blocked calls, stored as a JSON array in SharedPreferences "calls". */
object BlockedCallLog {

    const val MAX_ENTRIES = 100
    private const val TAG = "OmniBlockedLog"
    private const val KEY = "blocked_log"
    private val lock = Any()

    fun add(context: Context, call: BlockedCall) {
        synchronized(lock) {
            val prefs = CallsPrefs.get(context)
            val old = readArray(prefs.getString(KEY, null))
            val updated = JSONArray()
            val start = maxOf(0, old.length() - (MAX_ENTRIES - 1))
            for (i in start until old.length()) {
                val entry = old.optJSONObject(i)
                if (entry != null) updated.put(entry)
            }
            val newEntry = JSONObject()
            newEntry.put("r", call.rawNumber)
            newEntry.put("n", call.normalized)
            newEntry.put("t", call.timeMillis)
            newEntry.put("s", call.source.name)
            updated.put(newEntry)
            prefs.edit().putString(KEY, updated.toString()).apply()
        }
    }

    /** Newest first. */
    fun entries(context: Context): List<BlockedCall> {
        return synchronized(lock) {
            val array = readArray(CallsPrefs.get(context).getString(KEY, null))
            val result = ArrayList<BlockedCall>(array.length())
            for (i in array.length() - 1 downTo 0) {
                val entry = array.optJSONObject(i) ?: continue
                val source = BlockSource.entries.firstOrNull { it.name == entry.optString("s") } ?: continue
                result.add(
                    BlockedCall(
                        rawNumber = entry.optString("r", ""),
                        normalized = entry.optString("n", ""),
                        timeMillis = entry.optLong("t", 0L),
                        source = source,
                    )
                )
            }
            result
        }
    }

    fun clear(context: Context) {
        synchronized(lock) {
            CallsPrefs.get(context).edit().remove(KEY).commit()
        }
    }

    private fun readArray(json: String?): JSONArray {
        if (json.isNullOrEmpty()) return JSONArray()
        return try {
            JSONArray(json)
        } catch (e: Exception) {
            Log.w(TAG, "Blocked-call log is corrupted; starting a new one", e)
            JSONArray()
        }
    }
}
