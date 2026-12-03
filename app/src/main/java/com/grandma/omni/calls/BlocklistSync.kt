package com.grandma.omni.calls

import android.content.Context
import android.util.Log
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequest
import androidx.work.PeriodicWorkRequest
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.grandma.omni.R
import com.grandma.omni.calls.web.SiteResult
import com.grandma.omni.calls.web.WebSite
import com.grandma.omni.calls.web.WebSources
import com.grandma.omni.calls.web.WebSyncResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.UnknownServiceException
import java.util.concurrent.TimeUnit

/** Result of downloading the optional remote list (the "advanced" URL). */
data class SyncOutcome(val ok: Boolean, val message: String, val count: Int, val retryable: Boolean)

/** Last stored result of the remote-URL download. */
data class SyncStatus(val timeMillis: Long, val ok: Boolean, val message: String, val count: Int)

/** Last stored result of the internet lists download, per site. */
data class WebSyncStatus(val timeMillis: Long, val trackedNumbers: Int, val sites: List<SiteStatus>)

data class SiteStatus(val site: WebSite, val ok: Boolean, val entriesFound: Int, val error: String?)

/** What one "update" did: null parts were not run (switched off / no URL). */
data class SyncAllOutcome(val web: WebSyncResult?, val remote: SyncOutcome?)

/**
 * Daily update of the downloaded lists:
 *  - the internet lists ([WebSources], when the master switch is on): at most once a day from
 *    the background worker; "Ενημέρωση τώρα" in the UI always runs it,
 *  - the optional remote list URL set in the advanced settings.
 * The periodic work is scheduled whenever either of them is active.
 *
 * After each internet-lists read, numbers from the white-pages.gr search lists are checked one
 * by one on their own page ([WebSources.verifyBatch]) by a separate chain of one-time workers
 * ([NumberCheckWorker]): a batch of at most 20 lookups, then the next batch ~10 minutes later,
 * until nothing is waiting, the daily limit is reached or the site asks us to stop.
 */
object BlocklistSync {

    const val UNIQUE_WORK_NAME = "calls_blocklist_sync"
    const val NUMBER_CHECK_WORK_NAME = "calls_number_checks"
    const val MAX_BYTES = 2 * 1024 * 1024

    private const val TAG = "OmniBlocklistSync"
    private const val TIMEOUT_MS = 15_000
    private const val MAX_REDIRECTS = 5
    /** The worker skips the web read if one happened less than this long ago. */
    private const val WEB_MIN_INTERVAL_MS = 20L * 60 * 60 * 1000
    /** Pause between two batches of number checks. */
    private const val NUMBER_CHECK_BATCH_DELAY_MIN = 10L

    private const val KEY_URL = "remote_url"
    private const val KEY_LAST_TIME = "sync_last_time"
    private const val KEY_LAST_OK = "sync_last_ok"
    private const val KEY_LAST_MESSAGE = "sync_last_message"
    private const val KEY_LAST_COUNT = "sync_last_count"
    private const val KEY_WEB_STATUS = "web_sync_status"
    private const val KEY_WEB_LAST_TIME = "web_sync_last_time"

    private val remoteLock = Any()
    private val webLock = Any()

    // ---- settings ----

    fun getUrl(context: Context): String? =
        CallsPrefs.get(context).getString(KEY_URL, null)?.takeIf { it.isNotBlank() }

    fun isValidUrl(url: String): Boolean = Blocklist.isAllowedRemoteUrl(url)

    /** Saves a new remote list URL (must pass [isValidUrl]) and schedules the daily update. */
    fun setUrl(context: Context, url: String) {
        require(isValidUrl(url)) { "Invalid block list URL" }
        CallsPrefs.get(context).edit().putString(KEY_URL, url.trim()).commit()
        applySchedule(context)
    }

    /** Removes the URL, the downloaded list and its status. */
    fun clearUrl(context: Context) {
        synchronized(remoteLock) {
            CallsPrefs.get(context).edit()
                .remove(KEY_URL)
                .remove(KEY_LAST_TIME)
                .remove(KEY_LAST_OK)
                .remove(KEY_LAST_MESSAGE)
                .remove(KEY_LAST_COUNT)
                .commit()
            BlocklistRepository.get(context).deleteRemoteList()
        }
        applySchedule(context)
    }

