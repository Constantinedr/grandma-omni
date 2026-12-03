package com.grandma.omni.calls.web

import java.io.File
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** How a number's own white-pages.gr page check ended. */
internal enum class CheckStatus(val code: String) {
    /** The page was read; the counts are valid (all zero = no ratings). */
    OK("ok"),
    /** No page for this number (HTTP 404/410 or a redirect away from number pages). */
    GONE("gone"),
}

/** Result of reading a number's white-pages.gr page. */
internal data class Verification(
    val checkedAt: Long,
    val status: CheckStatus,
    val bad: Int = 0,
    val good: Int = 0,
    val neutral: Int = 0,
    val total: Int? = null,
    val dangerPct: Int? = null,
)

/** Verdict of a checked number under a given "minimum bad reviews" setting. */
internal enum class NumberVerdict { BAD, GOOD, MIXED, UNRATED }

/** Everything remembered about one number. Mutable; owned by one [WebNumberStore]. */
internal class NumberRecord(
    val number: String,
    var firstSeen: Long,
    var lastSeen: Long,
    /** Section -> last time the number was seen in it. */
    val sections: MutableMap<WebSection, Long> = LinkedHashMap(),
    /** white-pages.gr BAD review id (digits) -> sections it was seen in. At most [WebNumberStore.MAX_EVIDENCE_IDS]. */
    val evidence: MutableMap<String, MutableSet<WebSection>> = LinkedHashMap(),
    /** poiosmekalese.gr: review count and badge of the latest card seen (null: none / unreadable). */
    var pmkReviews: Int? = null,
    var pmkLabel: String? = null,
    /** white-pages.gr GOOD / NEUTRAL review ids from "Πρόσφατες αξιολογήσεις". */
    val goodIds: MutableSet<String> = LinkedHashSet(),
    val neutralIds: MutableSet<String> = LinkedHashSet(),
    /** The number as written in its white-pages.gr link ("306941234567"), for its own page. */
    var href: String? = null,
    /** Candidate list -> position of the number in that list when last seen. */
    val positions: MutableMap<WebSection, Int> = LinkedHashMap(),
    /** Last check of the number's own white-pages.gr page. */
    var verification: Verification? = null,
    /** Last failed (network) attempt to check it; it waits a while before the next try. */
    var failedAt: Long? = null,
) {
    val sites: Set<WebSite> get() = sections.keys.mapTo(LinkedHashSet()) { it.site }

    /** Path part for https://www.white-pages.gr/arithmos/... */
    val pageToken: String get() = href?.takeIf { it.isNotEmpty() } ?: number

    /**
     * Checked and its page shows more bad than good reviews: kept forever (no expiry, no cap)
     * whatever the "minimum bad reviews" setting.
     */
    val pinned: Boolean
        get() = verification?.let { it.status == CheckStatus.OK && it.bad >= 1 && it.bad > it.good } == true
}

/**
 * The blocking rules for one combination of settings.
 *
 * A number is blocked if any of:
 *  (a) PMK_RECENT_BAD is enabled, its latest poiosmekalese.gr label is bad and it has at
 *      least N reviews;
 *  (b) it is in an enabled white-pages.gr list and its white-pages.gr evidence has at least N
 *      bad reviews and more bad than good reviews. Bad = distinct bad review ids from enabled
 *      rated lists (being in such a list counts as at least one), or the bad count of its own
 *      page if checked, whichever is larger; good likewise from "Πρόσφατες αξιολογήσεις" and
 *      its own page.
 * Being in a search list (WP_MOST_SEARCHED / WP_RECENTLY_ADDED / WP_RECENTLY_SEARCHED) only
 * makes the number a candidate for a page check; it is not blocked for that alone.
 * N = [minBadReviews] clamped to 1..10.
 */
