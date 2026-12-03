package com.grandma.omni.calls.web

import com.grandma.omni.calls.PhoneNumbers
import java.io.File
import java.io.IOException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

/**
 * The two Greek phone-review websites the call blocker reads.
 *
 * Policy (agreed with the requester): the app reads exactly these two pages, at most once a day.
 * It never opens the page of an individual number, never follows links and never paginates.
 */
enum class WebSite(val displayName: String, val pageUrl: String) {
    WHITE_PAGES("white-pages.gr", "https://www.white-pages.gr/"),
    POIOSMEKALESE("poiosmekalese.gr", "https://poiosmekalese.gr/phone/recent");

    /** Page for a human to check one number in the browser. */
    fun numberPageUrl(normalizedNumber: String): String {
        val digits = normalizedNumber.filter { it in '0'..'9' }
        return when (this) {
            WHITE_PAGES -> "https://www.white-pages.gr/arithmos/$digits"
            // poiosmekalese.gr writes Greek numbers with the country code: /phone/306941234567.
            POIOSMEKALESE ->
                if (digits.length == 10) "https://poiosmekalese.gr/phone/30$digits"
                else "https://poiosmekalese.gr/phone/$digits"
        }
    }
}

/**
 * One list on one of the [WebSite] pages. The user can switch each list on or off.
 *
 * [ratingBased] lists carry bad reviews/ratings and are subject to the "minimum bad reviews"
 * setting. The other lists are plain lists of numbers (popular or recent searches), so every
 * number on them is blocked when the list is enabled, whatever that setting says.
 * All seven lists are enabled by default (requester's decision).
 */
enum class WebSection(val site: WebSite, val ratingBased: Boolean, val defaultEnabled: Boolean, val titleGr: String) {
    PMK_RECENT_BAD(WebSite.POIOSMEKALESE, true, true, "poiosmekalese.gr: αριθμοί με κακές κριτικές"),
    WP_DANGEROUS(WebSite.WHITE_PAGES, true, true, "white-pages.gr: Επικίνδυνοι αριθμοί"),
    WP_NUISANCE(WebSite.WHITE_PAGES, true, true, "white-pages.gr: Ενοχλητικοί αριθμοί"),
    WP_RECENT_RATINGS_BAD(WebSite.WHITE_PAGES, true, true, "white-pages.gr: Πρόσφατες κακές αξιολογήσεις"),
    WP_MOST_SEARCHED(WebSite.WHITE_PAGES, false, true, "white-pages.gr: Οι πιο περιζήτητοι αριθμοί"),
    WP_RECENTLY_ADDED(WebSite.WHITE_PAGES, false, true, "white-pages.gr: Πρόσφατα προστέθηκαν"),
    WP_RECENTLY_SEARCHED(WebSite.WHITE_PAGES, false, true, "white-pages.gr: Πρόσφατα αναζητήθηκαν");

    companion object {
        /** The sections with [defaultEnabled] = true. */
        val DEFAULTS: Set<WebSection> = values().filter { it.defaultEnabled }.toSet()
    }
}

/**
 * Outcome of one site in a [WebSources.sync].
 * [entriesFound]: distinct numbers taken from the site's enabled lists in this sync.
 * [error]: short Greek message for the UI when [ok] is false, otherwise null.
 */
data class SiteResult(val ok: Boolean, val entriesFound: Int, val error: String?)

/**
 * [perSite] has one entry per site that had at least one enabled section (empty if none).
 * [trackedNumbers]: numbers kept in the local store after the sync. [timeMillis]: the sync time.
 */
data class WebSyncResult(val perSite: Map<WebSite, SiteResult>, val trackedNumbers: Int, val timeMillis: Long)

object WebSources {
    const val STORE_FILE = "web_numbers.tsv"

    internal const val ERROR_NO_CONNECTION = "Δεν υπάρχει σύνδεση"
    internal const val ERROR_TIMEOUT = "Η σελίδα δεν απάντησε εγκαίρως"
    internal const val ERROR_MARKUP_CHANGED = "Η σελίδα άλλαξε μορφή"
    internal const val ERROR_TOO_LARGE = "Η σελίδα είναι πολύ μεγάλη"
    internal const val ERROR_MOVED = "Η σελίδα μεταφέρθηκε"
    internal const val ERROR_SSL = "Πρόβλημα ασφαλούς σύνδεσης"
    internal const val ERROR_NETWORK = "Σφάλμα δικτύου"
    internal const val ERROR_SAVE = "Σφάλμα αποθήκευσης"
    internal const val ERROR_UNEXPECTED = "Απρόσμενο σφάλμα"

    /** Serializes read-modify-write of the store file (worker and a manual sync may overlap). */
    private val lock = Any()

