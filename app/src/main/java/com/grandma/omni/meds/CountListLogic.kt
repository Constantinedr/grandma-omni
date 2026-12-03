package com.grandma.omni.meds

import java.text.Normalizer
import java.util.Locale

/**
 * Pure list operations for a count list. Every function returns a new list and never
 * mutates its input. No android.* imports: unit tested on the JVM.
 */
object CountListLogic {

    const val MIN_QUANTITY = 0
    const val MAX_QUANTITY = 99

    private val WHITESPACE = Regex("\\s+")
    private val COMBINING_MARKS = Regex("\\p{Mn}+")

    fun clampQuantity(quantity: Int): Int = quantity.coerceIn(MIN_QUANTITY, MAX_QUANTITY)

    /** Trims and collapses inner whitespace: "  Depon   500 " -> "Depon 500". */
    fun normalizeName(raw: String): String = raw.trim().replace(WHITESPACE, " ")

    /**
     * Key used for duplicate detection: case-insensitive and accent-insensitive, so that
     * "Ασπιρίνη", "ασπιρινη" and "ΑΣΠΙΡΙΝΗ" are considered the same word.
     * Final sigma (ς) is treated like σ.
     */
    fun matchKey(name: String): String {
        val noAccents = Normalizer.normalize(normalizeName(name), Normalizer.Form.NFD)
            .replace(COMBINING_MARKS, "")
        return noAccents.lowercase(Locale.ROOT).replace('ς', 'σ')
    }

    /** True if another item (other than [exceptId]) already has this name. */
    fun isDuplicate(items: List<CountItem>, name: String, exceptId: String? = null): Boolean {
        val key = matchKey(name)
        return items.any { it.id != exceptId && matchKey(it.name) == key }
    }

    /** Appends a new item with quantity 0. Blank names and duplicates are ignored. */
    fun add(items: List<CountItem>, rawName: String, newId: String): EditResult {
        val name = normalizeName(rawName)
        if (name.isEmpty()) return EditResult(items, EditStatus.BLANK)
        if (isDuplicate(items, name)) return EditResult(items, EditStatus.DUPLICATE)
        return EditResult(items + CountItem(id = newId, name = name, quantity = 0), EditStatus.OK)
    }

    fun remove(items: List<CountItem>, id: String): List<CountItem> = items.filterNot { it.id == id }

    fun rename(items: List<CountItem>, id: String, rawName: String): EditResult {
        if (items.none { it.id == id }) return EditResult(items, EditStatus.NOT_FOUND)
        val name = normalizeName(rawName)
        if (name.isEmpty()) return EditResult(items, EditStatus.BLANK)
        if (isDuplicate(items, name, exceptId = id)) return EditResult(items, EditStatus.DUPLICATE)
        return EditResult(
            items.map { if (it.id == id) it.copy(name = name) else it },
            EditStatus.OK,
        )
    }

    fun setQuantity(items: List<CountItem>, id: String, quantity: Int): List<CountItem> =
        items.map { if (it.id == id) it.copy(quantity = clampQuantity(quantity)) else it }

    fun increment(items: List<CountItem>, id: String): List<CountItem> =
        items.map { if (it.id == id) it.copy(quantity = clampQuantity(it.quantity + 1)) else it }

    fun decrement(items: List<CountItem>, id: String): List<CountItem> =
        items.map { if (it.id == id) it.copy(quantity = clampQuantity(it.quantity - 1)) else it }

    fun resetQuantities(items: List<CountItem>): List<CountItem> = items.map { it.copy(quantity = 0) }

    fun moveUp(items: List<CountItem>, id: String): List<CountItem> {
        val index = items.indexOfFirst { it.id == id }
        if (index <= 0) return items
        return swap(items, index, index - 1)
    }

    fun moveDown(items: List<CountItem>, id: String): List<CountItem> {
        val index = items.indexOfFirst { it.id == id }
        if (index < 0 || index >= items.size - 1) return items
        return swap(items, index, index + 1)
    }

    fun selected(items: List<CountItem>): List<CountItem> = items.filter { it.quantity > 0 }

    private fun swap(items: List<CountItem>, a: Int, b: Int): List<CountItem> {
        val copy = items.toMutableList()
        val tmp = copy[a]
        copy[a] = copy[b]
        copy[b] = tmp
        return copy
    }
}
