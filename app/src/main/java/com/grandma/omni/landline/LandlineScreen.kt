package com.grandma.omni.landline

import android.Manifest
import android.app.NotificationManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.grandma.omni.R
import com.grandma.omni.calls.BlockSource
import com.grandma.omni.calls.BlocklistRepository
import com.grandma.omni.calls.PhoneNumbers
import com.grandma.omni.ui.BigButton
import com.grandma.omni.ui.OmniScaffold
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Everything the screen shows; loaded on Dispatchers.IO. */
private data class LandlineUiData(
    val enabled: Boolean,
    val hasPassword: Boolean,
    val status: LandlineStatus?,
    val calls: List<LandlineCall>,
    /** normalized number -> list that blocks it, for the calls above. */
    val blocked: Map<String, BlockSource>,
    val notificationsAllowed: Boolean,
    val batteryUnrestricted: Boolean,
    val fullScreenAllowed: Boolean,
)

private fun loadUiData(context: Context): LandlineUiData {
    val calls = LandlineSettings.cachedCalls(context)
    val repo = BlocklistRepository.get(context)
    val blocked = HashMap<String, BlockSource>()
    for (call in calls) {
        val normalized = call.normalized ?: continue
        if (normalized !in blocked) repo.findMatch(normalized)?.let { blocked[normalized] = it }
    }
    return LandlineUiData(
        enabled = LandlineSettings.isEnabled(context),
        hasPassword = LandlineSettings.password(context) != null,
        status = LandlineSettings.status(context),
        calls = calls,
        blocked = blocked,
        notificationsAllowed = NotificationManagerCompat.from(context).areNotificationsEnabled(),
        batteryUnrestricted = context.getSystemService(PowerManager::class.java)
            ?.isIgnoringBatteryOptimizations(context.packageName) == true,
        fullScreenAllowed = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            context.getSystemService(NotificationManager::class.java)?.canUseFullScreenIntent() == true
        } else {
            true
        },
    )
}

/**
 * "Σταθερό τηλέφωνο": switch for the landline warnings, the setup steps they need, the recent
 * calls to the landline (from the router) and the router password.
 */
@Composable
fun LandlineScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val appContext = context.applicationContext
    val scope = rememberCoroutineScope()

    var data by remember { mutableStateOf<LandlineUiData?>(null) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var passwordInput by rememberSaveable { mutableStateOf("") }
    var showPassword by rememberSaveable { mutableStateOf(false) }

    fun reload() {
        scope.launch { data = withContext(Dispatchers.IO) { loadUiData(appContext) } }
    }

    val notificationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        // No dialog appears once the user has said no twice: open the settings instead.
        if (!granted) openNotificationSettings(context)
        reload()
    }

    fun askForNotifications() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            openNotificationSettings(context)
        }
    }

    fun checkNow(restartService: Boolean) {
        if (busy) return
        busy = true
        message = null
        scope.launch {
            val status = withContext(Dispatchers.IO) { LandlineMonitor.checkNow(appContext) }
            message = context.getString(LandlineService.statusTextRes(status.code))
            busy = false
            if (restartService) LandlineService.restart(context)
            reload()
        }
    }

    fun setEnabled(on: Boolean) {
        val d = data ?: return
        if (on && !d.hasPassword) {
            message = context.getString(R.string.landline_need_password)
            return
        }
        LandlineSettings.setEnabled(appContext, on)
        if (on) {
            LandlineService.startIfEnabled(context)
            if (!d.notificationsAllowed) askForNotifications()
        } else {
            LandlineService.stop(context)
        }
        message = null
        reload()
    }

    fun savePassword() {
        val password = passwordInput.trim()
        if (password.isEmpty()) return
        LandlineSettings.setPassword(appContext, password)
        passwordInput = ""
        checkNow(restartService = LandlineSettings.isEnabled(appContext))
    }

    fun block(normalized: String) {
        scope.launch {
            withContext(Dispatchers.IO) { BlocklistRepository.get(appContext).addManual(normalized) }
            Toast.makeText(
                context,
                context.getString(R.string.landline_blocked_ok, PhoneNumbers.formatForDisplay(normalized)),
                Toast.LENGTH_LONG,
            ).show()
            reload()
        }
    }

    LifecycleResumeEffect(Unit) {
        reload()
        onPauseOrDispose { }
    }
    // Show the background service's latest check as soon as it finishes.
    val monitorStatus by LandlineMonitor.status.collectAsStateWithLifecycle()
    LaunchedEffect(monitorStatus) { reload() }

    OmniScaffold(title = stringResource(R.string.landline_title), onBack = onBack) { padding ->
        val d = data
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            if (d == null) {
                item(key = "loading") { BodyText(stringResource(R.string.landline_loading)) }
                return@LazyColumn
            }

            item(key = "intro") { BodyText(stringResource(R.string.landline_intro)) }

            item(key = "switch") {
                StatusCard(data = d, onToggle = { setEnabled(it) })
            }

            message?.let { text ->
                item(key = "message") { MessageBox(text) }
            }

            if (d.enabled) {
                if (!d.notificationsAllowed) {
                    item(key = "setup_notifications") {
                        SetupCard(
                            text = stringResource(R.string.landline_setup_notifications),
                            button = stringResource(R.string.landline_setup_notifications_button),
                            icon = Icons.Filled.Notifications,
                            onClick = { askForNotifications() },
                        )
                    }
                }
                if (!d.batteryUnrestricted) {
                    item(key = "setup_battery") {
                        SetupCard(
                            text = stringResource(R.string.landline_setup_battery),
                            button = stringResource(R.string.landline_setup_battery_button),
                            icon = Icons.Filled.Settings,
                            onClick = { openBatterySettings(context) },
                        )
                    }
                }
                if (!d.fullScreenAllowed) {
                    item(key = "setup_fullscreen") {
                        SetupCard(
                            text = stringResource(R.string.landline_setup_fullscreen),
                            button = stringResource(R.string.landline_setup_fullscreen_button),
                            icon = Icons.Filled.Warning,
                            onClick = { openFullScreenSettings(context) },
                        )
                    }
                }
            }

            item(key = "calls_title") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SectionTitle(stringResource(R.string.landline_calls_title))
                    SecondaryButton(
                        text = stringResource(if (busy) R.string.landline_checking else R.string.landline_refresh),
                        icon = Icons.Filled.Refresh,
                        enabled = !busy && d.hasPassword,
                        onClick = { checkNow(restartService = false) },
                    )
                }
            }
            if (d.calls.isEmpty()) {
                item(key = "calls_empty") { BodyText(stringResource(R.string.landline_calls_empty)) }
            } else {
                items(d.calls, key = { it.key }) { call ->
                    val normalized = call.normalized
                    CallCard(
                        call = call,
                        blockedBy = normalized?.let { d.blocked[it] },
                        onCheck = normalized?.let { n -> { openUrl(context, PhoneNumbers.whitePagesUrl(n)) } },
                        onBlock = normalized?.takeIf { it !in d.blocked }?.let { n -> { block(n) } },
                    )
                }
            }

            item(key = "router") {
                RouterCard(
                    hasPassword = d.hasPassword,
                    password = passwordInput,
                    onPasswordChange = { passwordInput = it },
                    showPassword = showPassword,
                    onToggleShow = { showPassword = !showPassword },
                    busy = busy,
                    onSave = { savePassword() },
                )
            }
        }
    }
}

