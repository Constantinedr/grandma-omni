package com.grandma.omni.calls.web

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class WebNumberStoreTest {

    private val day = 24L * 60 * 60 * 1000
    private val t0 = 1_800_000_000_000L
    private val all = WebSection.values().toSet()

    private fun wp(section: WebSection, number: String, id: String?, bad: Boolean = true) =
        WebEntry(section, number, bad, evidenceId = id)

    private fun rating(number: String, id: String, kind: RatingKind) =
        WebEntry(WebSection.WP_RECENT_RATINGS_BAD, number, kind == RatingKind.BAD, evidenceId = id, kind = kind)

    private fun pmk(number: String, label: String?, reviews: Int?) =
        WebEntry(WebSection.PMK_RECENT_BAD, number, RatingLabels.isBad(label), label = label, reviewCount = reviews)

    private fun plain(section: WebSection, number: String, position: Int? = null, href: String? = null) =
        WebEntry(section, number, bad = false, position = position, href = href)

    private fun checked(store: WebNumberStore, number: String, at: Long, bad: Int, good: Int, neutral: Int = 0) {
        store.records.getValue(number).verification =
            Verification(at, CheckStatus.OK, bad, good, neutral, bad + good + neutral, null)
    }

    @Test
    fun mergeAccumulatesAcrossSyncs() {
        val store = WebNumberStore()
        assertEquals(2, store.merge(listOf(
            wp(WebSection.WP_DANGEROUS, "6900000001", "1"),
            pmk("6900000002", "Επικίνδυνη", 3),
        ), t0))
        store.merge(listOf(
            wp(WebSection.WP_NUISANCE, "6900000001", "2"),
            pmk("6900000002", "Ουδέτερη", 4),
        ), t0 + day)

        val a = store.records.getValue("6900000001")
        assertEquals(t0, a.firstSeen)
        assertEquals(t0 + day, a.lastSeen)
        assertEquals(mapOf(WebSection.WP_DANGEROUS to t0, WebSection.WP_NUISANCE to t0 + day), a.sections)
        assertEquals(setOf("1", "2"), a.evidence.keys)

        // poiosmekalese.gr: the latest card replaces label and count.
        val b = store.records.getValue("6900000002")
        assertEquals("Ουδέτερη", b.pmkLabel)
        assertEquals(4, b.pmkReviews)
        assertFalse("6900000002" in store.blockedNumbers(all, 1, t0 + day))
    }

    @Test
    fun goodAndNeutralRatingsAreRecordedWithoutListingTheNumber() {
        val store = WebNumberStore()
        val recorded = store.merge(listOf(
            rating("2100000002", "9", RatingKind.GOOD),
            rating("2100000002", "10", RatingKind.NEUTRAL),
            rating("2100000002", "9", RatingKind.GOOD),
            WebEntry(WebSection.WP_RECENT_RATINGS_BAD, "2100000003", false, evidenceId = null, kind = RatingKind.GOOD),
        ), t0)
        assertEquals(0, recorded)
        val rec = store.records.getValue("2100000002")
        assertEquals(setOf("9"), rec.goodIds)
        assertEquals(setOf("10"), rec.neutralIds)
        assertTrue(rec.sections.isEmpty())
        assertFalse("2100000003" in store.records) // no id: nothing to count
        assertNull(store.describe("2100000002"))
    }

    @Test
    fun moreGoodThanBadEvidenceIsNeverBlocked() {
        val store = WebNumberStore()
        store.merge(listOf(
            wp(WebSection.WP_DANGEROUS, "6900000001", "1"),
            rating("6900000001", "2", RatingKind.GOOD),
            rating("6900000001", "3", RatingKind.GOOD),
        ), t0)
        assertFalse("6900000001" in store.blockedNumbers(all, 1, t0))
        store.merge(listOf(
            rating("6900000001", "4", RatingKind.BAD),
            wp(WebSection.WP_NUISANCE, "6900000001", "5"),
        ), t0 + day)
        // 3 bad (1, 4, 5) > 2 good.
        assertTrue("6900000001" in store.blockedNumbers(all, 3, t0 + day))
        // A checked page with more good reviews wins too.
        checked(store, "6900000001", t0 + day, bad = 3, good = 7)
        assertFalse("6900000001" in store.blockedNumbers(all, 1, t0 + day))
    }

    @Test
    fun evidenceIdsAreDedupedAcrossSectionsAndSyncs() {
        val store = WebNumberStore()
        store.merge(listOf(
            wp(WebSection.WP_RECENT_RATINGS_BAD, "6900000001", "100"),
            wp(WebSection.WP_RECENT_RATINGS_BAD, "6900000001", "101"),
            wp(WebSection.WP_DANGEROUS, "6900000001", "100"), // same review shown in the dangerous list
        ), t0)
        store.merge(listOf(wp(WebSection.WP_RECENT_RATINGS_BAD, "6900000001", "101")), t0 + day)
        val rec = store.records.getValue("6900000001")
        assertEquals(setOf("100", "101"), rec.evidence.keys)
        assertEquals(setOf(WebSection.WP_RECENT_RATINGS_BAD, WebSection.WP_DANGEROUS), rec.evidence.getValue("100"))
        assertTrue("6900000001" in store.blockedNumbers(all, 2, t0 + day))
        assertFalse("6900000001" in store.blockedNumbers(all, 3, t0 + day))
    }

    @Test
    fun evidenceIdsAreCappedKeepingTheNewest() {
        val store = WebNumberStore()
        store.merge((1..60).map { wp(WebSection.WP_DANGEROUS, "6900000001", it.toString()) }, t0)
        store.merge((1..60).map { rating("6900000001", (1000 + it).toString(), RatingKind.GOOD) }, t0)
        val rec = store.records.getValue("6900000001")
        assertEquals(WebNumberStore.MAX_EVIDENCE_IDS, rec.evidence.size)
        assertEquals((11..60).map { it.toString() }.toSet(), rec.evidence.keys)
        assertEquals((1011..1060).map { it.toString() }.toSet(), rec.goodIds)
    }

    @Test
    fun thresholdAndSectionToggles() {
        val store = WebNumberStore()
        store.merge(listOf(
            // 6900000001: 2 bad reviews from the dangerous list, 1 from recent ratings.
            wp(WebSection.WP_DANGEROUS, "6900000001", "1"),
            wp(WebSection.WP_DANGEROUS, "6900000001", "2"),
            wp(WebSection.WP_RECENT_RATINGS_BAD, "6900000001", "3"),
            // 6900000002: in the nuisance list without a review id (still counts as one).
            wp(WebSection.WP_NUISANCE, "6900000002", null),
            // poiosmekalese.gr cards.
            pmk("6900000003", "Επικίνδυνη", 5),
            pmk("6900000004", "Ουδέτερη", 50),
            pmk("6900000005", "Τηλεμάρκετινγκ", null),
            // Search lists: candidates only.
            plain(WebSection.WP_MOST_SEARCHED, "2100000006"),
            plain(WebSection.WP_RECENTLY_ADDED, "2100000007"),
            plain(WebSection.WP_RECENTLY_SEARCHED, "2100000008"),
        ), t0)
        val now = t0 + day

        assertEquals(
            setOf("6900000001", "6900000002", "6900000003", "6900000005"),
            store.blockedNumbers(all, 1, now),
        )
        assertEquals(setOf("6900000001", "6900000003"), store.blockedNumbers(all, 3, now))
        assertEquals(setOf("6900000003"), store.blockedNumbers(all, 4, now))

        // Only the dangerous list: 2 ids count, the recent-rating id does not.
        assertEquals(setOf("6900000001"), store.blockedNumbers(setOf(WebSection.WP_DANGEROUS), 2, now))
        assertEquals(emptySet<String>(), store.blockedNumbers(setOf(WebSection.WP_DANGEROUS), 3, now))
        assertEquals(setOf("6900000001"), store.blockedNumbers(setOf(WebSection.WP_RECENT_RATINGS_BAD), 1, now))
        assertEquals(setOf("6900000002"), store.blockedNumbers(setOf(WebSection.WP_NUISANCE), 1, now))

        // poiosmekalese.gr only.
        assertEquals(setOf("6900000003", "6900000005"), store.blockedNumbers(setOf(WebSection.PMK_RECENT_BAD), 1, now))
        assertEquals(setOf("6900000003"), store.blockedNumbers(setOf(WebSection.PMK_RECENT_BAD), 5, now))
        assertEquals(emptySet<String>(), store.blockedNumbers(setOf(WebSection.PMK_RECENT_BAD), 6, now))

        // Checked search-list numbers: blocked only with enough bad reviews on their page.
        checked(store, "2100000006", now, bad = 3, good = 1)
        checked(store, "2100000007", now, bad = 1, good = 0)
        checked(store, "2100000008", now, bad = 2, good = 2)
        val searchLists = setOf(WebSection.WP_MOST_SEARCHED, WebSection.WP_RECENTLY_ADDED, WebSection.WP_RECENTLY_SEARCHED)
        assertEquals(setOf("2100000006", "2100000007"), store.blockedNumbers(searchLists, 1, now))
        assertEquals(setOf("2100000006"), store.blockedNumbers(searchLists, 2, now))
        assertEquals(setOf("2100000006"), store.blockedNumbers(searchLists, 3, now))
        assertEquals(emptySet<String>(), store.blockedNumbers(searchLists, 4, now))
        assertEquals(setOf("2100000006"), store.blockedNumbers(setOf(WebSection.WP_MOST_SEARCHED), 1, now))
        assertEquals(emptySet<String>(), store.blockedNumbers(setOf(WebSection.WP_DANGEROUS), 1, now) - "6900000001")

        assertEquals(emptySet<String>(), store.blockedNumbers(emptySet(), 1, now))
    }

    @Test
    fun verdictFollowsTheThreshold() {
        fun v(bad: Int, good: Int, neutral: Int = 0) = Verification(t0, CheckStatus.OK, bad, good, neutral)
        val two = BlockRules(all, 2)
        assertEquals(NumberVerdict.BAD, two.verdict(v(2, 1)))
        assertEquals(NumberVerdict.MIXED, two.verdict(v(1, 0)))
        assertEquals(NumberVerdict.MIXED, two.verdict(v(2, 2)))
        assertEquals(NumberVerdict.GOOD, two.verdict(v(1, 3)))
        assertEquals(NumberVerdict.UNRATED, two.verdict(v(0, 0, 4)))
        assertEquals(NumberVerdict.UNRATED, two.verdict(Verification(t0, CheckStatus.GONE)))
        assertEquals(NumberVerdict.BAD, BlockRules(all, 1).verdict(v(1, 0)))
        assertEquals(NumberVerdict.MIXED, BlockRules(all, 3).verdict(v(2, 1)))
    }

    @Test
    fun minBadReviewsIsClampedTo1Through10() {
        val store = WebNumberStore()
        store.merge(listOf(pmk("6900000001", "Επικίνδυνη", 1), pmk("6900000002", "Επικίνδυνη", 10)), t0)
        assertEquals(setOf("6900000001", "6900000002"), store.blockedNumbers(all, 0, t0))
        assertEquals(setOf("6900000001", "6900000002"), store.blockedNumbers(all, -5, t0))
        assertEquals(setOf("6900000002"), store.blockedNumbers(all, 99, t0))
    }

    @Test
    fun checkQueueOrderListThenNewestPageThenPosition() {
        val store = WebNumberStore()
        store.merge(listOf(
            plain(WebSection.WP_RECENTLY_ADDED, "2100000031", 0),
            plain(WebSection.WP_RECENTLY_SEARCHED, "2100000021", 1),
            plain(WebSection.WP_RECENTLY_SEARCHED, "2100000022", 0),
            plain(WebSection.WP_MOST_SEARCHED, "2100000012", 1),
            plain(WebSection.WP_MOST_SEARCHED, "2100000011", 0),
        ), t0)
        // A newer page of "recently added" comes after the older searched lists but before older added ones.
        store.merge(listOf(plain(WebSection.WP_RECENTLY_ADDED, "2100000032", 0)), t0 + day)
        // Already blocked by a rated list: not checked.
        store.merge(listOf(wp(WebSection.WP_DANGEROUS, "2100000013", "1"), plain(WebSection.WP_MOST_SEARCHED, "2100000013", 2)), t0)

        val queue = store.checkQueue(BlockRules(all, 1), t0 + day).map { it.number }
        assertEquals(listOf("2100000011", "2100000012", "2100000022", "2100000021", "2100000032", "2100000031"), queue)
        // With a higher threshold the dangerous-list number is no longer blocked, so it needs a check.
        assertTrue("2100000013" in store.checkQueue(BlockRules(all, 2), t0 + day).map { it.number })
        // Disabled lists are not checked.
        val onlyAdded = BlockRules(setOf(WebSection.WP_RECENTLY_ADDED), 1)
        assertEquals(listOf("2100000032", "2100000031"), store.checkQueue(onlyAdded, t0 + day).map { it.number })
        assertTrue(store.checkQueue(BlockRules(setOf(WebSection.WP_DANGEROUS), 1), t0).isEmpty())
    }

    @Test
    fun recheckOnlyWhenSeenAgainMoreThan30DaysAfterTheCheck() {
        val rules = BlockRules(all, 2)
        val store = WebNumberStore()
        store.merge(listOf(plain(WebSection.WP_RECENTLY_ADDED, "2100000001"), plain(WebSection.WP_RECENTLY_ADDED, "2100000002")), t0)
        checked(store, "2100000001", t0, bad = 0, good = 1)
        checked(store, "2100000002", t0, bad = 4, good = 0) // BAD: never checked again
        assertTrue(store.checkQueue(rules, t0).isEmpty())

        store.merge(listOf(plain(WebSection.WP_RECENTLY_ADDED, "2100000001"), plain(WebSection.WP_RECENTLY_ADDED, "2100000002")), t0 + 10 * day)
        assertTrue(store.checkQueue(rules, t0 + 40 * day).isEmpty()) // seen again, but only 10 days after the check

        store.merge(listOf(plain(WebSection.WP_RECENTLY_ADDED, "2100000001"), plain(WebSection.WP_RECENTLY_ADDED, "2100000002")), t0 + 31 * day)
        assertEquals(listOf("2100000001"), store.checkQueue(rules, t0 + 31 * day).map { it.number })
    }

    @Test
    fun failedNumbersWaitBeforeTheNextTry() {
        val rules = BlockRules(all, 1)
        val store = WebNumberStore()
        store.merge(listOf(plain(WebSection.WP_MOST_SEARCHED, "2100000001")), t0)
        store.records.getValue("2100000001").failedAt = t0
        assertTrue(store.checkQueue(rules, t0 + 60_000).isEmpty())
        assertEquals(1, store.checkQueue(rules, t0 + 60_000, ignoreBackoff = true).size)
        assertEquals(1, store.checkQueue(rules, t0 + WebNumberStore.FAILURE_BACKOFF_MILLIS).size)
    }

    @Test
    fun numbersNotSeenFor120DaysExpireExceptCheckedBadOnes() {
        val store = WebNumberStore()
        store.merge(listOf(wp(WebSection.WP_DANGEROUS, "2100000001", "1")), t0)
        store.merge(listOf(plain(WebSection.WP_MOST_SEARCHED, "2100000003")), t0)
        checked(store, "2100000003", t0, bad = 1, good = 0) // bad page: kept forever
        store.merge(listOf(plain(WebSection.WP_MOST_SEARCHED, "2100000004")), t0)
        checked(store, "2100000004", t0, bad = 1, good = 1) // not bad: expires
        store.merge(listOf(wp(WebSection.WP_DANGEROUS, "2100000002", "2")), t0 + 10 * day)

        assertEquals(0, store.prune(t0 + 120 * day)) // exactly 120 days old is kept
        assertEquals(4, store.size)

        val at = t0 + 120 * day + 1
        assertEquals(setOf("2100000002", "2100000003"), store.blockedNumbers(all, 1, at)) // ignored even before pruning
        assertEquals(2, store.prune(at))
        assertEquals(setOf("2100000002", "2100000003"), store.records.keys)
        // Years later only the checked-bad number is left.
        assertEquals(1, store.prune(t0 + 5000 * day))
        assertEquals(setOf("2100000003"), store.records.keys)
    }

    @Test
    fun storeIsCappedDroppingOldestFirstButNeverCheckedBadOnes() {
        val store = WebNumberStore()
        val n = WebNumberStore.MAX_NUMBERS + 5
        for (i in 0 until n) {
            store.merge(listOf(plain(WebSection.WP_RECENTLY_ADDED, (2_100_000_000L + i).toString())), t0 + i * 1000L)
        }
        checked(store, "2100000001", t0, bad = 2, good = 0) // among the oldest, but pinned
        assertEquals(5, store.prune(t0 + n * 1000L))
        assertEquals(WebNumberStore.MAX_NUMBERS, store.size)
        assertTrue("2100000001" in store.records)
        for (i in listOf(0, 2, 3, 4, 5)) assertFalse((2_100_000_000L + i).toString() in store.records)
        assertTrue((2_100_000_006L).toString() in store.records)

        // More pinned numbers than the cap: all of them stay.
        val small = WebNumberStore()
        for (i in 0 until 5) {
            val number = (6_900_000_000L + i).toString()
            small.merge(listOf(plain(WebSection.WP_MOST_SEARCHED, number)), t0)
            checked(small, number, t0, bad = 1, good = 0)
        }
        small.merge(listOf(plain(WebSection.WP_MOST_SEARCHED, "2100000099")), t0 + day)
        assertEquals(1, small.prune(t0 + day, maxNumbers = 3))
        assertEquals(5, small.size)
    }

    @Test
    fun tsvRoundTrip() {
        val store = WebNumberStore()
        store.merge(listOf(
            wp(WebSection.WP_DANGEROUS, "6900000001", "500000001"),
            wp(WebSection.WP_RECENT_RATINGS_BAD, "6900000001", "500000001"),
            wp(WebSection.WP_NUISANCE, "6900000001", "500000002"),
            rating("6900000001", "500000003", RatingKind.GOOD),
            rating("6900000001", "500000004", RatingKind.NEUTRAL),
            pmk("2100000002", "Επικίνδυνη", 14),
            pmk("6900000003", null, null),
            plain(WebSection.WP_RECENTLY_SEARCHED, "447000000004", 3, "00447000000004"),
        ), t0)
        store.merge(listOf(plain(WebSection.WP_MOST_SEARCHED, "6900000001", 0, "306900000001")), t0 + day)
        store.records.getValue("447000000004").verification = Verification(t0 + day, CheckStatus.OK, 5, 1, 2, 8, 70)
        store.records.getValue("6900000003").failedAt = t0 + 5
        store.lookupDay = 20_000
        store.lookupCount = 12
        store.pauseUntil = t0 + 7 * day
        store.pauseReason = "το white-pages.gr ζήτησε έλεγχο CAPTCHA"

        val text = store.toTsv()
        assertTrue(text.startsWith(WebNumberStore.HEADER + "\n#meta\t"))
        val copy = WebNumberStore.parseTsv(text)
        assertEquals(text, copy.toTsv())
        assertEquals(store.records.keys, copy.records.keys)
        val a = copy.records.getValue("6900000001")
        assertEquals(t0, a.firstSeen)
        assertEquals(t0 + day, a.lastSeen)
        assertEquals(setOf(WebSection.WP_DANGEROUS, WebSection.WP_RECENT_RATINGS_BAD), a.evidence.getValue("500000001"))
        assertEquals(setOf("500000003"), a.goodIds)
        assertEquals(setOf("500000004"), a.neutralIds)
        assertEquals("306900000001", a.href)
        assertEquals(mapOf(WebSection.WP_MOST_SEARCHED to 0), a.positions)
        assertEquals(t0 + day, a.sections[WebSection.WP_MOST_SEARCHED])
        val b = copy.records.getValue("2100000002")
        assertEquals("Επικίνδυνη", b.pmkLabel)
        assertEquals(14, b.pmkReviews)
        assertNull(copy.records.getValue("6900000003").pmkLabel)
        assertEquals(t0 + 5, copy.records.getValue("6900000003").failedAt)
        assertEquals(Verification(t0 + day, CheckStatus.OK, 5, 1, 2, 8, 70), copy.records.getValue("447000000004").verification)
        assertEquals("00447000000004", copy.records.getValue("447000000004").pageToken)
        assertEquals(20_000L, copy.lookupDay)
        assertEquals(12, copy.lookupCount)
        assertEquals(t0 + 7 * day, copy.pauseUntil)
        assertEquals("το white-pages.gr ζήτησε έλεγχο CAPTCHA", copy.pauseReason)
        assertEquals(store.blockedNumbers(all, 2, t0 + day), copy.blockedNumbers(all, 2, t0 + day))
    }

    @Test
    fun version1FileIsUpgradedInPlace() {
        // A file written by the first version of the app (7 fields, no meta line).
        val v1 = listOf(
            "#omni-web-v1",
            "6900000001\t$t0\t$t0\twd=$t0,wr=$t0\t530000001=wd+wr,530000002=wd\t\t",
            "2100000002\t$t0\t$t0\tpb=$t0\t\t14\tΕπικίνδυνη",
            "2100000003\t$t0\t$t0\twa=$t0\t\t\t",
            "2100000004\t$t0\t$t0\twm=$t0\t\t\t",
            "",
        ).joinToString("\n")
        val store = WebNumberStore.parseTsv(v1)
        assertEquals(setOf("6900000001", "2100000002", "2100000003", "2100000004"), store.records.keys)
        assertEquals(0, store.lookupCount)
        assertEquals(0L, store.pauseUntil)
        // Rated data blocks as before; search-list numbers now wait for a check instead.
        assertEquals(setOf("6900000001", "2100000002"), store.blockedNumbers(all, 2, t0))
        val queue = store.checkQueue(BlockRules(all, 2), t0)
        assertEquals(listOf("2100000004", "2100000003"), queue.map { it.number })
        assertEquals("2100000003", queue[1].pageToken) // no link spelling yet: the number itself
        val upgraded = store.toTsv()
        assertTrue(upgraded.startsWith("#omni-web-v2\n"))
        assertEquals(upgraded, WebNumberStore.parseTsv(upgraded).toTsv())

        val dir = Files.createTempDirectory("webstore").toFile()
        try {
            val file = File(dir, WebSources.STORE_FILE)
            file.writeText(v1)
            assertEquals(setOf("6900000001", "2100000002"), WebSources.blockedNumbers(dir, all, 2, t0))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun dailyLookupCounter() {
        val store = WebNumberStore()
        assertEquals(0, store.lookupsOn(100))
        store.countLookup(100)
        store.countLookup(100)
        assertEquals(2, store.lookupsOn(100))
        assertEquals(0, store.lookupsOn(101))
        store.countLookup(101)
        assertEquals(1, store.lookupsOn(101))
        assertEquals(0, store.lookupsOn(100))
    }

    @Test
    fun saveAndLoadThroughAFile() {
        val dir = Files.createTempDirectory("webstore").toFile()
        try {
            val file = File(dir, WebSources.STORE_FILE)
            val store = WebNumberStore()
            store.merge(listOf(pmk("6900000001", "Απάτη", 2)), t0)
            store.save(file)
            store.merge(listOf(pmk("6900000002", "Απάτη", 2)), t0) // overwrite an existing file
            store.save(file)
            assertFalse(File(dir, WebSources.STORE_FILE + ".tmp").exists())
            assertEquals(setOf("6900000001", "6900000002"), WebNumberStore.load(file).records.keys)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun corruptOrUnknownFilesGiveAnEmptyStore() {
        assertEquals(0, WebNumberStore.parseTsv("").size)
        assertEquals(0, WebNumberStore.parseTsv("garbage\u0000\u0001\n6900000001\t1\t2").size)
        assertEquals(0, WebNumberStore.parseTsv("#omni-web-v99\n6900000001\t1\t2\t\t\t\t").size)
        val dir = Files.createTempDirectory("webstore").toFile()
        try {
            val file = File(dir, WebSources.STORE_FILE)
            assertEquals(0, WebNumberStore.load(file).size) // missing
            file.writeBytes(byteArrayOf(0x00, 0xFF.toByte(), 0x13, 0x37, 0x0A, 0x09))
            assertEquals(0, WebNumberStore.load(file).size)
            assertEquals(emptySet<String>(), WebSources.blockedNumbers(dir, all, 1, t0))
            assertNull(WebSources.describe(dir, "6900000001"))
            File(dir, "folder-as-file").mkdirs()
            assertEquals(0, WebNumberStore.load(File(dir, "folder-as-file")).size)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun malformedLinesAndFieldsAreSkipped() {
        val text = listOf(
            WebNumberStore.HEADER,
            "#meta\tday=x\tlookups=-4\tpause=nope\tunknown=1",
            "6900000001\t$t0\t$t0\twd=$t0\t1=wd\t\t",
            "not-a-number\t$t0\t$t0\twd=$t0\t\t\t",
            "6900000002\tx\ty",
            "6900000003",
            "6900000004\t$t0\t$t0\tzz=1,wd=oops,wm=$t0\t1=zz,abc=wd\t-3x\t\t1,x,2\t\t../etc\twm=q\t$t0,weird,1,2,3\tnever",
            "",
        ).joinToString("\n")
        val store = WebNumberStore.parseTsv(text)
        assertEquals(setOf("6900000001", "6900000004"), store.records.keys)
        assertEquals(0, store.lookupCount)
        assertEquals(0L, store.pauseUntil)
        val rec = store.records.getValue("6900000004")
        assertEquals(setOf(WebSection.WP_MOST_SEARCHED), rec.sections.keys)
        assertTrue(rec.evidence.isEmpty())
        assertNull(rec.pmkReviews)
        assertEquals(setOf("1", "2"), rec.goodIds)
        assertNull(rec.href)
        assertTrue(rec.positions.isEmpty())
        assertNull(rec.verification)
        assertNull(rec.failedAt)
    }

    @Test
    fun describeNamesTheSites() {
        val store = WebNumberStore()
        store.merge(listOf(
            pmk("6900000001", "Επικίνδυνη", 1),
            wp(WebSection.WP_DANGEROUS, "6900000002", "1"),
            pmk("6900000002", "Επικίνδυνη", 1),
        ), t0)
        assertEquals("poiosmekalese.gr", store.describe("6900000001"))
        assertEquals("white-pages.gr, poiosmekalese.gr", store.describe("6900000002"))
        assertNull(store.describe("6900000009"))
    }
}
