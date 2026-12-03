package com.grandma.omni.calls.web

import com.grandma.omni.calls.PhoneNumbers

/**
 * Reads the lists on the white-pages.gr homepage (https://www.white-pages.gr/). Each list is
 * found by its own container, so a change in one list does not break the others:
 *
 *  - WP_RECENT_RATINGS_BAD: `<div class="comments-list">` with `<a class="comments-item" href="/arithmos/N">`
 *    items, a `<span class="rank r-1">Επικίνδυνος</span>` label and a `<p id="id-comment123">`.
 *    Every rated item is returned with its [WebEntry.kind] (bad, good or neutral).
 *  - WP_NUISANCE / WP_DANGEROUS: `<dl class="nuisance">` / `<dl class="unsafe">` with
 *    `<dt>…<a href="/arithmos/N">…</a></dt><dd id="har-123">` / `<dd id="dan-123">` pairs (all bad).
 *  - WP_MOST_SEARCHED / WP_RECENTLY_ADDED / WP_RECENTLY_SEARCHED: the `<div id="tab1|2|3">` tabs,
 *    plain lists of `arithmos/N` links (no ratings): candidates for a check of their own page.
 *
 * Numbers come from the link (`/arithmos/306941234567`, `arithmos/2101234567`) through
 * [PhoneNumbers.normalize]; the link's own spelling is kept in [WebEntry.href].
 * Repeated items with different review ids are all returned.
 */
internal object WhitePagesParser {

    private val ARITHMOS_HREF = Regex("(?:^|/)arithmos/(\\+?[0-9]{3,20})(?:[/?#]|$)", RegexOption.IGNORE_CASE)
    private val COMMENT_ID = Regex("\\bid\\s*=\\s*[\"']?id-comment[-_]?([0-9]{1,18})", RegexOption.IGNORE_CASE)
    private val RANK_CLASS = Regex("^r-?([0-9])$")
    private val ANY_NUMERIC_ID = Regex("\\bid\\s*=\\s*[\"']?[a-zA-Z_]+-([0-9]{4,18})[\"'\\s>]")

    // Tab headers: <a href="" id="id-tab1">Οι πιο περιζήτητοι αριθμοί</a>. Folded keywords.
    private val TAB_HEADER = Regex(
        "<a\\b[^>]*\\bid\\s*=\\s*[\"']id-(tab[0-9]+)[\"'][^>]*>(.*?)</a\\s*>",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
    )

    /** A number and its link spelling. */
    private class Link(val number: String, val href: String?)

    fun parse(html: String): Map<WebSection, List<WebEntry>> {
        val out = LinkedHashMap<WebSection, List<WebEntry>>()
        out[WebSection.WP_DANGEROUS] = safe { definitionList(html, "unsafe", "dan", WebSection.WP_DANGEROUS) }
        out[WebSection.WP_NUISANCE] = safe { definitionList(html, "nuisance", "har", WebSection.WP_NUISANCE) }
        out[WebSection.WP_RECENT_RATINGS_BAD] = safe { recentRatings(html) }
        val tabIds = tabIds(html)
        out[WebSection.WP_MOST_SEARCHED] =
            safe { tab(html, tabIds["περιζητητ"] ?: "tab1", WebSection.WP_MOST_SEARCHED) }
        out[WebSection.WP_RECENTLY_ADDED] =
            safe { tab(html, tabIds["προστεθηκ"] ?: "tab2", WebSection.WP_RECENTLY_ADDED) }
        out[WebSection.WP_RECENTLY_SEARCHED] =
            safe { tab(html, tabIds["αναζητηθηκ"] ?: "tab3", WebSection.WP_RECENTLY_SEARCHED) }
        return out
    }

    /** One broken list must not hide the others. */
    private inline fun safe(block: () -> List<WebEntry>): List<WebEntry> =
        try { block() } catch (e: Exception) { emptyList() } catch (e: StackOverflowError) { emptyList() }

    // ---- Πρόσφατες αξιολογήσεις -------------------------------------------------------------

