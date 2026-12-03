package com.grandma.omni.calls.web

import com.grandma.omni.calls.PhoneNumbers
import java.io.File
import java.io.IOException
import java.io.InterruptedIOException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException
import java.time.Instant
import java.time.ZoneId
import javax.net.ssl.SSLException
import kotlin.random.Random

/**
 * The two Greek phone-review websites the call blocker reads.
 *
 * Policy (agreed with the requester): once a day the app reads exactly two list pages, the
 * white-pages.gr homepage and page 1 of poiosmekalese.gr's recent reviews ([pageUrl]); it never
 * follows their links or paginates. In addition, numbers from the white-pages.gr search lists
 * are checked one by one on their own white-pages.gr page ([WebSources.verifyBatch]): at most
 * [WebSources.MAX_LOOKUPS_PER_DAY] a day, 8–15 s apart, each number at most once a month.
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
 * setting. The other lists (popular or recent searches on white-pages.gr) only name numbers:
 * each of them is checked on its own white-pages.gr page and blocked only if that page shows
 * enough bad reviews ([WebSources.verifyBatch]).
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

/** Why a [WebSources.verifyBatch] stopped. */
enum class VerifyStop {
    /** Nothing (more) to check right now. */
    QUEUE_EMPTY,
    /** The batch made its maximum number of lookups (or used its time); more may be waiting. */
    BATCH_LIMIT,
    /** [WebSources.MAX_LOOKUPS_PER_DAY] lookups were made today. */
    DAILY_CAP,
    /** Checks are paused (an earlier refusal by the site); see [VerifyBatchResult.pausedUntil]. */
    PAUSED,
    /** The site refused or throttled a lookup just now (403/429/503/CAPTCHA): paused for 7 days. */
    BLOCKED,
    /** Three network failures in a row. */
    FAILURES,
    /** Three number pages in a row could not be read: the page layout probably changed. */
    MARKUP_CHANGED,
    /** The calling thread was interrupted (worker stopped). Nothing is lost. */
    INTERRUPTED,
    /** No search list is enabled. */
    DISABLED,
}

/**
 * Result of one [WebSources.verifyBatch].
 * [lookups]: number pages requested. [checked]: numbers whose result was stored.
 * [failed]: lookups that failed (the numbers stay in the queue). [pending]: numbers still
 * waiting for a check. [pausedUntil]: set while checks are paused.
 */
data class VerifyBatchResult(
    val lookups: Int,
    val checked: Int,
    val failed: Int,
    val pending: Int,
    val stop: VerifyStop,
    val pausedUntil: Long?,
) {
    /** True if another batch should be scheduled (after a pause of some minutes). */
    val shouldContinue: Boolean get() = stop == VerifyStop.BATCH_LIMIT && pending > 0
}

/**
 * Summary of the number checks for the UI.
 * [checked]: numbers whose page was checked; [bad]: of those, the ones with bad reviews under
 * the current settings; [pending]: numbers waiting for a check; [lookupsToday]: pages read today;
 * [pausedUntil] / [pauseReason] (short Greek text): set while checks are paused.
 */
data class VerificationStatus(
    val checked: Int,
    val bad: Int,
    val pending: Int,
    val lookupsToday: Int,
    val pausedUntil: Long?,
    val pauseReason: String?,
)

/** Waits between two lookups; injectable so tests do not wait. */
internal fun interface Sleeper {
    /** Throws [InterruptedException] if the thread is interrupted. */
    fun sleep(millis: Long)
}

object WebSources {
    const val STORE_FILE = "web_numbers.tsv"

    /** Politeness limits for the number-page checks. */
    const val MAX_LOOKUPS_PER_DAY = 80
    const val MAX_LOOKUPS_PER_BATCH = 20
    const val PAUSE_MILLIS = 7L * 24 * 60 * 60 * 1000
    internal const val MIN_GAP_MILLIS = 8_000L
    internal const val MAX_GAP_MILLIS = 15_000L
    /** A batch starts no new lookup after this long (WorkManager stops workers after 10 minutes). */
    internal const val BATCH_TIME_BUDGET_MILLIS = 7L * 60 * 1000
    internal const val MAX_CONSECUTIVE_FAILURES = 3
    internal const val NUMBER_PAGE_PREFIX = "https://www.white-pages.gr/arithmos/"
    private val NUMBER_PAGE_PATH = Regex("^/arithmos/\\+?[0-9]{3,20}/?$")

