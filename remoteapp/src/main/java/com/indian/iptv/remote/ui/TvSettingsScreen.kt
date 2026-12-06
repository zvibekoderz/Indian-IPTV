package com.indian.iptv.remote.ui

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
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import com.indian.iptv.remote.data.RemoteApi
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

private val AccentPresets = listOf(
    0xFF685CEE, 0xFFFF7070, 0xFFE65535, 0xFF22B365,
    0xFF16D998, 0xFFFFBA19, 0xFF8497CD, 0xFFA970CD,
).map { it.toInt() }

/**
 * Manage the TV's settings from the phone: appearance, playback preferences and
 * the playlist / add-on source lists. Everything is applied on the TV itself.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TvSettingsScreen(api: RemoteApi?, onConnect: () -> Unit) {
    val scope = rememberCoroutineScope()
    var settings by remember { mutableStateOf<JSONObject?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    var m3uText by remember { mutableStateOf("") }
    var addonText by remember { mutableStateOf("") }

    LaunchedEffect(api) {
        val client = api ?: return@LaunchedEffect
        runCatching { client.settings() }
            .onSuccess { json ->
                settings = json
                m3uText = json.optJSONArray("m3uUrls").toLines()
                addonText = json.optJSONArray("addonUrls").toLines()
            }
            .onFailure { message = it.message }
    }

    /** Sends one changed key and mirrors it locally so the UI stays in step. */
    fun change(key: String, value: Any) {
        val client = api ?: return
        scope.launch {
            runCatching { client.updateSettings(JSONObject().put(key, value)) }
                .onSuccess {
                    settings = settings?.put(key, value)
                    message = "Saved on the TV."
                }
                .onFailure { message = it.message }
        }
    }

    Scaffold(topBar = { TopAppBar(title = { Text("TV settings") }) }) { padding ->
        if (api == null) {
            Column(Modifier.padding(24.dp)) {
                Text("Connect to your TV first.")
                Button(onClick = onConnect) { Text("Open Connect") }
            }
            return@Scaffold
        }
        val current = settings
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(padding)
                .padding(16.dp),
        ) {
            if (current == null) {
                Text(message ?: "Reading the TV's settings…")
                return@Column
            }
            message?.let {
                Text(it, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall)
                Spacer(Modifier.height(8.dp))
            }

            Text("Accent colour", style = MaterialTheme.typography.titleSmall)
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                AccentPresets.forEach { argb ->
                    val selected = current.optInt("themeAccent") == argb
                    Box(
                        Modifier
                            .size(32.dp)
                            .background(Color(argb), CircleShape)
                            .border(
                                width = if (selected) 3.dp else 1.dp,
                                color = MaterialTheme.colorScheme.onSurface,
                                shape = CircleShape,
                            )
                            .clickable { change("themeAccent", argb) },
                    )
                }
            }
            Spacer(Modifier.height(16.dp))

            SettingsToggle("Glass layer", "glassEnabled", current) { change("glassEnabled", it) }
            SettingsToggle("Recently Played rail", "recentlyPlayedEnabled", current) {
                change("recentlyPlayedEnabled", it)
            }
            SettingsToggle("Import add-ons into main UI", "addonsEnabled", current) {
                change("addonsEnabled", it)
            }
            SettingsToggle("JioTV-Go source", "jioTvGoEnabled", current) {
                change("jioTvGoEnabled", it)
            }
            SettingsToggle("Phone remote control", "remoteControlEnabled", current) {
                change("remoteControlEnabled", it)
            }

            Spacer(Modifier.height(16.dp))
            Text("Stream quality (JioTV-Go)", style = MaterialTheme.typography.titleSmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("auto", "high", "medium", "low").forEach { quality ->
                    FilterChip(
                        selected = current.optString("jioTvGoQuality") == quality,
                        onClick = { change("jioTvGoQuality", quality) },
                        label = { Text(quality) },
                    )
                }
            }
            Spacer(Modifier.height(12.dp))
            Text("Aspect ratio", style = MaterialTheme.typography.titleSmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("FIT", "FILL", "ZOOM").forEach { aspect ->
                    FilterChip(
                        selected = current.optString("playerAspect") == aspect,
                        onClick = { change("playerAspect", aspect) },
                        label = { Text(aspect) },
                    )
                }
            }

            Spacer(Modifier.height(20.dp))
            Text("M3U playlist URLs (one per line)", style = MaterialTheme.typography.titleSmall)
            OutlinedTextField(
                value = m3uText,
                onValueChange = { m3uText = it },
                modifier = Modifier.fillMaxWidth(),
                minLines = 3,
                maxLines = 6,
            )
            Spacer(Modifier.height(12.dp))
            Text("Add-on manifest URLs (one per line)", style = MaterialTheme.typography.titleSmall)
            OutlinedTextField(
                value = addonText,
                onValueChange = { addonText = it },
                modifier = Modifier.fillMaxWidth(),
                minLines = 3,
                maxLines = 6,
            )
            Spacer(Modifier.height(12.dp))
            Button(
                onClick = {
                    val client = api
                    scope.launch {
                        runCatching {
                            client?.updateSettings(
                                JSONObject()
                                    .put("m3uUrls", m3uText.toJsonArray())
                                    .put("addonUrls", addonText.toJsonArray()),
                            )
                        }.onSuccess {
                            message = "Sources saved — the TV is refreshing its catalogue."
                        }.onFailure { message = it.message }
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Save sources on the TV") }
            Spacer(Modifier.height(8.dp))
            Text(
                "Every line is one source. Saving re-imports the catalogue on the TV, " +
                    "so new playlists and add-ons appear there.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun SettingsToggle(
    label: String,
    key: String,
    settings: JSONObject,
    onChange: (Boolean) -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        Switch(checked = settings.optBoolean(key), onCheckedChange = onChange)
    }
}

private fun JSONArray?.toLines(): String =
    if (this == null) "" else (0 until length()).joinToString("\n") { optString(it) }

private fun String.toJsonArray(): JSONArray {
    val array = JSONArray()
    lineSequence().map { it.trim() }.filter { it.isNotBlank() }.forEach { array.put(it) }
    return array
}
