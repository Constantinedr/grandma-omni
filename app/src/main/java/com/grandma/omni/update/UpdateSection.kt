package com.grandma.omni.update

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Done
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.grandma.omni.R
import com.grandma.omni.ui.BigButton

private val OkGreen = Color(0xFF1B5E20)

/**
 * "Ενημέρωση εφαρμογής" box at the bottom of the home screen: shows the installed version and a
 * button that checks GitHub for a newer build, downloads it and opens Android's installer.
 */
@Composable
fun UpdateSection(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val state by AppUpdater.state.collectAsStateWithLifecycle()
    val versionName = remember { AppUpdater.installedVersionName(context) }
    var canInstall by remember { mutableStateOf(AppUpdater.canInstall(context)) }

    // The user may have just come back from the "Install unknown apps" settings screen.
    LifecycleResumeEffect(Unit) {
        canInstall = AppUpdater.canInstall(context)
        onPauseOrDispose { }
    }

    // Once the new version is downloaded (and allowed), open the installer by itself, once.
    LaunchedEffect(state, canInstall) {
        val s = state
        if (s is UpdateState.ReadyToInstall && !s.installerOpened && canInstall) {
            AppUpdater.openInstaller(context)
        }
    }

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceVariant,
        contentColor = MaterialTheme.colorScheme.onSurface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = stringResource(R.string.update_title),
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.semantics { heading() },
            )
            Text(
                text = stringResource(R.string.update_current_version, versionName),
                style = MaterialTheme.typography.bodyLarge,
            )

            when (val s = state) {
                UpdateState.Idle -> Unit
                UpdateState.Checking -> {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(modifier = Modifier.size(32.dp))
                        Spacer(Modifier.width(12.dp))
                        Text(stringResource(R.string.update_checking), style = MaterialTheme.typography.bodyLarge)
                    }
                }
                UpdateState.UpToDate -> StatusLine(
                    text = stringResource(R.string.update_up_to_date),
                    icon = Icons.Filled.CheckCircle,
                    color = OkGreen,
                )
                is UpdateState.Downloading -> {
                    if (s.percent >= 0) {
                        Text(
                            stringResource(R.string.update_downloading_percent, s.percent),
                            style = MaterialTheme.typography.bodyLarge,
                        )
                        LinearProgressIndicator(
                            progress = { s.percent / 100f },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(12.dp),
                        )
                    } else {
                        Text(stringResource(R.string.update_downloading), style = MaterialTheme.typography.bodyLarge)
                        LinearProgressIndicator(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(12.dp),
                        )
                    }
                }
                is UpdateState.ReadyToInstall -> {
                    StatusLine(
                        text = stringResource(R.string.update_ready, s.versionName),
                        icon = Icons.Filled.CheckCircle,
                        color = OkGreen,
                    )
                    if (canInstall) {
                        Text(stringResource(R.string.update_install_hint), style = MaterialTheme.typography.bodyLarge)
                        BigButton(
                            text = stringResource(R.string.update_install),
                            onClick = { AppUpdater.openInstaller(context) },
                            icon = Icons.Filled.Done,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    } else {
                        Text(stringResource(R.string.update_permission_help), style = MaterialTheme.typography.bodyLarge)
                        BigButton(
                            text = stringResource(R.string.update_permission_button),
                            onClick = { AppUpdater.openInstallPermissionSettings(context) },
                            icon = Icons.Filled.Settings,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
                is UpdateState.Failed -> StatusLine(
                    text = s.message,
                    icon = Icons.Filled.Warning,
                    color = MaterialTheme.colorScheme.error,
                )
            }

            val busy = state is UpdateState.Checking || state is UpdateState.Downloading
            if (!busy && state !is UpdateState.ReadyToInstall) {
                OutlinedButton(
                    onClick = { AppUpdater.checkAndDownload(context) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 64.dp),
                ) {
                    Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(28.dp))
                    Spacer(Modifier.width(12.dp))
                    Text(stringResource(R.string.update_check), style = MaterialTheme.typography.titleMedium)
                }
            }
        }
    }
}

@Composable
private fun StatusLine(text: String, icon: ImageVector, color: Color) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size(32.dp))
        Spacer(Modifier.width(12.dp))
        Text(
            text = text,
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = FontWeight.Bold,
            color = color,
        )
    }
}
