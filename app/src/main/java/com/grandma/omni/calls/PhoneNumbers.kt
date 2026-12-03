package com.grandma.omni.calls

/**
 * Phone number normalization. Pure Kotlin (no android.* imports) so it can be unit tested on the JVM.
 *
 * The normalized form is digits only:
 *  - Greek numbers become the 10-digit national number: "+30 694 123 4567" -> "6941234567".
 *  - Other international numbers become country code + number, without "+" / "00":
 *    "+44 20 7946 0000" -> "442079460000".
 *  - Anything else (national numbers, short codes) keeps its digits as they are.
 */
object PhoneNumbers {

    private const val GREECE_CODE = "30"
    private const val MIN_DIGITS = 3
    private const val MAX_DIGITS = 15 // E.164 maximum
    private const val SEPARATORS = "-./()"

    /**
     * Returns the normalized number, or null if [raw] is not a usable phone number
     * (letters or other symbols, a "+" after digits, fewer than 3 or more than 15 digits).
     *
     * Greek national numbers never start with 3, so a 12-digit string starting with "30"
     * is treated as a Greek number written in international format without the "+".
     */
    fun normalize(raw: String): String? {
        val digits = StringBuilder(raw.length)
        var international = false
        for (c in raw) {
            when {
                c in '0'..'9' -> digits.append(c)
                c == '+' -> {
                    // Allowed once, before any digit, e.g. "+30 ..." or "(+30) ...".
                    if (international || digits.isNotEmpty()) return null
                    international = true
                }
                c.isWhitespace() || c in SEPARATORS -> Unit
                // Invisible marks (BOM, left-to-right marks) that copy/paste sometimes adds.
                c.category == CharCategory.FORMAT -> Unit
                else -> return null
            }
        }

        var number = digits.toString()
        if (international) {
            if (number.startsWith(GREECE_CODE)) number = number.substring(GREECE_CODE.length)
        } else if (number.startsWith("00")) {
            number = number.substring(2)
            if (number.startsWith(GREECE_CODE)) number = number.substring(GREECE_CODE.length)
        } else if (number.length == 12 && number.startsWith(GREECE_CODE)) {
            number = number.substring(GREECE_CODE.length)
        }
        return if (number.length in MIN_DIGITS..MAX_DIGITS) number else null
    }

    /**
     * Human-friendly form of a normalized number: Greek 10-digit numbers as "694 123 4567",
     * longer (international) numbers with a leading "+", anything else unchanged.
     */
    fun formatForDisplay(normalized: String): String = when {
        normalized.length == 10 ->
            normalized.substring(0, 3) + " " + normalized.substring(3, 6) + " " + normalized.substring(6)
        normalized.length > 10 -> "+$normalized"
        else -> normalized
    }

    /**
     * Page of ONE number on white-pages.gr, opened in the browser for a person to read.
     * The app never fetches this page itself (the site's terms forbid automated lookups).
     */
    fun whitePagesUrl(normalized: String): String {
        val digits = normalized.filter { it in '0'..'9' }
        return "https://www.white-pages.gr/arithmos/$digits"
    }
}
