package com.grandma.omni.calls

import android.content.Context
import android.util.Log
import com.grandma.omni.calls.web.WebSection
import com.grandma.omni.calls.web.WebSources
import org.json.JSONArray
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

/** Where a blocked number came from. */
enum class BlockSource { BUNDLED, REMOTE, WEB, MANUAL }

/** Entries per source; [total] counts each distinct blocked number / range once (minus the allowlist). */
data class BlocklistCounts(
    val bundled: Int,
    val remote: Int,
    val web: Int,
    val manual: Int,
    val allowed: Int,
    val total: Int,
)

/**
 * Combines the block lists:
 *  - BUNDLED: `blocklist.txt` shipped in the app's assets (missing asset = empty list),
 *  - REMOTE:  `filesDir/remote_blocklist.txt`, written by [BlocklistSync],
 *  - WEB:     numbers from the daily internet lists ([WebSources]), filtered by [WebListSettings],
 *  - MANUAL:  numbers blocked by hand in the app (SharedPreferences "calls", JSON array),
 * plus an ALLOWLIST ("Ποτέ μπλοκάρισμα", JSON array) that is checked first and always wins.
 *
 * Parsed lists are cached in memory. The remote and web caches are rebuilt when their file
 * changes (modification time + size, checked on every lookup) or explicitly after a sync;
 * the web cache also when its settings change. Manual / allowlist caches are dropped on edit.
 *
 * Thread-safe singleton: used by the screening service (main thread) and the UI (IO thread).
 */
class BlocklistRepository private constructor(context: Context) {

    private val appContext: Context = context.applicationContext
    private val lock = Any()

    private var bundledCache: ParsedBlocklist? = null
    private var remoteCache: ParsedBlocklist? = null
    private var remoteModified = 0L
    private var remoteLength = -1L
    private var webCache: Set<String>? = null
    private var webCacheKey: WebCacheKey? = null
    private var webCacheTime = 0L
    private var manualCache: Set<String>? = null
    private var allowedCache: Set<String>? = null

    private data class WebCacheKey(
        val sections: Set<WebSection>,
        val minBadReviews: Int,
        val fileModified: Long,
        val fileLength: Long,
    )

    private val remoteFile: File
        get() = File(appContext.filesDir, REMOTE_FILE_NAME)

    /**
     * Which list blocks [rawNumber], or null if it should ring.
     * Allowlisted numbers are never blocked; the manual list is checked last so that a MANUAL
     * result means "removing it from the manual list unblocks it".
     */
    fun findMatch(rawNumber: String): BlockSource? {
        val number = PhoneNumbers.normalize(rawNumber) ?: return null
        synchronized(lock) {
            if (number in allowed()) return null
            if (bundled().matches(number)) return BlockSource.BUNDLED
            if (remote().matches(number)) return BlockSource.REMOTE
            if (number in web()) return BlockSource.WEB
            if (number in manual()) return BlockSource.MANUAL
        }
        return null
    }

    fun isBlocked(normalized: String): Boolean = findMatch(normalized) != null

    fun counts(): BlocklistCounts {
        return synchronized(lock) {
            val bundled = bundled()
            val remote = remote()
            val web = web()
            val manual = manual()
            val allowed = allowed()
            val numbers = HashSet<String>()
            numbers.addAll(bundled.exact)
            numbers.addAll(remote.exact)
            numbers.addAll(web)
            numbers.addAll(manual)
            numbers.removeAll(allowed)
            val ranges = HashSet<String>()
            ranges.addAll(bundled.prefixes)
            ranges.addAll(remote.prefixes)
            BlocklistCounts(
                bundled = bundled.size,
                remote = remote.size,
                web = web.size,
                manual = manual.size,
                allowed = allowed.size,
                total = numbers.size + ranges.size,
            )
        }
    }

    // ---- manual list ----

    /** Manually blocked numbers (normalized), oldest first. */
    fun manualNumbers(): List<String> {
        return synchronized(lock) { readList(KEY_MANUAL) }
    }

    /**
     * [normalized] must come from [PhoneNumbers.normalize]. Also removes it from the allowlist
     * (the latest choice wins). Returns false if it was already in the manual list.
     */
    fun addManual(normalized: String): Boolean {
        return synchronized(lock) {
            removeFromList(KEY_ALLOWED, normalized)
            addToList(KEY_MANUAL, normalized)
        }
    }

    /** Returns false if the number was not in the manual list. */
    fun removeManual(normalized: String): Boolean {
        return synchronized(lock) { removeFromList(KEY_MANUAL, normalized) }
    }

    // ---- allowlist ("Ποτέ μπλοκάρισμα") ----

    /** Numbers that are never blocked (normalized), oldest first. */
    fun allowedNumbers(): List<String> {
        return synchronized(lock) { readList(KEY_ALLOWED) }
    }

    /** Also removes it from the manual list. Returns false if it was already allowlisted. */
    fun addAllowed(normalized: String): Boolean {
        return synchronized(lock) {
            removeFromList(KEY_MANUAL, normalized)
            addToList(KEY_ALLOWED, normalized)
        }
    }

    fun removeAllowed(normalized: String): Boolean {
        return synchronized(lock) { removeFromList(KEY_ALLOWED, normalized) }
    }

    /**
     * "Ξεμπλοκάρισμα" from the blocked-calls log: removes the number from the manual list and,
     * if some other list would still block it, adds it to the allowlist.
     */
    fun unblock(normalized: String) {
        synchronized(lock) {
            removeFromList(KEY_MANUAL, normalized)
            if (findMatch(normalized) != null) addToList(KEY_ALLOWED, normalized)
        }
    }

    // ---- downloaded lists ----

