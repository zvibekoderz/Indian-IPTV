package com.indian.iptv.mobile.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.indian.iptv.mobile.data.JioTvGo
import com.indian.iptv.mobile.data.Settings
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * Playlist and appearance settings.
 *
 * The playlist section is a standard touch text field — tap opens the keyboard,
 * Enter adds another line. The appearance section changes the app's colours
 * live: the accent and the light/dark mode are applied the moment they are
 * picked, and persisted straight away.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    settings: Settings,
    onSave: () -> Unit,
    onBack: () -> Unit,
) {
    var urls by remember { mutableStateOf(settings.m3uUrls.joinToString("\n")) }
    var epgUrl by remember { mutableStateOf(settings.epgUrl) }
    var jioUrl by remember { mutableStateOf(settings.jioTvGoUrl) }
    var jioQuality by remember { mutableStateOf(settings.jioTvGoQuality) }
    var jioTesting by remember { mutableStateOf(false) }
    var jioStatus by remember { mutableStateOf<String?>(null) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val context = LocalContext.current

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Settings") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
            )
        },
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(padding)
                .padding(16.dp),
        ) {
            Text("Appearance", style = MaterialTheme.typography.titleSmall)
            Spacer(Modifier.height(8.dp))
            Text("Theme", style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.height(4.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ThemeModeChip("System", Settings.THEME_SYSTEM, settings)
                ThemeModeChip("Light", Settings.THEME_LIGHT, settings)
                ThemeModeChip("Dark", Settings.THEME_DARK, settings)
            }
            Spacer(Modifier.height(16.dp))
            AccentPicker(settings)
            Spacer(Modifier.height(24.dp))
            Text("JioTV-Go", style = MaterialTheme.typography.titleSmall)
            Spacer(Modifier.height(4.dp))
            Text(
                "Import the channels of your own JioTV-Go server. It must already be " +
                    "running and signed in with your Jio number. Leave the address blank " +
                    "to switch the source off.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = jioUrl,
                onValueChange = { jioUrl = it },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                label = { Text("Server address") },
                placeholder = { Text("http://192.168.1.10:5001") },
            )
            Spacer(Modifier.height(8.dp))
            Text("Stream quality", style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.height(4.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                JioTvGo.qualities.forEach { quality ->
                    FilterChip(
                        selected = jioQuality == quality,
                        onClick = { jioQuality = quality },
                        label = { Text(quality.replaceFirstChar { it.uppercase() }) },
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = {
                        val base = JioTvGo.normalize(jioUrl)
                        if (base == null) {
                            jioStatus = "Enter a valid http(s) server address"
                        } else {
                            jioTesting = true
                            jioStatus = null
                            scope.launch(kotlinx.coroutines.Dispatchers.IO) {
                                val result = runCatching { JioTvGo.load(context, base, forceRefresh = true) }
                                    .map { "Reachable · ${it.size} channels" }
                                    .getOrElse { "Unreachable: ${it.message ?: "unknown error"}" }
                                jioTesting = false
                                jioStatus = result
                            }
                        }
                    },
                    enabled = !jioTesting,
                ) { Text(if (jioTesting) "Testing…" else "Test") }
                Button(
                    onClick = {
                        val base = JioTvGo.normalize(jioUrl)
                        if (jioUrl.isNotBlank() && base == null) {
                            jioStatus = "Enter a valid http(s) server address"
                        } else {
                            settings.jioTvGoUrl = base.orEmpty()
                            settings.jioTvGoQuality = jioQuality
                            onSave()
                        }
                    },
                ) { Text("Save & import") }
            }
            jioStatus?.let {
                Spacer(Modifier.height(4.dp))
                Text(
                    it,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            Spacer(Modifier.height(24.dp))
            Text("Playlist URLs (M3U, one per line)", style = MaterialTheme.typography.titleSmall)
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = urls,
                onValueChange = { urls = it },
                modifier = Modifier.fillMaxWidth(),
                minLines = 3,
                maxLines = 8,
                placeholder = { Text("https://example.com/playlist.m3u") },
            )
            Spacer(Modifier.height(16.dp))
            Text("EPG URLs (XMLTV, comma-separated)", style = MaterialTheme.typography.titleSmall)
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = epgUrl,
                onValueChange = { epgUrl = it },
                modifier = Modifier.fillMaxWidth(),
                minLines = 1,
                maxLines = 3,
                placeholder = { Text("https://example.com/guide.xml.gz") },
            )
            Text(
                "For \"Now: …\" programme info under channels and in the player. " +
                    "Defaults to the mitthu786/tvepg guides; any XMLTV guide works " +
                    "(plain or .xml.gz). Leave blank to switch it off.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(16.dp))
            Button(
                onClick = {
                    settings.m3uUrls = urls.split("\n")
                    settings.epgUrl = epgUrl
                    onSave()
                },
                modifier = Modifier.fillMaxWidth(),
                enabled = urls.isNotBlank(),
            ) {
                Text("Save & reload channels")
            }
            Spacer(Modifier.height(8.dp))
            OutlinedButton(
                onClick = {
                    settings.resetUrls()
                    settings.resetEpgUrl()
                    urls = Settings.DEFAULT_URL
                    epgUrl = Settings.DEFAULT_EPG_URL
                },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("Reset to defaults")
            }
            Spacer(Modifier.height(24.dp))
            Text(
                "Tip: add as many playlists as you like — every line is one M3U source. " +
                    "They are all fetched and combined into a single channel list; " +
                    "duplicate channels are removed automatically. Favourites are kept " +
                    "even when a playlist changes.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(24.dp))
            Text(
                "IPTV Mobile v${com.indian.iptv.mobile.BuildConfig.VERSION_NAME}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** One chip of the System / Light / Dark row. */
@Composable
private fun ThemeModeChip(label: String, mode: Int, settings: Settings) {
    FilterChip(
        selected = MobileTheme.mode == mode,
        onClick = {
            settings.themeMode = mode
            MobileTheme.setMode(mode)
        },
        label = { Text(label) },
    )
}

/**
 * The accent picker: the eight Stremio presets plus a free hue slider.
 *
 * Both write straight through to the settings store and the live theme, so a
 * tap repaints the app immediately.
 */
@Composable
private fun AccentPicker(settings: Settings) {
    val accent = MobileTheme.accent
    val hsv = remember(accent) { colorToHsv(accent) }
    var hue by remember(accent) { mutableStateOf(hsv[0]) }

    Text("Accent colour", style = MaterialTheme.typography.bodyMedium)
    Spacer(Modifier.height(8.dp))
    Row(
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth(),
    ) {
        StremioColors.Presets.forEach { preset ->
            val selected = preset.toArgb() == accent.toArgb()
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .background(preset, CircleShape)
                    .border(
                        width = if (selected) 3.dp else 1.dp,
                        color = if (selected) {
                            MaterialTheme.colorScheme.onSurface
                        } else {
                            MaterialTheme.colorScheme.outline
                        },
                        shape = CircleShape,
                    )
                    .clickable {
                        settings.themeAccent = preset.toArgb()
                        MobileTheme.setAccent(preset.toArgb())
                    },
                contentAlignment = Alignment.Center,
            ) {
                if (selected) {
                    Icon(
                        Icons.Filled.Check,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }
    }
    Spacer(Modifier.height(12.dp))
    Slider(
        value = hue,
        onValueChange = { next ->
            hue = next
            // Keep the current saturation and brightness, move only the hue.
            val picked = hsvToColor(next, hsv[1], hsv[2])
            settings.themeAccent = picked.toArgb()
            MobileTheme.setAccent(picked.toArgb())
        },
        valueRange = 0f..360f,
    )
    Text(
        "#%06X".format(accent.toArgb() and 0xFFFFFF),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}
