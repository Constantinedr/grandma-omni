package com.grandma.omni.landline

import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import androidx.core.content.ContextCompat
import com.grandma.omni.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Foreground service ("specialUse") that checks the router every few seconds while the phone is on
 * Wi-Fi. It holds a partial wake lock between checks, because with the screen off Android would
 * otherwise put the phone to sleep and the checks would stop. That costs some battery; it is the
 * price of warning within seconds. Android also needs Omni excluded from battery optimisation,
 * or it ignores the wake lock in deep sleep (the screen asks for this).
 */
class LandlineService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var loop: Job? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var shownText: String? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Always go foreground first: Android requires it after startForegroundService().
        goForeground(shownText ?: getString(R.string.landline_monitor_starting))
        if (!LandlineSettings.isEnabled(this)) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (loop?.isActive != true) {
            loop = scope.launch { runChecks() }
        }
        return START_STICKY
    }

    private suspend fun runChecks() {
        val lock = (getSystemService(Context.POWER_SERVICE) as PowerManager)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Omni:landline")
            .apply { setReferenceCounted(false) }
        wakeLock = lock
        while (scope.isActive && LandlineSettings.isEnabled(this)) {
            lock.acquire(WAKE_LOCK_TIMEOUT_MS)
            val status = LandlineMonitor.checkNow(this)
            updateNotification(status)
            val wait = delayAfter(status.code)
            // Stay awake only while there is something to watch (home Wi-Fi with the router).
            if (status.code != LandlineStatusCode.OK && status.code != LandlineStatusCode.NETWORK_ERROR) {
                lock.release()
            }
            delay(wait)
        }
        stopSelf()
    }

    private fun updateNotification(status: LandlineStatus) {
        val text = getString(statusTextRes(status.code))
        if (text == shownText) return
        goForeground(text)
    }

    private fun goForeground(text: String) {
        shownText = text
        val notification = LandlineNotifications.monitorNotification(this, text)
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(LandlineNotifications.MONITOR_NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            } else {
                startForeground(LandlineNotifications.MONITOR_NOTIFICATION_ID, notification)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Could not start in the foreground", e)
            stopSelf()
        }
    }

    override fun onDestroy() {
        scope.cancel()
        wakeLock?.let { if (it.isHeld) it.release() }
        super.onDestroy()
    }

    companion object {
        private const val TAG = "OmniLandline"
        private const val WAKE_LOCK_TIMEOUT_MS = 2L * 60 * 1000

        /** Seconds between checks: often while the router answers, rarely when something is wrong. */
        internal fun delayAfter(code: LandlineStatusCode): Long = when (code) {
            LandlineStatusCode.OK -> 10_000L
            LandlineStatusCode.NETWORK_ERROR -> 30_000L
            LandlineStatusCode.NOT_ON_WIFI, LandlineStatusCode.BAD_RESPONSE -> 60_000L
            LandlineStatusCode.NOT_SPEEDPORT -> 5L * 60_000
            // Wrong password: do not lock the router; the screen restarts us after a fix.
            LandlineStatusCode.WRONG_PASSWORD, LandlineStatusCode.LOCKED, LandlineStatusCode.NO_PASSWORD -> 30L * 60_000
        }

        internal fun statusTextRes(code: LandlineStatusCode): Int = when (code) {
            LandlineStatusCode.OK -> R.string.landline_status_ok
            LandlineStatusCode.NO_PASSWORD -> R.string.landline_status_no_password
            LandlineStatusCode.NOT_ON_WIFI -> R.string.landline_status_not_on_wifi
            LandlineStatusCode.NOT_SPEEDPORT -> R.string.landline_status_not_speedport
            LandlineStatusCode.WRONG_PASSWORD -> R.string.landline_status_wrong_password
            LandlineStatusCode.LOCKED -> R.string.landline_status_locked
            LandlineStatusCode.NETWORK_ERROR -> R.string.landline_status_network
            LandlineStatusCode.BAD_RESPONSE -> R.string.landline_status_bad_response
        }

        /** Starts the service if the feature is on. Safe to call from anywhere (errors are logged). */
        fun startIfEnabled(context: Context) {
            if (!LandlineSettings.isEnabled(context)) return
            try {
                ContextCompat.startForegroundService(context, Intent(context, LandlineService::class.java))
            } catch (e: Exception) {
                // Android 12+ refuses to start it from the background; the next app start retries.
                Log.w(TAG, "Could not start landline service", e)
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, LandlineService::class.java))
        }

        /** Stop and start again, so a new password is used right away. */
        fun restart(context: Context) {
            stop(context)
            startIfEnabled(context)
        }
    }
}

/** Starts the landline service again after a reboot and after Omni is updated. */
class LandlineBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED ->
                LandlineService.startIfEnabled(context.applicationContext)
        }
    }
}
