package com.grandma.omni.calls

import java.net.URI

/**
 * A parsed block list. [exact] holds normalized numbers, [prefixes] normalized number ranges
 * (an entry like "2101234*" in the file). Pure Kotlin so it can be unit tested on the JVM.
 */
data class ParsedBlocklist(
    val exact: Set<String>,
    val prefixes: List<String>,
    val invalidLines: Int,
) {
    /** Number of entries (exact numbers + prefix ranges). */
    val size: Int
        get() = exact.size + prefixes.size

    /** [normalizedNumber] must already be normalized with [PhoneNumbers.normalize]. */
    fun matches(normalizedNumber: String): Boolean {
        if (normalizedNumber.isEmpty()) return false
        if (normalizedNumber in exact) return true
        for (prefix in prefixes) {
            if (normalizedNumber.startsWith(prefix)) return true
        }
        return false
    }

    companion object {
        val EMPTY = ParsedBlocklist(emptySet(), emptyList(), 0)
    }
}

object Blocklist {

    private const val BOM = "﻿"
    private const val COMMENT = '#'
    private const val PREFIX_MARK = '*'

    /**
     * File format: one entry per line, any common number format. Blank lines are ignored,
     * `#` starts a comment (whole line or the rest of a line), an entry ending in `*` is a
     * prefix range (needs at least 3 digits). Invalid lines are skipped and counted.
     * Handles LF, CRLF and CR line endings and a UTF-8 BOM at the start.
     */
    fun parse(text: String): ParsedBlocklist {
        val exact = LinkedHashSet<String>()
        val prefixes = LinkedHashSet<String>()
        var invalid = 0
        for (rawLine in text.removePrefix(BOM).lines()) {
            val line = rawLine.substringBefore(COMMENT).trim()
            if (line.isEmpty()) continue
            if (line.endsWith(PREFIX_MARK)) {
                val prefix = PhoneNumbers.normalize(line.dropLast(1))
                if (prefix == null) invalid++ else prefixes.add(prefix)
            } else {
                val number = PhoneNumbers.normalize(line)
                if (number == null) invalid++ else exact.add(number)
            }
        }
        return ParsedBlocklist(exact, prefixes.toList(), invalid)
    }

    /** A downloaded "list" that is really a web page (wrong link, login page, ...). */
    fun looksLikeHtml(text: String): Boolean =
        text.contains("<html", ignoreCase = true) || text.contains("<!doctype", ignoreCase = true)

    /** Only plain http(s) links with a host are accepted for the remote list. */
    fun isAllowedRemoteUrl(url: String): Boolean {
        return try {
            val uri = URI(url.trim())
            val scheme = uri.scheme?.lowercase()
            (scheme == "https" || scheme == "http") && !uri.host.isNullOrEmpty()
        } catch (e: Exception) {
            false
        }
    }
}
