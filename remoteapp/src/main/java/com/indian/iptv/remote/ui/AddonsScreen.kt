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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import com.indian.iptv.remote.data.AddonEpisode
import com.indian.iptv.remote.data.AddonResult
import com.indian.iptv.remote.data.AddonSource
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
    // Lets the user see films and series explicitly, not just live channels.
    var typeFilter by remember { mutableStateOf("all") }
    var loadingMeta by remember { mutableStateOf(false) }
    // When a title has several episodes, these are shown in a picker instead of
    // just playing whatever the add-on returns first.
    var episodePicker by remember { mutableStateOf<Pair<AddonResult, List<AddonEpisode>>?>(null) }
    // When it has no episode metadata but several sources, those are offered instead.
    var sourcePicker by remember { mutableStateOf<Pair<AddonResult, List<AddonSource>>?>(null) }

    /** Plays one title, one specific episode, or one specific source of it on the TV. */
    fun play(
        result: AddonResult,
        episodeId: String = result.id,
        displayName: String = result.name,
        source: AddonSource? = null,
    ) {
        playingId = episodeId
        scope.launch {
            runCatching {
                api?.addonPlay(
                    result.type,
                    episodeId,
                    result.addonBase,
                    displayName,
                    source?.url,
                    source?.headers ?: emptyMap(),
                )
            }
                .onSuccess { playingId = null }
                .onFailure {
                    playingId = null
                    message = it.message
                }
        }
    }

    /**
     * A series opens an episode picker; a channel or a single-file title plays at once.
     * Without this, tapping a series only ever played the add-on's first episode.
     */
    fun open(result: AddonResult) {
        val client = api ?: return
        scope.launch {
            loadingMeta = true
            val meta = runCatching { client.addonMeta(result.type, result.id, result.addonBase) }
                .getOrNull()
            loadingMeta = false
            when {
                meta != null && meta.episodes.size > 1 ->
                    episodePicker = result to meta.episodes
                // No episode list, but several sources: let the user pick a
                // quality/provider instead of silently taking the first one.
                meta != null && meta.sources.size > 1 ->
                    sourcePicker = result to meta.sources
                else -> play(result)
            }
        }
    }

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

    // The list the chips act on: everything, live TV only, or films and series.
    val visible = remember(results, typeFilter) {
        when (typeFilter) {
            "tv" -> results.filter { it.type.equals("tv", ignoreCase = true) }
            "vod" -> results.filterNot { it.type.equals("tv", ignoreCase = true) }
            else -> results
        }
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
            Row(
                Modifier.padding(horizontal = 16.dp),
                horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp),
            ) {
                FilterChip(
                    selected = typeFilter == "all",
                    onClick = { typeFilter = "all" },
                    label = { Text("All") },
                )
                FilterChip(
                    selected = typeFilter == "tv",
                    onClick = { typeFilter = "tv" },
                    label = { Text("Live TV") },
                )
                FilterChip(
                    selected = typeFilter == "vod",
                    onClick = { typeFilter = "vod" },
                    label = { Text("Films & series") },
                )
            }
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
                items(visible, key = { it.id }) { channel ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable { open(channel) }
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

    if (loadingMeta) {
        AlertDialog(
            onDismissRequest = { loadingMeta = false },
            title = { Text("Loading episodes…") },
            text = { CircularProgressIndicator() },
            confirmButton = {},
        )
    }

    // A series offers its episodes here; choosing one plays exactly that episode.
    episodePicker?.let { (result, episodes) ->
        AlertDialog(
            onDismissRequest = { episodePicker = null },
            title = { Text(result.name, maxLines = 2, overflow = TextOverflow.Ellipsis) },
            text = {
                LazyColumn {
                    items(episodes, key = { it.id }) { episode ->
                        TextButton(
                            onClick = {
                                val display = buildString {
                                    append(result.name)
                                    if (episode.season > 0 || episode.episode > 0) {
                                        append(" · S${episode.season}E${episode.episode}")
                                    }
                                }
                                episodePicker = null
                                play(result, episode.id, display)
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                buildString {
                                    if (episode.season > 0 || episode.episode > 0) {
                                        append("S${episode.season}E${episode.episode} · ")
                                    }
                                    append(episode.title)
                                },
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { episodePicker = null }) { Text("Close") }
            },
        )
    }

    // No episode metadata? The title's sources are offered instead, and the chosen
    // one is played directly rather than the add-on's first stream.
    sourcePicker?.let { (result, sources) ->
        AlertDialog(
            onDismissRequest = { sourcePicker = null },
            title = { Text(result.name, maxLines = 2, overflow = TextOverflow.Ellipsis) },
            text = {
                LazyColumn {
                    items(sources, key = { it.url }) { source ->
                        TextButton(
                            onClick = {
                                sourcePicker = null
                                play(result, displayName = result.name, source = source)
                            },
                            modifier = Modifier.fillMaxWidth(),
                            enabled = !source.isDrm,
                        ) {
                            Text(
                                if (source.isDrm) "🔒 ${source.label}" else source.label,
                                maxLines = 3,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { sourcePicker = null }) { Text("Close") }
            },
        )
    }
}
