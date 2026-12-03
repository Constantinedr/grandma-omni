package com.grandma.omni.calls.web

import com.grandma.omni.calls.PhoneNumbers

/**
 * Reads page 1 of https://poiosmekalese.gr/phone/recent: the cards of the
 * "Τελευταίες κριτικές για άλλους αριθμούς" grid (`<section class="latest-reviews-block">`).
 *
 * A card: `<a href="https://poiosmekalese.gr/phone/302101234567" class="phone-tail-card …">`
 * with the number, operator, an optional `<span class="… phone-tail-badge …">Επικίνδυνη</span>`
 * and `<div class="phone-tail-card-meta …">14 κριτικές · 1.8/5</div>` (or "1 κριτική", rating
 * optional). Every card is returned (label null if it has no badge); [WebEntry.bad] says whether
 * the badge is a bad label. A number listed twice keeps its first (newest) card.
 */
internal object PoiosMeKaleseParser {

    private val PHONE_HREF = Regex("/phone/(\\+?[0-9]{3,20})(?:[/?#]|$)", RegexOption.IGNORE_CASE)
    private val REVIEW_COUNT = Regex("([0-9][0-9.]*)\\s*κριτικ")
    private const val CARD = "phone-tail-card"
    private const val BADGE = "phone-tail-badge"
    private const val META = "phone-tail-card-meta"

    fun parse(html: String): List<WebEntry> {
        val scope = cardScope(html)
        val cards = Html.openTags(scope) { it.hasClass(CARD) }
        val seen = HashSet<String>()
        val out = ArrayList<WebEntry>()
        for ((tag, chunk) in Html.chunks(scope, cards, elementOnly = true)) {
            val entry = try { card(tag, chunk) } catch (e: Exception) { null } ?: continue
            if (seen.add(entry.number)) out.add(entry)
        }
        return out
    }

    /** The "latest reviews" grid if the page marks it, otherwise the whole page. */
    private fun cardScope(html: String): String {
        Html.firstTag(html) { it.hasClass("latest-reviews-block") }?.let { return Html.element(html, it) }
        // Fallback: the grid's heading up to the end of its <section>.
        val heading = Html.firstTag(html) { it.name.length == 2 && it.name[0] == 'h' && it.attr("id") == "recent-phones-list-heading" }
        if (heading != null) {
            val end = html.indexOf("</section", heading.start)
            return if (end > 0) html.substring(heading.start, end) else html.substring(heading.start)
        }
        return html
    }

    private fun card(tag: Html.Tag, chunk: String): WebEntry? {
        val number = number(tag, chunk) ?: return null
        val badge = Html.firstTag(chunk) { it.hasClass(BADGE) }
        val label = badge?.let { Html.elementText(chunk, it) }?.takeIf { it.isNotEmpty() }
        val meta = Html.firstTag(chunk) { it.hasClass(META) }
        val countText = if (meta != null) Html.elementText(chunk, meta) else Html.text(chunk)
        val count = REVIEW_COUNT.find(RatingLabels.fold(countText))?.groupValues?.get(1)
            ?.filter { it in '0'..'9' }?.take(9)?.toIntOrNull()
        return WebEntry(
            WebSection.PMK_RECENT_BAD,
            number,
            bad = RatingLabels.isBad(label),
            label = label,
            reviewCount = count,
        )
    }

    /** From the card link (/phone/302101234567), else from the first <span> holding a number. */
    private fun number(tag: Html.Tag, chunk: String): String? {
        val href = tag.attr("href")?.takeIf { PHONE_HREF.containsMatchIn(it) }
            ?: Html.openTags(chunk, "a") { a -> a.attr("href")?.let { PHONE_HREF.containsMatchIn(it) } == true }
                .firstOrNull()?.attr("href")
        href?.let { PHONE_HREF.find(it)?.groupValues?.get(1) }?.let { PhoneNumbers.normalize(it) }?.let { return it }
        for (span in Html.openTags(chunk, "span")) {
            val n = PhoneNumbers.normalize(Html.elementText(chunk, span))
            if (n != null && n.length >= 5) return n
        }
        return null
    }
}
