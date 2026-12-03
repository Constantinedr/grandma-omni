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

    private fun pmk(number: String, label: String?, reviews: Int?) =
        WebEntry(WebSection.PMK_RECENT_BAD, number, RatingLabels.isBad(label), label = label, reviewCount = reviews)

    private fun plain(section: WebSection, number: String) = WebEntry(section, number, bad = false)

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
    fun nonBadRecentRatingIsNotRecorded() {
        val store = WebNumberStore()
        val recorded = store.merge(listOf(wp(WebSection.WP_RECENT_RATINGS_BAD, "2100000002", "9", bad = false)), t0)
        assertEquals(0, recorded)
        assertEquals(0, store.size)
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
        val ids = store.records.getValue("6900000001").evidence.keys
        assertEquals(WebNumberStore.MAX_EVIDENCE_IDS, ids.size)
        assertEquals((11..60).map { it.toString() }.toSet(), ids)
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
            // Unrated lists.
            plain(WebSection.WP_MOST_SEARCHED, "2100000006"),
            plain(WebSection.WP_RECENTLY_ADDED, "2100000007"),
            plain(WebSection.WP_RECENTLY_SEARCHED, "2100000008"),
        ), t0)
        val now = t0 + day

        assertEquals(
            setOf("6900000001", "6900000002", "6900000003", "6900000005", "2100000006", "2100000007", "2100000008"),
            store.blockedNumbers(all, 1, now),
        )
        // Higher threshold: unrated lists are not affected by it.
        assertEquals(
            setOf("6900000001", "6900000003", "2100000006", "2100000007", "2100000008"),
            store.blockedNumbers(all, 3, now),
        )
        assertEquals(setOf("6900000003", "2100000006", "2100000007", "2100000008"), store.blockedNumbers(all, 4, now))

        // Only the dangerous list: 2 ids count, the recent-rating id does not.
        assertEquals(setOf("6900000001"), store.blockedNumbers(setOf(WebSection.WP_DANGEROUS), 2, now))
        assertEquals(emptySet<String>(), store.blockedNumbers(setOf(WebSection.WP_DANGEROUS), 3, now))
        assertEquals(setOf("6900000001"), store.blockedNumbers(setOf(WebSection.WP_RECENT_RATINGS_BAD), 1, now))
        assertEquals(setOf("6900000002"), store.blockedNumbers(setOf(WebSection.WP_NUISANCE), 1, now))

        // poiosmekalese.gr only.
        assertEquals(setOf("6900000003", "6900000005"), store.blockedNumbers(setOf(WebSection.PMK_RECENT_BAD), 1, now))
        assertEquals(setOf("6900000003"), store.blockedNumbers(setOf(WebSection.PMK_RECENT_BAD), 5, now))
        assertEquals(emptySet<String>(), store.blockedNumbers(setOf(WebSection.PMK_RECENT_BAD), 6, now))

        // Each unrated list on its own.
        assertEquals(setOf("2100000006"), store.blockedNumbers(setOf(WebSection.WP_MOST_SEARCHED), 10, now))
        assertEquals(setOf("2100000007"), store.blockedNumbers(setOf(WebSection.WP_RECENTLY_ADDED), 10, now))
        assertEquals(setOf("2100000008"), store.blockedNumbers(setOf(WebSection.WP_RECENTLY_SEARCHED), 10, now))

        assertEquals(emptySet<String>(), store.blockedNumbers(emptySet(), 1, now))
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
    fun numbersNotSeenFor120DaysExpire() {
        val store = WebNumberStore()
        store.merge(listOf(plain(WebSection.WP_MOST_SEARCHED, "2100000001")), t0)
        store.merge(listOf(plain(WebSection.WP_MOST_SEARCHED, "2100000002")), t0 + 10 * day)

        assertEquals(0, store.prune(t0 + 120 * day)) // exactly 120 days old is kept
        assertEquals(2, store.size)

        val at = t0 + 120 * day + 1
        assertEquals(setOf("2100000002"), store.blockedNumbers(all, 1, at)) // ignored even before pruning
        assertEquals(1, store.prune(at))
        assertEquals(setOf("2100000002"), store.records.keys)
    }

    @Test
    fun storeIsCappedDroppingOldestFirst() {
        val store = WebNumberStore()
        val n = WebNumberStore.MAX_NUMBERS + 5
        for (i in 0 until n) {
            store.merge(listOf(plain(WebSection.WP_RECENTLY_ADDED, (2_100_000_000L + i).toString())), t0 + i * 1000L)
        }
        assertEquals(5, store.prune(t0 + n * 1000L))
        assertEquals(WebNumberStore.MAX_NUMBERS, store.size)
        for (i in 0 until 5) assertFalse((2_100_000_000L + i).toString() in store.records)
        assertTrue((2_100_000_005L).toString() in store.records)
    }

    @Test
    fun tsvRoundTrip() {
        val store = WebNumberStore()
        store.merge(listOf(
            wp(WebSection.WP_DANGEROUS, "6900000001", "500000001"),
            wp(WebSection.WP_RECENT_RATINGS_BAD, "6900000001", "500000001"),
            wp(WebSection.WP_NUISANCE, "6900000001", "500000002"),
            pmk("2100000002", "Επικίνδυνη", 14),
            pmk("6900000003", null, null),
            plain(WebSection.WP_RECENTLY_SEARCHED, "447000000004"),
        ), t0)
        store.merge(listOf(plain(WebSection.WP_MOST_SEARCHED, "6900000001")), t0 + day)

        val text = store.toTsv()
        assertTrue(text.startsWith(WebNumberStore.HEADER + "\n"))
        val copy = WebNumberStore.parseTsv(text)
        assertEquals(text, copy.toTsv())
        assertEquals(store.records.keys, copy.records.keys)
        val a = copy.records.getValue("6900000001")
        assertEquals(t0, a.firstSeen)
        assertEquals(t0 + day, a.lastSeen)
        assertEquals(setOf(WebSection.WP_DANGEROUS, WebSection.WP_RECENT_RATINGS_BAD), a.evidence.getValue("500000001"))
        assertEquals(t0 + day, a.sections[WebSection.WP_MOST_SEARCHED])
        val b = copy.records.getValue("2100000002")
        assertEquals("Επικίνδυνη", b.pmkLabel)
        assertEquals(14, b.pmkReviews)
        assertNull(copy.records.getValue("6900000003").pmkLabel)
        assertEquals(store.blockedNumbers(all, 2, t0 + day), copy.blockedNumbers(all, 2, t0 + day))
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
    fun malformedLinesAreSkipped() {
        val text = listOf(
            WebNumberStore.HEADER,
            "6900000001\t$t0\t$t0\twd=$t0\t1=wd\t\t",
            "not-a-number\t$t0\t$t0\twd=$t0\t\t\t",
            "6900000002\tx\ty",
            "6900000003",
            "6900000004\t$t0\t$t0\tzz=1,wd=oops,wm=$t0\t1=zz,abc=wd\t-3x\t",
            "",
        ).joinToString("\n")
        val store = WebNumberStore.parseTsv(text)
        assertEquals(setOf("6900000001", "6900000004"), store.records.keys)
        val rec = store.records.getValue("6900000004")
        assertEquals(setOf(WebSection.WP_MOST_SEARCHED), rec.sections.keys)
        assertTrue(rec.evidence.isEmpty())
        assertNull(rec.pmkReviews)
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
