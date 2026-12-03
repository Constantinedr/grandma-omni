package com.grandma.omni.update

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.util.Log
import androidx.annotation.RequiresApi
import androidx.core.content.FileProvider
import androidx.core.content.pm.PackageInfoCompat
import com.grandma.omni.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL

/** What the update section on the home screen shows. */
sealed interface UpdateState {
    data object Idle : UpdateState
    data object Checking : UpdateState
    data object UpToDate : UpdateState

    /** [percent] is 0..100, or -1 when the download size is unknown. */
    data class Downloading(val percent: Int) : UpdateState

    /**
     * The new APK is downloaded and checked (same app, newer, same signing key).
     * [installerOpened]: Android's installer was already shown once, so it is not opened again
     * by itself (the user may have pressed "Cancel" there).
     */
    data class ReadyToInstall(val versionName: String, val installerOpened: Boolean) : UpdateState

    data class Failed(val message: String) : UpdateState
}

/**
 * In-app update from the GitHub "latest" release that CI publishes on every push to `main`
 * (see `.github/workflows/android.yml`):
 *
 *  1. read `version.txt` (a few bytes) and compare its versionCode with the installed one,
 *  2. if newer, download `omni.apk` into the app's cache,
 *  3. check the file: it must be Omni, newer than the installed app and signed with the same key,
 *  4. hand it to Android's installer, which asks "Update this app?". The update keeps all data.
 *
 * Opening the installer is left to the UI ([openInstaller]) because Android only lets an app open
 * it while the app is on screen.
 */
object AppUpdater {

    private const val TAG = "OmniUpdater"

    /** The release CI replaces on every push to main; `/latest/download/<asset>` always points at it. */
    private const val RELEASE_DOWNLOAD_URL =
        "https://github.com/Constantinedr/grandma-omni/releases/latest/download/"
    private const val VERSION_URL = RELEASE_DOWNLOAD_URL + "version.txt"
    private const val APK_URL = RELEASE_DOWNLOAD_URL + "omni.apk"

    /** Folder in cacheDir; must match res/xml/update_paths.xml. */
    private const val UPDATES_DIR = "updates"
    private const val APK_NAME = "omni.apk"
    private const val PART_NAME = "omni.apk.part"

    private const val MAX_APK_BYTES = 200L * 1024 * 1024
    private const val MAX_TEXT_BYTES = 4 * 1024
    private const val TIMEOUT_MS = 30_000
    private const val MAX_REDIRECTS = 5
    private const val USER_AGENT = "OmniApp-updater"
    private const val APK_MIME = "application/vnd.android.package-archive"

    /** Survives leaving the home screen, so a download keeps going in the background. */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Guards the files in [UPDATES_DIR]. */
    private val fileLock = Any()

    private val _state = MutableStateFlow<UpdateState>(UpdateState.Idle)
    val state: StateFlow<UpdateState> = _state.asStateFlow()

    // ---- installed version ----

    fun installedVersionName(context: Context): String = try {
        installedPackageInfo(context).versionName ?: "?"
    } catch (e: Exception) {
        "?"
    }

    private fun installedVersionCode(context: Context): Long =
        PackageInfoCompat.getLongVersionCode(installedPackageInfo(context))

    @Suppress("DEPRECATION")
    private fun installedPackageInfo(context: Context): PackageInfo =
        context.packageManager.getPackageInfo(context.packageName, 0)

    // ---- checking and downloading ----

    /** Checks for a newer build and downloads it if there is one. Does nothing while already busy. */
    fun checkAndDownload(context: Context) {
        val app = context.applicationContext
        val current = _state.value
        if (current is UpdateState.Checking || current is UpdateState.Downloading) return
        _state.value = UpdateState.Checking
        scope.launch {
            _state.value = try {
                synchronized(fileLock) { runUpdate(app) }
            } catch (t: Throwable) {
                Log.w(TAG, "Update failed", t)
                UpdateState.Failed(app.getString(R.string.update_err_other, t.javaClass.simpleName))
            }
        }
    }

    /** Called at app start: deletes a downloaded APK that is already installed (or unusable). */
    fun cleanUpOldDownload(context: Context) {
        val app = context.applicationContext
        scope.launch {
            try {
                synchronized(fileLock) { deleteStaleFiles(app) }
            } catch (t: Throwable) {
                Log.w(TAG, "Could not clean up old update", t)
            }
        }
    }