    internal const val ERROR_NO_CONNECTION = "Δεν υπάρχει σύνδεση"
    internal const val ERROR_TIMEOUT = "Η σελίδα δεν απάντησε εγκαίρως"
    internal const val ERROR_MARKUP_CHANGED = "Η σελίδα άλλαξε μορφή"
    internal const val ERROR_TOO_LARGE = "Η σελίδα είναι πολύ μεγάλη"
    internal const val ERROR_MOVED = "Η σελίδα μεταφέρθηκε"
    internal const val ERROR_SSL = "Πρόβλημα ασφαλούς σύνδεσης"
    internal const val ERROR_NETWORK = "Σφάλμα δικτύου"
    internal const val ERROR_SAVE = "Σφάλμα αποθήκευσης"
    internal const val ERROR_UNEXPECTED = "Απρόσμενο σφάλμα"

    internal const val PAUSE_CAPTCHA = "το white-pages.gr ζήτησε έλεγχο CAPTCHA"
    internal const val PAUSE_FORBIDDEN = "το white-pages.gr αρνήθηκε την πρόσβαση (HTTP 403)"
    internal const val PAUSE_TOO_MANY = "το white-pages.gr ζήτησε λιγότερα αιτήματα (HTTP 429)"
    internal const val PAUSE_UNAVAILABLE = "το white-pages.gr δεν εξυπηρετεί προσωρινά (HTTP 503)"

    /** Serializes read-modify-write of the store file (homepage sync and number checks may overlap). */
    private val lock = Any()

