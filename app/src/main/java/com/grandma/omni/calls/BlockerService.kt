package com.grandma.omni.calls

import android.os.Build
import android.telecom.Call
import android.telecom.CallScreeningService
import android.telecom.CallScreeningService.CallResponse
import android.util.Log

/**
 * Rejects incoming calls from blocked numbers. Android binds to it only while Omni holds the
 * "call screening" role (Android 10+). Declared in the manifest by the app skeleton.
 *
 * Safety rules: respond fast (no network, only cached lists), and ANY error allows the call —
 * a bug must never block a real caller. respondToCall is called exactly once.
 */
class BlockerService : CallScreeningService() {

    override fun onScreenCall(callDetails: Call.Details) {
        var rawNumber: String? = null
        var source: BlockSource? = null
        try {
            if (isIncoming(callDetails)) {
                val number = callDetails.handle?.schemeSpecificPart
                // Hidden / unknown caller: v1 does not block these.
                if (!number.isNullOrBlank()) {
                    rawNumber = number
                    source = BlocklistRepository.get(applicationContext).findMatch(number)
                }
            }
        } catch (t: Throwable) {
            Log.w(TAG, "Screening failed; allowing the call", t)
            source = null
        }

        var blocked = false
        val response: CallResponse = try {
            if (source != null) {
                val blockResponse = CallResponse.Builder()
                    .setDisallowCall(true)
                    .setRejectCall(true)
                    .setSkipCallLog(false)
                    .setSkipNotification(true)
                    .build()
                blocked = true
                blockResponse
            } else {
                CallResponse.Builder().build()
            }
        } catch (t: Throwable) {
            Log.w(TAG, "Could not build response; allowing the call", t)
            blocked = false
            CallResponse.Builder().build()
        }

        try {
            respondToCall(callDetails, response)
        } catch (t: Throwable) {
            Log.e(TAG, "respondToCall failed", t)
            return
        }

        val number = rawNumber
        val matched = source
        if (blocked && number != null && matched != null) {
            try {
                BlockedCallLog.add(
                    applicationContext,
                    BlockedCall(
                        rawNumber = number,
                        normalized = PhoneNumbers.normalize(number) ?: number,
                        timeMillis = System.currentTimeMillis(),
                        source = matched,
                    ),
                )
            } catch (t: Throwable) {
                Log.w(TAG, "Could not log blocked call", t)
            }
        }
    }

    private fun isIncoming(details: Call.Details): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            return details.callDirection == Call.Details.DIRECTION_INCOMING
        }
        return true
    }

    private companion object {
        const val TAG = "OmniBlocker"
    }
}
