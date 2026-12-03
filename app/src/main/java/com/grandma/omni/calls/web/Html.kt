package com.grandma.omni.calls.web

import java.util.concurrent.ConcurrentHashMap

/**
 * Small, tolerant helpers for reading the two known pages with regular expressions.
 * Not a general HTML parser: just enough to find containers by tag/class/id, cut them out with
 * proper nesting, and read attributes and text regardless of attribute order and whitespace.
 */
internal object Html {

    /** An opening tag: its name (lower case), the whole tag text and its position. */
    class Tag(val name: String, val text: String, val start: Int, val end: Int) {
        fun attr(name: String): String? = Html.attr(text, name)
        fun hasClass(cls: String): Boolean = Html.classes(text).contains(cls)
        val selfClosing: Boolean get() = text.endsWith("/>")
    }

    private val OPEN_TAG = Regex("<([a-zA-Z][a-zA-Z0-9]*)\\b[^>]*>")
    private val ANY_TAG = Regex("<[^>]*>")
    private val COMMENT = Regex("<!--.*?-->", RegexOption.DOT_MATCHES_ALL)
    private val WHITESPACE = Regex("\\s+")
    private val NUMERIC_ENTITY = Regex("&#(x[0-9a-fA-F]+|[0-9]+);")
    private val attrPatterns = ConcurrentHashMap<String, Regex>()
    private val elementPatterns = ConcurrentHashMap<String, Regex>()

    /** Opening tags in [html] (optionally only [name]) for which [predicate] holds, in order. */
    fun openTags(html: String, name: String? = null, predicate: (Tag) -> Boolean = { true }): List<Tag> {
        val out = ArrayList<Tag>()
        for (m in OPEN_TAG.findAll(html)) {
            val tagName = m.groupValues[1].lowercase()
            if (name != null && tagName != name) continue
            val tag = Tag(tagName, m.value, m.range.first, m.range.last + 1)
            if (predicate(tag)) out.add(tag)
        }
        return out
    }

    fun firstTag(html: String, name: String? = null, predicate: (Tag) -> Boolean): Tag? {
        for (m in OPEN_TAG.findAll(html)) {
            val tagName = m.groupValues[1].lowercase()
            if (name != null && tagName != name) continue
            val tag = Tag(tagName, m.value, m.range.first, m.range.last + 1)
            if (predicate(tag)) return tag
        }
        return null
    }

    /**
     * The element that starts with [tag], up to its matching closing tag (nesting of the same tag
     * name is respected). If it is never closed, everything up to [maxLength] characters.
     */
    fun element(html: String, tag: Tag, maxLength: Int = 400_000): String {
        if (tag.selfClosing) return tag.text
        val limit = minOf(html.length, tag.start + maxLength)
        val pattern = elementPatterns.getOrPut(tag.name) {
            Regex("<(/?)" + Regex.escape(tag.name) + "\\b[^>]*>", RegexOption.IGNORE_CASE)
        }
        var depth = 0
        var m = pattern.find(html, tag.start)
        while (m != null && m.range.first < limit) {
            if (m.groupValues[1].isEmpty()) {
                if (!m.value.endsWith("/>")) depth++
            } else {
                depth--
                if (depth <= 0) return html.substring(tag.start, m.range.last + 1)
            }
            m = m.next()
        }
        return html.substring(tag.start, limit)
    }

    /** Inner text of the element starting at [tag]. */
    fun elementText(html: String, tag: Tag): String {
        val el = element(html, tag)
        val inner = el.substring(minOf(tag.text.length, el.length))
        return text(inner)
    }

    /**
     * Splits [html] into one chunk per item: from each [starts] tag to the next one (the last
     * chunk runs to the end of [html]). With [elementOnly], a chunk also stops where the item's
     * own element closes.
     */
    fun chunks(html: String, starts: List<Tag>, elementOnly: Boolean = false): List<Pair<Tag, String>> =
        starts.mapIndexed { i, tag ->
            var end = if (i + 1 < starts.size) starts[i + 1].start else html.length
            if (elementOnly) end = minOf(end, tag.start + element(html, tag).length)
            tag to html.substring(tag.start, end)
        }

    /** Value of attribute [name] in the opening tag text [tag], entity-decoded; null if absent. */
    fun attr(tag: String, name: String): String? {
        val re = attrPatterns.getOrPut(name.lowercase()) {
            Regex(
                "(?:^|[\\s\"'/])" + Regex.escape(name) + "\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)'|([^\\s\"'>]+))",
                RegexOption.IGNORE_CASE,
            )
        }
        val m = re.find(tag) ?: return null
        val raw = m.groups[1]?.value ?: m.groups[2]?.value ?: m.groups[3]?.value ?: return null
        return decodeEntities(raw)
    }

    fun classes(tag: String): Set<String> =
        attr(tag, "class")?.split(WHITESPACE)?.filter { it.isNotEmpty() }?.toSet() ?: emptySet()

    /** Text content of an HTML fragment: comments and tags removed, entities decoded, whitespace collapsed. */
    fun text(fragment: String): String {
        val noComments = COMMENT.replace(fragment, " ")
        return decodeEntities(ANY_TAG.replace(noComments, " ")).replace(WHITESPACE, " ").trim()
    }

    fun decodeEntities(s: String): String {
        if (s.indexOf('&') < 0) return s
        val numeric = NUMERIC_ENTITY.replace(s) { m ->
            val v = m.groupValues[1]
            val code = if (v.startsWith("x") || v.startsWith("X")) v.substring(1).toIntOrNull(16) else v.toIntOrNull()
            if (code == null || code !in 1..0x10FFFF) m.value else String(Character.toChars(code))
        }
        return numeric
            .replace("&nbsp;", " ")
            .replace("&quot;", "\"")
            .replace("&apos;", "'")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&amp;", "&")
    }
}