    /** Turns the internet lists on/off and (un)schedules the daily update accordingly. */
    fun setWebEnabled(context: Context, enabled: Boolean) {
        WebListSettings.setEnabled(context, enabled)
        BlocklistRepository.get(context).invalidateWeb()
        applySchedule(context)
    }

    fun lastStatus(context: Context): SyncStatus? {
        val prefs = CallsPrefs.get(context)
        if (!prefs.contains(KEY_LAST_TIME)) return null
        return SyncStatus(
            timeMillis = prefs.getLong(KEY_LAST_TIME, 0L),
            ok = prefs.getBoolean(KEY_LAST_OK, false),
            message = prefs.getString(KEY_LAST_MESSAGE, null).orEmpty(),
            count = prefs.getInt(KEY_LAST_COUNT, 0),
        )
    }

    fun lastWebStatus(context: Context): WebSyncStatus? {
        val json = CallsPrefs.get(context).getString(KEY_WEB_STATUS, null) ?: return null
        return try {
            val root = JSONObject(json)
            val sitesJson = root.optJSONObject("sites")
            val sites = ArrayList<SiteStatus>()
            for (site in WebSite.entries) {
                val s = sitesJson?.optJSONObject(site.name) ?: continue
                sites.add(
                    SiteStatus(
                        site = site,
                        ok = s.optBoolean("ok", false),
                        entriesFound = s.optInt("n", 0),
                        error = if (s.has("e")) s.optString("e") else null,
                    )
                )
            }
            WebSyncStatus(root.optLong("t", 0L), root.optInt("tracked", 0), sites)
        } catch (e: Exception) {
            null
        }
    }

    // ---- scheduling ----

    /** Schedules the daily work if the internet lists are on or a URL is set; cancels it otherwise. */
    fun applySchedule(context: Context) {
        val app = context.applicationContext
        if (WebListSettings.isEnabled(app) || getUrl(app) != null) {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()
            val request = PeriodicWorkRequest.Builder(BlocklistSyncWorker::class.java, 1L, TimeUnit.DAYS)
                .setConstraints(constraints)
                .build()
            WorkManager.getInstance(app)
                .enqueueUniquePeriodicWork(UNIQUE_WORK_NAME, ExistingPeriodicWorkPolicy.KEEP, request)
        } else {
            WorkManager.getInstance(app).cancelUniqueWork(UNIQUE_WORK_NAME)
        }
        if (!WebListSettings.isEnabled(app)) {
            WorkManager.getInstance(app).cancelUniqueWork(NUMBER_CHECK_WORK_NAME)
        }
    }

    /**
     * Starts the number checks unless a batch is already running or waiting (KEEP). Called after
     * each internet-lists read and at app start; cheap if nothing is waiting.
     */
    fun kickNumberChecks(context: Context) {
        val app = context.applicationContext
        if (!WebListSettings.isEnabled(app)) return
        if (WebListSettings.enabledSections(app).none { !it.ratingBased }) return
        WorkManager.getInstance(app)
            .enqueueUniqueWork(NUMBER_CHECK_WORK_NAME, ExistingWorkPolicy.KEEP, numberCheckRequest(0L))
    }

    /** Called by a finished batch that left numbers waiting: the next batch runs ~10 minutes later. */
    internal fun scheduleNextNumberChecks(context: Context) {
        val app = context.applicationContext
        WorkManager.getInstance(app).enqueueUniqueWork(
            NUMBER_CHECK_WORK_NAME,
            // The current batch is still running: append so the next one waits for it.
            ExistingWorkPolicy.APPEND_OR_REPLACE,
            numberCheckRequest(NUMBER_CHECK_BATCH_DELAY_MIN),
        )
    }

    private fun numberCheckRequest(delayMinutes: Long): OneTimeWorkRequest {
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()
        return OneTimeWorkRequest.Builder(NumberCheckWorker::class.java)
            .setConstraints(constraints)
            .setInitialDelay(delayMinutes, TimeUnit.MINUTES)
            .build()
    }

    // ---- syncing (blocking: call from a background thread) ----

