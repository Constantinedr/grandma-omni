package com.grandma.omni.landline

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.util.Log
import com.grandma.omni.calls.BlocklistRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.IOException
import java.time.ZoneId

/**
 * One check of the landline: read the router's call log over home Wi-Fi, find calls that were
 * not there last time, and warn about recent incoming ones from blocked numbers.
 *
 * The router only adds a call to its log when the call ENDS (tested: a missed call appeared about
 * two seconds after the caller hung up), so this can warn right after a call, not while it rings.
 * Used by [LandlineService] every few seconds and by the screen's "Ανανέωση" button.
 */
object LandlineMonitor {

    private const val TAG = "OmniLandline"

    private val client = SpeedportClient()
    private val lock = Any()

    private val _status = MutableStateFlow<LandlineStatus?>(null)

    /** Latest check result; the screen reloads when it changes. */
    val status: StateFlow<LandlineStatus?> = _status.asStateFlow()

    /** Blocking (network): call from a background thread. Never throws. */
    fun checkNow(context: Context): LandlineStatus {
        val app = context.applicationContext
        return synchronized(lock) {
            val now = System.currentTimeMillis()
            val status = try {
                val password = LandlineSettings.password(app)
                val network = wifiNetwork(app)
                when {
                    password == null -> LandlineStatus(LandlineStatusCode.NO_PASSWORD, now)
                    network == null -> LandlineStatus(LandlineStatusCode.NOT_ON_WIFI, now)
                    else -> {
                        val calls = client.fetchCallLog(network, password)
                        process(app, calls, now)
                        LandlineStatus(LandlineStatusCode.OK, now)
                    }
                }
            } catch (e: RouterException) {
                LandlineStatus(e.code, now)
            } catch (e: IOException) {
                LandlineStatus(LandlineStatusCode.NETWORK_ERROR, now, e.javaClass.simpleName)
            } catch (e: Exception) {
                Log.w(TAG, "Landline check failed", e)
                LandlineStatus(LandlineStatusCode.BAD_RESPONSE, now, e.javaClass.simpleName)
            }
            LandlineSettings.setStatus(app, status)
            _status.value = status
            status
        }
    }

    private fun process(app: Context, calls: List<LandlineCall>, now: Long) {
        val previous = LandlineSettings.seenKeys(app)
        val zone = ZoneId.systemDefault()
        val repo = BlocklistRepository.get(app)
        // Oldest first, so several warnings stack in the order the calls happened.
        for (call in LandlineLogic.newIncoming(calls, previous).asReversed()) {
            if (!LandlineLogic.isRecent(call, now, zone)) continue
            // Same rules as the mobile: lists + manual blocks, and "Ποτέ μπλοκάρισμα" wins.
            val source = repo.findMatch(call.number) ?: continue
            LandlineNotifications.showScamAlert(app, call, source)
        }
        val keys = calls.map { it.key }.toSet()
        if (keys != previous) {
            LandlineSettings.setSeenKeys(app, keys)
            LandlineSettings.setCachedCalls(app, calls.filter { it.kind.isIncoming }.take(LandlineSettings.CACHE_SIZE))
        }
    }

    /** The Wi-Fi network (even when Android prefers mobile data), or null when not on Wi-Fi. */
    private fun wifiNetwork(context: Context): Network? {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return null
        val active = cm.activeNetwork
        if (active != null && cm.getNetworkCapabilities(active)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true) {
            return active
        }
        @Suppress("DEPRECATION")
        return cm.allNetworks.firstOrNull { cm.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true }
    }
}
