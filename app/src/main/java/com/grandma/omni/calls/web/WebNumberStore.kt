package com.grandma.omni.calls.web

import java.io.File
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** Everything remembered about one number. Mutable; owned by one [WebNumberStore]. */
internal class NumberRecord(
    val number: String,
    var firstSeen: Long,
    var lastSeen: Long,
    /** Section -> last time the number was seen in it. */
    val sections: MutableMap<WebSection, Long> = LinkedHashMap(),
    /** white-pages.gr bad review id (digits) -> sections it was seen in. At most [WebNumberStore.MAX_EVIDENCE_IDS]. */
    val evidence: MutableMap<String, MutableSet<WebSection>> = LinkedHashMap(),
    /** poiosmekalese.gr: review count and badge of the latest card seen (null: none / unreadable). */
    var pmkReviews: Int? = null,
    var pmkLabel: String? = null,
) {
    val sites: Set<WebSite> get() = sections.keys.mapTo(LinkedHashSet()) { it.site }
}

/**
 * Numbers collected from the web sources, accumulated over many syncs and kept in
 * [WebSources.STORE_FILE] as TSV:
 *
 * ```
 * #omni-web-v1
 * number  firstSeen  lastSeen  sections            evidence                 pmkReviews  pmkLabel
 * 6900000001  1700000000000  1700000000000  wd=1700000000000,wr=1700000000000  530000001=wd+wr,530000002=wn  14  Επικίνδυνη
 * ```
 * (tab separated; sections and evidence use the short codes of [CODES]; empty fields allowed).
 * Numbers not seen for [MAX_AGE_MILLIS] are dropped and at most [MAX_NUMBERS] are kept.
 */
internal class WebNumberStore(val records: MutableMap<String, NumberRecord> = LinkedHashMap()) {

    val size: Int get() = records.size