@Composable
private fun StatusCard(data: LandlineUiData, onToggle: (Boolean) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val active = data.enabled && data.status?.code == LandlineStatusCode.OK
    Card(
        colors = CardDefaults.cardColors(
            containerColor = if (active) colors.secondaryContainer else colors.surfaceContainerHigh,
            contentColor = if (active) colors.onSecondaryContainer else colors.onSurface,
        ),
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 64.dp)
                    .toggleable(value = data.enabled, role = Role.Switch, onValueChange = onToggle),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.landline_switch),
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 12.dp),
                )
                Switch(checked = data.enabled, onCheckedChange = null)
            }
            val status = data.status
            val statusText = when {
                !data.enabled -> stringResource(R.string.landline_off)
                status == null -> stringResource(R.string.landline_monitor_starting)
                else -> stringResource(
                    R.string.landline_status_line,
                    stringResource(LandlineService.statusTextRes(status.code)),
                    formatClock(status.timeMillis),
                )
            }
            Text(statusText, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun SetupCard(text: String, button: String, icon: ImageVector, onClick: () -> Unit) {
    Card(
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.errorContainer,
            contentColor = MaterialTheme.colorScheme.onErrorContainer,
        ),
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(text, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Bold)
            BigButton(text = button, onClick = onClick, icon = icon, modifier = Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun CallCard(
    call: LandlineCall,
    blockedBy: BlockSource?,
    onCheck: (() -> Unit)?,
    onBlock: (() -> Unit)?,
) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    Card(
        colors = CardDefaults.cardColors(
            containerColor = if (blockedBy != null) colors.errorContainer else colors.surfaceContainer,
            contentColor = if (blockedBy != null) colors.onErrorContainer else colors.onSurface,
        ),
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = describeCall(context, call),
                style = MaterialTheme.typography.bodyLarge,
            )
            Text(
                text = LandlineNotifications.displayNumber(context, call),
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
            )
            if (blockedBy != null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.Warning, contentDescription = null, modifier = Modifier.size(28.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = stringResource(R.string.landline_call_blocked, stringResource(sourceLabel(blockedBy))),
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
            if (onCheck != null || onBlock != null) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (onCheck != null) {
                        OutlinedButton(onClick = onCheck, modifier = Modifier.heightIn(min = 56.dp)) {
                            Icon(Icons.Filled.Search, contentDescription = null)
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.landline_check), style = MaterialTheme.typography.titleMedium)
                        }
                    }
                    if (onBlock != null) {
                        OutlinedButton(onClick = onBlock, modifier = Modifier.heightIn(min = 56.dp)) {
                            Icon(Icons.Filled.Lock, contentDescription = null)
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.landline_block), style = MaterialTheme.typography.titleMedium)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RouterCard(
    hasPassword: Boolean,
    password: String,
    onPasswordChange: (String) -> Unit,
    showPassword: Boolean,
    onToggleShow: () -> Unit,
    busy: Boolean,
    onSave: () -> Unit,
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            SectionTitle(stringResource(R.string.landline_router_title))
            BodyText(stringResource(R.string.landline_router_help))
            if (hasPassword) {
                Text(
                    stringResource(R.string.landline_router_saved),
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Bold,
                )
            }
            OutlinedTextField(
                value = password,
                onValueChange = onPasswordChange,
                label = { Text(stringResource(R.string.landline_router_password)) },
                singleLine = true,
                textStyle = MaterialTheme.typography.titleLarge,
                visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                modifier = Modifier.fillMaxWidth(),
            )
            TextButton(onClick = onToggleShow) {
                Text(
                    stringResource(if (showPassword) R.string.landline_router_hide else R.string.landline_router_show),
                    style = MaterialTheme.typography.titleMedium,
                )
            }
            BigButton(
                text = stringResource(R.string.landline_router_save),
                onClick = onSave,
                enabled = password.isNotBlank() && !busy,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun SecondaryButton(text: String, icon: ImageVector, enabled: Boolean, onClick: () -> Unit) {
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp),
    ) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(28.dp))
        Spacer(Modifier.width(12.dp))
        Text(text, style = MaterialTheme.typography.titleMedium)
    }
}

@Composable
private fun MessageBox(text: String) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.primaryContainer,
        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(12.dp),
        )
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleLarge,
        modifier = Modifier.semantics { heading() },
    )
}