internal class BlockRules(val enabled: Set<WebSection>, minBadReviews: Int) {
    val min: Int = minBadReviews.coerceIn(1, 10)
    private val pmk = WebSection.PMK_RECENT_BAD in enabled
    private val wpRated = enabled.filterTo(HashSet()) { it.site == WebSite.WHITE_PAGES && it.ratingBased }
    private val wpAny = enabled.filterTo(HashSet()) { it.site == WebSite.WHITE_PAGES }
    val candidates: List<WebSection> = CANDIDATE_ORDER.filter { it in enabled }

    fun isBlocked(rec: NumberRecord): Boolean = pmkBlocked(rec) || wpBlocked(rec)

    private fun pmkBlocked(rec: NumberRecord): Boolean =
        pmk && WebSection.PMK_RECENT_BAD in rec.sections && RatingLabels.isBad(rec.pmkLabel) &&
            (rec.pmkReviews ?: 1) >= min

    private fun wpBlocked(rec: NumberRecord): Boolean {
        if (rec.sections.keys.none { it in wpAny }) return false
        var bad = rec.evidence.values.count { secs -> secs.any { it in wpRated } }
        if (bad == 0 && rec.sections.keys.any { it in wpRated }) bad = 1
        var good = rec.goodIds.size
        val v = rec.verification
        if (v != null && v.status == CheckStatus.OK) {
            bad = maxOf(bad, v.bad)
            good = maxOf(good, v.good)
        }
        return bad >= min && bad > good
    }

    fun verdict(v: Verification): NumberVerdict = when {
        v.status != CheckStatus.OK -> NumberVerdict.UNRATED
        v.bad >= min && v.bad > v.good -> NumberVerdict.BAD
        v.good > v.bad -> NumberVerdict.GOOD
        v.bad == 0 && v.good == 0 -> NumberVerdict.UNRATED
        else -> NumberVerdict.MIXED
    }

    /**
     * Whether the number should get a page check now: it is in an enabled search list, not
     * already blocked, and either never checked or seen in a list more than
     * [WebNumberStore.RECHECK_AFTER_MILLIS] after its last check. A recent network failure
     * delays it by [WebNumberStore.FAILURE_BACKOFF_MILLIS] unless [ignoreBackoff].
     */
    fun needsCheck(rec: NumberRecord, now: Long, ignoreBackoff: Boolean = false): Boolean {
        val seen = candidates.mapNotNull { rec.sections[it] }
        if (seen.isEmpty()) return false
        if (isBlocked(rec)) return false
        val failed = rec.failedAt
        if (!ignoreBackoff && failed != null && now - failed in 0 until WebNumberStore.FAILURE_BACKOFF_MILLIS) return false
        val v = rec.verification ?: return true
        return seen.max() - v.checkedAt > WebNumberStore.RECHECK_AFTER_MILLIS
    }

    /** Queue order: most searched, then recently searched, then recently added; newest page first, page order. */
    fun queueOrder(): Comparator<NumberRecord> = compareBy<NumberRecord> { rec ->
        candidates.indexOfFirst { it in rec.sections }.let { if (it < 0) Int.MAX_VALUE else it }
    }.thenByDescending { rec ->
        candidates.firstOrNull { it in rec.sections }?.let { rec.sections[it] } ?: 0L
    }.thenBy { rec ->
        candidates.firstOrNull { it in rec.sections }?.let { rec.positions[it] } ?: Int.MAX_VALUE
    }.thenBy { it.number }

    companion object {
        val CANDIDATE_ORDER = listOf(
            WebSection.WP_MOST_SEARCHED,
            WebSection.WP_RECENTLY_SEARCHED,
            WebSection.WP_RECENTLY_ADDED,
        )
    }
}

