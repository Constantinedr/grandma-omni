package com.grandma.omni.calls.web

import java.text.Normalizer
import java.util.Locale

/**
 * One number read from one list of a page.
 *
 * [bad]: the item itself says the number is bad (bad rating label, or a list of bad numbers).
 * [evidenceId]: white-pages.gr only — the digits of the review id behind a bad item
 * ("id-comment123" / "har-123" / "dan-123"), used to count distinct bad reviews.
 * [label] / [reviewCount]: poiosmekalese.gr only — the card's badge and its number of reviews.
 */
internal data class WebEntry(
    val section: WebSection,
    val number: String,
    val bad: Boolean,
    val evidenceId: String? = null,
    val label: String? = null,
    val reviewCount: Int? = null,
)

/** Decides whether a site's rating label ("Επικίνδυνη", "Χρήσιμος", ...) means "bad number". */
internal object RatingLabels {

    // Folded (lower case, no accents) beginnings of bad labels, both genders:
    // Επικίνδυνος/η, Ενοχλητικός/ή, Ανεπιθύμητη, Τηλεμάρκετινγκ, Απάτη, Εισπρακτική.
    // Not bad: Ουδέτερη, Ασφαλής, Χρήσιμη/ος, Αξιόπιστη, and anything unknown.
    private val BAD_PREFIXES = listOf(
        "επικινδυν", "ενοχλητικ", "ανεπιθυμητ", "τηλεμαρκετ", "απατ", "εισπρακτικ",
        "telemarket", "spam", "scam", "fraud",
    )

    fun isBad(label: String?): Boolean {
        if (label.isNullOrBlank()) return false
        val folded = fold(label)
        return BAD_PREFIXES.any { folded.startsWith(it) }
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
