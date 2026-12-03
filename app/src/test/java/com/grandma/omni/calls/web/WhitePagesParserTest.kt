package com.grandma.omni.calls.web

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WhitePagesParserTest {

    private val parsed = WhitePagesParser.parse(WebFixtures.WHITE_PAGES_HOME)

    private fun numbers(section: WebSection) = parsed.getValue(section).map { it.number }

    @Test
    fun everySectionIsPresent() {
        val wpSections = WebSection.values().filter { it.site == WebSite.WHITE_PAGES }.toSet()
        assertEquals(wpSections, parsed.keys)
    }

    @Test
    fun recentRatingsKeepEveryItemWithLabelBadFlagAndCommentId() {
        val items = parsed.getValue(WebSection.WP_RECENT_RATINGS_BAD)
        assertEquals(
            listOf("6900000001", "6900000001", "2100000002", "6900000003", "6900000004", "6900000004"),
            items.map { it.number },
        )
        assertEquals(
            listOf("500000001", "500000002", "500000003", "500000004", "500000005", "500000006"),
            items.map { it.evidenceId },
        )
        assertEquals(listOf(true, true, false, true, false, false), items.map { it.bad })
        assertEquals(
            listOf(RatingKind.BAD, RatingKind.BAD, RatingKind.GOOD, RatingKind.BAD, RatingKind.GOOD, RatingKind.NEUTRAL),
            items.map { it.kind },
        )
        assertEquals(
            listOf("Επικίνδυνος", "Επικίνδυνος", "Χρήσιμος", "Ενοχλητικός", "Ασφαλής", "Ουδέτερος"),
            items.map { it.label },
        )
    }

    @Test
    fun nuisanceListIsAllBadWithHarIds() {
        val items = parsed.getValue(WebSection.WP_NUISANCE)
        // href "/arithmos/306900000005" (30 prefix) is normalized to the national number.
        assertEquals(listOf("6900000005", "2100000006"), items.map { it.number })
        assertEquals(listOf("500000010", "500000011"), items.map { it.evidenceId })
        assertTrue(items.all { it.bad })
    }

    @Test
    fun dangerousListKeepsRepeatsWithDifferentDanIds() {
        val items = parsed.getValue(WebSection.WP_DANGEROUS)
        assertEquals(listOf("2100000007", "2100000007", "6900000001"), items.map { it.number })
        assertEquals(listOf("500000020", "500000021", "500000001"), items.map { it.evidenceId })
        assertTrue(items.all { it.bad })
    }

    @Test
    fun tabsAreUnratedListsWithHrefsWithAndWithoutSlash() {
        // tab1 hrefs are "arithmos/N" (no leading slash); repeats are listed once.
        assertEquals(listOf("2100000008", "6900000009"), numbers(WebSection.WP_MOST_SEARCHED))
        assertEquals(listOf("6900000010", "2100000011"), numbers(WebSection.WP_RECENTLY_ADDED))
        assertEquals(listOf("2100000012", "447000000013"), numbers(WebSection.WP_RECENTLY_SEARCHED))
        for (s in listOf(WebSection.WP_MOST_SEARCHED, WebSection.WP_RECENTLY_ADDED, WebSection.WP_RECENTLY_SEARCHED)) {
            assertTrue(parsed.getValue(s).none { it.bad || it.evidenceId != null })
        }
    }

    @Test
    fun candidateListsKeepTheLinkSpellingAndPageOrder() {
        val added = parsed.getValue(WebSection.WP_RECENTLY_ADDED)
        assertEquals(listOf("306900000010", "2100000011"), added.map { it.href })
        assertEquals(listOf(0, 1), added.map { it.position })
        val searched = parsed.getValue(WebSection.WP_RECENTLY_SEARCHED)
        assertEquals(listOf("2100000012", "00447000000013"), searched.map { it.href })
        assertEquals(listOf("2100000008", "6900000009"), parsed.getValue(WebSection.WP_MOST_SEARCHED).map { it.href })
    }

    @Test
    fun oneChangedSectionDoesNotBreakTheOthers() {
        val html = WebFixtures.WHITE_PAGES_HOME
            .replace("<dl class=\"unsafe\">", "<ul class=\"dangerous-v2\">")
            .replace("<div class=\"comments-list\">", "<div class=\"reviews-v2\">")
        val p = WhitePagesParser.parse(html)
        assertTrue(p.getValue(WebSection.WP_DANGEROUS).isEmpty())
        assertTrue(p.getValue(WebSection.WP_RECENT_RATINGS_BAD).isEmpty())
        assertEquals(2, p.getValue(WebSection.WP_NUISANCE).size)
        assertEquals(2, p.getValue(WebSection.WP_MOST_SEARCHED).size)
        assertEquals(2, p.getValue(WebSection.WP_RECENTLY_SEARCHED).size)
    }

    @Test
    fun tabsAreFoundByTheirTitlesEvenIfReordered() {
        val html = WebFixtures.WHITE_PAGES_HOME
            .replace("id=\"id-tab2\">Πρόσφατα προστέθηκαν", "id=\"id-tabX\">Πρόσφατα προστέθηκαν")
            .replace("id=\"id-tab3\">Πρόσφατα αναζητήθηκαν", "id=\"id-tab2\">Πρόσφατα αναζητήθηκαν")
            .replace("id=\"id-tabX\">Πρόσφατα προστέθηκαν", "id=\"id-tab3\">Πρόσφατα προστέθηκαν")
        val p = WhitePagesParser.parse(html)
        assertEquals(listOf("6900000010", "2100000011"), p.getValue(WebSection.WP_RECENTLY_SEARCHED).map { it.number })
        assertEquals(listOf("2100000012", "447000000013"), p.getValue(WebSection.WP_RECENTLY_ADDED).map { it.number })
    }

    @Test
    fun rankClassIsUsedWhenTheLabelTextIsMissing() {
        val html = """
            <div class="comments-list">
              <a href="/arithmos/6900000021" class="comments-item"><strong>6900000021</strong><span class="rank r-1"></span><p id="id-comment1"></p></a>
              <a href="/arithmos/6900000022" class="comments-item"><strong>6900000022</strong><span class="rank r-5"></span><p id="id-comment2"></p></a>
            </div>
        """.trimIndent()
        val items = WhitePagesParser.parse(html).getValue(WebSection.WP_RECENT_RATINGS_BAD)
        assertEquals(listOf(true, false), items.map { it.bad })
        assertEquals(listOf(RatingKind.BAD, RatingKind.GOOD), items.map { it.kind })
    }

    @Test
    fun pageWithoutTheListsGivesNoEntries() {
        val p = WhitePagesParser.parse("<html><body><h1>Συντήρηση</h1><a href=\"/arithmos/6900000001\">x</a></body></html>")
        assertTrue(p.values.all { it.isEmpty() })
        assertTrue(WhitePagesParser.parse("").values.all { it.isEmpty() })
    }

    @Test
    fun badLabelsOfBothSites() {
        for (bad in listOf("Επικίνδυνος", "Ενοχλητικός", "Επικίνδυνη", "Ανεπιθύμητη", "Τηλεμάρκετινγκ",
            "Απάτη", "Ενοχλητική", "Εισπρακτική", "ΕΠΙΚΙΝΔΥΝΗ", " επικινδυνη ")) {
            assertTrue(bad, RatingLabels.isBad(bad))
        }
        for (ok in listOf("Χρήσιμος", "Ασφαλής", "Ουδέτερος", "Ουδέτερη", "Χρήσιμη", "Αξιόπιστη", "", null, "Μη επικίνδυνη")) {
            assertFalse(ok.toString(), RatingLabels.isBad(ok))
        }
        assertEquals(RatingKind.GOOD, RatingLabels.kindOf("Χρήσιμος"))
        assertEquals(RatingKind.GOOD, RatingLabels.kindOf("Ασφαλής"))
        assertEquals(RatingKind.NEUTRAL, RatingLabels.kindOf("Ουδέτερος"))
        assertEquals(RatingKind.UNKNOWN, RatingLabels.kindOf("Κάτι άλλο"))
        assertEquals(RatingKind.NEUTRAL, RatingLabels.kindOfWhitePages(null, "3"))
        assertEquals(RatingKind.BAD, RatingLabels.kindOfWhitePages("", "2"))
    }
}
