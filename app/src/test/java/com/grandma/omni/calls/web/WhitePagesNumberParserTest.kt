package com.grandma.omni.calls.web

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WhitePagesNumberParserTest {

    private fun parse(html: String): NumberPageInfo = WhitePagesNumberParser.parse(html)!!

    @Test
    fun badPage() {
        val info = parse(WebFixtures.numberPage("6900000001", listOf(1, 1, 2), dangerPct = 100))
        assertEquals(NumberPageInfo(bad = 3, good = 0, neutral = 0, total = 3, dangerPct = 100), info)
    }

    @Test
    fun goodPage() {
        val info = parse(WebFixtures.numberPage("2100000002", listOf(5, 5, 4)))
        assertEquals(NumberPageInfo(bad = 0, good = 3, neutral = 0, total = 3, dangerPct = 0), info)
    }

    @Test
    fun mixedPage() {
        val info = parse(WebFixtures.numberPage("6900000003", listOf(1, 5, 3, 2, 4), dangerPct = 40))
        assertEquals(NumberPageInfo(bad = 2, good = 2, neutral = 1, total = 5, dangerPct = 40), info)
    }

    @Test
    fun pageWithoutRatingsIgnoresThePlaceholderComment() {
        val info = parse(WebFixtures.numberPage("6900000004", emptyList(), total = 0))
        assertEquals(NumberPageInfo(bad = 0, good = 0, neutral = 0, total = 0, dangerPct = 0), info)
    }

    @Test
    fun paginatedPageUsesTheFilterTotals() {
        // 12 comments on page 1 (all "Επικίνδυνος"), 30 ratings in all.
        val html = WebFixtures.numberPage(
            "2100000005", List(12) { 1 }, total = 30, dangerPct = 93,
            filter = linkedMapOf(3 to 2, 2 to 3, 1 to 25),
        )
        assertEquals(NumberPageInfo(bad = 28, good = 0, neutral = 2, total = 30, dangerPct = 93), parse(html))
    }

    @Test
    fun partialCommentsWithoutFilterAreScaledToTheTotal() {
        val html = WebFixtures.numberPage("2100000006", listOf(1, 1, 5), total = 9)
        val info = parse(html)
        assertEquals(6, info.bad)
        assertEquals(3, info.good)
        assertEquals(9, info.total)
    }

    @Test
    fun notANumberPage() {
        assertNull(WhitePagesNumberParser.parse(WebFixtures.WHITE_PAGES_HOME))
        assertNull(WhitePagesNumberParser.parse(""))
        assertNull(WhitePagesNumberParser.parse(WebFixtures.CAPTCHA_PAGE))
        // Number-page layout but neither a rating count nor ratings.
        assertNull(WhitePagesNumberParser.parse("<html><body class=\"ctrl-number\"><h1>Συντήρηση</h1></body></html>"))
    }

    @Test
    fun captchaDetection() {
        assertTrue(WhitePagesNumberParser.isCaptchaPage(WebFixtures.CAPTCHA_PAGE))
        assertTrue(WhitePagesNumberParser.isCaptchaPage("<html><body>Please solve the CAPTCHA</body></html>"))
        // Normal pages mention recaptcha for their comment form.
        assertFalse(WhitePagesNumberParser.isCaptchaPage(WebFixtures.numberPage("6900000001", listOf(1))))
        assertFalse(WhitePagesNumberParser.isCaptchaPage(WebFixtures.numberPage("6900000001", emptyList(), total = 0)))
        assertFalse(WhitePagesNumberParser.isCaptchaPage(WebFixtures.WHITE_PAGES_HOME))
    }

    @Test
    fun thousandsInCounts() {
        val html = WebFixtures.numberPage("2100000007", listOf(1), total = 1)
            .replace("<span id=\"count-comments\">1</span>", "<span id=\"count-comments\">1 234</span>")
        assertEquals(1234, parse(html).total)
    }
}
