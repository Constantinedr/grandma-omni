package com.grandma.omni.landline

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset

class RouterCallLogTest {

    /** Same shape as the Speedport Plus answer (numbers made up). */
    private val sample = """
        [ { "vartype": "value", "varid": "device_name", "varvalue": "Speedport Plus" },
          { "vartype": "template", "varid": "addmissedcalls", "varvalue": [
              { "vartype": "value", "varid": "id", "varvalue": "1" },
              { "vartype": "value", "varid": "missedcalls_date", "varvalue": "2026.12.03" },
              { "vartype": "value", "varid": "missedcalls_time", "varvalue": "20:06:10" },
              { "vartype": "value", "varid": "missedcalls_who", "varvalue": "6941234567" },
              { "vartype": "value", "varid": "missedcalls_port", "varvalue": "+302610000000" },
              { "vartype": "value", "varid": "missedcalls_reason", "varvalue": "NO ANSWER" } ] },
          { "vartype": "template", "varid": "addmissedcalls", "varvalue": [
              { "vartype": "value", "varid": "id", "varvalue": "2" },
              { "vartype": "value", "varid": "missedcalls_date", "varvalue": "2026.11.27" },
              { "vartype": "value", "varid": "missedcalls_time", "varvalue": "14:57:03" },
              { "vartype": "value", "varid": "missedcalls_who", "varvalue": "Anonymous" } ] },
          { "vartype": "template", "varid": "addtakencalls", "varvalue": [
              { "vartype": "value", "varid": "id", "varvalue": "1" },
              { "vartype": "value", "varid": "takencalls_date", "varvalue": "2026.12.03" },
              { "vartype": "value", "varid": "takencalls_time", "varvalue": "20:03:47" },
              { "vartype": "value", "varid": "takencalls_who", "varvalue": "+30 210 1234567" },
              { "vartype": "value", "varid": "takencalls_duration", "varvalue": "20" } ] },
          { "vartype": "template", "varid": "adddialedcalls", "varvalue": [
              { "vartype": "value", "varid": "dialedcalls_date", "varvalue": "2026.12.03" },
              { "vartype": "value", "varid": "dialedcalls_time", "varvalue": "18:33:35" },
              { "vartype": "value", "varid": "dialedcalls_who", "varvalue": "2610999999" },
              { "vartype": "value", "varid": "dialedcalls_duration", "varvalue": "489" } ] },
          { "vartype": "template", "varid": "addmissedcalls", "varvalue": [
              { "vartype": "value", "varid": "missedcalls_date", "varvalue": "" },
              { "vartype": "value", "varid": "missedcalls_time", "varvalue": "" } ] },
          { "vartype": "status", "varid": "status", "varvalue": "ok" } ]
    """.trimIndent()

    @Test
    fun parsesAllThreeLists_newestFirst_skippingEmptySlots() {
        val calls = RouterCallLog.parse(sample)!!
        assertEquals(4, calls.size)
        assertEquals(
            listOf("20:06:10", "20:03:47", "18:33:35", "14:57:03"),
            calls.map { it.time },
        )
        assertEquals(
            listOf(LandlineCallKind.MISSED, LandlineCallKind.TAKEN, LandlineCallKind.DIALED, LandlineCallKind.MISSED),
            calls.map { it.kind },
        )
    }

    @Test
    fun readsNumbersAndDurations() {
        val calls = RouterCallLog.parse(sample)!!
        val missed = calls[0]
        assertEquals("6941234567", missed.normalized)
        assertNull(missed.durationSeconds)
        val taken = calls[1]
        assertEquals("2101234567", taken.normalized)
        assertEquals(20, taken.durationSeconds)
        // Hidden caller: no number.
        assertNull(calls[3].normalized)
    }

    @Test
    fun notTheRoutersJson_isNull_butEmptyListIsEmpty() {
        assertNull(RouterCallLog.parse("<html><body>login</body></html>"))
        assertNull(RouterCallLog.parse(""))
        assertTrue(RouterCallLog.parse("[]")!!.isEmpty())
        assertTrue(RouterCallLog.parse("""[ { "varid": "login", "varvalue": "false" } ]""")!!.isEmpty())
    }

    @Test
    fun timeMillis_usesTheRoutersLocalTime() {
        val call = RouterCallLog.parse(sample)!![0]
        val expected = LocalDateTime.of(2026, 12, 3, 20, 6, 10).toInstant(ZoneOffset.ofHours(2)).toEpochMilli()
        assertEquals(expected, call.timeMillis(ZoneId.of("Europe/Athens")))
    }
}