    private fun deleteStaleFiles(app: Context) {
        val dir = File(app.cacheDir, UPDATES_DIR)
        File(dir, PART_NAME).delete()
        val apk = File(dir, APK_NAME)
        if (apk.isFile && checkApkOrNull(app, apk, installedVersionCode(app)) == null) {
            apk.delete()
        }
    }

    private fun runUpdate(app: Context): UpdateState {
        val dir = File(app.cacheDir, UPDATES_DIR)
        val apk = File(dir, APK_NAME)
        val part = File(dir, PART_NAME)
        return try {
            val installed = installedVersionCode(app)
            val remote = parseVersionFile(downloadText(VERSION_URL))
                ?: return UpdateState.Failed(app.getString(R.string.update_err_bad_version))
            if (remote <= installed) {
                apk.delete()
                return UpdateState.UpToDate
            }

            // Already downloaded earlier, e.g. before Android restarted the app after the user
            // allowed installing updates.
            val cached = if (apk.isFile) checkApkOrNull(app, apk, installed) else null
            if (cached != null && cached.versionCode >= remote) {
                return UpdateState.ReadyToInstall(cached.versionName, installerOpened = false)
            }

            if (!dir.isDirectory && !dir.mkdirs()) throw IOException("Cannot create $dir")
            _state.value = UpdateState.Downloading(0)
            downloadFile(APK_URL, part) { percent -> _state.value = UpdateState.Downloading(percent) }
            apk.delete()
            if (!part.renameTo(apk)) throw IOException("Cannot rename the downloaded file")

            val checked = checkApk(app, apk, installed)
            if (checked == null) {
                // version.txt said newer, but the APK is not (e.g. versionCode no longer follows
                // the CI run number). Nothing to install.
                apk.delete()
                UpdateState.UpToDate
            } else {
                UpdateState.ReadyToInstall(checked.versionName, installerOpened = false)
            }
        } catch (e: UpdateFailure) {
            apk.delete()
            UpdateState.Failed(app.getString(e.messageRes))
        } catch (e: NotFoundException) {
            UpdateState.Failed(app.getString(R.string.update_err_not_found))
        } catch (e: HttpStatusException) {
            UpdateState.Failed(app.getString(R.string.update_err_http, e.code))
        } catch (e: IOException) {
            Log.w(TAG, "Update download failed", e)
            UpdateState.Failed(app.getString(R.string.update_err_network))
        } finally {
            part.delete()
        }
    }

    // ---- checking the downloaded APK ----

    private class ApkVersion(val versionCode: Long, val versionName: String)

    private class UpdateFailure(val messageRes: Int) : Exception()

    private fun checkApkOrNull(app: Context, apk: File, installedCode: Long): ApkVersion? = try {
        checkApk(app, apk, installedCode)
    } catch (e: UpdateFailure) {
        null
    }