    // ---- homepage / list pages -------------------------------------------------------------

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
        val parsed = try {
            parse(site, html)
        } catch (t: Throwable) {
            return SiteResult(false, 0, ERROR_MARKUP_CHANGED)
        }
        // Nothing at all in any enabled list: the page layout probably changed. Keep the old data.
        if (parsed.none { it.section in sections }) return SiteResult(false, 0, ERROR_MARKUP_CHANGED)
        // Good / neutral recent ratings are always kept: they protect numbers from being blocked.
        val toMerge = parsed.filter { it.section in sections || isGoodOrNeutralRating(it) }
        val recorded = store.merge(toMerge, nowMillis)
        return SiteResult(true, recorded, null)
    }

    private fun isGoodOrNeutralRating(e: WebEntry): Boolean =
        e.section == WebSection.WP_RECENT_RATINGS_BAD && (e.kind == RatingKind.GOOD || e.kind == RatingKind.NEUTRAL)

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

    // ---- number-page checks ------------------------------------------------------------------

    /**
     * Checks up to [maxLookups] numbers from the enabled white-pages.gr search lists on their own
     * page, https://www.white-pages.gr/arithmos/N, and stores the result after every lookup (a
     * stopped worker loses nothing). Waits a random 8–15 s before each request, makes at most
     * [MAX_LOOKUPS_PER_DAY] requests per calendar day, and stops after three failures in a row.
     * If the site refuses or throttles (HTTP 403/429/503, a CAPTCHA page or a redirect to
     * /captcha/), it stops at once and pauses all checks for 7 days.
     *
     * Blocking (several minutes); call from a Worker thread. Never throws; an interrupted thread
     * ends the batch with [VerifyStop.INTERRUPTED].
     */
    fun verifyBatch(
        filesDir: File,
        enabled: Set<WebSection>,
        minBadReviews: Int,
        maxLookups: Int = MAX_LOOKUPS_PER_BATCH,
    ): VerifyBatchResult = verifyBatchWith(
        filesDir, enabled, minBadReviews, maxLookups,
        fetcher = HttpFetcher(allowRedirect = { isNumberPageUrl(it) }),
        sleeper = { Thread.sleep(it) },
        clock = System::currentTimeMillis,
    )

    /** A white-pages.gr number page; anything else (/captcha/, /complaint/, /vRest/, ...) is never fetched. */
    internal fun isNumberPageUrl(url: URL): Boolean =
        url.protocol == "https" && url.host.lowercase().removePrefix("www.") == "white-pages.gr" &&
            url.query == null && NUMBER_PAGE_PATH.matches(url.path)

    private sealed class Lookup {
        class Checked(val info: NumberPageInfo) : Lookup()
        object Gone : Lookup()
        class Blocked(val reason: String) : Lookup()
        object Failed : Lookup()
        object Unreadable : Lookup()
        object Interrupted : Lookup()
    }

    internal fun verifyBatchWith(
        filesDir: File,
        enabled: Set<WebSection>,
        minBadReviews: Int,
        maxLookups: Int,
        fetcher: PageFetcher,
        sleeper: Sleeper,
        clock: () -> Long,
        zone: ZoneId = ZoneId.systemDefault(),
        random: Random = Random.Default,
        timeBudgetMillis: Long = BATCH_TIME_BUDGET_MILLIS,
    ): VerifyBatchResult {
        val file = File(filesDir, STORE_FILE)
        val rules = BlockRules(enabled, minBadReviews)
        var lookups = 0
        var checked = 0
        var failed = 0
        var failuresInRow = 0
        var unreadableInRow = 0
        var pausedUntil: Long? = null
        val attempted = HashSet<String>()
        val started = clock()

        fun result(stop: VerifyStop): VerifyBatchResult {
            val pending = try {
                synchronized(lock) { WebNumberStore.load(file).checkQueue(rules, clock(), ignoreBackoff = true).size }
            } catch (t: Throwable) {
                0
            }
            return VerifyBatchResult(lookups, checked, failed, pending, stop, pausedUntil)
        }

        try {
            if (rules.candidates.isEmpty()) return result(VerifyStop.DISABLED)
            while (true) {
                if (lookups >= maxLookups.coerceAtLeast(0)) return result(VerifyStop.BATCH_LIMIT)
                if (lookups > 0 && clock() - started >= timeBudgetMillis) return result(VerifyStop.BATCH_LIMIT)
                if (Thread.currentThread().isInterrupted) return result(VerifyStop.INTERRUPTED)

                // Pick the next number and count the lookup before making it (persisted).
                var stopNow: VerifyStop? = null
                var pick: Pair<String, String>? = null
                synchronized(lock) {
                    val store = WebNumberStore.load(file)
                    val now = clock()
                    val day = epochDay(now, zone)
                    when {
                        store.pauseUntil > now -> {
                            pausedUntil = store.pauseUntil
                            stopNow = VerifyStop.PAUSED
                        }
                        store.lookupsOn(day) >= MAX_LOOKUPS_PER_DAY -> stopNow = VerifyStop.DAILY_CAP
                        else -> {
                            val next = store.checkQueue(rules, now).firstOrNull { it.number !in attempted }
                            if (next == null) {
                                stopNow = VerifyStop.QUEUE_EMPTY
                            } else {
                                store.countLookup(day)
                                filesDir.mkdirs()
                                store.save(file)
                                pick = next.number to next.pageToken
                            }
                        }
                    }
                }
                stopNow?.let { return result(it) }
                val (number, token) = pick ?: return result(VerifyStop.QUEUE_EMPTY)
                attempted.add(number)

                try {
                    sleeper.sleep(random.nextLong(MIN_GAP_MILLIS, MAX_GAP_MILLIS + 1))
                } catch (e: InterruptedException) {
                    Thread.currentThread().interrupt()
                    return result(VerifyStop.INTERRUPTED)
                }

                lookups++
                val outcome = lookup(fetcher, NUMBER_PAGE_PREFIX + token)
                if (outcome is Lookup.Interrupted) {
                    Thread.currentThread().interrupt()
                    return result(VerifyStop.INTERRUPTED)
                }

                synchronized(lock) {
                    val store = WebNumberStore.load(file)
                    val now = clock()
                    val rec = store.records[number]
                    when (outcome) {
                        is Lookup.Checked -> {
                            val i = outcome.info
                            rec?.verification = Verification(now, CheckStatus.OK, i.bad, i.good, i.neutral, i.total, i.dangerPct)
                            rec?.failedAt = null
                        }
                        Lookup.Gone -> {
                            rec?.verification = Verification(now, CheckStatus.GONE)
                            rec?.failedAt = null
                        }
                        is Lookup.Blocked -> {
                            store.pauseUntil = now + PAUSE_MILLIS
                            store.pauseReason = outcome.reason
                            pausedUntil = store.pauseUntil
                        }
                        Lookup.Failed, Lookup.Unreadable -> rec?.failedAt = now
                        Lookup.Interrupted -> Unit
                    }
                    store.save(file)
                }

                when (outcome) {
                    is Lookup.Checked, Lookup.Gone -> {
                        checked++
                        failuresInRow = 0
                        unreadableInRow = 0
                    }
                    is Lookup.Blocked -> return result(VerifyStop.BLOCKED)
                    Lookup.Failed -> {
                        failed++
                        unreadableInRow = 0
                        if (++failuresInRow >= MAX_CONSECUTIVE_FAILURES) return result(VerifyStop.FAILURES)
                    }
                    Lookup.Unreadable -> {
                        failed++
                        failuresInRow = 0
                        if (++unreadableInRow >= MAX_CONSECUTIVE_FAILURES) return result(VerifyStop.MARKUP_CHANGED)
                    }
                    Lookup.Interrupted -> return result(VerifyStop.INTERRUPTED)
                }
            }
        } catch (t: Throwable) {
            return result(if (Thread.currentThread().isInterrupted) VerifyStop.INTERRUPTED else VerifyStop.FAILURES)
        }
    }

    private fun lookup(fetcher: PageFetcher, url: String): Lookup {
        val html = try {
            fetcher.fetch(url)
        } catch (e: HttpStatusException) {
            return when (e.code) {
                403 -> Lookup.Blocked(PAUSE_FORBIDDEN)
                429 -> Lookup.Blocked(PAUSE_TOO_MANY)
                503 -> Lookup.Blocked(PAUSE_UNAVAILABLE)
                404, 410 -> Lookup.Gone
                else -> Lookup.Failed
            }
        } catch (e: RedirectRefusedException) {
            return if (e.location.contains("/captcha", ignoreCase = true)) Lookup.Blocked(PAUSE_CAPTCHA) else Lookup.Gone
        } catch (e: SocketTimeoutException) {
            return Lookup.Failed
        } catch (e: InterruptedIOException) {
            return Lookup.Interrupted
        } catch (e: InterruptedException) {
            return Lookup.Interrupted
        } catch (e: Exception) {
            return if (Thread.currentThread().isInterrupted) Lookup.Interrupted else Lookup.Failed
        }
        if (WhitePagesNumberParser.isCaptchaPage(html)) return Lookup.Blocked(PAUSE_CAPTCHA)
        val info = try { WhitePagesNumberParser.parse(html) } catch (e: Exception) { null } ?: return Lookup.Unreadable
        return Lookup.Checked(info)
    }

    /** Numbers checked / bad / waiting and the pause state, for the UI. Never throws. */
    fun verificationStatus(
        filesDir: File,
        enabled: Set<WebSection>,
        minBadReviews: Int,
        nowMillis: Long = System.currentTimeMillis(),
    ): VerificationStatus = verificationStatusIn(filesDir, enabled, minBadReviews, nowMillis, ZoneId.systemDefault())

    internal fun verificationStatusIn(
        filesDir: File,
        enabled: Set<WebSection>,
        minBadReviews: Int,
        nowMillis: Long,
        zone: ZoneId,
    ): VerificationStatus = try {
        val store = WebNumberStore.load(File(filesDir, STORE_FILE))
        val rules = BlockRules(enabled, minBadReviews)
        val verified = store.records.values.mapNotNull { it.verification }
        val paused = store.pauseUntil > nowMillis
        VerificationStatus(
            checked = verified.size,
            bad = verified.count { rules.verdict(it) == NumberVerdict.BAD },
            pending = store.checkQueue(rules, nowMillis, ignoreBackoff = true).size,
            lookupsToday = store.lookupsOn(epochDay(nowMillis, zone)),
            pausedUntil = if (paused) store.pauseUntil else null,
            pauseReason = if (paused) store.pauseReason else null,
        )
    } catch (t: Throwable) {
        VerificationStatus(0, 0, 0, 0, null, null)
    }

    internal fun epochDay(millis: Long, zone: ZoneId): Long =
        Instant.ofEpochMilli(millis).atZone(zone).toLocalDate().toEpochDay()

    // ---- queries ---------------------------------------------------------------------------

    /**
     * Normalized numbers that should be blocked under the current settings (rules in
     * [BlockRules]). Cheap enough to call after each sync; callers cache it.
     * [minBadReviews] is clamped to 1..10. Never throws.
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