/**
 * Numbers collected from the web sources, accumulated over many syncs and kept in
 * [WebSources.STORE_FILE] as TSV (version 2; version-1 files are read and upgraded on the next write):
 *
 * ```
 * #omni-web-v2
 * #meta  day=20425  lookups=12  pause=0  reason=
 * number firstSeen lastSeen sections evidence pmkReviews pmkLabel good neutral href positions check failedAt
 * ```
 * (tab separated; sections/evidence/positions use the short codes of [CODES]; check is
 * "checkedAt,status,bad,good,neutral,total,dangerPct"; empty fields allowed).
 * Numbers not seen for [MAX_AGE_MILLIS] are dropped and at most [MAX_NUMBERS] are kept, except
 * [NumberRecord.pinned] ones, which are kept forever.
 */
internal class WebNumberStore(val records: MutableMap<String, NumberRecord> = LinkedHashMap()) {

    /** Calendar day (epoch day) of [lookupCount]. */
    var lookupDay: Long = 0
    /** Number-page requests made on [lookupDay]. */
    var lookupCount: Int = 0
    /** Number-page checks are paused until this time (0 = not paused). */
    var pauseUntil: Long = 0
    /** Short Greek reason for the pause. */
    var pauseReason: String? = null

    val size: Int get() = records.size

    fun lookupsOn(day: Long): Int = if (lookupDay == day) lookupCount else 0

    fun countLookup(day: Long) {
        if (lookupDay != day) {
            lookupDay = day
            lookupCount = 0
        }
        lookupCount++
    }

    /**
     * Adds one sync's entries (all taken at [now]). Returns the number of distinct numbers
     * recorded in a list. white-pages.gr good/neutral ratings only add their review id;
     * poiosmekalese.gr cards are always recorded so that their latest label/count replaces the
     * previous one.
     */
    fun merge(entries: Collection<WebEntry>, now: Long): Int {
        val recorded = HashSet<String>()
        val pmkDone = HashSet<String>()
        for (e in entries) {
            if (e.section == WebSection.WP_RECENT_RATINGS_BAD && e.kind != RatingKind.BAD) {
                val id = e.evidenceId ?: continue
                val target = when (e.kind) {
                    RatingKind.GOOD -> { r: NumberRecord -> r.goodIds }
                    RatingKind.NEUTRAL -> { r: NumberRecord -> r.neutralIds }
                    else -> continue
                }
                val rec = touch(e.number, now)
                val ids = target(rec)
                ids.add(id)
                capIds(ids)
                continue
            }
            val rec = touch(e.number, now)
            rec.sections[e.section] = maxOf(rec.sections[e.section] ?: now, now)
            if (e.section.site == WebSite.WHITE_PAGES) {
                e.href?.let { rec.href = it }
                if (!e.section.ratingBased) e.position?.let { rec.positions[e.section] = it }
            }
            if (e.section.site == WebSite.WHITE_PAGES && e.section.ratingBased && e.bad && e.evidenceId != null) {
                rec.evidence.getOrPut(e.evidenceId) { LinkedHashSet() }.add(e.section)
                capEvidence(rec)
            }
            if (e.section == WebSection.PMK_RECENT_BAD && pmkDone.add(e.number)) {
                rec.pmkLabel = e.label?.let(::cleanText)?.ifEmpty { null }
                rec.pmkReviews = e.reviewCount
            }
            recorded.add(e.number)
        }
        return recorded.size
    }

    private fun touch(number: String, now: Long): NumberRecord {
        val rec = records.getOrPut(number) { NumberRecord(number, now, now) }
        rec.firstSeen = minOf(rec.firstSeen, now)
        rec.lastSeen = maxOf(rec.lastSeen, now)
        return rec
    }

    /**
     * Drops numbers not seen for [maxAgeMillis], then the oldest beyond [maxNumbers]; pinned
     * numbers are never dropped. Returns how many were dropped.
     */
    fun prune(now: Long, maxAgeMillis: Long = MAX_AGE_MILLIS, maxNumbers: Int = MAX_NUMBERS): Int {
        val before = records.size
        val cutoff = now - maxAgeMillis
        records.values.removeAll { !it.pinned && it.lastSeen < cutoff }
        if (records.size > maxNumbers) {
            val pinnedCount = records.values.count { it.pinned }
            val keep = records.values.asSequence()
                .filter { !it.pinned }
                .sortedWith(compareByDescending<NumberRecord> { it.lastSeen }.thenBy { it.number })
                .take(maxOf(0, maxNumbers - pinnedCount))
                .mapTo(HashSet()) { it.number }
            records.values.removeAll { !it.pinned && it.number !in keep }
        }
        return before - records.size
    }