    /**
     * Returns the APK's version if it is Omni, newer than [installedCode] and signed like the
     * installed app; null if it is not newer. Throws [UpdateFailure] if it is the wrong file.
     */
    @Suppress("DEPRECATION")
    private fun checkApk(app: Context, apk: File, installedCode: Long): ApkVersion? {
        val pm = app.packageManager
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) PackageManager.GET_SIGNING_CERTIFICATES else 0
        val archive = pm.getPackageArchiveInfo(apk.path, flags)
        if (archive == null || archive.packageName != app.packageName) {
            throw UpdateFailure(R.string.update_err_bad_file)
        }
        val code = PackageInfoCompat.getLongVersionCode(archive)
        if (code <= installedCode) return null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && !hasSameSigner(pm, app.packageName, archive)) {
            // Android would refuse it anyway ("App not installed"); say why, and that
            // uninstalling first would delete Grandma's data.
            throw UpdateFailure(R.string.update_err_signature)
        }
        return ApkVersion(code, archive.versionName ?: code.toString())
    }

    /** True if [archive] is signed with the installed app's key, or if Android does not tell us. */
    @RequiresApi(Build.VERSION_CODES.P)
    @Suppress("DEPRECATION")
    private fun hasSameSigner(pm: PackageManager, packageName: String, archive: PackageInfo): Boolean {
        val newSigners = archive.signingInfo?.apkContentsSigners ?: return true
        val installed = pm.getPackageInfo(packageName, PackageManager.GET_SIGNING_CERTIFICATES)
        val oldSigners = installed.signingInfo?.apkContentsSigners ?: return true
        return newSigners.toSet() == oldSigners.toSet()
    }

    // ---- installing ----

    /** Whether Android lets Omni open the installer ("Install unknown apps" for Omni). */
    fun canInstall(context: Context): Boolean = try {
        context.packageManager.canRequestPackageInstalls()
    } catch (e: Exception) {
        false
    }

    /** Opens the system screen where the user allows Omni to install updates. */
    fun openInstallPermissionSettings(context: Context) {
        val intent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
        try {
            context.startActivity(intent)
        } catch (e: ActivityNotFoundException) {
            try {
                context.startActivity(Intent(Settings.ACTION_SETTINGS))
            } catch (e2: ActivityNotFoundException) {
                // Nothing else to try.
            }
        }
    }

    /** Opens Android's installer for the downloaded APK. Call with an Activity context. */
    fun openInstaller(context: Context) {
        val apk = File(File(context.cacheDir, UPDATES_DIR), APK_NAME)
        if (!apk.isFile) {
            _state.value = UpdateState.Failed(context.getString(R.string.update_err_bad_file))
            return
        }
        _state.update { if (it is UpdateState.ReadyToInstall) it.copy(installerOpened = true) else it }
        try {
            val uri = FileProvider.getUriForFile(context, context.packageName + ".updates", apk)
            val intent = Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, APK_MIME)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            context.startActivity(intent)
        } catch (e: ActivityNotFoundException) {
            _state.value = UpdateState.Failed(context.getString(R.string.update_err_no_installer))
        } catch (e: IllegalArgumentException) {
            Log.w(TAG, "FileProvider refused the update file", e)
            _state.value = UpdateState.Failed(context.getString(R.string.update_err_other, e.javaClass.simpleName))
        }
    }

    // ---- HTTP ----

    private class HttpStatusException(val code: Int) : IOException("HTTP $code")
    private class NotFoundException : IOException("HTTP 404")

    /** GET that follows redirects (GitHub sends downloads to its file server), https only. */
    private fun <T> httpGet(url: String, accept: String, read: (HttpURLConnection) -> T): T {
        var current = URL(url)
        for (hop in 0..MAX_REDIRECTS) {
            val conn = current.openConnection() as HttpURLConnection
            try {
                conn.instanceFollowRedirects = false
                conn.connectTimeout = TIMEOUT_MS
                conn.readTimeout = TIMEOUT_MS
                conn.useCaches = false
                conn.setRequestProperty("User-Agent", USER_AGENT)
                conn.setRequestProperty("Accept", accept)
                // Byte-exact body with a real Content-Length, so the progress bar works.
                conn.setRequestProperty("Accept-Encoding", "identity")
                val code = conn.responseCode
                if (code in 300..399) {
                    val location = conn.getHeaderField("Location") ?: throw HttpStatusException(code)
                    val next = URL(current, location)
                    if (next.protocol != "https") throw IOException("Redirect to ${next.protocol}")
                    current = next
                    continue
                }
                if (code == HttpURLConnection.HTTP_NOT_FOUND) throw NotFoundException()
                if (code !in 200..299) throw HttpStatusException(code)
                return read(conn)
            } finally {
                conn.disconnect()
            }
        }
        throw IOException("Too many redirects")
    }

    private fun downloadText(url: String): String = httpGet(url, "text/plain, */*;q=0.5") { conn ->
        val bytes = conn.inputStream.use { readAtMost(it, MAX_TEXT_BYTES) }
            ?: throw UpdateFailure(R.string.update_err_bad_version)
        String(bytes, Charsets.UTF_8)
    }

    private fun downloadFile(url: String, dest: File, onProgress: (Int) -> Unit) {
        httpGet<Unit>(url, "application/octet-stream, */*;q=0.5") { conn ->
            val total = conn.contentLengthLong
            if (total > MAX_APK_BYTES) throw UpdateFailure(R.string.update_err_too_big)
            var done = 0L
            var lastPercent = Int.MIN_VALUE
            conn.inputStream.use { input ->
                FileOutputStream(dest).use { out ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        done += n
                        if (done > MAX_APK_BYTES) throw UpdateFailure(R.string.update_err_too_big)
                        out.write(buffer, 0, n)
                        val percent = if (total > 0) (done * 100 / total).toInt().coerceIn(0, 100) else -1
                        if (percent != lastPercent) {
                            lastPercent = percent
                            onProgress(percent)
                        }
                    }
                }
            }
            if (total > 0 && done != total) throw IOException("Download incomplete: $done of $total bytes")
        }
    }

    /** Reads at most [limit] bytes; returns null if the stream is longer. */
    private fun readAtMost(input: InputStream, limit: Int): ByteArray? {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(1024)
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            if (out.size() + n > limit) return null
            out.write(buffer, 0, n)
        }
        return out.toByteArray()
    }
}
