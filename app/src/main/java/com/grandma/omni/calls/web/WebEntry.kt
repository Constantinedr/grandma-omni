package com.grandma.omni.calls.web

import java.text.Normalizer
import java.util.Locale

/** What a single rating says about a number. */
internal enum class RatingKind { BAD, GOOD, NEUTRAL, UNKNOWN }

/**
 * One number read from one list of a page.
 *
 * [bad]: the item itself says the number is bad (bad rating label, or a list of bad numbers).
 * [kind]: the item's rating (white-pages.gr recent ratings: BAD / GOOD / NEUTRAL).
 * [evidenceId]: white-pages.gr only — the digits of the review id behind a rated item
 * ("id-comment123" / "har-123" / "dan-123"), used to count distinct reviews.
 * [label] / [reviewCount]: poiosmekalese.gr only — the card's badge and its number of reviews.
 * [href]: white-pages.gr only — the number exactly as written in its link ("306941234567"),
 * used for the number's own page. [position]: index of the item in its list (page order).
 */
internal data class WebEntry(
    val section: WebSection,
    val number: String,
    val bad: Boolean,
    val evidenceId: String? = null,
    val label: String? = null,
    val reviewCount: Int? = null,
    val kind: RatingKind = if (bad) RatingKind.BAD else RatingKind.UNKNOWN,
    val href: String? = null,
    val position: Int? = null,
)

/** Decides what a site's rating label ("Επικίνδυνη", "Χρήσιμος", ...) means. */
internal object RatingLabels {

    // Folded (lower case, no accents) beginnings of bad labels, both genders:
    // Επικίνδυνος/η, Ενοχλητικός/ή, Ανεπιθύμητη, Τηλεμάρκετινγκ, Απάτη, Εισπρακτική.
    private val BAD_PREFIXES = listOf(
        "επικινδυν", "ενοχλητικ", "ανεπιθυμητ", "τηλεμαρκετ", "απατ", "εισπρακτικ",
        "telemarket", "spam", "scam", "fraud",
    )

    // Χρήσιμος/η, Ασφαλής, Αξιόπιστος/η.
    private val GOOD_PREFIXES = listOf("χρησιμ", "ασφαλ", "αξιοπιστ", "useful", "safe", "trusted")

    // Ουδέτερος/η.
    private val NEUTRAL_PREFIXES = listOf("ουδετερ", "neutral")

    fun isBad(label: String?): Boolean = kindOf(label) == RatingKind.BAD

    fun kindOf(label: String?): RatingKind {
        if (label.isNullOrBlank()) return RatingKind.UNKNOWN
        val folded = fold(label)
        return when {
            BAD_PREFIXES.any { folded.startsWith(it) } -> RatingKind.BAD
            GOOD_PREFIXES.any { folded.startsWith(it) } -> RatingKind.GOOD
            NEUTRAL_PREFIXES.any { folded.startsWith(it) } -> RatingKind.NEUTRAL
            else -> RatingKind.UNKNOWN
        }
    }

    /**
     * white-pages.gr rank classes ("rank r-1" on the homepage, "rank r1" on number pages):
     * 1 Επικίνδυνος, 2 Ενοχλητικός, 3 Ουδέτερος, 4 Ασφαλής, 5 Χρήσιμος.
     */
    fun kindOfWhitePagesRank(rank: String?): RatingKind = when (rank) {
        "1", "2" -> RatingKind.BAD
        "3" -> RatingKind.NEUTRAL
        "4", "5" -> RatingKind.GOOD
        else -> RatingKind.UNKNOWN
    }

    /** The label decides; the rank class is used only when the label is missing or unknown. */
    fun kindOfWhitePages(label: String?, rank: String?): RatingKind {
        val byLabel = kindOf(label)
        return if (byLabel != RatingKind.UNKNOWN) byLabel else kindOfWhitePagesRank(rank)
    }

    /** Lower case, Greek accents removed, final sigma as σ, whitespace collapsed. */
    fun fold(text: String): String {
        val decomposed = Normalizer.normalize(text, Normalizer.Form.NFD)
        val sb = StringBuilder(decomposed.length)
        for (c in decomposed) {
            if (Character.getType(c) == Character.NON_SPACING_MARK.toInt()) continue
            sb.append(c)
        }
        return sb.toString()
            .lowercase(Locale.ROOT)
            .replace('ς', 'σ')
            .replace(WHITESPACE, " ")
            .trim()
    }

    private val WHITESPACE = Regex("\\s+")
}
