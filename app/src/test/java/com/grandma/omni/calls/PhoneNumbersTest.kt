package com.grandma.omni.calls

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PhoneNumbersTest {

    @Test
    fun greekMobileInAllFormatsNormalizesToNationalNumber() {
        assertEquals("6941234567", PhoneNumbers.normalize("+30 694 123 4567"))
        assertEquals("6941234567", PhoneNumbers.normalize("+306941234567"))
        assertEquals("6941234567", PhoneNumbers.normalize("00306941234567"))
        assertEquals("6941234567", PhoneNumbers.normalize("0030 694 123 4567"))
        assertEquals("6941234567", PhoneNumbers.normalize("306941234567"))
        assertEquals("6941234567", PhoneNumbers.normalize("6941234567"))
        assertEquals("6941234567", PhoneNumbers.normalize("694-123-4567"))
        assertEquals("6941234567", PhoneNumbers.normalize("(+30) 694.123.4567"))
    }

    @Test
    fun greekLandlineKeepsTenDigits() {
        assertEquals("2101234567", PhoneNumbers.normalize("210-123-4567"))
        assertEquals("2101234567", PhoneNumbers.normalize("(210) 123 4567"))
        assertEquals("2101234567", PhoneNumbers.normalize("+30 210 123 4567"))
    }

    @Test
    fun otherInternationalNumbersKeepCountryCode() {
        assertEquals("442079460000", PhoneNumbers.normalize("+44 20 7946 0000"))
        assertEquals("442079460000", PhoneNumbers.normalize("0044 20 7946 0000"))
        assertEquals("4930123456", PhoneNumbers.normalize("+49 30 123456"))
    }

    @Test
    fun onlyTwelveDigitNumbersStartingWith30AreTreatedAsGreekInternational() {
        // 11 digits starting with 30: not a Greek number in international format, keep as is.
        assertEquals("30694123456", PhoneNumbers.normalize("30694123456"))
        assertEquals("2101234567", PhoneNumbers.normalize("302101234567"))
        // 12 digits not starting with 30 are left alone.
        assertEquals("447946000012", PhoneNumbers.normalize("447946000012"))
    }

    @Test
    fun shortCodesAreKept() {
        assertEquals("13888", PhoneNumbers.normalize("13888"))
        assertEquals("112", PhoneNumbers.normalize("112"))
    }

    @Test
    fun invisibleAndWhitespaceCharactersAreIgnored() {
        assertEquals("6941234567", PhoneNumbers.normalize("‪+30 694 123 4567‬"))
        assertEquals("6941234567", PhoneNumbers.normalize("﻿6941234567"))
        assertEquals("6941234567", PhoneNumbers.normalize("694 123\t4567"))
        assertEquals("6941234567", PhoneNumbers.normalize("  6941234567  "))
    }

    @Test
    fun invalidInputReturnsNull() {
        assertNull(PhoneNumbers.normalize(""))
        assertNull(PhoneNumbers.normalize("   "))
        assertNull(PhoneNumbers.normalize("12"))
        assertNull(PhoneNumbers.normalize("+"))
        assertNull(PhoneNumbers.normalize("+30"))
        assertNull(PhoneNumbers.normalize("+30 21"))
        assertNull(PhoneNumbers.normalize("0030"))
        assertNull(PhoneNumbers.normalize("abc"))
        assertNull(PhoneNumbers.normalize("694 123 4567 spam"))
        assertNull(PhoneNumbers.normalize("69412x4567"))
        assertNull(PhoneNumbers.normalize("694+1234567"))
        assertNull(PhoneNumbers.normalize("++306941234567"))
        assertNull(PhoneNumbers.normalize("2101234*"))
        assertNull(PhoneNumbers.normalize("*31#"))
        assertNull(PhoneNumbers.normalize("1234567890123456"))
    }

    @Test
    fun formatForDisplay() {
        assertEquals("694 123 4567", PhoneNumbers.formatForDisplay("6941234567"))
        assertEquals("+442079460000", PhoneNumbers.formatForDisplay("442079460000"))
        assertEquals("13888", PhoneNumbers.formatForDisplay("13888"))
    }

    @Test
    fun whitePagesUrlContainsOnlyDigits() {
        assertEquals(
            "https://www.white-pages.gr/arithmos/6941234567",
            PhoneNumbers.whitePagesUrl("6941234567"),
        )
        assertEquals(
            "https://www.white-pages.gr/arithmos/6941234567",
            PhoneNumbers.whitePagesUrl("694/../1234567"),
        )
    }
}