    /**
     * Blocking network + disk; call from Dispatchers.IO / a Worker. Fetches only sites that have
     * at least one enabled section (one page per site); does nothing (empty perSite) if none is
     * enabled. Never throws.
     */
    fun sync(filesDir: File, enabled: Set<WebSection>, nowMillis: Long = System.currentTimeMillis()): WebSyncResult =
        syncWith(filesDir, enabled, nowMillis, HttpFetcher())

    /** [sync] with an injectable page fetcher (tests use a fake). */
    internal fun syncWith(filesDir: File, enabled: Set<WebSection>, nowMillis: Long, fetcher: PageFetcher): WebSyncResult {
        val perSite = LinkedHashMap<WebSite, SiteResult>()
        return try {
            synchronized(lock) {
                val file = File(filesDir, STORE_FILE)
                val sites = WebSite.values().filter { site -> enabled.any { it.site == site } }
                if (sites.isEmpty()) {
                    return WebSyncResult(emptyMap(), WebNumberStore.load(file).size, nowMillis)
                }
                val store = WebNumberStore.load(file)
                var changed = false
                for (site in sites) {
                    val sections = enabled.filter { it.site == site }.toSet()
                    val result = syncSite(site, sections, store, nowMillis, fetcher)
                    if (result.ok) changed = true
                    perSite[site] = result
                }
                if (store.prune(nowMillis) > 0) changed = true
                if (changed) {
                    try {
                        filesDir.mkdirs()
                        store.save(file)
                    } catch (e: Exception) {
                        // The new data is lost; report it on the sites that thought they succeeded.
                        for ((site, r) in perSite.entries.toList()) {
                            if (r.ok) perSite[site] = SiteResult(false, r.entriesFound, ERROR_SAVE)
                        }
                    }
                }
                WebSyncResult(LinkedHashMap(perSite), store.size, nowMillis)
            }
        } catch (t: Throwable) {
            WebSyncResult(LinkedHashMap(perSite), 0, nowMillis)
        }
    }

    private fun syncSite(
        site: WebSite,
        sections: Set<WebSection>,
        store: WebNumberStore,
        nowMillis: Long,
        fetcher: PageFetcher,
    ): SiteResult {
        val html = try {
            fetcher.fetch(site.pageUrl)
        } catch (t: Throwable) {
            return SiteResult(false, 0, errorMessage(t))
        }
        val entries = try {
            parse(site, html).filter { it.section in sections }
        } catch (t: Throwable) {
            return SiteResult(false, 0, ERROR_MARKUP_CHANGED)
        }
        // Nothing at all in any enabled list: the page layout probably changed. Keep the old data.
        if (entries.isEmpty()) return SiteResult(false, 0, ERROR_MARKUP_CHANGED)
        val recorded = store.merge(entries, nowMillis)
        return SiteResult(true, recorded, null)
    }

    internal fun parse(site: WebSite, html: String): List<WebEntry> = when (site) {
        WebSite.WHITE_PAGES -> WhitePagesParser.parse(html).values.flatten()
        WebSite.POIOSMEKALESE -> PoiosMeKaleseParser.parse(html)
    }

    internal fun errorMessage(t: Throwable): String = when (t) {
        is HttpStatusException -> "Σφάλμα HTTP ${t.code}"
        is PageTooLargeException -> ERROR_TOO_LARGE
        is RedirectException -> ERROR_MOVED
        is SocketTimeoutException -> ERROR_TIMEOUT
        is UnknownHostException, is SocketException -> ERROR_NO_CONNECTION
        is SSLException -> ERROR_SSL
        is IOException -> ERROR_NETWORK
        else -> ERROR_UNEXPECTED
    }

    /**
     * Normalized numbers that should be blocked under the current settings. Cheap enough to call
     * after each sync; callers cache it. [minBadReviews] is clamped to 1..10. Never throws.
     */
    fun blockedNumbers(
        filesDir: File,
        enabled: Set<WebSection>,
        minBadReviews: Int,
        nowMillis: Long = System.currentTimeMillis(),
    ): Set<String> = try {
        if (enabled.isEmpty()) emptySet()
        else WebNumberStore.load(File(filesDir, STORE_FILE)).blockedNumbers(enabled, minBadReviews, nowMillis)
    } catch (t: Throwable) {
        emptySet()
    }

    /**
     * For the blocked-calls log: which site(s) the number came from, e.g. "poiosmekalese.gr" or
     * "white-pages.gr, poiosmekalese.gr" — null if unknown. Never throws.
     */
    fun describe(filesDir: File, normalizedNumber: String): String? = try {
        val number = PhoneNumbers.normalize(normalizedNumber) ?: normalizedNumber
        WebNumberStore.load(File(filesDir, STORE_FILE)).describe(number)
    } catch (t: Throwable) {
        null
    }
}
