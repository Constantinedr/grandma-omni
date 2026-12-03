package com.grandma.omni.meds

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.util.UUID

/**
 * Persists one "count list" (words + quantities, an intro line and a closing line) in
 * SharedPreferences, keyed by [listId]. Several lists can live side by side
 * (e.g. "meds" now, "groceries" later).
 *
 * Items are stored as a JSON array; array order = list order:
 *   [{"id":"…","name":"Depon","qty":2}, …]
 *
 * Every write uses apply(): the in-memory copy is updated immediately, the disk write
 * happens in the background. Quantities are kept until resetQuantities() is called,
 * so closing the app midway loses nothing.
 */
class CountListRepository(
    context: Context,
    val listId: String,
    private val defaultIntro: String = "",
    private val defaultClosing: String = "",
) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val itemsKey = "list_${listId}_items"
    private val introKey = "list_${listId}_intro"
    private val closingKey = "list_${listId}_closing"

    // ---- items ----------------------------------------------------------------------

    fun getItems(): List<CountItem> = parseItems(prefs.getString(itemsKey, null))

    /** Adds [name] (trimmed). Blank and case/accent-insensitive duplicates are ignored. */
    fun add(name: String): EditStatus {
        val result = CountListLogic.add(getItems(), name, UUID.randomUUID().toString())
        if (result.status == EditStatus.OK) saveItems(result.items)
        return result.status
    }

    fun remove(id: String) = saveItems(CountListLogic.remove(getItems(), id))

    fun rename(id: String, newName: String): EditStatus {
        val result = CountListLogic.rename(getItems(), id, newName)
        if (result.status == EditStatus.OK) saveItems(result.items)
        return result.status
    }

    fun increment(id: String) = saveItems(CountListLogic.increment(getItems(), id))

    fun decrement(id: String) = saveItems(CountListLogic.decrement(getItems(), id))

    fun setQuantity(id: String, quantity: Int) =
        saveItems(CountListLogic.setQuantity(getItems(), id, quantity))

    fun resetQuantities() = saveItems(CountListLogic.resetQuantities(getItems()))

    fun moveUp(id: String) = saveItems(CountListLogic.moveUp(getItems(), id))

    fun moveDown(id: String) = saveItems(CountListLogic.moveDown(getItems(), id))

    // ---- message parts --------------------------------------------------------------

    /** The stored intro line; the default until the user edits it (an empty value is kept). */
    fun getIntro(): String = prefs.getString(introKey, defaultIntro) ?: defaultIntro

    fun setIntro(text: String) {
        prefs.edit().putString(introKey, text).apply()
    }

    fun getClosing(): String = prefs.getString(closingKey, defaultClosing) ?: defaultClosing

    fun setClosing(text: String) {
        prefs.edit().putString(closingKey, text).apply()
    }

    // ---- JSON -----------------------------------------------------------------------

    private fun saveItems(items: List<CountItem>) {
        val array = JSONArray()
        for (item in items) {
            val obj = JSONObject()
            obj.put(JSON_ID, item.id)
            obj.put(JSON_NAME, item.name)
            obj.put(JSON_QTY, item.quantity)
            array.put(obj)
        }
        prefs.edit().putString(itemsKey, array.toString()).apply()
    }

    private fun parseItems(json: String?): List<CountItem> {
        if (json.isNullOrBlank()) return emptyList()
        return try {
            val array = JSONArray(json)
            val result = ArrayList<CountItem>(array.length())
            for (i in 0 until array.length()) {
                val obj = array.optJSONObject(i) ?: continue
                val id = obj.optString(JSON_ID, "")
                val name = CountListLogic.normalizeName(obj.optString(JSON_NAME, ""))
                if (id.isEmpty() || name.isEmpty()) continue
                val quantity = CountListLogic.clampQuantity(obj.optInt(JSON_QTY, 0))
                result.add(CountItem(id = id, name = name, quantity = quantity))
            }
            result
        } catch (e: JSONException) {
            emptyList()
        }
    }

    private companion object {
        const val PREFS_NAME = "omni_count_lists"
        const val JSON_ID = "id"
        const val JSON_NAME = "name"
        const val JSON_QTY = "qty"
    }
}
