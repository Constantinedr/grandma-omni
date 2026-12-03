package com.grandma.omni.landline

import com.grandma.omni.calls.PhoneNumbers
import org.json.JSONArray
import org.json.JSONException
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException

/** The three call lists the router keeps (100 entries each). */
enum class LandlineCallKind(val routerName: String) {
    MISSED("missedcalls"),
    TAKEN("takencalls"),
    DIALED("dialedcalls");

    val isIncoming: Boolean get() = this != DIALED
}

/** One entry of the router's call log, as the router gives it. */
data class LandlineCall(
    val kind: LandlineCallKind,
    /** "2026.12.03" */
    val date: String,
    /** "20:06:10". For a missed call this is about when it stopped ringing. */
    val time: String,
    /** As the router shows it; not a number (or empty) for hidden callers. */
    val number: String,
    val durationSeconds: Int?,
) {
    /** Digits-only form from [PhoneNumbers.normalize], or null for a hidden caller. */
    val normalized: String? get() = PhoneNumbers.normalize(number)

    /** Identifies the call across checks. */
    val key: String get() = listOf(kind.name, date, time, number).joinToString("|")

    /** "2026.12.03 20:06:10" sorts chronologically. */
    val sortKey: String get() = "$date $time"

    fun timeMillis(zone: ZoneId): Long? =
        RouterCallLog.parseTime(date, time)?.atZone(zone)?.toInstant()?.toEpochMilli()
}

/** Reads the call log JSON of the Cosmote Speedport Plus (`/data/PhoneCalls.json`). */
object RouterCallLog {

    private val TIME_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy.MM.dd HH:mm:ss")

    /**
     * The router answers with a flat list of `{"varid": ..., "varvalue": ...}` items. Each call is
     * an item with varid `addmissedcalls` / `addtakencalls` / `adddialedcalls` whose varvalue is a
     * list of fields such as `missedcalls_date`, `missedcalls_time`, `missedcalls_who`.
     *
     * Returns the calls newest first, or null if [json] is not such a list (e.g. a login page).
     */
    fun parse(json: String): List<LandlineCall>? {
        val root = try {
            JSONArray(json.trim())
        } catch (e: JSONException) {
            return null
        }
        val calls = ArrayList<LandlineCall>()
        for (i in 0 until root.length()) {
            val item = root.optJSONObject(i) ?: continue
            val listName = item.optString("varid").removePrefix("add")
            val kind = LandlineCallKind.entries.firstOrNull { it.routerName == listName } ?: continue
            val fields = item.optJSONArray("varvalue") ?: continue
            val values = HashMap<String, String>()
            for (j in 0 until fields.length()) {
                val field = fields.optJSONObject(j) ?: continue
                values[field.optString("varid")] = field.optString("varvalue")
            }
            val prefix = kind.routerName + "_"
            val date = values[prefix + "date"].orEmpty().trim()
            val time = values[prefix + "time"].orEmpty().trim()
            if (date.isEmpty() || time.isEmpty()) continue
            calls.add(
                LandlineCall(
                    kind = kind,
                    date = date,
                    time = time,
                    number = values[prefix + "who"].orEmpty().trim(),
                    durationSeconds = values[prefix + "duration"]?.trim()?.toIntOrNull(),
                )
            )
        }
        return calls.sortedByDescending { it.sortKey }
    }

    fun parseTime(date: String, time: String): LocalDateTime? = try {
        LocalDateTime.parse("$date $time", TIME_FORMAT)
    } catch (e: DateTimeParseException) {
        null
    }
}

/** Which calls deserve a warning. Pure logic, unit tested. */
internal object LandlineLogic {

    /** New calls older than this (e.g. from before the phone came home) get no warning. */
    const val MAX_ALERT_AGE_MS = 2L * 60 * 60 * 1000

    /** Router and phone clocks may differ a little. */
    private const val CLOCK_SKEW_MS = 10L * 60 * 1000

    /**
     * Incoming calls in [current] that were not in the previous check ([previousKeys] are their
     * [LandlineCall.key]s). [previousKeys] = null means this is the first check: every call counts
     * as new, and [isRecent] keeps old ones from raising warnings.
     */
    fun newIncoming(current: List<LandlineCall>, previousKeys: Set<String>?): List<LandlineCall> =
        current.filter { it.kind.isIncoming && (previousKeys == null || it.key !in previousKeys) }

    fun isRecent(call: LandlineCall, nowMillis: Long, zone: ZoneId): Boolean {
        val time = call.timeMillis(zone) ?: return false
        return nowMillis - time in -CLOCK_SKEW_MS..MAX_ALERT_AGE_MS
    }
}
