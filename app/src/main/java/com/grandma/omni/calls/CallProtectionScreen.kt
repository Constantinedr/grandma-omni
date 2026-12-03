package com.grandma.omni.calls

import android.app.role.RoleManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.RequiresApi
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
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Done
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.grandma.omni.R
import com.grandma.omni.calls.web.VerificationStatus
import com.grandma.omni.calls.web.WebSection
import com.grandma.omni.calls.web.WebSite
import com.grandma.omni.calls.web.WebSources
import com.grandma.omni.ui.BigButton
import com.grandma.omni.ui.OmniScaffold
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.URI
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val ActiveGreen = Color(0xFF1B5E20)
private val InactiveRed = Color(0xFFB71C1C)

/** Everything the screen shows; loaded on Dispatchers.IO and replaced after each action. */
private data class CallsUiData(
    val counts: BlocklistCounts,
    val log: List<BlockedCall>,
    /** Normalized numbers from [log] that would still be blocked right now. */
    val stillBlocked: Set<String>,
    /** For WEB-sourced log entries: normalized number -> site description from [WebSources.describe]. */
    val webDescriptions: Map<String, String>,
    val manual: List<String>,
    val allowed: List<String>,
    val webEnabled: Boolean,
    val webSections: Set<WebSection>,
    val minBadReviews: Int,
    val webStatus: WebSyncStatus?,
    /** white-pages.gr number checks; null when no search list is enabled. */
    val numberChecks: VerificationStatus?,
    val savedUrl: String,
    val urlStatus: SyncStatus?,
)

private sealed interface PendingConfirm {
    data class RemoveManual(val number: String) : PendingConfirm
    data class RemoveAllowed(val number: String) : PendingConfirm
    data class UnblockFromLog(val number: String, val source: BlockSource) : PendingConfirm
    data object ClearHistory : PendingConfirm
    data object ClearUrl : PendingConfirm
}

private fun loadUiData(context: Context): CallsUiData {
    val repo = BlocklistRepository.get(context)
    val log = BlockedCallLog.entries(context)
    val logNumbers = log.map { it.normalized }.distinct()
    val webDescriptions = HashMap<String, String>()
    for (call in log) {
        if (call.source == BlockSource.WEB && call.normalized !in webDescriptions) {
            val description = try {
                WebSources.describe(context.filesDir, call.normalized)
            } catch (t: Throwable) {
                null
            }
            if (description != null) webDescriptions[call.normalized] = description
        }
    }
    val webSections = WebListSettings.enabledSections(context)
    val minBadReviews = WebListSettings.minBadReviews(context)
    return CallsUiData(
        counts = repo.counts(),
        log = log,
        stillBlocked = logNumbers.filter { repo.isBlocked(it) }.toSet(),
        webDescriptions = webDescriptions,
        manual = repo.manualNumbers(),
        allowed = repo.allowedNumbers(),
        webEnabled = WebListSettings.isEnabled(context),
        webSections = webSections,
        minBadReviews = minBadReviews,
        webStatus = BlocklistSync.lastWebStatus(context),
        numberChecks = if (webSections.any { !it.ratingBased }) {
            WebSources.verificationStatus(context.filesDir, webSections, minBadReviews)
        } else {
            null
        },
        savedUrl = BlocklistSync.getUrl(context).orEmpty(),
        urlStatus = BlocklistSync.lastStatus(context),
    )
}

