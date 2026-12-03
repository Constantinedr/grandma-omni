package com.grandma.omni.calls

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BlocklistTest {

    @Test
    fun emptyTextGivesEmptyList() {
        val parsed = Blocklist.parse("")
        assertEquals(0, parsed.size)
        assertEquals(0, parsed.invalidLines)
        assertFalse(parsed.matches("6941234567"))
    }

    @Test
    fun differentFormatsOfTheSameNumberAreOneEntry() {
        val parsed = Blocklist.parse(
            """
            6941234567
            +306941234567
            0030 694 123 4567
            306941234567
            """.trimIndent()
        )
        assertEquals(setOf("6941234567"), parsed.exact)
        assertEquals(1, parsed.size)
        assertEquals(0, parsed.invalidLines)
    }

    @Test
    fun commentsAndBlankLinesAreIgnored() {
        val text = """
            # Header comment
               # indented comment

            2101234567   # trailing comment
            6941234567#no space before comment
            #6970000000 commented-out number
        """.trimIndent()
        val parsed = Blocklist.parse(text)
        assertEquals(setOf("2101234567", "6941234567"), parsed.exact)
        assertTrue(parsed.prefixes.isEmpty())
        assertEquals(0, parsed.invalidLines)
    }

    @Test
    fun prefixRangesAreNormalized() {
        val parsed = Blocklist.parse(
            """
            +30210123*
            0030 698 *
            2109999*  # whole range
            """.trimIndent()
        )
        assertEquals(listOf("210123", "698", "2109999"), parsed.prefixes)
        assertTrue(parsed.exact.isEmpty())
        assertEquals(3, parsed.size)
        assertEquals(0, parsed.invalidLines)
    }

    @Test
    fun prefixNeedsAtLeastThreeDigits() {
        val parsed = Blocklist.parse("21*\n+30*\n*\n+302*\n210*")
        assertEquals(listOf("210"), parsed.prefixes)
        assertEquals(4, parsed.invalidLines)
    }

    @Test
    fun invalidLinesAreSkippedAndCounted() {
        val parsed = Blocklist.parse(
            """
            hello
            12
            69412x4567
            6941234567
            694 123 4567 spam caller
            21**
            """.trimIndent()
        )
        assertEquals(setOf("6941234567"), parsed.exact)
        assertEquals(5, parsed.invalidLines)
    }

    @Test
    fun crlfAndCrLineEndingsWork() {
        val crlf = Blocklist.parse("# comment\r\n6941234567\r\n2101234567\r\n210999*\r\n")
        assertEquals(setOf("6941234567", "2101234567"), crlf.exact)
        assertEquals(listOf("210999"), crlf.prefixes)
        assertEquals(0, crlf.invalidLines)

        val cr = Blocklist.parse("6941234567\r2101234567\r")
        assertEquals(setOf("6941234567", "2101234567"), cr.exact)
        assertEquals(0, cr.invalidLines)
    }

    @Test
    fun byteOrderMarkAtStartIsIgnored() {
        val withComment = Blocklist.parse("﻿# Λίστα\r\n6941234567\r\n")
        assertEquals(setOf("6941234567"), withComment.exact)
        assertEquals(0, withComment.invalidLines)

        val withNumber = Blocklist.parse("﻿6941234567\n2101234567")
        assertEquals(setOf("6941234567", "2101234567"), withNumber.exact)
        assertEquals(0, withNumber.invalidLines)
    }

    @Test
    fun duplicatePrefixesAreMerged() {
        val parsed = Blocklist.parse("210123*\n+30210123*\n0030210123*")
        assertEquals(listOf("210123"), parsed.prefixes)
        assertEquals(1, parsed.size)
    }

    @Test
    fun matchesExactNumbers() {
        val parsed = Blocklist.parse("+30 694 123 4567\n+44 20 7946 0000")
        assertTrue(parsed.matches("6941234567"))
        assertTrue(parsed.matches(PhoneNumbers.normalize("00306941234567")!!))
        assertTrue(parsed.matches("442079460000"))
        assertFalse(parsed.matches("6941234568"))
        assertFalse(parsed.matches("694123456"))
        assertFalse(parsed.matches(""))
    }

    @Test
    fun matchesPrefixRanges() {
        val parsed = Blocklist.parse("+30210123*")
        assertTrue(parsed.matches("2101234567"))
        assertTrue(parsed.matches("2101230000"))
        assertTrue(parsed.matches(PhoneNumbers.normalize("+30 210 123 9999")!!))
        assertFalse(parsed.matches("2101244567"))
        assertFalse(parsed.matches("21012"))
        assertFalse(parsed.matches("6941234567"))
    }

    @Test
    fun emptyListMatchesNothing() {
        assertFalse(ParsedBlocklist.EMPTY.matches("6941234567"))
        assertEquals(0, ParsedBlocklist.EMPTY.size)
    }

    @Test
    fun htmlIsDetected() {
        assertTrue(Blocklist.looksLikeHtml("<!DOCTYPE html>\n<HTML><body>Sign in</body></HTML>"))
        assertTrue(Blocklist.looksLikeHtml("<html lang=\"el\">"))
        assertFalse(Blocklist.looksLikeHtml("# list\n6941234567\n"))
    }

    @Test
    fun onlyHttpAndHttpsUrlsAreAllowed() {
        assertTrue(Blocklist.isAllowedRemoteUrl("https://example.com/blocklist.txt"))
        assertTrue(Blocklist.isAllowedRemoteUrl("  https://raw.githubusercontent.com/u/r/main/blocklist.txt "))
        assertTrue(Blocklist.isAllowedRemoteUrl("HTTP://example.com/list.txt"))
        assertFalse(Blocklist.isAllowedRemoteUrl("ftp://example.com/list.txt"))
        assertFalse(Blocklist.isAllowedRemoteUrl("file:///sdcard/list.txt"))
        assertFalse(Blocklist.isAllowedRemoteUrl("javascript:alert(1)"))
        assertFalse(Blocklist.isAllowedRemoteUrl("example.com/list.txt"))
        assertFalse(Blocklist.isAllowedRemoteUrl("https://"))
        assertFalse(Blocklist.isAllowedRemoteUrl("https://exa mple.com/list.txt"))
        assertFalse(Blocklist.isAllowedRemoteUrl(""))
    }
}
