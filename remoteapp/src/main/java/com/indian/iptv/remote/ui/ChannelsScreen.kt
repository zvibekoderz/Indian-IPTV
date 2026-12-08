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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.indian.iptv.remote.data.RemoteApi
import com.indian.iptv.remote.data.RemoteChannel
import kotlinx.coroutines.launch

/**
 * The TV's channel list on the phone: search, favourites, tap to play, and a
 * star to add or remove a favourite on the TV itself.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChannelsScreen(api: RemoteApi?, onConnect: () -> Unit) {
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf("") }
    var favouritesOnly by remember { mutableStateOf(false) }
    var channels by remember { mutableStateOf<List<RemoteChannel>>(emptyList()) }
    var favourites by remember { mutableStateOf<Set<String>>(emptySet()) }
    var loading by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }

    fun load() {
        val client = api ?: return
        loading = true
        scope.launch {
            runCatching {
                if (favouritesOnly) client.favorites() else client.channels(query.trim())
            }.onSuccess {
                channels = it
                message = if (it.isEmpty()) "No channels found." else null
            }.onFailure { message = it.message }
            if (favouritesOnly) {
                runCatching { client.favorites() }.onSuccess { list ->
                    favourites = list.map { it.id }.toSet()
                }
            }
            loading = false
        }
    }

    LaunchedEffect(api, query, favouritesOnly) { load() }

    /** Asks the TV to swap a favourite with its neighbour, then reloads the order. */
    fun move(channel: RemoteChannel, delta: Int) {
        val client = api ?: return
        scope.launch {
            runCatching { client.moveFavorite(channel.id, delta) }
                .onSuccess { ok ->
                    if (ok) load() else message = "The TV couldn't move that favourite."
                }
                .onFailure { message = it.message }
        }
    }

    Scaffold(topBar = { TopAppBar(title = { Text("Channels on your TV") }) }) { padding ->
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
                label = { Text("Search channels") },
            )
            Row(Modifier.padding(horizontal = 16.dp)) {
                FilterChip(
                    selected = favouritesOnly,
                    onClick = { favouritesOnly = !favouritesOnly },
                    label = { Text("Favourites") },
                    leadingIcon = { Icon(Icons.Filled.Star, contentDescription = null) },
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
                itemsIndexed(channels, key = { _, channel -> channel.id }) { index, channel ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable {
                                scope.launch {
                                    runCatching { api.play(channel.id, channel.name) }
                                        .onFailure { message = it.message }
                                }
                            }
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (channel.logo != null) {
                            AsyncImage(
                                model = channel.logo,
                                contentDescription = null,
                                contentScale = ContentScale.Fit,
                                modifier = Modifier
                                    .size(width = 56.dp, height = 36.dp)
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(MaterialTheme.colorScheme.surfaceVariant),
                            )
                            Spacer(Modifier.width(12.dp))
                        }
                        Column(Modifier.weight(1f)) {
                            Text(
                                channel.name,
                                style = MaterialTheme.typography.bodyLarge,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            channel.group?.let {
                                Text(
                                    it,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        if (favouritesOnly) {
                            // Reorder on the TV itself, so the home rail, Manage-channels
                            // and the player's favourites group all follow.
                            IconButton(
                                onClick = { move(channel, -1) },
                                enabled = index > 0,
                            ) {
                                Icon(Icons.Filled.KeyboardArrowUp, contentDescription = "Move up")
                            }
                            IconButton(
                                onClick = { move(channel, 1) },
                                enabled = index < channels.lastIndex,
                            ) {
                                Icon(Icons.Filled.KeyboardArrowDown, contentDescription = "Move down")
                            }
                        }
                        IconButton(onClick = {
                            val isFavourite = channel.id in favourites
                            scope.launch {
                                runCatching { api.favorite(channel.id, !isFavourite) }
                                favourites = if (isFavourite) {
                                    favourites - channel.id
                                } else {
                                    favourites + channel.id
                                }
                            }
                        }) {
                            Icon(
                                Icons.Filled.Star,
                                contentDescription = "Toggle favourite",
                                tint = if (channel.id in favourites) {
                                    Color(0xFFFFC107)
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}