@Composable
private fun BodyText(text: String) {
    Text(text = text, style = MaterialTheme.typography.bodyLarge)
}

private fun sourceLabel(source: BlockSource): Int = when (source) {
    BlockSource.BUNDLED -> R.string.calls_source_bundled
    BlockSource.REMOTE -> R.string.calls_source_remote
    BlockSource.WEB -> R.string.calls_source_web
    BlockSource.MANUAL -> R.string.calls_source_manual
}

/** e.g. "Αναπάντητη · 3/12 20:06" or "Απαντήθηκε · 3/12 18:01 · 3:39". */
private fun describeCall(context: Context, call: LandlineCall): String {
    val kind = context.getString(
        when (call.kind) {
            LandlineCallKind.MISSED -> R.string.landline_kind_missed
            LandlineCallKind.TAKEN -> R.string.landline_kind_taken
            LandlineCallKind.DIALED -> R.string.landline_kind_dialed
        }
    )
    val parsed = RouterCallLog.parseTime(call.date, call.time)
    val whenText = parsed?.let { "${it.dayOfMonth}/${it.monthValue} %02d:%02d".format(it.hour, it.minute) }
        ?: "${call.date} ${call.time}"
    val duration = call.durationSeconds
    return if (call.kind == LandlineCallKind.TAKEN && duration != null && duration > 0) {
        "$kind · $whenText · %d:%02d".format(duration / 60, duration % 60)
    } else {
        "$kind · $whenText"
    }
}

private fun formatClock(millis: Long): String =
    SimpleDateFormat("HH:mm:ss", Locale.forLanguageTag("el-GR")).format(Date(millis))

private fun startSafely(context: Context, intent: Intent, fallback: Intent? = null) {
    try {
        context.startActivity(intent)
    } catch (e: ActivityNotFoundException) {
        if (fallback != null) {
            try {
                context.startActivity(fallback)
            } catch (e2: ActivityNotFoundException) {
                // Nothing else to try.
            }
        }
    }
}

private fun openUrl(context: Context, url: String) {
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
    } catch (e: ActivityNotFoundException) {
        Toast.makeText(context, R.string.calls_no_browser, Toast.LENGTH_LONG).show()
    }
}

private fun openNotificationSettings(context: Context) {
    startSafely(
        context,
        Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName),
        Intent(Settings.ACTION_SETTINGS),
    )
}

/** Android's "Allow Omni to always run in the background?" dialog. */
private fun openBatterySettings(context: Context) {
    startSafely(
        context,
        Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${context.packageName}")),
        Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS),
    )
}

private fun openFullScreenSettings(context: Context) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
        startSafely(
            context,
            Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, Uri.parse("package:${context.packageName}")),
            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName),
        )
    }
}