@Composable
fun CallProtectionScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val appContext = context.applicationContext
    val scope = rememberCoroutineScope()
    val screeningSupported = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q

    var protectionActive by remember { mutableStateOf(isProtectionActive(context)) }
    var roleRequestTried by remember { mutableStateOf(false) }
    var data by remember { mutableStateOf<CallsUiData?>(null) }
    var pending by remember { mutableStateOf<PendingConfirm?>(null) }
    var syncing by remember { mutableStateOf(false) }

    var numberInput by rememberSaveable { mutableStateOf("") }
    var numberError by remember { mutableStateOf<String?>(null) }
    var manualMessage by remember { mutableStateOf<String?>(null) }

    var advancedOpen by rememberSaveable { mutableStateOf(false) }
    var urlInput by rememberSaveable { mutableStateOf("") }
    var urlInputLoaded by rememberSaveable { mutableStateOf(false) }
    var urlError by remember { mutableStateOf<String?>(null) }

    fun reload() {
        scope.launch {
            val loaded = withContext(Dispatchers.IO) { loadUiData(appContext) }
            data = loaded
            if (!urlInputLoaded) {
                urlInput = loaded.savedUrl
                urlInputLoaded = true
            }
        }
    }

    fun syncNow() {
        if (syncing) return
        syncing = true
        scope.launch {
            withContext(Dispatchers.IO) { BlocklistSync.syncAll(appContext, fromWorker = false) }
            syncing = false
            reload()
        }
    }

    fun typedNumberOrError(): String? {
        val normalized = PhoneNumbers.normalize(numberInput)
        numberError = if (normalized == null) context.getString(R.string.calls_invalid_number) else null
        if (normalized == null) manualMessage = null
        return normalized
    }

    fun blockTypedNumber() {
        val normalized = typedNumberOrError() ?: return
        scope.launch {
            val added = withContext(Dispatchers.IO) { BlocklistRepository.get(appContext).addManual(normalized) }
            val shown = PhoneNumbers.formatForDisplay(normalized)
            manualMessage = context.getString(
                if (added) R.string.calls_blocked_ok else R.string.calls_already_blocked,
                shown,
            )
            if (added) numberInput = ""
            reload()
        }
    }

    fun allowTypedNumber() {
        val normalized = typedNumberOrError() ?: return
        scope.launch {
            val added = withContext(Dispatchers.IO) { BlocklistRepository.get(appContext).addAllowed(normalized) }
            val shown = PhoneNumbers.formatForDisplay(normalized)
            manualMessage = context.getString(
                if (added) R.string.calls_allowed_ok else R.string.calls_already_allowed,
                shown,
            )
            if (added) numberInput = ""
            reload()
        }
    }

    fun saveUrl() {
        val url = urlInput.trim()
        val saved = data?.savedUrl.orEmpty()
        when {
            url.isEmpty() -> {
                urlError = null
                if (saved.isNotEmpty()) pending = PendingConfirm.ClearUrl
            }
            !BlocklistSync.isValidUrl(url) -> urlError = context.getString(R.string.calls_url_invalid)
            else -> {
                urlError = null
                urlInput = url
                scope.launch {
                    withContext(Dispatchers.IO) { BlocklistSync.setUrl(appContext, url) }
                    syncNow()
                }
            }
        }
    }

    fun setWebEnabled(enabled: Boolean) {
        data = data?.copy(webEnabled = enabled)
        scope.launch {
            withContext(Dispatchers.IO) { BlocklistSync.setWebEnabled(appContext, enabled) }
            reload()
        }
    }

    fun setWebSection(section: WebSection, enabled: Boolean) {
        data = data?.let { it.copy(webSections = if (enabled) it.webSections + section else it.webSections - section) }
        scope.launch {
            withContext(Dispatchers.IO) {
                WebListSettings.setSectionEnabled(appContext, section, enabled)
                BlocklistRepository.get(appContext).invalidateWeb()
            }
            reload()
        }
    }

    fun setMinBadReviews(value: Int) {
        val clamped = value.coerceIn(WebListSettings.MIN_BAD_REVIEWS_LOWEST, WebListSettings.MIN_BAD_REVIEWS_HIGHEST)
        data = data?.copy(minBadReviews = clamped)
        scope.launch {
            withContext(Dispatchers.IO) {
                WebListSettings.setMinBadReviews(appContext, clamped)
                BlocklistRepository.get(appContext).invalidateWeb()
            }
            reload()
        }
    }

    fun confirm(action: PendingConfirm) {
        pending = null
        scope.launch {
            val repo = BlocklistRepository.get(appContext)
            when (action) {
                is PendingConfirm.RemoveManual -> {
                    val stillBlocked = withContext(Dispatchers.IO) {
                        repo.removeManual(action.number)
                        repo.isBlocked(action.number)
                    }
                    manualMessage = context.getString(
                        if (stillBlocked) R.string.calls_still_blocked_by_list else R.string.calls_removed_ok,
                        PhoneNumbers.formatForDisplay(action.number),
                    )
                }
                is PendingConfirm.RemoveAllowed ->
                    withContext(Dispatchers.IO) { repo.removeAllowed(action.number) }
                is PendingConfirm.UnblockFromLog ->
                    withContext(Dispatchers.IO) { repo.unblock(action.number) }
                PendingConfirm.ClearHistory ->
                    withContext(Dispatchers.IO) { BlockedCallLog.clear(appContext) }
                PendingConfirm.ClearUrl -> {
                    withContext(Dispatchers.IO) { BlocklistSync.clearUrl(appContext) }
                    urlInput = ""
                }
            }
            reload()
        }
    }

    val roleLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { _ ->
        protectionActive = isProtectionActive(context)
        roleRequestTried = true
    }

    // Re-check the role and reload lists whenever the screen comes back to the foreground.
    LifecycleResumeEffect(Unit) {
        protectionActive = isProtectionActive(context)
        reload()
        onPauseOrDispose { }
    }

    OmniScaffold(title = stringResource(R.string.calls_title), onBack = onBack) { padding ->
        val d = data
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            item(key = "status") {
                StatusSection(
                    supported = screeningSupported,
                    active = protectionActive,
                    showSettingsHint = roleRequestTried && !protectionActive,
                    onEnable = {
                        val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                            createScreeningRoleIntent(context)
                        } else {
                            null
                        }
                        if (intent == null) {
                            roleRequestTried = true
                        } else {
                            try {
                                roleLauncher.launch(intent)
                            } catch (e: ActivityNotFoundException) {
                                roleRequestTried = true
                            }
                        }
                    },
                    onOpenSettings = { openDefaultAppsSettings(context) },
                )
            }

            if (d == null) {
                item(key = "loading") { BodyText(stringResource(R.string.calls_loading)) }
                return@LazyColumn
            }

            item(key = "counts") { CountsCard(d.counts) }

            // ---- Recently blocked calls ----
            item(key = "recent_title") { SectionTitle(stringResource(R.string.calls_recent_title)) }
            if (d.log.isEmpty()) {
                item(key = "recent_empty") { BodyText(stringResource(R.string.calls_recent_empty)) }
            } else {
                items(d.log) { call ->
                    val description = d.webDescriptions[call.normalized]
                    BlockedCallCard(
                        call = call,
                        webDescription = description,
                        stillBlocked = call.normalized in d.stillBlocked,
                        onCheck = { openUrl(context, checkUrlFor(call, description)) },
                        onUnblock = { pending = PendingConfirm.UnblockFromLog(call.normalized, call.source) },
                    )
                }
                item(key = "recent_clear") {
                    SecondaryButton(
                        text = stringResource(R.string.calls_clear_history),
                        icon = Icons.Filled.Delete,
                        onClick = { pending = PendingConfirm.ClearHistory },
                    )
                }
            }

            // ---- Manual block ----
            item(key = "manual_title") { SectionTitle(stringResource(R.string.calls_manual_title)) }
            item(key = "manual_input") {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedTextField(
                        value = numberInput,
                        onValueChange = {
                            numberInput = it
                            numberError = null
                        },
                        modifier = Modifier.fillMaxWidth(),
                        textStyle = MaterialTheme.typography.headlineSmall,
                        label = { Text(stringResource(R.string.calls_number_label)) },
                        isError = numberError != null,
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Phone,
                            imeAction = ImeAction.Done,
                        ),
                    )
                    val error = numberError
                    if (error != null) {
                        Text(error, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.error)
                    }
                    BigButton(
                        text = stringResource(R.string.calls_block),
                        onClick = { blockTypedNumber() },
                        modifier = Modifier.fillMaxWidth(),
                        icon = Icons.Filled.Close,
                    )
                    SecondaryButton(
                        text = stringResource(R.string.calls_check_whitepages),
                        icon = Icons.Filled.Search,
                        onClick = {
                            val normalized = typedNumberOrError()
                            if (normalized != null) openUrl(context, PhoneNumbers.whitePagesUrl(normalized))
                        },
                    )
                    SecondaryButton(
                        text = stringResource(R.string.calls_never_block),
                        icon = Icons.Filled.Favorite,
                        onClick = { allowTypedNumber() },
                    )
                    val message = manualMessage
                    if (message != null) {
                        Text(message, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Bold)
                    }
                }
            }
            item(key = "manual_list_title") { SectionTitle(stringResource(R.string.calls_manual_list_title)) }
            if (d.manual.isEmpty()) {
                item(key = "manual_empty") { BodyText(stringResource(R.string.calls_manual_empty)) }
            } else {
                items(d.manual.asReversed(), key = { "manual_$it" }) { number ->
                    NumberCard(
                        number = number,
                        onCheck = { openUrl(context, PhoneNumbers.whitePagesUrl(number)) },
                        onRemove = { pending = PendingConfirm.RemoveManual(number) },
                    )
                }
            }

            // ---- Allowlist ----
            item(key = "allowed_title") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SectionTitle(stringResource(R.string.calls_allowed_title))
                    BodyText(stringResource(R.string.calls_allowed_help))
                }
            }
            if (d.allowed.isEmpty()) {
                item(key = "allowed_empty") { BodyText(stringResource(R.string.calls_allowed_empty)) }
            } else {
                items(d.allowed.asReversed(), key = { "allowed_$it" }) { number ->
                    NumberCard(
                        number = number,
                        onCheck = { openUrl(context, PhoneNumbers.whitePagesUrl(number)) },
                        onRemove = { pending = PendingConfirm.RemoveAllowed(number) },
                    )
                }
            }

            // ---- Internet lists ----
            item(key = "web") {
                WebListsCard(
                    enabled = d.webEnabled,
                    sections = d.webSections,
                    minBadReviews = d.minBadReviews,
                    webCount = d.counts.web,
                    status = d.webStatus,
                    numberChecks = d.numberChecks,
                    syncing = syncing,
                    canSync = d.webEnabled || d.savedUrl.isNotEmpty(),
                    onEnabledChange = { setWebEnabled(it) },
                    onSectionChange = { section, enabled -> setWebSection(section, enabled) },
                    onMinBadReviewsChange = { setMinBadReviews(it) },
                    onSyncNow = { syncNow() },
                )
            }

            // ---- Advanced: own list URL ----
            item(key = "advanced_toggle") {
                SecondaryButton(
                    text = stringResource(R.string.calls_advanced),
                    icon = if (advancedOpen) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
                    onClick = { advancedOpen = !advancedOpen },
                )
            }
            if (advancedOpen) {
                item(key = "advanced") {
                    AdvancedSection(
                        urlInput = urlInput,
                        onUrlChange = {
                            urlInput = it
                            urlError = null
                        },
                        urlError = urlError,
                        syncing = syncing,
                        status = if (d.savedUrl.isEmpty()) null else d.urlStatus,
                        onSave = { saveUrl() },
                    )
                }
            }
        }
    }

    val action = pending
    if (action != null) {
        val (title, message, confirmText) = when (action) {
            is PendingConfirm.RemoveManual -> Triple(
                stringResource(R.string.calls_confirm_remove_manual_title),
                stringResource(R.string.calls_confirm_remove_manual_text, PhoneNumbers.formatForDisplay(action.number)),
                stringResource(R.string.calls_remove),
            )
            is PendingConfirm.RemoveAllowed -> Triple(
                stringResource(R.string.calls_confirm_remove_allowed_title),
                stringResource(R.string.calls_confirm_remove_allowed_text, PhoneNumbers.formatForDisplay(action.number)),
                stringResource(R.string.calls_remove),
            )
            is PendingConfirm.UnblockFromLog -> Triple(
                stringResource(R.string.calls_confirm_unblock_title),
                stringResource(
                    if (action.source == BlockSource.MANUAL) {
                        R.string.calls_confirm_unblock_manual_text
                    } else {
                        R.string.calls_confirm_unblock_list_text
                    },
                    PhoneNumbers.formatForDisplay(action.number),
                ),
                stringResource(R.string.calls_unblock),
            )
            PendingConfirm.ClearHistory -> Triple(
                stringResource(R.string.calls_confirm_clear_history_title),
                stringResource(R.string.calls_confirm_clear_history_text),
                stringResource(R.string.calls_clear),
            )
            PendingConfirm.ClearUrl -> Triple(
                stringResource(R.string.calls_confirm_clear_url_title),
                stringResource(R.string.calls_confirm_clear_url_text),
                stringResource(R.string.calls_remove),
            )
        }
        ConfirmDialog(
            title = title,
            message = message,
            confirmText = confirmText,
            onConfirm = { confirm(action) },
            onDismiss = { pending = null },
        )
    }
}

