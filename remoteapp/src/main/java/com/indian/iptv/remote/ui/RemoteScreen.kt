package com.indian.iptv.remote.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.indian.iptv.remote.data.NowPlaying
import com.indian.iptv.remote.data.RemoteApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * The remote itself: now-playing card, DPAD, transport keys, channel and volume
 * rockers and a number pad for direct channel entry.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RemoteScreen(api: RemoteApi?, onConnect: () -> Unit) {
    val scope = rememberCoroutineScope()
    var nowPlaying by remember { mutableStateOf<NowPlaying?>(null) }
    var error by remember { mutableStateOf<String?>(null) }

    // Poll the TV every few seconds so the card follows the channel.
    LaunchedEffect(api) {
        if (api == null) return@LaunchedEffect
        while (true) {
            runCatching { api.status() }
                .onSuccess { nowPlaying = it; error = null }
                .onFailure { error = it.message }
            delay(5_000)
        }
    }

    fun send(block: suspend RemoteApi.() -> Boolean) {
        val client = api ?: return
        scope.launch {
            runCatching { client.block() }.onFailure { error = it.message }
        }
    }

    Scaffold(topBar = { TopAppBar(title = { Text("IPTV Remote") }) }) { padding ->
        if (api == null) {
            Column(Modifier.padding(24.dp)) {
                Text("Connect to your TV first.")
                Spacer(Modifier.height(12.dp))
                Button(onClick = onConnect) { Text("Open Connect") }
            }
            return@Scaffold
        }
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(padding)
                .padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp)) {
                    Text("NOW PLAYING", style = MaterialTheme.typography.labelSmall)
                    Text(
                        nowPlaying?.name ?: "Nothing playing",
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        nowPlaying?.state ?: "—",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            error?.let {
                Spacer(Modifier.height(8.dp))
                Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }
            Spacer(Modifier.height(16.dp))

            // ── DPAD ────────────────────────────────────────────────
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                KeyButton("Back", Modifier.weight(1f)) { send { key("BACK") } }
                KeyButton("▲", Modifier.weight(1f)) { send { key("DPAD_UP") } }
                KeyButton("Home", Modifier.weight(1f)) { send { home() } }
            }
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                KeyButton("◀", Modifier.weight(1f)) { send { key("DPAD_LEFT") } }
                KeyButton("OK", Modifier.weight(1f), emphasised = true) { send { key("OK") } }
                KeyButton("▶", Modifier.weight(1f)) { send { key("DPAD_RIGHT") } }
            }
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                KeyButton("Menu", Modifier.weight(1f)) { send { key("MENU") } }
                KeyButton("▼", Modifier.weight(1f)) { send { key("DPAD_DOWN") } }
                KeyButton("Guide", Modifier.weight(1f)) { send { key("GUIDE") } }
            }
            Spacer(Modifier.height(16.dp))

            // ── Transport ───────────────────────────────────────────
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                KeyButton("⏮", Modifier.weight(1f)) { send { key("REWIND") } }
                KeyButton("⏯", Modifier.weight(1f), emphasised = true) { send { key("PLAY_PAUSE") } }
                KeyButton("⏭", Modifier.weight(1f)) { send { key("FAST_FORWARD") } }
            }
            Spacer(Modifier.height(16.dp))

            // ── Channel / volume ────────────────────────────────────
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("CHANNEL", style = MaterialTheme.typography.labelSmall)
                    KeyButton("+", Modifier.fillMaxWidth()) { send { key("CHANNEL_UP") } }
                    Spacer(Modifier.height(8.dp))
                    KeyButton("−", Modifier.fillMaxWidth()) { send { key("CHANNEL_DOWN") } }
                }
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("VOLUME", style = MaterialTheme.typography.labelSmall)
                    KeyButton("+", Modifier.fillMaxWidth()) { send { volume("up") } }
                    Spacer(Modifier.height(8.dp))
                    KeyButton("−", Modifier.fillMaxWidth()) { send { volume("down") } }
                }
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("SOUND", style = MaterialTheme.typography.labelSmall)
                    KeyButton("Mute", Modifier.fillMaxWidth()) { send { volume("mute") } }
                }
            }
            Spacer(Modifier.height(16.dp))

            // ── Number pad ──────────────────────────────────────────
            listOf(listOf(1, 2, 3), listOf(4, 5, 6), listOf(7, 8, 9)).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    row.forEach { digit ->
                        KeyButton("$digit", Modifier.weight(1f)) { send { key("NUMBER_$digit") } }
                    }
                }
                Spacer(Modifier.height(8.dp))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Spacer(Modifier.weight(1f))
                KeyButton("0", Modifier.weight(1f)) { send { key("NUMBER_0") } }
                Spacer(Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun KeyButton(
    label: String,
    modifier: Modifier = Modifier,
    emphasised: Boolean = false,
    onClick: () -> Unit,
) {
    if (emphasised) {
        Button(onClick = onClick, modifier = modifier) { Text(label) }
    } else {
        FilledTonalButton(onClick = onClick, modifier = modifier) { Text(label) }
    }
}
