package com.grandma.omni.meds

/**
 * Builds the text that is copied / sent to the doctor. Pure Kotlin, unit tested.
 *
 * Layout (blank parts are skipped, exactly one empty line between parts):
 *
 *     <intro>
 *
 *     - <name> x<qty>
 *     - <name> x<qty>
 *
 *     <closing>
 */
object MessageBuilder {

    fun build(intro: String, items: List<CountItem>, closing: String): String {
        val parts = ArrayList<String>(3)

        val introText = intro.trim()
        if (introText.isNotEmpty()) parts.add(introText)

        val lines = items
            .filter { it.quantity > 0 }
            .joinToString(separator = "\n") { formatLine(it) }
        if (lines.isNotEmpty()) parts.add(lines)

        val closingText = closing.trim()
        if (closingText.isNotEmpty()) parts.add(closingText)

        return parts.joinToString(separator = "\n\n")
    }

    fun formatLine(item: CountItem): String = "- ${item.name} x${item.quantity}"
}