// ---------------------------------------------------------------------------------------------
// Sections
// ---------------------------------------------------------------------------------------------

@Composable
private fun StatusSection(
    supported: Boolean,
    active: Boolean,
    showSettingsHint: Boolean,
    onEnable: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(
                containerColor = if (active) ActiveGreen else InactiveRed,
                contentColor = Color.White,
            ),
        ) {
            Column(modifier = Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = if (active) Icons.Filled.CheckCircle else Icons.Filled.Warning,
                        contentDescription = null,
                        modifier = Modifier.size(40.dp),
                    )
                    Spacer(Modifier.width(12.dp))
                    Text(
                        text = stringResource(if (active) R.string.calls_status_active else R.string.calls_status_inactive),
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold,
                    )
                }
                Text(
                    text = when {
                        active -> stringResource(R.string.calls_status_active_desc)
                        supported -> stringResource(R.string.calls_status_inactive_desc)
                        else -> stringResource(R.string.calls_requires_android10)
                    },
                    style = MaterialTheme.typography.bodyLarge,
                )
            }
        }
        if (!active && supported) {
            BigButton(
                text = stringResource(R.string.calls_enable),
                onClick = onEnable,
                modifier = Modifier.fillMaxWidth(),
                icon = Icons.Filled.Lock,
            )
            if (showSettingsHint) {
                BodyText(stringResource(R.string.calls_enable_hint))
                SecondaryButton(
                    text = stringResource(R.string.calls_open_settings),
                    icon = Icons.Filled.Settings,
                    onClick = onOpenSettings,
                )
            }
        }
    }
}

