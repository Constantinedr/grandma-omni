package com.grandma.omni.landline

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

class LandlineLogicTest {

    private val zone: ZoneId = ZoneId.of("Europe/Athens")

    private fun call(kind: LandlineCallKind, time: String, number: String = "6941234567") =
        LandlineCall(kind, "2026.12.03", time, number, null)

    private fun millis(hour: Int, minute: Int) =
        LocalDateTime.of(2026, 12, 3, hour, minute).atZone(zone).toInstant().toEpochMilli()

    private val missed = call(LandlineCallKind.MISSED, "20:06:10")
    private val taken = call(LandlineCallKind.TAKEN, "20:03:47")
    private val dialed = call(LandlineCallKind.DIALED, "20:05:00")

    @Test
    fun firstCheck_everyIncomingCallIsNew_dialedNever() {
        assertEquals(listOf(missed, taken), LandlineLogic.newIncoming(listOf(missed, dialed, taken), previousKeys = null))
    }

    @Test
    fun laterChecks_onlyCallsNotSeenBefore() {
        val previous = setOf(taken.key, dialed.key)
        assertEquals(listOf(missed), LandlineLogic.newIncoming(listOf(missed, dialed, taken), previous))
        assertTrue(LandlineLogic.newIncoming(listOf(taken, dialed), previous).isEmpty())
    }

    @Test
    fun sameTimeButOtherNumber_isAnotherCall() {
        val other = call(LandlineCallKind.MISSED, "20:06:10", number = "2101234567")
        assertEquals(listOf(other), LandlineLogic.newIncoming(listOf(other), setOf(missed.key)))
    }

    @Test
    fun recentMeansWithinTwoHours_withSomeClockSkew() {
        assertTrue(LandlineLogic.isRecent(missed, millis(20, 6), zone))
        assertTrue(LandlineLogic.isRecent(missed, millis(22, 5), zone))
        assertFalse(LandlineLogic.isRecent(missed, millis(22, 7), zone))
        // Router clock a few minutes ahead of the phone.
        assertTrue(LandlineLogic.isRecent(missed, millis(20, 0), zone))
        assertFalse(LandlineLogic.isRecent(missed, millis(19, 50), zone))
        // Unreadable time: no warning.
        assertFalse(LandlineLogic.isRecent(call(LandlineCallKind.MISSED, "??"), millis(20, 6), zone))
    }

    @Test
    fun serviceWaitsLongerWhenSomethingIsWrong() {
        assertEquals(10_000L, LandlineService.delayAfter(LandlineStatusCode.OK))
        assertTrue(LandlineService.delayAfter(LandlineStatusCode.WRONG_PASSWORD) >= 30L * 60_000)
    }
}