    /** See [BlockRules]. Numbers older than [MAX_AGE_MILLIS] are ignored unless pinned. */
    fun blockedNumbers(enabled: Set<WebSection>, minBadReviews: Int, now: Long): Set<String> {
        val rules = BlockRules(enabled, minBadReviews)
        val cutoff = now - MAX_AGE_MILLIS
        val out = LinkedHashSet<String>()
        for (rec in records.values) {
            if (rec.lastSeen < cutoff && !rec.pinned) continue
            if (rules.isBlocked(rec)) out.add(rec.number)
        }
        return out
    }

    /** Numbers waiting for a page check, in check order. */
    fun checkQueue(rules: BlockRules, now: Long, ignoreBackoff: Boolean = false): List<NumberRecord> {
        if (rules.candidates.isEmpty()) return emptyList()
        val cutoff = now - MAX_AGE_MILLIS
        return records.values
            .filter { (it.lastSeen >= cutoff || it.pinned) && rules.needsCheck(it, now, ignoreBackoff) }
            .sortedWith(rules.queueOrder())
    }

    /** "white-pages.gr", "poiosmekalese.gr" or both joined with ", "; null if unknown. */
    fun describe(number: String): String? {
        val sites = records[number]?.sites ?: return null
        if (sites.isEmpty()) return null
        return WebSite.values().filter { it in sites }.joinToString(", ") { it.displayName }
    }

    fun toTsv(): String {
        val sb = StringBuilder(records.size * 80 + 64)
        sb.append(HEADER).append('\n')
        sb.append(META).append('\t')
            .append("day=").append(lookupDay).append('\t')
            .append("lookups=").append(lookupCount).append('\t')
            .append("pause=").append(pauseUntil).append('\t')
            .append("reason=").append(pauseReason?.let(::cleanText).orEmpty()).append('\n')
        for (rec in records.values) {
            sb.append(rec.number).append('\t')
                .append(rec.firstSeen).append('\t')
                .append(rec.lastSeen).append('\t')
            rec.sections.entries.joinTo(sb, ",") { (s, t) -> "${CODES.getValue(s)}=$t" }
            sb.append('\t')
            rec.evidence.entries.joinTo(sb, ",") { (id, secs) -> id + "=" + secs.joinToString("+") { CODES.getValue(it) } }
            sb.append('\t')
            rec.pmkReviews?.let { sb.append(it) }
            sb.append('\t')
            rec.pmkLabel?.let { sb.append(cleanText(it)) }
            sb.append('\t')
            rec.goodIds.joinTo(sb, ",")
            sb.append('\t')
            rec.neutralIds.joinTo(sb, ",")
            sb.append('\t')
            rec.href?.let { sb.append(it) }
            sb.append('\t')
            rec.positions.entries.joinTo(sb, ",") { (s, p) -> "${CODES.getValue(s)}=$p" }
            sb.append('\t')
            rec.verification?.let { v ->
                sb.append(v.checkedAt).append(',').append(v.status.code).append(',')
                    .append(v.bad).append(',').append(v.good).append(',').append(v.neutral).append(',')
                    .append(v.total?.toString().orEmpty()).append(',').append(v.dangerPct?.toString().orEmpty())
            }
            sb.append('\t')
            rec.failedAt?.let { sb.append(it) }
            sb.append('\n')
        }
        return sb.toString()
    }