@Composable
private fun CountsCard(counts: BlocklistCounts) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = stringResource(R.string.calls_counts_total, counts.total),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
            )
            BodyText(
                stringResource(R.string.calls_counts_breakdown, counts.bundled, counts.remote, counts.web, counts.manual)
            )
            if (counts.allowed > 0) {
                BodyText(stringResource(R.string.calls_counts_allowed, counts.allowed))
            }
        }
    }
}

@Composable
private fun BlockedCallCard(
    call: BlockedCall,
    webDescription: String?,
    stillBlocked: Boolean,
    onCheck: () -> Unit,
    onUnblock: () -> Unit,
) {
    val number = if (call.normalized.length == 10 || call.rawNumber.isBlank()) {
        PhoneNumbers.formatForDisplay(call.normalized)
    } else {
        call.rawNumber
    }
    val source = when (call.source) {
        BlockSource.BUNDLED -> stringResource(R.string.calls_source_bundled)
        BlockSource.REMOTE -> stringResource(R.string.calls_source_remote)
        BlockSource.MANUAL -> stringResource(R.string.calls_source_manual)
        BlockSource.WEB -> if (webDescription != null) {
            stringResource(R.string.calls_source_web_site, webDescription)
        } else {
            stringResource(R.string.calls_source_web)
        }
    }
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(number, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            BodyText(formatShortDateTime(call.timeMillis) + " · " + source)
            SecondaryButton(text = stringResource(R.string.calls_check), icon = Icons.Filled.Search, onClick = onCheck)
            if (stillBlocked) {
                SecondaryButton(text = stringResource(R.string.calls_unblock), icon = Icons.Filled.Check, onClick = onUnblock)
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.CheckCircle, contentDescription = null, modifier = Modifier.size(28.dp))
                    Spacer(Modifier.width(8.dp))
                    BodyText(stringResource(R.string.calls_not_blocked_anymore))
                }
            }
        }
    }
}

