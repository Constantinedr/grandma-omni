package com.grandma.omni.calls

import android.content.Context
import com.grandma.omni.calls.web.WebSection

/** User settings for the automatic internet lists (stored in SharedPreferences "calls"). */
object WebListSettings {

    const val MIN_BAD_REVIEWS_DEFAULT = 2
    const val MIN_BAD_REVIEWS_LOWEST = 1
    const val MIN_BAD_REVIEWS_HIGHEST = 5

    private const val KEY_ENABLED = "web_enabled"
    private const val KEY_SECTIONS = "web_sections"
    private const val KEY_MIN_BAD_REVIEWS = "web_min_bad_reviews"

    val defaultSections: Set<WebSection>
        get() = WebSection.entries.filter { it.defaultEnabled }.toSet()

    /** Master switch, ON by default. */
    fun isEnabled(context: Context): Boolean =
        CallsPrefs.get(context).getBoolean(KEY_ENABLED, true)

    fun setEnabled(context: Context, enabled: Boolean) {
        CallsPrefs.get(context).edit().putBoolean(KEY_ENABLED, enabled).apply()
    }

    /** Sections the user wants; defaults to every section with `defaultEnabled`. */
    fun enabledSections(context: Context): Set<WebSection> {
        val prefs = CallsPrefs.get(context)
        if (!prefs.contains(KEY_SECTIONS)) return defaultSections
        val names = prefs.getStringSet(KEY_SECTIONS, null) ?: return defaultSections
        return WebSection.entries.filter { it.name in names }.toSet()
    }

    fun setSectionEnabled(context: Context, section: WebSection, enabled: Boolean) {
        val updated = enabledSections(context).toMutableSet()
        if (enabled) updated.add(section) else updated.remove(section)
        val names = HashSet<String>()
        for (s in updated) names.add(s.name)
        CallsPrefs.get(context).edit().putStringSet(KEY_SECTIONS, names).apply()
    }

    /** A number needs at least this many bad reviews to be blocked (1..5, default 2). */
    fun minBadReviews(context: Context): Int =
        CallsPrefs.get(context).getInt(KEY_MIN_BAD_REVIEWS, MIN_BAD_REVIEWS_DEFAULT)
            .coerceIn(MIN_BAD_REVIEWS_LOWEST, MIN_BAD_REVIEWS_HIGHEST)

    fun setMinBadReviews(context: Context, value: Int) {
        val clamped = value.coerceIn(MIN_BAD_REVIEWS_LOWEST, MIN_BAD_REVIEWS_HIGHEST)
        CallsPrefs.get(context).edit().putInt(KEY_MIN_BAD_REVIEWS, clamped).apply()
    }
}
