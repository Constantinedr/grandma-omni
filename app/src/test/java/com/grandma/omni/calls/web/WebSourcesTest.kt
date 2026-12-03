package com.grandma.omni.calls.web

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException
import java.io.InterruptedIOException
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException
import java.nio.file.Files
import java.time.ZoneOffset
import kotlin.random.Random

class WebSourcesTest {

    private val dir: File = Files.createTempDirectory("websources").toFile()
    private val day = 24L * 60 * 60 * 1000
    private val t0 = 1_800_000_000_000L
    private val all = WebSection.values().toSet()
    private val prefix = "https://www.white-pages.gr/arithmos/"

    /** Number pages for the six search-list numbers of [WebFixtures.WHITE_PAGES_HOME], by link spelling. */
    private val numberPages: Map<String, () -> String> = mapOf(
        "2100000008" to { WebFixtures.numberPage("2100000008", listOf(1, 1, 1), dangerPct = 100) },
        "6900000009" to { WebFixtures.numberPage("6900000009", listOf(5, 5)) },
        "2100000012" to { WebFixtures.numberPage("2100000012", listOf(1, 5)) },
        "00447000000013" to { WebFixtures.numberPage("00447000000013", emptyList(), total = 0) },
        "306900000010" to { WebFixtures.numberPage("306900000010", listOf(2, 1)) },
        "2100000011" to { throw HttpStatusException(404) },
    )

    /** The order in which the search-list numbers must be checked. */
    private val checkOrder = listOf("2100000008", "6900000009", "2100000012", "00447000000013", "306900000010", "2100000011")

    @After
    fun cleanUp() {
        Thread.interrupted()
        dir.deleteRecursively()
    }

    /** Serves the fixtures (or the given failures) and records which URLs were requested. */
    private class FakeFetcher(
        var whitePages: () -> String = { WebFixtures.WHITE_PAGES_HOME },
        var pmk: () -> String = { WebFixtures.PMK_RECENT },
        var numberPage: (String) -> String = { throw IOException("no number pages") },
    ) : PageFetcher {
        val requested = ArrayList<String>()
        override fun fetch(url: String): String {
            requested.add(url)
            return when {
                url == WebSite.WHITE_PAGES.pageUrl -> whitePages()
                url == WebSite.POIOSMEKALESE.pageUrl -> pmk()
                url.startsWith("https://www.white-pages.gr/arithmos/") -> numberPage(url.substringAfterLast('/'))
                else -> throw IOException("unexpected url $url")
            }
        }
    }

    /** A clock that only moves when the batch "sleeps". */
    private inner class FakeTime(var now: Long = t0) {
        val sleeps = ArrayList<Long>()
        var interruptAtSleep = -1
        val clock: () -> Long = { now }
        val sleeper = Sleeper { millis ->
            if (sleeps.size == interruptAtSleep) throw InterruptedException()
            sleeps.add(millis)
            now += millis
        }
    }

    private fun pagesFetcher() = FakeFetcher(numberPage = { token -> numberPages.getValue(token)() })

    private fun verify(fetcher: PageFetcher, time: FakeTime, max: Int = 20, minBad: Int = 2, enabled: Set<WebSection> = all, budget: Long = WebSources.BATCH_TIME_BUDGET_MILLIS) =
        WebSources.verifyBatchWith(dir, enabled, minBad, max, fetcher, time.sleeper, time.clock, ZoneOffset.UTC, Random(7), budget)

    private fun store() = WebNumberStore.load(File(dir, WebSources.STORE_FILE))

    private fun numberRequests(fetcher: FakeFetcher) = fetcher.requested.filter { it.startsWith(prefix) }.map { it.removePrefix(prefix) }

    // ---- homepage sync -------------------------------------------------------------------------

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
        // white-pages.gr lists: bad ratings 6900000001, 6900000003; nuisance 6900000005, 2100000006;
        // dangerous 2100000007 (+6900000001); search lists 2100000008, 6900000009, 6900000010,
        // 2100000011, 2100000012, 447000000013. Plus 2100000002 / 6900000004 with good ratings only.
        assertEquals(SiteResult(true, 11, null), result.perSite[WebSite.WHITE_PAGES])
        assertEquals(SiteResult(true, 6, null), result.perSite[WebSite.POIOSMEKALESE])
        assertEquals(19, result.trackedNumbers)
        assertTrue(File(dir, WebSources.STORE_FILE).readText().startsWith("#omni-web-v2\n"))

        // Search-list numbers are not blocked before their page is checked.
        val blocked = WebSources.blockedNumbers(dir, all, 1, t0)
        assertEquals(
            setOf("6900000001", "6900000003", "6900000005", "2100000006", "2100000007", "6900000101", "2100000102", "2100000105"),
            blocked,
        )