@Composable
private fun NumberCard(number: String, onCheck: () -> Unit, onRemove: () -> Unit) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                PhoneNumbers.formatForDisplay(number),
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
            )
            SecondaryButton(text = stringResource(R.string.calls_check), icon = Icons.Filled.Search, onClick = onCheck)
            SecondaryButton(text = stringResource(R.string.calls_remove), icon = Icons.Filled.Delete, onClick = onRemove)
        }
    }
}

@Composable
private fun WebListsCard(
    enabled: Boolean,
    sections: Set<WebSection>,
    minBadReviews: Int,
    webCount: Int,
    status: WebSyncStatus?,
    numberChecks: VerificationStatus?,
    syncing: Boolean,
    canSync: Boolean,
    onEnabledChange: (Boolean) -> Unit,
    onSectionChange: (WebSection, Boolean) -> Unit,
    onMinBadReviewsChange: (Int) -> Unit,
    onSyncNow: () -> Unit,
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                stringResource(R.string.calls_web_title),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
            )
            BodyText(stringResource(R.string.calls_web_help))
            SwitchRow(
                label = stringResource(R.string.calls_web_switch),
                checked = enabled,
                onCheckedChange = onEnabledChange,
            )
            if (enabled) {
                Text(
                    stringResource(R.string.calls_web_count, webCount),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
                WebStatusLines(status)
                if (numberChecks != null) NumberCheckLines(numberChecks)

                HorizontalDivider()
                BodyText(stringResource(R.string.calls_web_min_bad))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    StepButton(
                        symbol = "−",
                        description = stringResource(R.string.calls_web_min_bad_less),
                        enabled = minBadReviews > WebListSettings.MIN_BAD_REVIEWS_LOWEST,
                        onClick = { onMinBadReviewsChange(minBadReviews - 1) },
                    )
                    Text(
                        text = minBadReviews.toString(),
                        style = MaterialTheme.typography.headlineMedium,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 28.dp),
                    )
                    StepButton(
                        symbol = "+",
                        description = stringResource(R.string.calls_web_min_bad_more),
                        enabled = minBadReviews < WebListSettings.MIN_BAD_REVIEWS_HIGHEST,
                        onClick = { onMinBadReviewsChange(minBadReviews + 1) },
                    )
                }

                HorizontalDivider()
                for (section in WebSection.entries) {
                    if (!section.ratingBased) continue
                    SwitchRow(
                        label = section.titleGr,
                        checked = section in sections,
                        onCheckedChange = { onSectionChange(section, it) },
                    )
                }

                HorizontalDivider()
                BodyText(stringResource(R.string.calls_web_unrated_help))
                for (section in WebSection.entries) {
                    if (section.ratingBased) continue
                    SwitchRow(
                        label = section.titleGr,
                        checked = section in sections,
                        onCheckedChange = { onSectionChange(section, it) },
                    )
                }
                HorizontalDivider()
            }
            BigButton(
                text = stringResource(R.string.calls_update_now),
                onClick = onSyncNow,
                modifier = Modifier.fillMaxWidth(),
                icon = Icons.Filled.Refresh,
                enabled = canSync && !syncing,
            )
            if (syncing) BodyText(stringResource(R.string.calls_sync_running))
        }
    }
}

