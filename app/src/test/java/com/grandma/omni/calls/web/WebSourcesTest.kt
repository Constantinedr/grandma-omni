package com.grandma.omni.calls.web

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.nio.file.Files

class WebSourcesTest {

    private val dir: File = Files.createTempDirectory("websources").toFile()
    private val day = 24L * 60 * 60 * 1000
    private val t0 = 1_800_000_000_000L
    private val all = WebSection.values().toSet()

    @After
    fun cleanUp() {
        dir.deleteRecursively()
    }

    /** Serves the fixtures (or the given failures) and records which URLs were requested. */
    private class FakeFetcher(
        var whitePages: () -> String = { WebFixtures.WHITE_PAGES_HOME },
        var pmk: () -> String = { WebFixtures.PMK_RECENT },
    ) : PageFetcher {
        val requested = ArrayList<String>()
        override fun fetch(url: String): String {
            requested.add(url)
            return when (url) {
                WebSite.WHITE_PAGES.pageUrl -> whitePages()
                WebSite.POIOSMEKALESE.pageUrl -> pmk()
                else -> throw IOException("unexpected url $url")
            }
        }
    }

    @Test
    fun allSectionsAreEnabledByDefault() {
        assertEquals(all, WebSection.DEFAULTS)
        assertTrue(WebSection.values().all { it.defaultEnabled })
        assertEquals(
            setOf(WebSection.WP_MOST_SEARCHED, WebSection.WP_RECENTLY_ADDED, WebSection.WP_RECENTLY_SEARCHED),
            WebSection.values().filter { !it.ratingBased }.toSet(),
        )
    }

    @Test
    fun syncReadsExactlyTheTwoPagesAndStoresTheirNumbers() {
        val fetcher = FakeFetcher()
        val result = WebSources.syncWith(dir, all, t0, fetcher)

        assertEquals(listOf("https://www.white-pages.gr/", "https://poiosmekalese.gr/phone/recent"), fetcher.requested)
        assertEquals(t0, result.timeMillis)
        // white-pages.gr: bad ratings 6900000001, 6900000003; nuisance 6900000005, 2100000006;
        // dangerous 2100000007 (+6900000001); tabs 2100000008, 6900000009, 6900000010, 2100000011,
        // 2100000012, 447000000013.
        assertEquals(SiteResult(true, 11, null), result.perSite[WebSite.WHITE_PAGES])
        assertEquals(SiteResult(true, 6, null), result.perSite[WebSite.POIOSMEKALESE])
        assertEquals(17, result.trackedNumbers)
        assertTrue(File(dir, WebSources.STORE_FILE).readText().startsWith("#omni-web-v1\n"))

        val blocked = WebSources.blockedNumbers(dir, all, 1, t0)
        assertEquals(
            setOf(
                "6900000001", "6900000003", "6900000005", "2100000006", "2100000007",
                "2100000008", "6900000009", "6900000010", "2100000011", "2100000012", "447000000013",
                "6900000101", "2100000102", "2100000105",
            ),
            blocked,
        )
        assertFalse("2100000002" in blocked) // "Χρήσιμος"
        assertFalse("6900000004" in blocked) // "Ασφαλής" / "Ουδέτερος"
        assertFalse("6900000103" in blocked) // "Ουδέτερη"

        // 6900000001 has 2 distinct bad reviews (500000001 appears in two lists), 2100000007 has 2.
        val rated = all.filter { it.ratingBased }.toSet()
        assertEquals(setOf("6900000001", "2100000007", "6900000101", "2100000105"), WebSources.blockedNumbers(dir, rated, 2, t0))
        assertEquals(setOf("6900000101"), WebSources.blockedNumbers(dir, rated, 3, t0))

        assertEquals("white-pages.gr", WebSources.describe(dir, "6900000001"))
        assertEquals("poiosmekalese.gr", WebSources.describe(dir, "+30 690 000 0101"))
        assertNull(WebSources.describe(dir, "6999999999"))
    }

    @Test
    fun onlySitesWithEnabledSectionsAreFetched() {
        val fetcher = FakeFetcher()
        val result = WebSources.syncWith(dir, setOf(WebSection.PMK_RECENT_BAD), t0, fetcher)
        assertEquals(listOf(WebSite.POIOSMEKALESE.pageUrl), fetcher.requested)
        assertEquals(setOf(WebSite.POIOSMEKALESE), result.perSite.keys)

        val wpOnly = FakeFetcher()
        WebSources.syncWith(dir, setOf(WebSection.WP_NUISANCE), t0, wpOnly)
        assertEquals(listOf(WebSite.WHITE_PAGES.pageUrl), wpOnly.requested)
        // Only the enabled white-pages.gr list was stored.
        assertEquals(setOf("6900000005", "2100000006"), WebSources.blockedNumbers(dir, setOf(WebSection.WP_NUISANCE, WebSection.WP_DANGEROUS), 1, t0))
    }

