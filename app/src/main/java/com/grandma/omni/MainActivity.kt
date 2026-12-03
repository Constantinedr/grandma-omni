package com.grandma.omni

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Phone
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.grandma.omni.calls.CallProtectionScreen
import com.grandma.omni.landline.LandlineScreen
import com.grandma.omni.landline.LandlineService
import com.grandma.omni.meds.MedsScreen
import com.grandma.omni.ui.OmniScaffold
import com.grandma.omni.ui.theme.OmniTheme
import com.grandma.omni.update.UpdateSection
import kotlinx.coroutines.delay
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Top-level screens. Add a value here (and a tile in [HomeScreen]) for each new feature. */
enum class Screen { Home, Meds, Calls, Landline }

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            // The top bar is dark blue, so the status bar icons must be light.
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            // The app is always light, so navigation bar icons must be dark.
            navigationBarStyle = SystemBarStyle.light(
                android.graphics.Color.argb(0xE6, 0xFF, 0xFF, 0xFF),
                android.graphics.Color.argb(0x80, 0x1B, 0x1B, 0x1B),
            ),
        )
        setContent {
            OmniTheme {
                OmniRoot()
            }
        }
    }

    override fun onResume() {
        super.onResume()
        // The app is on screen, so Android allows starting the landline service here (if it is
        // switched on). Covers the case where it could not be started after a reboot or update.
        LandlineService.startIfEnabled(this)
    }
}

@Composable
private fun OmniRoot() {
    var screen by rememberSaveable { mutableStateOf(Screen.Home) }

    BackHandler(enabled = screen != Screen.Home) { screen = Screen.Home }

    when (screen) {
        Screen.Home -> HomeScreen(onOpen = { screen = it })
        Screen.Meds -> MedsScreen(onBack = { screen = Screen.Home })
        Screen.Calls -> CallProtectionScreen(onBack = { screen = Screen.Home })
        Screen.Landline -> LandlineScreen(onBack = { screen = Screen.Home })
    }
}

/** One big tile on the home screen. */
private data class HomeTile(
    val title: String,
    val subtitle: String,
    val icon: ImageVector,
    val containerColor: Color,
    val contentColor: Color,
    val target: Screen,
)

@Composable
private fun HomeScreen(onOpen: (Screen) -> Unit) {
    val colors = MaterialTheme.colorScheme
    // To add a feature: add a Screen value, a branch in OmniRoot, and a tile here.
    val tiles = listOf(
        HomeTile(
            title = stringResource(R.string.home_meds_title),
            subtitle = stringResource(R.string.home_meds_subtitle),
            icon = Icons.AutoMirrored.Filled.List,
            containerColor = colors.primary,
            contentColor = colors.onPrimary,
            target = Screen.Meds,
        ),
        HomeTile(
            title = stringResource(R.string.home_calls_title),
            subtitle = stringResource(R.string.home_calls_subtitle),
            icon = Icons.Filled.Phone,
            containerColor = colors.secondary,
            contentColor = colors.onSecondary,
            target = Screen.Calls,
        ),
        HomeTile(
            title = stringResource(R.string.home_landline_title),
            subtitle = stringResource(R.string.home_landline_subtitle),
            icon = Icons.Filled.Home,
            containerColor = colors.tertiary,
            contentColor = colors.onTertiary,
            target = Screen.Landline,
        ),
    )

    // Refreshes every half minute so the greeting and date stay correct if the app is left open.
    val now by produceState(initialValue = LocalDateTime.now()) {
        while (true) {
            delay(30_000L)
            value = LocalDateTime.now()
        }
    }

    OmniScaffold(title = stringResource(R.string.home_title), onBack = null) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(
                text = stringResource(greetingFor(now.hour)),
                style = MaterialTheme.typography.headlineLarge,
                color = colors.onBackground,
                modifier = Modifier.semantics { heading() },
            )
            Text(
                text = formatGreekDate(now.toLocalDate()),
                style = MaterialTheme.typography.titleLarge,
                color = colors.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))
            tiles.forEach { tile ->
                HomeTileCard(tile = tile, onClick = { onOpen(tile.target) })
            }
            Spacer(Modifier.height(16.dp))
            UpdateSection()
        }
    }
}

@Composable
private fun HomeTileCard(tile: HomeTile, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 120.dp),
        shape = RoundedCornerShape(24.dp),
        color = tile.containerColor,
        contentColor = tile.contentColor,
        shadowElevation = 3.dp,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 20.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = tile.icon,
                contentDescription = null,
                modifier = Modifier.size(56.dp),
            )
            Spacer(Modifier.width(20.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = tile.title,
                    style = MaterialTheme.typography.headlineMedium,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = tile.subtitle,
                    style = MaterialTheme.typography.bodyLarge,
                )
            }
            Spacer(Modifier.width(8.dp))
            Icon(
                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                modifier = Modifier.size(40.dp),
            )
        }
    }
}

private val GreekLocale: Locale = Locale.forLanguageTag("el-GR")
private val GreekDateFormatter: DateTimeFormatter =
    DateTimeFormatter.ofPattern("EEEE d MMMM yyyy", GreekLocale)

/** "Καλημέρα!" from 05:00 to 12:59, "Καλησπέρα!" otherwise. */
@StringRes
internal fun greetingFor(hour: Int): Int =
    if (hour in 5..12) R.string.home_greeting_morning else R.string.home_greeting_evening

/** e.g. "Πέμπτη 3 Δεκεμβρίου 2026". */
internal fun formatGreekDate(date: LocalDate): String =
    date.format(GreekDateFormatter).replaceFirstChar { it.titlecase(GreekLocale) }