@Composable
private fun WebStatusLines(status: WebSyncStatus?) {
    if (status == null) {
        BodyText(stringResource(R.string.calls_web_never))
        return
    }
    BodyText(stringResource(R.string.calls_web_last_update, formatFullDateTime(status.timeMillis)))
    for (site in status.sites) {
        if (site.ok) {
            BodyText(stringResource(R.string.calls_web_site_ok, site.site.displayName, site.entriesFound))
        } else {
            Text(
                text = stringResource(
                    R.string.calls_web_site_error,
                    site.site.displayName,
                    site.error ?: stringResource(R.string.calls_unknown_error),
                ),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.error,
            )
        }
    }
}

@Composable
private fun NumberCheckLines(checks: VerificationStatus) {
    BodyText(stringResource(R.string.calls_web_checks, checks.checked, checks.bad, checks.pending))
    val pausedUntil = checks.pausedUntil
    if (pausedUntil != null) {
        Text(
            text = stringResource(
                R.string.calls_web_checks_paused,
                formatFullDateTime(pausedUntil),
                checks.pauseReason ?: stringResource(R.string.calls_unknown_error),
            ),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.error,
        )
    }
}

@Composable
private fun AdvancedSection(
    urlInput: String,
    onUrlChange: (String) -> Unit,
    urlError: String?,
    syncing: Boolean,
    status: SyncStatus?,
    onSave: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        BodyText(stringResource(R.string.calls_url_help))
        OutlinedTextField(
            value = urlInput,
            onValueChange = onUrlChange,
            modifier = Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.calls_url_label)) },
            isError = urlError != null,
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done),
        )
        if (urlError != null) {
            Text(urlError, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.error)
        }
        BigButton(
            text = stringResource(R.string.calls_save),
            onClick = onSave,
            modifier = Modifier.fillMaxWidth(),
            icon = Icons.Filled.Done,
            enabled = !syncing,
        )
        when {
            syncing -> BodyText(stringResource(R.string.calls_sync_running))
            status == null -> BodyText(stringResource(R.string.calls_url_status_never))
            status.ok -> BodyText(
                stringResource(R.string.calls_url_status_ok, formatFullDateTime(status.timeMillis), status.message)
            )
            else -> Text(
                text = stringResource(R.string.calls_url_status_error, formatFullDateTime(status.timeMillis), status.message),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.error,
            )
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Small building blocks
// ---------------------------------------------------------------------------------------------

@Composable
private fun SectionTitle(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleLarge,
        fontWeight = FontWeight.Bold,
        modifier = Modifier.padding(top = 8.dp),
    )
}