    @Test
    fun nothingEnabledDoesNothing() {
        val fetcher = FakeFetcher()
        val result = WebSources.syncWith(dir, emptySet(), t0, fetcher)
        assertTrue(result.perSite.isEmpty())
        assertEquals(0, result.trackedNumbers)
        assertTrue(fetcher.requested.isEmpty())
        assertFalse(File(dir, WebSources.STORE_FILE).exists())
        assertEquals(emptySet<String>(), WebSources.blockedNumbers(dir, emptySet(), 1, t0))
    }

    @Test
    fun failedSiteKeepsItsDataAndReportsAGreekError() {
        val fetcher = FakeFetcher()
        WebSources.syncWith(dir, all, t0, fetcher)
        val before = WebSources.blockedNumbers(dir, all, 1, t0)

        fetcher.whitePages = { throw HttpStatusException(503) }
        fetcher.pmk = { throw UnknownHostException("poiosmekalese.gr") }
        val result = WebSources.syncWith(dir, all, t0 + day, fetcher)
        assertEquals(SiteResult(false, 0, "Σφάλμα HTTP 503"), result.perSite[WebSite.WHITE_PAGES])
        assertEquals(SiteResult(false, 0, "Δεν υπάρχει σύνδεση"), result.perSite[WebSite.POIOSMEKALESE])
        assertEquals(17, result.trackedNumbers)
        assertEquals(before, WebSources.blockedNumbers(dir, all, 1, t0 + day))
    }

    @Test
    fun changedMarkupKeepsTheOldDataOfThatSiteOnly() {
        val fetcher = FakeFetcher()
        WebSources.syncWith(dir, all, t0, fetcher)

        fetcher.whitePages = { "<html><body><h1>Νέα σελίδα</h1></body></html>" }
        fetcher.pmk = { WebFixtures.PMK_RECENT.replace("306900000106", "306900000107") }
        val result = WebSources.syncWith(dir, all, t0 + day, fetcher)
        assertEquals(SiteResult(false, 0, "Η σελίδα άλλαξε μορφή"), result.perSite[WebSite.WHITE_PAGES])
        assertEquals(SiteResult(true, 6, null), result.perSite[WebSite.POIOSMEKALESE])
        assertEquals(18, result.trackedNumbers)
        assertTrue("2100000007" in WebSources.blockedNumbers(dir, all, 1, t0 + day))
    }

    @Test
    fun parserCrashOrOddExceptionsNeverEscape() {
        val fetcher = FakeFetcher(whitePages = { throw IllegalStateException("boom") }, pmk = { throw SocketTimeoutException() })
        val result = WebSources.syncWith(dir, all, t0, fetcher)
        assertEquals(SiteResult(false, 0, "Απρόσμενο σφάλμα"), result.perSite[WebSite.WHITE_PAGES])
        assertEquals(SiteResult(false, 0, "Η σελίδα δεν απάντησε εγκαίρως"), result.perSite[WebSite.POIOSMEKALESE])
        assertEquals(0, result.trackedNumbers)
    }

    @Test
    fun accumulatesOverDaysAndExpiresOldNumbers() {
        val fetcher = FakeFetcher()
        WebSources.syncWith(dir, all, t0, fetcher)
        fetcher.pmk = { WebFixtures.PMK_RECENT.replace("306900000101", "306900000150") }
        // A month later 6900000101 is gone from the page but still remembered.
        WebSources.syncWith(dir, all, t0 + 30 * day, fetcher)
        assertTrue("6900000101" in WebSources.blockedNumbers(dir, all, 1, t0 + 30 * day))
        assertTrue("6900000150" in WebSources.blockedNumbers(dir, all, 1, t0 + 30 * day))
        // 121 days after it was last seen it is dropped by the next sync.
        val result = WebSources.syncWith(dir, all, t0 + 121 * day, fetcher)
        assertEquals(17, result.trackedNumbers)
        assertFalse("6900000101" in WebSources.blockedNumbers(dir, all, 1, t0 + 121 * day))
    }

    @Test
    fun numberPageUrls() {
        assertEquals("https://www.white-pages.gr/arithmos/6941234567", WebSite.WHITE_PAGES.numberPageUrl("6941234567"))
        assertEquals("https://poiosmekalese.gr/phone/306941234567", WebSite.POIOSMEKALESE.numberPageUrl("6941234567"))
        assertEquals("https://poiosmekalese.gr/phone/442079460000", WebSite.POIOSMEKALESE.numberPageUrl("442079460000"))
    }

    @Test
    fun errorMessages() {
        assertEquals("Σφάλμα HTTP 404", WebSources.errorMessage(HttpStatusException(404)))
        assertEquals("Δεν υπάρχει σύνδεση", WebSources.errorMessage(java.net.ConnectException()))
        assertEquals("Η σελίδα είναι πολύ μεγάλη", WebSources.errorMessage(PageTooLargeException(3)))
        assertEquals("Η σελίδα μεταφέρθηκε", WebSources.errorMessage(RedirectException("x")))
        assertEquals("Σφάλμα δικτύου", WebSources.errorMessage(IOException()))
    }
}