    /**
     * Runs the internet-lists read (if switched on) and the remote URL download (if set).
     * [fromWorker] = true skips the web read when one already happened in the last 20 hours,
     * so the background job reads the two pages at most once a day.
     */
    fun syncAll(context: Context, fromWorker: Boolean): SyncAllOutcome {
        val app = context.applicationContext
        val web = if (WebListSettings.isEnabled(app) && (!fromWorker || isWebSyncDue(app))) {
            syncWeb(app)
        } else {
            null
        }
        val remote = if (getUrl(app) != null) syncRemote(app) else null
        return SyncAllOutcome(web, remote)
    }

    private fun isWebSyncDue(context: Context): Boolean {
        val last = CallsPrefs.get(context).getLong(KEY_WEB_LAST_TIME, 0L)
        val elapsed = System.currentTimeMillis() - last
        return elapsed < 0 || elapsed >= WEB_MIN_INTERVAL_MS
    }

    fun syncWeb(context: Context): WebSyncResult {
        val app = context.applicationContext
        return synchronized(webLock) {
            val now = System.currentTimeMillis()
            val result = try {
                WebSources.sync(app.filesDir, WebListSettings.enabledSections(app), now)
            } catch (t: Throwable) {
                // WebSources.sync should never throw; be defensive anyway.
                Log.w(TAG, "Internet lists update failed", t)
                val message = app.getString(R.string.calls_sync_err_other, t.javaClass.simpleName)
                val perSite = HashMap<WebSite, SiteResult>()
                for (site in WebSite.entries) perSite[site] = SiteResult(false, 0, message)
                WebSyncResult(perSite, 0, now)
            }
            recordWebStatus(app, result, now)
            BlocklistRepository.get(app).invalidateWeb()
            result
        }.also {
            try {
                kickNumberChecks(app)
            } catch (t: Throwable) {
                Log.w(TAG, "Could not start the number checks", t)
            }
        }
    }

    private fun recordWebStatus(context: Context, result: WebSyncResult, now: Long) {
        val sites = JSONObject()
        for ((site, siteResult) in result.perSite) {
            val s = JSONObject()
            s.put("ok", siteResult.ok)
            s.put("n", siteResult.entriesFound)
            val error = siteResult.error
            if (error != null) s.put("e", error)
            sites.put(site.name, s)
        }
        val root = JSONObject()
        root.put("t", result.timeMillis)
        root.put("tracked", result.trackedNumbers)
        root.put("sites", sites)
        CallsPrefs.get(context).edit()
            .putString(KEY_WEB_STATUS, root.toString())
            .putLong(KEY_WEB_LAST_TIME, now)
            .commit()
    }

    /** Downloads the remote list URL. Never throws; a failure leaves the old list in place. */
    fun syncRemote(context: Context): SyncOutcome {
        val app = context.applicationContext
        return synchronized(remoteLock) {
            val url = getUrl(app)
                ?: return SyncOutcome(false, app.getString(R.string.calls_sync_err_no_url), 0, retryable = false)
            val outcome = try {
                val text = download(app, url)
                if (text.isBlank()) throw SyncFailure(app.getString(R.string.calls_sync_err_empty), false)
                if (Blocklist.looksLikeHtml(text)) throw SyncFailure(app.getString(R.string.calls_sync_err_html), false)
                val parsed = Blocklist.parse(text)
                if (parsed.size == 0 && parsed.invalidLines > 0) {
                    throw SyncFailure(app.getString(R.string.calls_sync_err_no_numbers), false)
                }
                BlocklistRepository.get(app).replaceRemoteList(text)
                val message = if (parsed.invalidLines > 0) {
                    app.getString(R.string.calls_sync_ok_with_invalid, parsed.size, parsed.invalidLines)
                } else {
                    app.getString(R.string.calls_sync_ok, parsed.size)
                }
                SyncOutcome(true, message, parsed.size, retryable = false)
            } catch (e: SyncFailure) {
                SyncOutcome(false, e.userMessage, 0, e.retryable)
            } catch (e: UnknownServiceException) {
                // Android blocks plain http:// unless the app allows cleartext traffic.
                SyncOutcome(false, app.getString(R.string.calls_sync_err_cleartext), 0, retryable = false)
            } catch (e: IOException) {
                Log.w(TAG, "Block list download failed", e)
                val detail = e.message ?: e.javaClass.simpleName
                SyncOutcome(false, app.getString(R.string.calls_sync_err_network, detail), 0, retryable = true)
            } catch (e: Exception) {
                Log.w(TAG, "Block list update failed", e)
                SyncOutcome(false, app.getString(R.string.calls_sync_err_other, e.javaClass.simpleName), 0, retryable = false)
            }
            recordRemoteStatus(app, outcome)
            outcome
        }
    }