@Composable
private fun BodyText(text: String) {
    Text(text = text, style = MaterialTheme.typography.bodyLarge)
}

/** Outlined (secondary) action, full width, at least 64dp tall, icon + text. */
@Composable
private fun SecondaryButton(
    text: String,
    icon: ImageVector?,
    onClick: () -> Unit,
    enabled: Boolean = true,
) {
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp),
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(28.dp))
            Spacer(Modifier.width(12.dp))
        }
        Text(text, style = MaterialTheme.typography.titleMedium)
    }
}

/** Whole row (label included) toggles the switch; at least 64dp tall. */
@Composable
private fun SwitchRow(label: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .toggleable(value = checked, role = Role.Switch, onValueChange = onCheckedChange)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier
                .weight(1f)
                .padding(end = 12.dp),
        )
        Switch(checked = checked, onCheckedChange = null)
    }
}

@Composable
private fun StepButton(symbol: String, description: String, enabled: Boolean, onClick: () -> Unit) {
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        contentPadding = PaddingValues(0.dp),
        modifier = Modifier
            .size(64.dp)
            .semantics { contentDescription = description },
    ) {
        Text(symbol, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun ConfirmDialog(
    title: String,
    message: String,
    confirmText: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title, style = MaterialTheme.typography.headlineSmall) },
        text = { Text(message, style = MaterialTheme.typography.bodyLarge) },
        confirmButton = {
            TextButton(onClick = onConfirm, modifier = Modifier.heightIn(min = 64.dp)) {
                Text(
                    confirmText,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = 64.dp)) {
                Text(stringResource(R.string.calls_cancel), style = MaterialTheme.typography.titleLarge)
            }
        },
    )
}

