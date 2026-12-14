package com.indian.iptv.remote.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.indian.iptv.remote.data.AddonResult
import com.indian.iptv.remote.data.RemoteApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Search the add-ons configured on the TV and play a title on it.
 *
 * The search runs on the TV itself (same database the TV's Add-ons tab uses), so
 * the phone sees exactly what the TV would show. Tapping a result asks the TV to
 * play it; if its stream is not resolved yet the TV resolves it on the way.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddonsScreen(api: RemoteApi?, onConnect: () -> Unit) {
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<AddonResult>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var addonSummary by remember { mutableStateOf<String?>(null) }
    var playingId by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(api) {
        val client = api ?: return@LaunchedEffect
        runCatching { client.addons() }
            .onSuccess { (urls, imported) ->
                addonSummary = "${urls.size} add-on(s) · $imported channels imported"
            }
            .onFailure { addonSummary = null }
    }

    // Debounce so a request goes out when typing stops, not on every keystroke.
    LaunchedEffect(api, query) {
        val client = api ?: return@LaunchedEffect
        delay(350)
        loading = true
        runCatching { client.addonSearch(query.trim()) }
            .onSuccess {
                results = it
                message = if (it.isEmpty()) "No add-on titles match." else null
            }
            .onFailure { message = it.message }
        loading = false
    }

    Scaffold(topBar = { TopAppBar(title = { Text("Add-ons on your TV") }) }) { padding ->
        if (api == null) {
            Column(Modifier.padding(24.dp)) {
                Text("Connect to your TV first.")
                Button(onClick = onConnect) { Text("Open Connect") }
            }
            return@Scaffold
        }
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                singleLine = true,
                label = { Text("Search add-ons") },
                placeholder = { Text("Udaya, Colors Kannada, a film…") },
            )
            addonSummary?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
            }
            message?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(16.dp),
                )
            }
            if (loading) {
                CircularProgressIndicator(Modifier.padding(16.dp))
            }
            LazyColumn(Modifier.fillMaxSize()) {
                items(results, key = { it.id }) { channel ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable {
                                playingId = channel.id
                                scope.launch {
                                    runCatching {
                                        api.addonPlay(
                                            channel.type,
                                            channel.id,
                                            channel.addonBase,
                                            channel.name,
                                        )
                                    }
                                        .onSuccess { playingId = null }
                                        .onFailure {
                                            playingId = null
                                            message = it.message
                                        }
                                }
                            }
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (channel.poster != null) {
                            AsyncImage(
                                model = channel.poster,
                                contentDescription = channel.name,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .size(width = 56.dp, height = 72.dp)
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(MaterialTheme.colorScheme.surfaceVariant),
                            )
                            Spacer(Modifier.width(12.dp))
                        }
                        Column(Modifier.weight(1f)) {
                            Text(
                                channel.name,
                                style = MaterialTheme.typography.bodyLarge,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            channel.group?.let {
                                Text(
                                    it,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            if (playingId == channel.id) {
                                Text(
                                    "Starting on the TV…",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