    /** Atomically replaces the downloaded list (temp file + rename). Call from a background thread. */
    @Throws(IOException::class)
    fun replaceRemoteList(text: String) {
        val target = remoteFile
        val tmp = File(target.parentFile, target.name + ".tmp")
        FileOutputStream(tmp).use { out ->
            out.write(text.toByteArray(Charsets.UTF_8))
            out.fd.sync()
        }
        if (!tmp.renameTo(target)) {
            // rename() replaces the target on Android; this fallback should never be needed.
            target.delete()
            if (!tmp.renameTo(target)) {
                tmp.delete()
                throw IOException("Could not replace $REMOTE_FILE_NAME")
            }
        }
        synchronized(lock) { remoteCache = null }
    }

    fun deleteRemoteList() {
        remoteFile.delete()
        synchronized(lock) { remoteCache = null }
    }

    /** Call after a web sync or a change of the web settings. */
    fun invalidateWeb() {
        synchronized(lock) { webCache = null }
    }

    // ---- caches (call with lock held) ----

    private fun bundled(): ParsedBlocklist {
        bundledCache?.let { return it }
        val parsed = try {
            appContext.assets.open(ASSET_NAME).use { input ->
                Blocklist.parse(String(input.readBytes(), Charsets.UTF_8))
            }
        } catch (e: Exception) {
            // No bundled list in this build (or unreadable): just use the other lists.
            Log.i(TAG, "No bundled block list: $e")
            ParsedBlocklist.EMPTY
        }
        bundledCache = parsed
        return parsed
    }

    private fun remote(): ParsedBlocklist {
        val file = remoteFile
        val exists = file.isFile
        val modified = if (exists) file.lastModified() else 0L
        val length = if (exists) file.length() else -1L
        val cached = remoteCache
        if (cached != null && modified == remoteModified && length == remoteLength) return cached
        val parsed = if (!exists) {
            ParsedBlocklist.EMPTY
        } else {
            try {
                Blocklist.parse(file.readText(Charsets.UTF_8))
            } catch (e: Exception) {
                Log.w(TAG, "Could not read downloaded block list", e)
                ParsedBlocklist.EMPTY
            }
        }
        remoteCache = parsed
        remoteModified = modified
        remoteLength = length
        return parsed
    }

    private fun web(): Set<String> {
        if (!WebListSettings.isEnabled(appContext)) return emptySet()
        val sections = WebListSettings.enabledSections(appContext)
        val minBadReviews = WebListSettings.minBadReviews(appContext)
        val file = File(appContext.filesDir, WebSources.STORE_FILE)
        val exists = file.isFile
        val key = WebCacheKey(
            sections = sections,
            minBadReviews = minBadReviews,
            fileModified = if (exists) file.lastModified() else 0L,
            fileLength = if (exists) file.length() else -1L,
        )
        val now = System.currentTimeMillis()
        val cached = webCache
        val age = now - webCacheTime
        if (cached != null && key == webCacheKey && age >= 0 && age < WEB_CACHE_MAX_AGE_MS) return cached
        val numbers: Set<String> = try {
            WebSources.blockedNumbers(appContext.filesDir, sections, minBadReviews, now)
        } catch (t: Throwable) {
            Log.w(TAG, "Could not read internet lists", t)
            emptySet()
        }
        webCache = numbers
        webCacheKey = key
        webCacheTime = now
        return numbers
    }

    private fun manual(): Set<String> {
        manualCache?.let { return it }
        val numbers = readList(KEY_MANUAL).toSet()
        manualCache = numbers
        return numbers
    }

    private fun allowed(): Set<String> {
        allowedCache?.let { return it }
        val numbers = readList(KEY_ALLOWED).toSet()
        allowedCache = numbers
        return numbers
    }

    // ---- JSON lists in SharedPreferences (call with lock held) ----

    private fun readList(key: String): List<String> {
        val json = CallsPrefs.get(appContext).getString(key, null) ?: return emptyList()
        return try {
            val array = JSONArray(json)
            val result = ArrayList<String>(array.length())
            for (i in 0 until array.length()) {
                val number = array.optString(i, "")
                if (number.isNotEmpty() && number !in result) result.add(number)
            }
            result
        } catch (e: Exception) {
            Log.w(TAG, "List '$key' is corrupted; ignoring it", e)
            emptyList()
        }
    }

    private fun addToList(key: String, normalized: String): Boolean {
        val current = readList(key)
        if (normalized in current) return false
        writeList(key, current + normalized)
        return true
    }

    private fun removeFromList(key: String, normalized: String): Boolean {
        val current = readList(key)
        if (normalized !in current) return false
        writeList(key, current.filter { it != normalized })
        return true
    }

    private fun writeList(key: String, numbers: List<String>) {
        val array = JSONArray()
        for (number in numbers) array.put(number)
        CallsPrefs.get(appContext).edit().putString(key, array.toString()).commit()
        if (key == KEY_MANUAL) manualCache = null
        if (key == KEY_ALLOWED) allowedCache = null
    }

    companion object {
        private const val TAG = "OmniBlocklist"
        const val ASSET_NAME = "blocklist.txt"
        const val REMOTE_FILE_NAME = "remote_blocklist.txt"
        private const val KEY_MANUAL = "manual_numbers"
        private const val KEY_ALLOWED = "allowed_numbers"
        private const val WEB_CACHE_MAX_AGE_MS = 6L * 60 * 60 * 1000

        @Volatile
        private var instance: BlocklistRepository? = null

        fun get(context: Context): BlocklistRepository {
            instance?.let { return it }
            return synchronized(this) {
                instance ?: BlocklistRepository(context.applicationContext).also { instance = it }
            }
        }
    }
}