// ---------------------------------------------------------------------------------------------
// Helpers
// ---------------------------------------------------------------------------------------------

private fun formatShortDateTime(millis: Long): String =
    SimpleDateFormat("dd/MM HH:mm", Locale.getDefault()).format(Date(millis))

private fun formatFullDateTime(millis: Long): String =
    SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.getDefault()).format(Date(millis))

/** Page to open for "Έλεγχος": the site that listed a WEB number, otherwise white-pages.gr. */
private fun checkUrlFor(call: BlockedCall, webDescription: String?): String {
    if (call.source == BlockSource.WEB) {
        val site = siteForDescription(webDescription)
        if (site != null) {
            try {
                return site.numberPageUrl(call.normalized)
            } catch (e: Exception) {
                // fall through to white-pages
            }
        }
    }
    return PhoneNumbers.whitePagesUrl(call.normalized)
}

private fun siteForDescription(description: String?): WebSite? {
    if (description.isNullOrBlank()) return null
    return WebSite.entries.firstOrNull { site ->
        val host = hostOf(site.pageUrl)
        description.contains(site.displayName, ignoreCase = true) ||
            (host.isNotEmpty() && description.contains(host, ignoreCase = true))
    }
}

private fun hostOf(url: String): String = try {
    URI(url).host.orEmpty().removePrefix("www.")
} catch (e: Exception) {
    ""
}

private fun openUrl(context: Context, url: String) {
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
    } catch (e: ActivityNotFoundException) {
        Toast.makeText(context, R.string.calls_no_browser, Toast.LENGTH_LONG).show()
    }
}

private fun openDefaultAppsSettings(context: Context) {
    try {
        context.startActivity(Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS))
    } catch (e: ActivityNotFoundException) {
        try {
            context.startActivity(Intent(Settings.ACTION_SETTINGS))
        } catch (e2: ActivityNotFoundException) {
            // Nothing else to try.
        }
    }
}

private fun isProtectionActive(context: Context): Boolean {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        return isScreeningRoleHeld(context)
    }
    return false
}

@RequiresApi(Build.VERSION_CODES.Q)
private fun isScreeningRoleHeld(context: Context): Boolean {
    val roleManager = context.getSystemService(RoleManager::class.java) ?: return false
    return roleManager.isRoleAvailable(RoleManager.ROLE_CALL_SCREENING) &&
        roleManager.isRoleHeld(RoleManager.ROLE_CALL_SCREENING)
}

@RequiresApi(Build.VERSION_CODES.Q)
private fun createScreeningRoleIntent(context: Context): Intent? {
    val roleManager = context.getSystemService(RoleManager::class.java) ?: return null
    if (!roleManager.isRoleAvailable(RoleManager.ROLE_CALL_SCREENING)) return null
    return roleManager.createRequestRoleIntent(RoleManager.ROLE_CALL_SCREENING)
}