        // 6900000001 has 2 distinct bad reviews (500000001 appears in two lists), 2100000007 has 2.
        assertEquals(setOf("6900000001", "2100000007", "6900000101", "2100000105"), WebSources.blockedNumbers(dir, all, 2, t0))
        assertEquals(setOf("6900000101"), WebSources.blockedNumbers(dir, all, 3, t0))

        assertEquals("white-pages.gr", WebSources.describe(dir, "6900000001"))
        assertEquals("poiosmekalese.gr", WebSources.describe(dir, "+30 690 000 0101"))
        assertNull(WebSources.describe(dir, "6999999999"))
    }

    @Test
    fun goodRecentRatingsAreRecordedEvenIfThatListIsOff() {
        WebSources.syncWith(dir, setOf(WebSection.WP_DANGEROUS), t0, FakeFetcher())
        val s = store()
        assertEquals(setOf("500000003"), s.records.getValue("2100000002").goodIds)
        assertEquals(setOf("500000005"), s.records.getValue("6900000004").goodIds)
        assertEquals(setOf("500000006"), s.records.getValue("6900000004").neutralIds)
        // The bad recent ratings are not recorded (list off), the dangerous list is.
        assertFalse("6900000003" in s.records)
        assertEquals(setOf("2100000007", "6900000001"), WebSources.blockedNumbers(dir, all, 1, t0))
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
        assertEquals(19, result.trackedNumbers)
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
        assertEquals(20, result.trackedNumbers)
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
        assertEquals(19, result.trackedNumbers)
        assertFalse("6900000101" in WebSources.blockedNumbers(dir, all, 1, t0 + 121 * day))
    }

    // ---- number-page checks ----------------------------------------------------------------------

    @Test
    fun checksSearchListNumbersInOrderPolitelyAndBlocksOnlyBadOnes() {
        WebSources.syncWith(dir, all, t0, FakeFetcher())
        val fetcher = pagesFetcher()
        val time = FakeTime()
        val result = verify(fetcher, time)

        assertEquals(checkOrder, numberRequests(fetcher))
        assertEquals(numberRequests(fetcher).size, fetcher.requested.size) // nothing else was fetched
        assertEquals(VerifyBatchResult(6, 6, 0, 0, VerifyStop.QUEUE_EMPTY, null), result)
        assertFalse(result.shouldContinue)
        assertEquals(6, time.sleeps.size)
        assertTrue(time.sleeps.toString(), time.sleeps.all { it in 8_000L..15_000L })

        // Blocked: 2100000008 (3 bad) and 6900000010 (2 bad); not: good, mixed, unrated, gone.
        val blocked = WebSources.blockedNumbers(dir, all, 2, time.now)
        assertTrue("2100000008" in blocked)
        assertTrue("6900000010" in blocked)
        for (n in listOf("6900000009", "2100000012", "447000000013", "2100000011")) assertFalse(n, n in blocked)
        assertTrue("2100000008" in WebSources.blockedNumbers(dir, all, 3, time.now))
        assertFalse("6900000010" in WebSources.blockedNumbers(dir, all, 3, time.now))

        val s = store()
        assertEquals(CheckStatus.GONE, s.records.getValue("2100000011").verification?.status)
        assertEquals(Verification(t0 + time.sleeps.take(4).sum(), CheckStatus.OK, 0, 0, 0, 0, 0), s.records.getValue("447000000013").verification)

        val status = WebSources.verificationStatusIn(dir, all, 2, time.now, ZoneOffset.UTC)
        assertEquals(VerificationStatus(checked = 6, bad = 2, pending = 0, lookupsToday = 6, pausedUntil = null, pauseReason = null), status)
        assertEquals(1, WebSources.verificationStatusIn(dir, all, 3, time.now, ZoneOffset.UTC).bad)

        // Nothing is checked twice.
        val again = pagesFetcher()
        assertEquals(VerifyStop.QUEUE_EMPTY, verify(again, FakeTime(time.now)).stop)
        assertTrue(again.requested.isEmpty())
    }

    @Test
    fun batchLimitThenTheNextBatchContinues() {
        WebSources.syncWith(dir, all, t0, FakeFetcher())
        val time = FakeTime()
        val first = pagesFetcher()
        val r1 = verify(first, time, max = 2)
        assertEquals(VerifyStop.BATCH_LIMIT, r1.stop)
        assertEquals(2, r1.lookups)
        assertEquals(4, r1.pending)
        assertTrue(r1.shouldContinue)

        val second = pagesFetcher()
        val r2 = verify(second, time)
        assertEquals(checkOrder.drop(2), numberRequests(second))
        assertEquals(VerifyStop.QUEUE_EMPTY, r2.stop)
    }

    @Test
    fun timeBudgetEndsTheBatch() {
        WebSources.syncWith(dir, all, t0, FakeFetcher())
        val time = FakeTime()
        val slow = Sleeper { time.now += 10_000 }
        val r = WebSources.verifyBatchWith(dir, all, 2, 20, pagesFetcher(), slow, time.clock, ZoneOffset.UTC, Random(1), 20_000)
        assertEquals(VerifyStop.BATCH_LIMIT, r.stop)
        assertEquals(2, r.lookups)
        assertTrue(r.shouldContinue)
    }

    @Test
    fun dailyCapOf80Lookups() {
        WebSources.syncWith(dir, all, t0, FakeFetcher())
        val file = File(dir, WebSources.STORE_FILE)
        val s = store()
        s.lookupDay = WebSources.epochDay(t0, ZoneOffset.UTC)
        s.lookupCount = WebSources.MAX_LOOKUPS_PER_DAY - 1
        s.save(file)

        val time = FakeTime()
        val fetcher = pagesFetcher()
        val r = verify(fetcher, time)
        assertEquals(VerifyStop.DAILY_CAP, r.stop)
        assertEquals(1, r.lookups)
        assertEquals(5, r.pending)
        assertFalse(r.shouldContinue)
        assertEquals(WebSources.MAX_LOOKUPS_PER_DAY, store().lookupsOn(WebSources.epochDay(time.now, ZoneOffset.UTC)))

        // Still capped later the same day; the next calendar day it goes on.
        assertEquals(VerifyStop.DAILY_CAP, verify(pagesFetcher(), FakeTime(t0 + 60_000)).stop)
        val nextDay = FakeTime(t0 + day)
        val next = pagesFetcher()
        assertEquals(VerifyStop.QUEUE_EMPTY, verify(next, nextDay).stop)
        assertEquals(checkOrder.drop(1), numberRequests(next))
    }

    @Test
    fun aStoppedWorkerLosesNothing() {
        WebSources.syncWith(dir, all, t0, FakeFetcher())
        val time = FakeTime()
        time.interruptAtSleep = 2 // stopped while waiting before the third lookup
        val first = pagesFetcher()
        val r = verify(first, time)
        assertTrue(Thread.interrupted()) // the interrupt is passed on to the worker
        assertEquals(VerifyStop.INTERRUPTED, r.stop)
        assertEquals(2, r.lookups)
        val s = store()
        assertNotNull(s.records.getValue("2100000008").verification)
        assertNotNull(s.records.getValue("6900000009").verification)
        assertNull(s.records.getValue("2100000012").verification)

        // Stopped during a download: that number simply stays in the queue.
        val second = FakeFetcher(numberPage = { throw InterruptedIOException() })
        val r2 = verify(second, FakeTime(time.now))
        Thread.interrupted()
        assertEquals(VerifyStop.INTERRUPTED, r2.stop)
        assertNull(store().records.getValue("2100000012").failedAt)

        val third = pagesFetcher()
        verify(third, FakeTime(time.now))
        assertEquals(checkOrder.drop(2), numberRequests(third))
    }

    private fun assertPausesFor7Days(block: () -> String, reason: String) {
        WebSources.syncWith(dir, all, t0, FakeFetcher())
        val time = FakeTime()
        val fetcher = FakeFetcher(numberPage = { block() })
        val r = verify(fetcher, time)
        assertEquals(VerifyStop.BLOCKED, r.stop)
        assertEquals(1, r.lookups)
        assertEquals(time.now + WebSources.PAUSE_MILLIS, r.pausedUntil)
        assertFalse(r.shouldContinue)

        val status = WebSources.verificationStatusIn(dir, all, 2, time.now, ZoneOffset.UTC)
        assertEquals(r.pausedUntil, status.pausedUntil)
        assertEquals(reason, status.pauseReason)
        assertEquals(6, status.pending)

        // Paused: no request at all, even days later.
        val paused = pagesFetcher()
        val r2 = verify(paused, FakeTime(time.now + 6 * day))
        assertEquals(VerifyStop.PAUSED, r2.stop)
        assertTrue(paused.requested.isEmpty())

        // After 7 days the checks resume where they stopped.
        val resumed = pagesFetcher()
        verify(resumed, FakeTime(time.now + WebSources.PAUSE_MILLIS + 1), max = 1)
        assertEquals(listOf("2100000008"), numberRequests(resumed))
        assertNull(WebSources.verificationStatusIn(dir, all, 2, time.now + WebSources.PAUSE_MILLIS + 1, ZoneOffset.UTC).pausedUntil)
    }

    @Test
    fun http429Pauses() = assertPausesFor7Days({ throw HttpStatusException(429) }, WebSources.PAUSE_TOO_MANY)

    @Test
    fun http403Pauses() = assertPausesFor7Days({ throw HttpStatusException(403) }, WebSources.PAUSE_FORBIDDEN)

    @Test
    fun http503Pauses() = assertPausesFor7Days({ throw HttpStatusException(503) }, WebSources.PAUSE_UNAVAILABLE)

    @Test
    fun captchaPagePauses() = assertPausesFor7Days({ WebFixtures.CAPTCHA_PAGE }, WebSources.PAUSE_CAPTCHA)

    @Test
    fun captchaRedirectPauses() = assertPausesFor7Days(
        { throw RedirectRefusedException("https://www.white-pages.gr/captcha/?back=1") }, WebSources.PAUSE_CAPTCHA,
    )

    @Test
    fun otherRefusedRedirectsMeanNoPage() {
        WebSources.syncWith(dir, all, t0, FakeFetcher())
        val fetcher = FakeFetcher(numberPage = { throw RedirectRefusedException("https://www.white-pages.gr/complaint/123") })
        val r = verify(fetcher, FakeTime(), max = 1)
        assertEquals(1, r.checked)
        assertEquals(CheckStatus.GONE, store().records.getValue("2100000008").verification?.status)
    }

    @Test
    fun threeNetworkFailuresInARowStopTheBatchAndKeepTheNumbersQueued() {
        WebSources.syncWith(dir, all, t0, FakeFetcher())
        val time = FakeTime()
        val failing = FakeFetcher(numberPage = { throw SocketTimeoutException() })
        val r = verify(failing, time)
        assertEquals(VerifyStop.FAILURES, r.stop)
        assertEquals(3, r.lookups)
        assertEquals(3, r.failed)
        assertEquals(6, r.pending)
        assertFalse(r.shouldContinue)
        assertEquals(checkOrder.take(3), numberRequests(failing))

        // The next batch moves on to the others; the failed ones wait a few hours.
        val next = pagesFetcher()
        assertEquals(VerifyStop.QUEUE_EMPTY, verify(next, time).stop)
        assertEquals(checkOrder.drop(3), numberRequests(next))
        val later = pagesFetcher()
        verify(later, FakeTime(time.now + WebNumberStore.FAILURE_BACKOFF_MILLIS))
        assertEquals(checkOrder.take(3), numberRequests(later))
    }

    @Test
    fun unreadablePagesStopTheBatch() {
        WebSources.syncWith(dir, all, t0, FakeFetcher())
        val r = verify(FakeFetcher(numberPage = { "<html><body>Κάτι άλλο</body></html>" }), FakeTime())
        assertEquals(VerifyStop.MARKUP_CHANGED, r.stop)
        assertEquals(3, r.lookups)
        assertEquals(0, r.checked)
    }

    @Test
    fun nothingToCheckWithoutSearchLists() {
        WebSources.syncWith(dir, all, t0, FakeFetcher())
        val fetcher = pagesFetcher()
        val rated = all.filter { it.ratingBased }.toSet()
        val r = verify(fetcher, FakeTime(), enabled = rated)
        assertEquals(VerifyStop.DISABLED, r.stop)
        assertEquals(0, r.pending)
        assertTrue(fetcher.requested.isEmpty())
        assertEquals(0, WebSources.verificationStatusIn(dir, rated, 2, t0, ZoneOffset.UTC).pending)
        // With the lists on again, the queue is served normally.
        assertEquals(6, verify(pagesFetcher(), FakeTime(), enabled = all).lookups)
    }

    @Test
    fun verificationStatusWithoutAnyFile() {
        assertEquals(VerificationStatus(0, 0, 0, 0, null, null), WebSources.verificationStatus(dir, all, 2, t0))
    }

    @Test
    fun onlyNumberPagesMayBeFetched() {
        assertTrue(WebSources.isNumberPageUrl(URL("https://www.white-pages.gr/arithmos/2101234567")))
        assertTrue(WebSources.isNumberPageUrl(URL("https://white-pages.gr/arithmos/306941234567")))
        for (bad in listOf(
            "https://www.white-pages.gr/captcha/?r=1",
            "https://www.white-pages.gr/complaint/2101234567",
            "https://www.white-pages.gr/vRest/x",
            "https://www.white-pages.gr/arithmos/2101234567/p/2",
            "https://www.white-pages.gr/arithmos/2101234567?page=2",
            "https://www.white-pages.gr/",
            "http://www.white-pages.gr/arithmos/2101234567",
            "https://example.com/arithmos/2101234567",
        )) {
            assertFalse(bad, WebSources.isNumberPageUrl(URL(bad)))
        }
    }

    // ---- misc ------------------------------------------------------------------------------------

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
