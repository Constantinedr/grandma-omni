package com.grandma.omni.landline

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.grandma.omni.MainActivity
import com.grandma.omni.R
import com.grandma.omni.calls.BlockSource
import com.grandma.omni.calls.PhoneNumbers

/** The quiet "Omni is watching the landline" notification and the loud scam warnings. */
internal object LandlineNotifications {

    private const val TAG = "OmniLandline"
    private const val CHANNEL_MONITOR = "landline_monitor"
    private const val CHANNEL_ALERTS = "landline_alerts"
    const val MONITOR_NOTIFICATION_ID = 4100
    private const val ALERT_ID_BASE = 4200

    fun ensureChannels(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        val monitor = NotificationChannel(
            CHANNEL_MONITOR,
            context.getString(R.string.landline_channel_monitor),
            NotificationManager.IMPORTANCE_LOW,
        )
        monitor.setShowBadge(false)
        val alerts = NotificationChannel(
            CHANNEL_ALERTS,
            context.getString(R.string.landline_channel_alerts),
            NotificationManager.IMPORTANCE_HIGH,
        )
        alerts.enableVibration(true)
        alerts.vibrationPattern = longArrayOf(0, 600, 300, 600, 300, 600)
        alerts.lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        manager.createNotificationChannel(monitor)
        manager.createNotificationChannel(alerts)
    }

    fun monitorNotification(context: Context, text: String): Notification {
        ensureChannels(context)
        val open = PendingIntent.getActivity(
            context, 0,
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(context, CHANNEL_MONITOR)
            .setSmallIcon(android.R.drawable.stat_sys_phone_call)
            .setContentTitle(context.getString(R.string.landline_monitor_title))
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(open)
            .build()
    }

    /**
     * Shows the red warning. With the "full-screen" permission Android opens
     * [LandlineAlertActivity] right away when the phone is locked; otherwise (or while the phone
     * is in use) it appears as a loud pop-up notification that opens it when tapped.
     */
    fun showScamAlert(context: Context, call: LandlineCall, source: BlockSource) {
        ensureChannels(context)
        val id = ALERT_ID_BASE + (call.key.hashCode() and 0x3FFF)
        val open = PendingIntent.getActivity(
            context, id,
            LandlineAlertActivity.intent(context, call, source, id),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val number = displayNumber(context, call)
        val text = context.getString(
            if (call.kind == LandlineCallKind.MISSED) R.string.landline_alert_missed_short else R.string.landline_alert_taken_short,
            number,
        )
        val notification = NotificationCompat.Builder(context, CHANNEL_ALERTS)
            .setSmallIcon(android.R.drawable.stat_sys_warning)
            .setColor(0xFFB71C1C.toInt())
            .setContentTitle(context.getString(R.string.landline_alert_title))
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setContentIntent(open)
            .setFullScreenIntent(open, true)
            .setAutoCancel(true)
            .build()
        try {
            NotificationManagerCompat.from(context).notify(id, notification)
        } catch (e: SecurityException) {
            // No notification permission: nothing we can show.
            Log.w(TAG, "Cannot show landline warning", e)
        }
    }

    fun cancel(context: Context, id: Int) {
        NotificationManagerCompat.from(context).cancel(id)
    }

    fun displayNumber(context: Context, call: LandlineCall): String {
        val normalized = call.normalized ?: return context.getString(R.string.landline_hidden_number)
        return PhoneNumbers.formatForDisplay(normalized)
    }
}
