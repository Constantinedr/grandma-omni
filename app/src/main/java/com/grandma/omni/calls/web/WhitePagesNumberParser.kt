package com.grandma.omni.calls.web

/** What one white-pages.gr number page says. Counts cover all the number's ratings. */
internal data class NumberPageInfo(
    val bad: Int,
    val good: Int,
    val neutral: Int,
    /** "Αριθμός αξιολογήσεων" (null if the page does not show it). */
    val total: Int?,
    /** "Βαθμός του κινδύνου" in percent (null if missing). */
    val dangerPct: Int?,
)

/**
 * Reads one number page, https://www.white-pages.gr/arithmos/N (the app reads only the first
 * page of comments, never the other pages):
 *
 *  - `<span id="count-comments">486</span>`: all ratings of the number;
 *  - `<span id="progress-bar-inner-text">99 %</span>`: danger level;
 *  - when the comments run over several pages (12 per page), a `<div id="filter-rank">` with
 *    one link per label and its total over all pages:
 *    `<a href="/arithmos/N/r/1" class="r1">Επικίνδυνος <span class="badge">482</span></a>`;
 *  - the comments of the first page: `<div class="comment-item" id="id-comment123">` with
 *    `<strong class="rank r1">Επικίνδυνος</strong>`. A number without ratings shows one
 *    placeholder comment without an id, which is ignored.
 *
 * Per-label counts come from the filter block when present, otherwise from the comments (then
 * all of them are on the page). If only part of the comments is visible and there is no filter
 * block, the visible counts are scaled up to the total.
 */
internal object WhitePagesNumberParser {

    private val DIGITS = Regex("[0-9]+")
    private val RANK_CLASS = Regex("^r-?([0-9])$")
    private val COMMENT_ID = Regex("^id-comment[-_]?[0-9]+$", RegexOption.IGNORE_CASE)
    private val CAPTCHA_FORM = Regex("action\\s*=\\s*[\"'][^\"']*/captcha", RegexOption.IGNORE_CASE)

    /** True for a normal number page (with or without ratings). */
    fun looksLikeNumberPage(html: String): Boolean =
        html.contains("id=\"count-comments\"") || html.contains("ctrl-number") ||
            Html.firstTag(html) { it.attr("id") == "count-comments" } != null

    /**
     * A CAPTCHA / "are you a robot" page instead of the number page. Normal pages mention
     * "recaptcha" for their comment form, so that word alone is not enough.
     */
    fun isCaptchaPage(html: String): Boolean =
        CAPTCHA_FORM.containsMatchIn(html) ||
            (!looksLikeNumberPage(html) && html.contains("captcha", ignoreCase = true))

    /** Null if this is not a recognizable number page. */
    fun parse(html: String): NumberPageInfo? {
        if (!looksLikeNumberPage(html)) return null
        val total = Html.firstTag(html) { it.attr("id") == "count-comments" }
            ?.let { firstInt(Html.elementText(html, it)) }
        val danger = Html.firstTag(html) { it.attr("id") == "progress-bar-inner-text" }
            ?.let { firstInt(Html.elementText(html, it)) }?.coerceIn(0, 100)

        val fromFilter = filterCounts(html)
        val fromComments = commentCounts(html)
        // Neither a rating count nor any rating: not a page we understand.
        if (total == null && fromFilter == null && fromComments.sum() == 0) return null
        val counts = when {
            fromFilter != null && fromFilter.sum() > 0 -> fromFilter
            total != null && fromComments.sum() in 1 until total -> scale(fromComments, total)
            else -> fromComments
        }
        return NumberPageInfo(
            bad = counts[RatingKind.BAD],
            good = counts[RatingKind.GOOD],
            neutral = counts[RatingKind.NEUTRAL],
            total = total,
            dangerPct = danger,
        )
    }

    /** Counts per kind: [BAD, GOOD, NEUTRAL]. */
    private class Counts(val values: IntArray = IntArray(3)) {
        operator fun get(kind: RatingKind): Int = when (kind) {
            RatingKind.BAD -> values[0]
            RatingKind.GOOD -> values[1]
            RatingKind.NEUTRAL -> values[2]
            RatingKind.UNKNOWN -> 0
        }

        fun add(kind: RatingKind, n: Int) {
            when (kind) {
                RatingKind.BAD -> values[0] += n
                RatingKind.GOOD -> values[1] += n
                RatingKind.NEUTRAL -> values[2] += n
                RatingKind.UNKNOWN -> Unit
            }
        }

        fun sum(): Int = values.sum()
    }

    private fun filterCounts(html: String): Counts? {
        val container = Html.firstTag(html) { it.attr("id") == "filter-rank" } ?: return null
        val block = Html.element(html, container)
        val counts = Counts()
        for (link in Html.openTags(block, "a")) {
            val el = Html.element(block, link)
            val badge = Html.firstTag(el, "span") { it.hasClass("badge") } ?: continue
            val n = firstInt(Html.elementText(el, badge)) ?: continue
            val label = Html.text(el.replace(Html.element(el, badge), " "))
            val rank = Html.classes(link.text).firstNotNullOfOrNull { RANK_CLASS.find(it)?.groupValues?.get(1) }
                ?: link.attr("href")?.let { Regex("/r/([0-9])").find(it)?.groupValues?.get(1) }
            counts.add(RatingLabels.kindOfWhitePages(label, rank), n)
        }
        return counts
    }

    private fun commentCounts(html: String): Counts {
        val counts = Counts()
        val seen = HashSet<String>()
        val items = Html.openTags(html) { it.hasClass("comment-item") }
        for ((tag, chunk) in Html.chunks(html, items, elementOnly = true)) {
            val id = tag.attr("id") ?: continue
            if (!COMMENT_ID.matches(id) || !seen.add(id)) continue
            val rankTag = Html.firstTag(chunk) { it.hasClass("rank") } ?: continue
            val label = Html.elementText(chunk, rankTag)
            val rank = Html.classes(rankTag.text).firstNotNullOfOrNull { RANK_CLASS.find(it)?.groupValues?.get(1) }
            counts.add(RatingLabels.kindOfWhitePages(label, rank), 1)
        }
        return counts
    }

    private fun scale(visible: Counts, total: Int): Counts {
        val sum = visible.sum().toDouble()
        val out = Counts()
        for (kind in listOf(RatingKind.BAD, RatingKind.GOOD, RatingKind.NEUTRAL)) {
            out.add(kind, Math.round(visible[kind] * total / sum).toInt())
        }
        return out
    }

    private fun firstInt(text: String): Int? =
        DIGITS.find(text.replace(Regex("(?<=[0-9])[ .\u00A0](?=[0-9]{3})"), ""))?.value?.take(9)?.toIntOrNull()
}