    private fun recentRatings(html: String): List<WebEntry> {
        val container = Html.firstTag(html, "div") { it.hasClass("comments-list") } ?: return emptyList()
        val block = Html.element(html, container)
        val items = Html.openTags(block) { it.hasClass("comments-item") }
        val out = ArrayList<WebEntry>()
        for ((tag, chunk) in Html.chunks(block, items, elementOnly = true)) {
            val link = linkOf(tag, chunk) ?: continue
            val rankTag = Html.firstTag(chunk) { it.hasClass("rank") }
            val label = rankTag?.let { Html.elementText(chunk, it) }?.takeIf { it.isNotEmpty() }
            val kind = RatingLabels.kindOfWhitePages(label, rankTag?.let { rankOf(it) })
            val id = COMMENT_ID.find(chunk)?.groupValues?.get(1)?.let(::cleanId)
            out.add(
                WebEntry(
                    WebSection.WP_RECENT_RATINGS_BAD, link.number, kind == RatingKind.BAD,
                    evidenceId = id, label = label, kind = kind, href = link.href, position = out.size,
                )
            )
        }
        return out
    }

    // ---- Ενοχλητικοί / Επικίνδυνοι αριθμοί ----------------------------------------------------

    private fun definitionList(html: String, cls: String, idPrefix: String, section: WebSection): List<WebEntry> {
        val container = Html.firstTag(html, "dl") { it.hasClass(cls) } ?: return emptyList()
        val block = Html.element(html, container)
        val idRe = Regex("\\bid\\s*=\\s*[\"']?" + idPrefix + "[-_]?([0-9]{1,18})", RegexOption.IGNORE_CASE)
        var items = Html.openTags(block, "dt")
        if (items.isEmpty()) items = arithmosLinks(block) // layout without <dt>: one item per link
        val out = ArrayList<WebEntry>()
        for ((tag, chunk) in Html.chunks(block, items)) {
            val link = linkOf(tag, chunk) ?: continue
            val id = (idRe.find(chunk) ?: ANY_NUMERIC_ID.find(chunk))?.groupValues?.get(1)?.let(::cleanId)
            out.add(WebEntry(section, link.number, bad = true, evidenceId = id, href = link.href, position = out.size))
        }
        return out
    }

    // ---- Tabs: Οι πιο περιζήτητοι / Πρόσφατα προστέθηκαν / Πρόσφατα αναζητήθηκαν ---------------

    /** Folded tab title keyword -> tab id, read from the tab headers. */
    private fun tabIds(html: String): Map<String, String> {
        val out = HashMap<String, String>()
        for (m in TAB_HEADER.findAll(html)) {
            val title = RatingLabels.fold(Html.text(m.groupValues[2]))
            for (key in listOf("περιζητητ", "προστεθηκ", "αναζητηθηκ")) {
                if (title.contains(key) && key !in out) out[key] = m.groupValues[1].lowercase()
            }
        }
        return out
    }

    private fun tab(html: String, tabId: String, section: WebSection): List<WebEntry> {
        val container = Html.firstTag(html) { it.attr("id")?.equals(tabId, ignoreCase = true) == true }
            ?: return emptyList()
        val block = Html.element(html, container)
        val seen = HashSet<String>()
        val out = ArrayList<WebEntry>()
        for (tag in arithmosLinks(block)) {
            val link = linkOf(tag, Html.element(block, tag)) ?: continue
            if (seen.add(link.number)) {
                out.add(WebEntry(section, link.number, bad = false, href = link.href, position = out.size))
            }
        }
        return out
    }

    // ---- helpers -------------------------------------------------------------------------------

    private fun cleanId(digits: String): String = digits.trimStart('0').ifEmpty { "0" }

    private fun rankOf(tag: Html.Tag): String? =
        Html.classes(tag.text).firstNotNullOfOrNull { RANK_CLASS.find(it)?.groupValues?.get(1) }

    private fun arithmosLinks(block: String): List<Html.Tag> =
        Html.openTags(block, "a") { tag -> tag.attr("href")?.let { ARITHMOS_HREF.containsMatchIn(it) } == true }

    /** The item's number: from its own href, else the first arithmos link in it, else its <strong> text. */
    private fun linkOf(tag: Html.Tag, chunk: String): Link? {
        val href = tag.attr("href")?.takeIf { ARITHMOS_HREF.containsMatchIn(it) }
            ?: arithmosLinks(chunk).firstOrNull()?.attr("href")
        val token = href?.let { ARITHMOS_HREF.find(it)?.groupValues?.get(1) }
        val fromHref = token?.let { PhoneNumbers.normalize(it) }
        if (fromHref != null) return Link(fromHref, token.removePrefix("+"))
        val strong = Html.firstTag(chunk, "strong") { true } ?: return null
        val number = PhoneNumbers.normalize(Html.elementText(chunk, strong)) ?: return null
        return Link(number, null)
    }
}
