package com.indian.iptv.mobile.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.indian.iptv.mobile.data.AddonConnection
import com.indian.iptv.mobile.data.CatalogEntry
import com.indian.iptv.mobile.data.Channel
import com.indian.iptv.mobile.data.Settings
import com.indian.iptv.mobile.data.StreamEntry
import com.indian.iptv.mobile.data.StremioAddon
import com.indian.iptv.mobile.data.StremioAddons
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay

/** One title of a catalogue, together with the add-on that published it. */
private data class MetaEntry(val meta: StremioAddon.Meta, val addon: StremioAddon)

/** A title or one particular episode whose streams are being resolved. */
private data class StreamTarget(
    val type: String,
    val id: String,
    val dialogTitle: String,
    val playerName: String,
    val artwork: String?,
    val preferred: StremioAddon,
)

/**
 * Stremio-inspired Discover browser. Metadata and streams are deliberately
 * resolved separately: a series first shows meta.videos grouped by season, and
 * only the chosen episode id is sent to the stream endpoints.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddonsScreen(settings: Settings, onBack: () -> Unit, onPlay: (Channel) -> Unit) {
    var urls by remember { mutableStateOf(settings.addonUrls) }
    var input by remember { mutableStateOf("") }
    var connectKey by remember { mutableIntStateOf(0) }
    var showAddonManager by remember { mutableStateOf(false) }

    var connections by remember { mutableStateOf<List<AddonConnection>>(emptyList()) }
    var catalogEntries by remember { mutableStateOf<List<CatalogEntry>>(emptyList()) }
    var selectedKey by remember { mutableStateOf("") }
    var metas by remember { mutableStateOf<List<MetaEntry>>(emptyList()) }
    var query by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    var selected by remember { mutableStateOf<MetaEntry?>(null) }
    var detail by remember { mutableStateOf<MetaEntry?>(null) }
    var detailLoading by remember { mutableStateOf(false) }
    var detailError by remember { mutableStateOf<String?>(null) }

    var streamTarget by remember { mutableStateOf<StreamTarget?>(null) }
    var streams by remember { mutableStateOf<List<StreamEntry>>(emptyList()) }
    var streamsLoading by remember { mutableStateOf(false) }
    var streamError by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(urls, connectKey) {
        val addons = StremioAddons(urls)
        selected = null
        detail = null
        streamTarget = null
        if (addons.isEmpty) {
            connections = emptyList()
            catalogEntries = emptyList()
            metas = emptyList()
            loading = false
            return@LaunchedEffect
        }
        loading = true
        error = null
        val connected = addons.connect()
        connections = connected
        catalogEntries = addons.catalogs(connected)
        selectedKey = catalogEntries.firstOrNull()?.key.orEmpty()
        loading = false
        if (connected.none { it.isReady }) {
            error = connected.firstNotNullOfOrNull { it.error } ?: "Couldn't reach any add-on"
        }
    }

    val selectedLabel = catalogEntries.firstOrNull { it.key == selectedKey }?.label.orEmpty()

    LaunchedEffect(selectedKey, query, connections, catalogEntries) {
        val term = query.trim()
        val targets = if (term.isEmpty()) {
            listOfNotNull(catalogEntries.firstOrNull { it.key == selectedKey })
        } else {
            val all = catalogEntries.filter { it.catalog.supportsSearch }
            all.filter { it.catalog.type.equals("tv", ignoreCase = true) }.take(4) +
                all.filterNot { it.catalog.type.equals("tv", ignoreCase = true) }.take(6)
        }
        if (targets.isEmpty()) {
            metas = emptyList()
            return@LaunchedEffect
        }
        if (term.isNotEmpty()) delay(350)
        loading = true
        error = null
        val found = coroutineScope {
            targets.map { entry ->
                async {
                    val result = runCatching {
                        entry.addon.catalog(
                            entry.catalog.type,
                            entry.catalog.id,
                            term.ifEmpty { null },
                        )
                    }.getOrDefault(emptyList())
                    result.map { MetaEntry(it, entry.addon) }
                }
            }.awaitAll().flatten()
        }
        metas = found
            .filter { matches(it.meta.name, term) }
            .distinctBy { it.meta.type + it.meta.id }
        loading = false
    }

    // Resolve full metadata first. A stream-only add-on cannot provide an episode
    // list by itself, so StremioAddons also tries the other metadata providers.
    LaunchedEffect(selected) {
        val picked = selected ?: return@LaunchedEffect
        detail = picked
        detailLoading = true
        detailError = null
        streamTarget = null
        val resolved = runCatching {
            StremioAddons(urls).meta(picked.meta.type, picked.meta.id, picked.addon)
        }.getOrNull()
        val full = picked.copy(meta = resolved?.meta ?: picked.meta)
        detail = full
        detailLoading = false
        if (
            resolved == null &&
            picked.meta.videos.isEmpty() &&
            picked.meta.type.equals("series", ignoreCase = true)
        ) {
            detailError = "No episode metadata was supplied. Showing the title's sources instead."
        }
        if (!full.meta.hasEpisodesToBrowse()) {
            streamTarget = full.titleTarget()
        }
    }

    // Streams are loaded only for a movie/title or for the exact episode selected.
    LaunchedEffect(streamTarget) {
        val target = streamTarget ?: return@LaunchedEffect
        streams = emptyList()
        streamError = null
        streamsLoading = true
        runCatching {
            StremioAddons(urls).streams(target.type, target.id, target.preferred)
        }.onSuccess { found ->
            streams = found
            if (found.isEmpty()) streamError = "No direct-playable stream was found."
        }.onFailure {
            streamError = it.message ?: "Couldn't load streams"
        }
        streamsLoading = false
    }

    BackHandler(enabled = detail != null) {
        if (streamTarget != null) {
            streamTarget = null
        } else {
            selected = null
            detail = null
        }
    }

    Box(Modifier.fillMaxSize()) {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = { Text("Discover") },
                    navigationIcon = {
                        IconButton(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                        }
                    },
                    actions = {
                        IconButton(onClick = { showAddonManager = !showAddonManager }) {
                            Icon(Icons.Filled.Add, contentDescription = "Manage add-ons")
                        }
                    },
                )
            },
        ) { padding ->
            Column(
                Modifier
                    .fillMaxSize()
                    .padding(padding),
            ) {
                if (showAddonManager) {
                    AddonManager(
                        urls = urls,
                        connections = connections,
                        input = input,
                        onInputChange = { input = it },
                        onUrlsChange = {
                            urls = it
                            settings.addonUrls = it
                        },
                        onInputConsumed = { input = "" },
                        onConnect = { connectKey++ },
                    )
                }

                connections.forEach { connection ->
                    connection.error?.let { message ->
                        Text(
                            "${connection.name}: $message",
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp),
                        )
                    }
                }

                when {
                    loading && catalogEntries.isEmpty() -> Box(
                        Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center,
                    ) { CircularProgressIndicator() }

                    error != null && catalogEntries.isEmpty() -> Text(
                        error ?: "Add-on unavailable",
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(16.dp),
                    )

                    catalogEntries.isEmpty() -> Column(Modifier.padding(24.dp)) {
                        Text("Connect an add-on to discover films and series.")
                        Spacer(Modifier.height(12.dp))
                        Button(onClick = { showAddonManager = true }) {
                            Icon(Icons.Filled.Add, contentDescription = null)
                            Spacer(Modifier.width(8.dp))
                            Text("Add an add-on")
                        }
                    }

                    else -> {
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 16.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            items(catalogEntries, key = { it.key }) { entry ->
                                FilterChip(
                                    selected = entry.key == selectedKey,
                                    onClick = { selectedKey = entry.key },
                                    label = {
                                        Text(
                                            if (connections.size > 1) {
                                                "${entry.label} · ${entry.addonName}"
                                            } else {
                                                entry.label
                                            },
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    },
                                )
                            }
                        }
                        OutlinedTextField(
                            value = query,
                            onValueChange = { query = it },
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 8.dp),
                            singleLine = true,
                            label = { Text("Search films and series") },
                            leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                        )
                        LazyVerticalGrid(
                            columns = GridCells.Adaptive(108.dp),
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 28.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalArrangement = Arrangement.spacedBy(16.dp),
                        ) {
                            if (loading) {
                                item(span = { GridItemSpan(maxLineSpan) }) {
                                    CircularProgressIndicator(
                                        Modifier
                                            .padding(12.dp)
                                            .size(22.dp),
                                        strokeWidth = 2.dp,
                                    )
                                }
                            }
                            error?.let {
                                item(span = { GridItemSpan(maxLineSpan) }) {
                                    Text(
                                        it,
                                        color = MaterialTheme.colorScheme.error,
                                        style = MaterialTheme.typography.bodySmall,
                                    )
                                }
                            }
                            if (metas.isEmpty() && !loading) {
                                item(span = { GridItemSpan(maxLineSpan) }) {
                                    Text(
                                        if (query.isBlank()) {
                                            "No titles in ${selectedLabel.ifBlank { "this catalogue" }}."
                                        } else {
                                            "No title matches \"$query\"."
                                        },
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                            items(metas, key = { it.meta.type + it.meta.id }) { entry ->
                                CatalogCard(entry.meta, onClick = { selected = entry })
                            }
                        }
                    }
                }
            }
        }

        // Kept above the catalogue, which stays composed and retains its scroll state.
        detail?.let { entry ->
            AddonDetailScreen(
                entry = entry,
                loading = detailLoading,
                error = detailError,
                onBack = {
                    selected = null
                    detail = null
                    streamTarget = null
                },
                onWatch = { streamTarget = entry.titleTarget() },
                onEpisode = { episode -> streamTarget = entry.episodeTarget(episode) },
            )
        }

        streamTarget?.let { target ->
            StreamPickerDialog(
                target = target,
                streams = streams,
                loading = streamsLoading,
                error = streamError,
                onDismiss = { streamTarget = null },
                onPlay = { stream ->
                    streamTarget = null
                    onPlay(target.toChannel(stream))
                },
            )
        }
    }
}

@Composable
private fun AddonManager(
    urls: List<String>,
    connections: List<AddonConnection>,
    input: String,
    onInputChange: (String) -> Unit,
    onUrlsChange: (List<String>) -> Unit,
    onInputConsumed: () -> Unit,
    onConnect: () -> Unit,
) {
    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
        Text("Connected add-ons", style = MaterialTheme.typography.titleSmall)
        Spacer(Modifier.height(4.dp))
        if (urls.isEmpty()) {
            Text(
                "No add-on connected yet.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            urls.forEach { url ->
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            connectionLabel(url, connections),
                            style = MaterialTheme.typography.bodyMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            url,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    IconButton(onClick = { onUrlsChange(urls - url) }) {
                        Icon(Icons.Filled.Close, contentDescription = "Remove add-on")
                    }
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = input,
                onValueChange = onInputChange,
                modifier = Modifier.weight(1f),
                singleLine = true,
                label = { Text("Add-on URL") },
                placeholder = { Text("manifest.json or host") },
            )
            Spacer(Modifier.width(8.dp))
            IconButton(
                onClick = {
                    val trimmed = input.trim()
                    if (trimmed.isEmpty()) return@IconButton
                    onUrlsChange((urls + trimmed).distinct())
                    onInputConsumed()
                },
                enabled = input.isNotBlank(),
            ) {
                Icon(Icons.Filled.Add, contentDescription = "Add add-on")
            }
        }
        Spacer(Modifier.height(8.dp))
        Button(
            onClick = onConnect,
            modifier = Modifier.fillMaxWidth(),
            enabled = urls.isNotEmpty(),
        ) { Text("Connect") }
        Text(
            "Add Stremio-compatible manifest URLs. Metadata and stream add-ons can be used together.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun CatalogCard(meta: StremioAddon.Meta, onClick: () -> Unit) {
    Column(Modifier.clickable(onClick = onClick)) {
        Card(shape = RoundedCornerShape(10.dp)) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .aspectRatio(if (meta.posterShape == "landscape") 16f / 9f else 2f / 3f)
                    .background(MaterialTheme.colorScheme.surfaceVariant),
                contentAlignment = Alignment.Center,
            ) {
                if (meta.poster != null) {
                    AsyncImage(
                        model = meta.poster,
                        contentDescription = meta.name,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.matchParentSize(),
                    )
                } else {
                    Text(
                        meta.name,
                        modifier = Modifier.padding(12.dp),
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            meta.name,
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            meta.releaseInfo ?: meta.type,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AddonDetailScreen(
    entry: MetaEntry,
    loading: Boolean,
    error: String?,
    onBack: () -> Unit,
    onWatch: () -> Unit,
    onEpisode: (StremioAddon.Episode) -> Unit,
) {
    val meta = entry.meta
    // Some add-ons (including CNCVerse Bridge) label series as "other".
    // The presence of meta.videos, not that type label, determines the episode list.
    val episodes = meta.browsableVideos
    val seasons = remember(meta.id, episodes) {
        episodes.map { it.season }.distinct().sorted()
    }
    val defaultSeason = seasons.firstOrNull { it > 0 } ?: seasons.firstOrNull() ?: 1
    var selectedSeason by remember(meta.id) { mutableIntStateOf(defaultSeason) }
    val visibleEpisodes = remember(episodes, selectedSeason) {
        episodes.filter { it.season == selectedSeason }
            .sortedWith(compareBy<StremioAddon.Episode> { it.episode }.thenBy { it.title })
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = {},
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back to Discover")
                    }
                },
            )
        },
    ) { padding ->
        LazyColumn(
            Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = PaddingValues(bottom = 32.dp),
        ) {
            item {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(300.dp)
                        .background(MaterialTheme.colorScheme.surfaceVariant),
                ) {
                    val backdrop = meta.background ?: meta.poster
                    if (backdrop != null) {
                        AsyncImage(
                            model = backdrop,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.matchParentSize(),
                        )
                    }
                    Box(
                        Modifier
                            .matchParentSize()
                            .background(
                                Brush.verticalGradient(
                                    0f to Color.Transparent,
                                    0.42f to MaterialTheme.colorScheme.background.copy(alpha = 0.58f),
                                    1f to MaterialTheme.colorScheme.background,
                                ),
                            ),
                    )
                    Row(
                        Modifier
                            .align(Alignment.BottomStart)
                            .padding(20.dp),
                        verticalAlignment = Alignment.Bottom,
                    ) {
                        if (meta.poster != null) {
                            AsyncImage(
                                model = meta.poster,
                                contentDescription = meta.name,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .size(width = 100.dp, height = 148.dp)
                                    .clip(RoundedCornerShape(10.dp)),
                            )
                            Spacer(Modifier.width(16.dp))
                        }
                        Column {
                            Text(
                                meta.type.uppercase(),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary,
                                fontWeight = FontWeight.Bold,
                            )
                            Text(
                                meta.name,
                                style = MaterialTheme.typography.headlineSmall,
                                fontWeight = FontWeight.Bold,
                                maxLines = 3,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                listOfNotNull(
                                    meta.releaseInfo,
                                    meta.imdbRating?.let { "★ $it" },
                                ).joinToString("  ·  "),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }

            if (meta.genres.isNotEmpty()) {
                item {
                    Text(
                        meta.genres.joinToString(" · "),
                        modifier = Modifier.padding(horizontal = 20.dp),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
            meta.description?.let { description ->
                item {
                    Text(
                        description,
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            if (loading) {
                item {
                    Row(
                        Modifier.padding(20.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(12.dp))
                        Text("Loading details and episodes…")
                    }
                }
            }
            error?.let {
                item {
                    Text(
                        it,
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            if (episodes.isEmpty() && !loading) {
                item {
                    Button(
                        onClick = onWatch,
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                    ) {
                        Icon(Icons.Filled.PlayArrow, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text("Watch now")
                    }
                }
                if (meta.type.equals("series", ignoreCase = true)) {
                    item {
                        Text(
                            "This add-on did not supply an episode list. You can still check the sources published for the series as a whole.",
                            modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            if (episodes.isNotEmpty()) {
                if (seasons.size > 1) {
                    item {
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            items(seasons) { season ->
                                FilterChip(
                                    selected = selectedSeason == season,
                                    onClick = { selectedSeason = season },
                                    label = { Text(if (season == 0) "Specials" else "Season $season") },
                                )
                            }
                        }
                    }
                }
                item {
                    Text(
                        if (seasons.size > 1) {
                            "${if (selectedSeason == 0) "Specials" else "Season $selectedSeason"} · ${visibleEpisodes.size} episodes"
                        } else {
                            "Episodes · ${episodes.size}"
                        },
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                    )
                }
                items(visibleEpisodes, key = { it.id }) { episode ->
                    EpisodeRow(episode, onClick = { onEpisode(episode) })
                }
            }
        }
    }
}

@Composable
private fun EpisodeRow(episode: StremioAddon.Episode, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 10.dp),
    ) {
        Box(
            Modifier
                .size(width = 132.dp, height = 78.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center,
        ) {
            if (episode.thumbnail != null) {
                AsyncImage(
                    model = episode.thumbnail,
                    contentDescription = episode.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.matchParentSize(),
                )
            } else {
                Text(episodeLabel(episode), style = MaterialTheme.typography.labelLarge)
            }
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(
                listOf(episodeLabel(episode), episode.title)
                    .filter { it.isNotBlank() }
                    .joinToString(" · "),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            episode.released?.let {
                Text(
                    it.substringBefore('T'),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            episode.overview?.let {
                Spacer(Modifier.height(4.dp))
                Text(
                    it,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun StreamPickerDialog(
    target: StreamTarget,
    streams: List<StreamEntry>,
    loading: Boolean,
    error: String?,
    onDismiss: () -> Unit,
    onPlay: (StremioAddon.Stream) -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(target.dialogTitle, maxLines = 3, overflow = TextOverflow.Ellipsis) },
        text = {
            when {
                loading -> Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(12.dp))
                    Text("Loading sources…")
                }
                streams.isEmpty() -> Text(error ?: "No direct-playable stream found.")
                else -> LazyColumn(Modifier.heightIn(max = 420.dp)) {
                    items(streams, key = { it.stream.url }) { entry ->
                        val stream = entry.stream
                        TextButton(
                            onClick = { onPlay(stream) },
                            enabled = !stream.isDrm,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(Modifier.fillMaxWidth()) {
                                Text(
                                    if (stream.isDrm) "🔒 ${stream.label} — DRM protected" else stream.label,
                                    maxLines = 3,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        },
    )
}

private fun StremioAddon.Meta.hasEpisodesToBrowse(): Boolean = browsableVideos.isNotEmpty()

private fun MetaEntry.titleTarget(): StreamTarget = StreamTarget(
    type = meta.type,
    id = meta.id,
    dialogTitle = meta.name,
    playerName = meta.name,
    artwork = meta.poster,
    preferred = addon,
)

private fun MetaEntry.episodeTarget(episode: StremioAddon.Episode): StreamTarget {
    val label = episodeLabel(episode)
    return StreamTarget(
        type = meta.type,
        id = episode.id,
        dialogTitle = listOf(label, episode.title).filter { it.isNotBlank() }.joinToString(" · "),
        playerName = listOf(meta.name, label, episode.title)
            .filter { it.isNotBlank() }
            .joinToString(" · "),
        artwork = episode.thumbnail ?: meta.poster,
        preferred = addon,
    )
}

private fun StreamTarget.toChannel(stream: StremioAddon.Stream): Channel {
    val userAgent = stream.headers.entries
        .firstOrNull { it.key.equals("User-Agent", true) }?.value
    val referrer = stream.headers.entries
        .firstOrNull { it.key.equals("Referer", true) || it.key.equals("Referrer", true) }?.value
    return Channel(
        name = playerName,
        url = stream.url,
        logo = artwork,
        category = type,
        tvgId = null,
        userAgent = userAgent,
        referrer = referrer,
        headers = stream.headers,
    )
}

private fun episodeLabel(episode: StremioAddon.Episode): String = when {
    episode.season > 0 && episode.episode > 0 ->
        "S${episode.season.toString().padStart(2, '0')} E${episode.episode.toString().padStart(2, '0')}"
    episode.season > 0 -> "Season ${episode.season}"
    episode.episode > 0 && episode.season == 0 -> "Special ${episode.episode}"
    episode.episode > 0 -> "Episode ${episode.episode}"
    else -> ""
}

private fun connectionLabel(url: String, connections: List<AddonConnection>): String =
    connections.firstOrNull { it.addon.baseUrl == StremioAddon.normalize(url) }?.name ?: url

private fun matches(name: String, term: String): Boolean {
    if (term.isBlank()) return true
    if (name.contains(term, ignoreCase = true)) return true
    return term.split(Regex("\\s+"))
        .filter { it.length >= 3 }
        .any { word -> name.contains(word, ignoreCase = true) }
}
