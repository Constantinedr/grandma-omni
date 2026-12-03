package com.grandma.omni.calls.web

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PoiosMeKaleseParserTest {

    private val cards = PoiosMeKaleseParser.parse(WebFixtures.PMK_RECENT)

    @Test
    fun readsOnlyTheLatestReviewsGridAndKeepsTheFirstCardPerNumber() {
        // 6900000199 is in another card list; the second 6900000101 card is a repeat.
        assertEquals(
            listOf("6900000101", "2100000102", "6900000103", "6900000104", "2100000105", "6900000106"),
            cards.map { it.number },
        )
        assertTrue(cards.all { it.section == WebSection.PMK_RECENT_BAD && it.evidenceId == null })
    }

    @Test
    fun labelsAndBadFlags() {
        assertEquals(
            listOf("Επικίνδυνη", "Ανεπιθύμητη", "Ουδέτερη", null, "Τηλεμάρκετινγκ", "Ασφαλής"),
            cards.map { it.label },
        )
        assertEquals(listOf(true, true, false, false, true, false), cards.map { it.bad })
    }

    @Test
    fun reviewCountsWithAndWithoutRatingAndSingular() {
        // The snippet of the second card mentions "3 κριτικές"; the count comes from the meta line.
        assertEquals(listOf(14, 1, 3, 1, 2, 5), cards.map { it.reviewCount })
    }

    @Test
    fun cardWithoutMetaHasNoCount() {
        val html = """
            <section class="latest-reviews-block"><div class="grid">
              <a href="https://poiosmekalese.gr/phone/306900000111" class="phone-tail-card">
                <span>+30 690 000 0111</span><span class="phone-tail-badge">Επικίνδυνη</span>
              </a>
            </div></section>
        """.trimIndent()
        val parsed = PoiosMeKaleseParser.parse(html)
        assertEquals(1, parsed.size)
        assertEquals("6900000111", parsed[0].number)
        assertNull(parsed[0].reviewCount)
        assertTrue(parsed[0].bad)
    }

    @Test
    fun pageWithoutCardsGivesNothing() {
        assertTrue(PoiosMeKaleseParser.parse("<html><body>Σφάλμα</body></html>").isEmpty())
        assertTrue(PoiosMeKaleseParser.parse("").isEmpty())
    }
}