    private fun recordRemoteStatus(context: Context, outcome: SyncOutcome) {
        val editor = CallsPrefs.get(context).edit()
            .putLong(KEY_LAST_TIME, System.currentTimeMillis())
            .putBoolean(KEY_LAST_OK, outcome.ok)
            .putString(KEY_LAST_MESSAGE, outcome.message)
        if (outcome.ok) editor.putInt(KEY_LAST_COUNT, outcome.count)
        editor.commit()
    }

    private class SyncFailure(val userMessage: String, val retryable: Boolean) : Exception(userMessage)

    private fun download(context: Context, startUrl: String): String {
        var url = URL(startUrl)
        for (redirect in 0..MAX_REDIRECTS) {
            val connection = url.openConnection() as HttpURLConnection
            try {
                connection.connectTimeout = TIMEOUT_MS
                connection.readTimeout = TIMEOUT_MS
                connection.instanceFollowRedirects = true
                connection.useCaches = false
                connection.setRequestProperty("Accept", "text/plain, */*;q=0.5")
                val code = connection.responseCode
                if (code in 300..399) {
                    // HttpURLConnection does not follow http <-> https redirects by itself.
                    val location = connection.getHeaderField("Location")
                        ?: throw SyncFailure(context.getString(R.string.calls_sync_err_http, code), false)
                    val next = URL(url, location)
                    if (next.protocol != "http" && next.protocol != "https") {
                        throw SyncFailure(context.getString(R.string.calls_sync_err_http, code), false)
                    }
                    url = next
                    continue
                }
                if (code != HttpURLConnection.HTTP_OK) {
                    throw SyncFailure(context.getString(R.string.calls_sync_err_http, code), retryable = code >= 500)
                }
                if (connection.contentLengthLong > MAX_BYTES) {
                    throw SyncFailure(context.getString(R.string.calls_sync_err_too_big), false)
                }
                val bytes = connection.inputStream.use { readLimited(it, MAX_BYTES) }
                    ?: throw SyncFailure(context.getString(R.string.calls_sync_err_too_big), false)
                return String(bytes, Charsets.UTF_8)
            } finally {
                connection.disconnect()
            }
        }
        throw SyncFailure(context.getString(R.string.calls_sync_err_redirects), false)
    }

    /** Reads at most [limit] bytes; returns null if the stream is longer. */
    private fun readLimited(input: InputStream, limit: Int): ByteArray? {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8 * 1024)
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            if (out.size() + read > limit) return null
            out.write(buffer, 0, read)
        }
        return out.toByteArray()
    }
}

/** Daily background update; see [BlocklistSync.syncAll]. */
class BlocklistSyncWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val outcome = withContext(Dispatchers.IO) {
            BlocklistSync.syncAll(applicationContext, fromWorker = true)
        }
        val remote = outcome.remote
        // Retrying is safe for the web lists: syncAll skips them if they were read recently.
        return if (remote != null && !remote.ok && remote.retryable && runAttemptCount < 3) {
            Result.retry()
        } else {
            Result.success()
        }
    }
}

/**
 * One batch of white-pages.gr number checks ([WebSources.verifyBatch]); schedules the next batch
 * while numbers are waiting. Progress is saved after every lookup, so a stopped worker loses
 * nothing. Never retries on its own: the site is not asked again before the next batch.
 */
class NumberCheckWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val app = applicationContext
        if (!WebListSettings.isEnabled(app)) return Result.success()
        val result = runInterruptible(Dispatchers.IO) {
            WebSources.verifyBatch(
                app.filesDir,
                WebListSettings.enabledSections(app),
                WebListSettings.minBadReviews(app),
            )
        }
        BlocklistRepository.get(app).invalidateWeb()
        if (result.shouldContinue && !isStopped) BlocklistSync.scheduleNextNumberChecks(app)
        return Result.success()
    }
}
