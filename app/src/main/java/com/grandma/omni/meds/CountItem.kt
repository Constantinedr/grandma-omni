package com.grandma.omni.meds

/**
 * One entry of a "count list": a word (e.g. a medicine name) with a quantity.
 * The order of items is the order of the list they live in.
 *
 * Pure Kotlin on purpose (no android.*) so it can be unit tested on the JVM.
 */
data class CountItem(
    val id: String,
    val name: String,
    val quantity: Int = 0,
)

/** Known list ids. Storage is generic, so e.g. a groceries list can be added later. */
object CountLists {
    const val MEDS = "meds"
}

/** Outcome of an add / rename operation. */
enum class EditStatus {
    OK,
    BLANK,
    DUPLICATE,
    NOT_FOUND,
}

data class EditResult(
    val items: List<CountItem>,
    val status: EditStatus,
)