    /**
     * Adds one sync's entries (all taken at [now]). Returns the number of distinct numbers recorded.
     * A non-bad white-pages.gr rating is not recorded; poiosmekalese.gr cards are always recorded
     * so that their latest label/count replaces the previous one.
     */
    fun merge(entries: Collection<WebEntry>, now: Long): Int {
        val recorded = HashSet<String>()
        val pmkDone = HashSet<String>()
        for (e in entries) {
            if (e.section == WebSection.WP_RECENT_RATINGS_BAD && !e.bad) continue
            val rec = records.getOrPut(e.number) { NumberRecord(e.number, now, now) }
            rec.firstSeen = minOf(rec.firstSeen, now)
            rec.lastSeen = maxOf(rec.lastSeen, now)
            rec.sections[e.section] = maxOf(rec.sections[e.section] ?: now, now)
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

    /** Drops numbers not seen for [MAX_AGE_MILLIS], then the oldest beyond [MAX_NUMBERS]. Returns how many were dropped. */
    fun prune(now: Long, maxAgeMillis: Long = MAX_AGE_MILLIS, maxNumbers: Int = MAX_NUMBERS): Int {
        val before = records.size
        val cutoff = now - maxAgeMillis
        records.values.removeAll { it.lastSeen < cutoff }
        if (records.size > maxNumbers) {
            val keep = records.values
                .sortedWith(compareByDescending<NumberRecord> { it.lastSeen }.thenBy { it.number })
                .take(maxNumbers)
                .mapTo(HashSet()) { it.number }
            records.keys.retainAll(keep)
        }
        return before - records.size
    }

    /**
     * A number is blocked if any of:
     *  (a) PMK_RECENT_BAD is enabled, its latest poiosmekalese.gr label is bad and it has at
     *      least [minBadReviews] reviews;
     *  (b) at least [minBadReviews] distinct white-pages.gr bad review ids came from enabled
     *      rated white-pages.gr sections (being in such a section counts as at least one);
     *  (c) it was seen in an enabled non-rated section.
     * [minBadReviews] is clamped to 1..10. Numbers older than [MAX_AGE_MILLIS] are ignored.
     */
    fun blockedNumbers(enabled: Set<WebSection>, minBadReviews: Int, now: Long): Set<String> {
        val min = minBadReviews.coerceIn(1, 10)
        val cutoff = now - MAX_AGE_MILLIS
        val pmk = WebSection.PMK_RECENT_BAD in enabled
        val wpRated = enabled.filterTo(HashSet()) { it.site == WebSite.WHITE_PAGES && it.ratingBased }
        val plain = enabled.filterTo(HashSet()) { !it.ratingBased }
        val out = LinkedHashSet<String>()
        for (rec in records.values) {
            if (rec.lastSeen < cutoff) continue
            val blocked =
                (pmk && WebSection.PMK_RECENT_BAD in rec.sections && RatingLabels.isBad(rec.pmkLabel) &&
                    (rec.pmkReviews ?: 1) >= min) ||
                (wpRated.isNotEmpty() && wpBadCount(rec, wpRated) >= min) ||
                (plain.isNotEmpty() && rec.sections.keys.any { it in plain })
            if (blocked) out.add(rec.number)
        }
        return out
    }

    private fun wpBadCount(rec: NumberRecord, wpRated: Set<WebSection>): Int {
        val ids = rec.evidence.values.count { secs -> secs.any { it in wpRated } }
        val listed = rec.sections.keys.any { it in wpRated }
        return if (listed) maxOf(ids, 1) else ids
    }

    /** "white-pages.gr", "poiosmekalese.gr" or both joined with ", "; null if unknown. */
    fun describe(number: String): String? {
        val sites = records[number]?.sites ?: return null
        if (sites.isEmpty()) return null
        return WebSite.values().filter { it in sites }.joinToString(", ") { it.displayName }
    }

    fun toTsv(): String {
        val sb = StringBuilder(records.size * 64 + 32)
        sb.append(HEADER).append('\n')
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
        // Review ids grow over time: keep the newest (largest) ones.
        val keep = rec.evidence.keys
            .sortedWith(compareByDescending<String> { it.length }.thenByDescending { it })
            .take(MAX_EVIDENCE_IDS)
            .toHashSet()
        rec.evidence.keys.retainAll(keep)
    }

    companion object {
        const val HEADER = "#omni-web-v1"
        const val MAX_AGE_MILLIS = 120L * 24 * 60 * 60 * 1000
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
        private val NUMBER = Regex("[0-9]{3,15}")
        private val EVIDENCE_ID = Regex("[0-9]{1,18}")

        /** Missing, unreadable, oversized or unknown-format file: an empty store. Never throws. */
        fun load(file: File): WebNumberStore = try {
            if (!file.isFile || file.length() > MAX_FILE_BYTES) WebNumberStore()
            else parseTsv(file.readText(Charsets.UTF_8))
        } catch (e: Exception) {
            WebNumberStore()
        }

        /** Wrong or missing header: empty. Malformed lines are skipped. */
        fun parseTsv(text: String): WebNumberStore {
            val store = WebNumberStore()
            val lines = text.removePrefix("﻿").split('\n')
            if (lines.firstOrNull()?.trimEnd('\r') != HEADER) return store
            for (i in 1 until lines.size) {
                val line = lines[i].trimEnd('\r')
                if (line.isEmpty() || line.startsWith("#")) continue
                val rec = try { parseLine(line) } catch (e: Exception) { null } ?: continue
                store.records[rec.number] = rec
            }
            return store
        }

        private fun parseLine(line: String): NumberRecord? {
            val f = line.split('\t')
            if (f.size < 3) return null
            val number = f[0]
            if (!NUMBER.matches(number)) return null
            val firstSeen = f[1].toLongOrNull() ?: return null
            val lastSeen = f[2].toLongOrNull() ?: return null
            val rec = NumberRecord(number, minOf(firstSeen, lastSeen), lastSeen)
            f.getOrNull(3)?.split(',')?.forEach { part ->
                val eq = part.indexOf('=')
                if (eq <= 0) return@forEach
                val section = BY_CODE[part.substring(0, eq)] ?: return@forEach
                val t = part.substring(eq + 1).toLongOrNull() ?: return@forEach
                rec.sections[section] = t
            }
            f.getOrNull(4)?.split(',')?.forEach { part ->
                val eq = part.indexOf('=')
                if (eq <= 0) return@forEach
                val id = part.substring(0, eq)
                if (!EVIDENCE_ID.matches(id)) return@forEach
                val secs = part.substring(eq + 1).split('+').mapNotNullTo(LinkedHashSet()) { BY_CODE[it] }
                if (secs.isNotEmpty() && rec.evidence.size < MAX_EVIDENCE_IDS) rec.evidence[id] = secs
            }
            rec.pmkReviews = f.getOrNull(5)?.takeIf { it.isNotEmpty() }?.toIntOrNull()
            rec.pmkLabel = f.getOrNull(6)?.let(::cleanText)?.ifEmpty { null }
            return rec
        }

        private val FIELD_BREAKS = Regex("[\\t\\r\\n]+")

        /** A label goes into one TSV field: no tabs or line breaks, bounded length. */
        private fun cleanText(s: String): String = s.replace(FIELD_BREAKS, " ").trim().take(60)
    }
}
