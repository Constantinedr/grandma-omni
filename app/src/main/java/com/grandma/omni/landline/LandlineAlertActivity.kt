package com.grandma.omni.landline

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.grandma.omni.R
import com.grandma.omni.calls.BlockSource
import com.grandma.omni.ui.BigButton
import com.grandma.omni.ui.theme.OmniTheme

/** Full-screen red warning after a landline call from a blocked number. Opens over the lock screen. */
class LandlineAlertActivity : ComponentActivity() {

    private class Alert(val missed: Boolean, val number: String, val time: String, val notificationId: Int)

    private val alert = mutableStateOf<Alert?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON)
        }
        alert.value = readAlert(intent)
        setContent {
            OmniTheme {
                val current = alert.value
                if (current != null) {
                    AlertContent(current) {
                        LandlineNotifications.cancel(this, current.notificationId)
                        finish()
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        alert.value = readAlert(intent)
    }

    private fun readAlert(intent: Intent): Alert = Alert(
        missed = intent.getStringExtra(EXTRA_KIND) == LandlineCallKind.MISSED.name,
        number = intent.getStringExtra(EXTRA_NUMBER).orEmpty(),
        time = intent.getStringExtra(EXTRA_TIME).orEmpty(),
        notificationId = intent.getIntExtra(EXTRA_NOTIFICATION_ID, 0),
    )

    @Composable
    private fun AlertContent(alert: Alert, onDone: () -> Unit) {
        Surface(modifier = Modifier.fillMaxSize(), color = AlertRed, contentColor = Color.White) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .safeDrawingPadding()
                    .verticalScroll(rememberScrollState())
                    .padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                Spacer(Modifier.height(8.dp))
                Icon(Icons.Filled.Warning, contentDescription = null, modifier = Modifier.size(96.dp))
                Text(
                    text = stringResource(R.string.landline_alert_title),
                    style = MaterialTheme.typography.displaySmall,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center,
                )
                Text(
                    text = stringResource(if (alert.missed) R.string.landline_alert_missed_long else R.string.landline_alert_taken_long),
                    style = MaterialTheme.typography.headlineSmall,
                    textAlign = TextAlign.Center,
                )
                Text(
                    text = stringResource(R.string.landline_alert_number, alert.number, alert.time),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(8.dp))
                BigButton(
                    text = stringResource(R.string.landline_alert_ok),
                    onClick = onDone,
                    containerColor = Color.White,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }

    companion object {
        private val AlertRed = Color(0xFFB71C1C)
        private const val EXTRA_KIND = "kind"
        private const val EXTRA_NUMBER = "number"
        private const val EXTRA_TIME = "time"
        private const val EXTRA_SOURCE = "source"
        private const val EXTRA_NOTIFICATION_ID = "notification_id"

        fun intent(context: Context, call: LandlineCall, source: BlockSource, notificationId: Int): Intent =
            Intent(context, LandlineAlertActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(EXTRA_KIND, call.kind.name)
                .putExtra(EXTRA_NUMBER, LandlineNotifications.displayNumber(context, call))
                .putExtra(EXTRA_TIME, call.time.take(5))
                .putExtra(EXTRA_SOURCE, source.name)
                .putExtra(EXTRA_NOTIFICATION_ID, notificationId)
    }
}