    /** Writes the store atomically: a temporary file in the same folder, then a rename over the old file. */
    fun save(file: File) {
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeText(toTsv(), Charsets.UTF_8)
        try {
            Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        } catch (e: AtomicMoveNotSupportedException) {
            Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }

    private fun capEvidence(rec: NumberRecord) {
        if (rec.evidence.size <= MAX_EVIDENCE_IDS) return
        val keep = newest(rec.evidence.keys)
        rec.evidence.keys.retainAll(keep)
    }

    private fun capIds(ids: MutableSet<String>) {
        if (ids.size <= MAX_EVIDENCE_IDS) return
        ids.retainAll(newest(ids))
    }

    /** Review ids grow over time: the newest (largest) [MAX_EVIDENCE_IDS]. */
    private fun newest(ids: Collection<String>): Set<String> =
        ids.sortedWith(compareByDescending<String> { it.length }.thenByDescending { it })
            .take(MAX_EVIDENCE_IDS)
            .toHashSet()

    companion object {
        const val HEADER = "#omni-web-v2"
        const val HEADER_V1 = "#omni-web-v1"
        private const val META = "#meta"
        const val MAX_AGE_MILLIS = 120L * 24 * 60 * 60 * 1000
        const val RECHECK_AFTER_MILLIS = 30L * 24 * 60 * 60 * 1000
        const val FAILURE_BACKOFF_MILLIS = 6L * 60 * 60 * 1000
        const val MAX_NUMBERS = 20_000
        const val MAX_EVIDENCE_IDS = 50
        private const val MAX_FILE_BYTES = 64L * 1024 * 1024

        /** Stable short codes used in the file. Never reuse a code for another section. */
        val CODES: Map<WebSection, String> = mapOf(
            WebSection.PMK_RECENT_BAD to "pb",
            WebSection.WP_DANGEROUS to "wd",
            WebSection.WP_NUISANCE to "wn",
            WebSection.WP_RECENT_RATINGS_BAD to "wr",
            WebSection.WP_MOST_SEARCHED to "wm",
            WebSection.WP_RECENTLY_ADDED to "wa",
            WebSection.WP_RECENTLY_SEARCHED to "ws",
        )
        private val BY_CODE: Map<String, WebSection> = CODES.entries.associate { (s, c) -> c to s }
        private val STATUS_BY_CODE: Map<String, CheckStatus> = CheckStatus.values().associateBy { it.code }
        private val NUMBER = Regex("[0-9]{3,15}")
        private val EVIDENCE_ID = Regex("[0-9]{1,18}")
        private val HREF = Regex("[0-9]{3,20}")

        /** Missing, unreadable, oversized or unknown-format file: an empty store. Never throws. */
        fun load(file: File): WebNumberStore = try {
            if (!file.isFile || file.length() > MAX_FILE_BYTES) WebNumberStore()
            else parseTsv(file.readText(Charsets.UTF_8))
        } catch (e: Exception) {
            WebNumberStore()
        }

        /** Version 1 or 2; any other header: empty. Malformed lines are skipped. */
        fun parseTsv(text: String): WebNumberStore {
            val store = WebNumberStore()
            val lines = text.removePrefix("﻿").split('\n')
            val header = lines.firstOrNull()?.trimEnd('\r')
            if (header != HEADER && header != HEADER_V1) return store
            for (i in 1 until lines.size) {
                val line = lines[i].trimEnd('\r')
                if (line.isEmpty()) continue
                if (line.startsWith(META + "\t")) {
                    try { parseMeta(store, line) } catch (e: Exception) { /* keep defaults */ }
                    continue
                }
                if (line.startsWith("#")) continue
                val rec = try { parseLine(line) } catch (e: Exception) { null } ?: continue
                store.records[rec.number] = rec
            }
            return store
        }

        private fun parseMeta(store: WebNumberStore, line: String) {
            for (part in line.split('\t').drop(1)) {
                val eq = part.indexOf('=')
                if (eq <= 0) continue
                val value = part.substring(eq + 1)
                when (part.substring(0, eq)) {
                    "day" -> value.toLongOrNull()?.let { store.lookupDay = it }
                    "lookups" -> value.toIntOrNull()?.let { store.lookupCount = it.coerceAtLeast(0) }
                    "pause" -> value.toLongOrNull()?.let { store.pauseUntil = it }
                    "reason" -> store.pauseReason = cleanText(value).ifEmpty { null }
                }
            }
        }

        private fun parseLine(line: String): NumberRecord? {
            val f = line.split('\t')
            if (f.size < 3) return null
            val number = f[0]
            if (!NUMBER.matches(number)) return null
            val firstSeen = f[1].toLongOrNull() ?: return null
            val lastSeen = f[2].toLongOrNull() ?: return null
            val rec = NumberRecord(number, minOf(firstSeen, lastSeen), lastSeen)
            pairs(f.getOrNull(3)) { code, value ->
                val section = BY_CODE[code] ?: return@pairs
                rec.sections[section] = value.toLongOrNull() ?: return@pairs
            }
            pairs(f.getOrNull(4)) { id, value ->
                if (!EVIDENCE_ID.matches(id)) return@pairs
                val secs = value.split('+').mapNotNullTo(LinkedHashSet()) { BY_CODE[it] }
                if (secs.isNotEmpty() && rec.evidence.size < MAX_EVIDENCE_IDS) rec.evidence[id] = secs
            }
            rec.pmkReviews = f.getOrNull(5)?.takeIf { it.isNotEmpty() }?.toIntOrNull()
            rec.pmkLabel = f.getOrNull(6)?.let(::cleanText)?.ifEmpty { null }
            // Version 2 fields.
            ids(f.getOrNull(7), rec.goodIds)
            ids(f.getOrNull(8), rec.neutralIds)
            rec.href = f.getOrNull(9)?.takeIf { HREF.matches(it) }
            pairs(f.getOrNull(10)) { code, value ->
                val section = BY_CODE[code] ?: return@pairs
                rec.positions[section] = value.toIntOrNull() ?: return@pairs
            }
            rec.verification = f.getOrNull(11)?.let(::parseVerification)
            rec.failedAt = f.getOrNull(12)?.takeIf { it.isNotEmpty() }?.toLongOrNull()
            return rec
        }

        private inline fun pairs(field: String?, action: (String, String) -> Unit) {
            if (field.isNullOrEmpty()) return
            for (part in field.split(',')) {
                val eq = part.indexOf('=')
                if (eq <= 0) continue
                action(part.substring(0, eq), part.substring(eq + 1))
            }
        }

        private fun ids(field: String?, into: MutableSet<String>) {
            if (field.isNullOrEmpty()) return
            for (id in field.split(',')) {
                if (EVIDENCE_ID.matches(id) && into.size < MAX_EVIDENCE_IDS) into.add(id)
            }
        }

        private fun parseVerification(field: String): Verification? {
            if (field.isEmpty()) return null
            val p = field.split(',')
            if (p.size < 5) return null
            val checkedAt = p[0].toLongOrNull() ?: return null
            val status = STATUS_BY_CODE[p[1]] ?: return null
            fun count(i: Int): Int? = p.getOrNull(i)?.takeIf { it.isNotEmpty() }?.toIntOrNull()?.takeIf { it >= 0 }
            return Verification(
                checkedAt = checkedAt,
                status = status,
                bad = count(2) ?: return null,
                good = count(3) ?: return null,
                neutral = count(4) ?: return null,
                total = count(5),
                dangerPct = count(6)?.coerceIn(0, 100),
            )
        }

        private val FIELD_BREAKS = Regex("[\\t\\r\\n]+")

        /** A label goes into one TSV field: no tabs or line breaks, bounded length. */
        private fun cleanText(s: String): String = s.replace(FIELD_BREAKS, " ").trim().take(80)
    }
}
