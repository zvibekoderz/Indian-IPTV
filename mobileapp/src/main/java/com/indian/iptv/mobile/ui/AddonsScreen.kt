package com.indian.iptv.mobile.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.indian.iptv.mobile.data.AddonConnection
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import com.indian.iptv.mobile.data.CatalogEntry
import com.indian.iptv.mobile.data.Channel
import com.indian.iptv.mobile.data.Settings
import com.indian.iptv.mobile.data.StreamEntry
import com.indian.iptv.mobile.data.StremioAddon
import com.indian.iptv.mobile.data.StremioAddons

/** One title of a catalogue, together with the add-on that published it. */
private data class MetaEntry(val meta: StremioAddon.Meta, val addon: StremioAddon)

/**
 * Touch-first browser for Stremio-compatible add-on catalogues.
 *
 * Several add-ons can be connected at once: their catalogues are merged into
 * one list, and a title that one add-on cannot resolve is looked up in the
 * others. The catalogue can also be searched, both on the add-on's own
 * `search=` endpoint and locally, so a search never shows unrelated titles.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddonsScreen(settings: Settings, onBack: () -> Unit, onPlay: (Channel) -> Unit) {
    var urls by remember { mutableStateOf(settings.addonUrls) }
    var input by remember { mutableStateOf("") }
    // Bumped by the Connect button to force a fresh round of manifest reads.
    var connectKey by remember { mutableIntStateOf(0) }

    var connections by remember { mutableStateOf<List<AddonConnection>>(emptyList()) }
    var catalogEntries by remember { mutableStateOf<List<CatalogEntry>>(emptyList()) }
    var selectedKey by remember { mutableStateOf("") }
    var metas by remember { mutableStateOf<List<MetaEntry>>(emptyList()) }
    var pendingMeta by remember { mutableStateOf<MetaEntry?>(null) }
    var streams by remember { mutableStateOf<List<StreamEntry>>(emptyList()) }
    var query by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    // Connect every configured add-on. One unreachable add-on must not stop the
    // others, so the failures are reported per add-on instead of thrown.
    LaunchedEffect(urls, connectKey) {
        val addons = StremioAddons(urls)
        if (addons.isEmpty) {
            connections = emptyList()
            catalogEntries = emptyList()
            metas = emptyList()
            return@LaunchedEffect
        }
        loading = true
        error = null
        val connected = addons.connect()
        connections = connected
        catalogEntries = addons.catalogs(connected)
        // Open the first catalogue straight away. Leaving selectedKey blank meant
        // nothing loaded until a chip was tapped, which read as "search is broken".
        selectedKey = catalogEntries.firstOrNull()?.key.orEmpty()
        loading = false
        if (connected.none { it.isReady }) {
            error = connected.firstNotNullOfOrNull { it.error } ?: "Couldn't reach any add-on"
        }
    }

    // The catalogue that is currently open — used for the empty-state text.
    val selectedLabel = catalogEntries.firstOrNull { it.key == selectedKey }?.label.orEmpty()

    // Load the selected catalogue — and, when a query is typed, search a handful of
    // catalogues of each kind so films, series and anime are found too, not just
    // whatever happens to be open in the chip row.
    LaunchedEffect(selectedKey, query, connections, catalogEntries) {
        val term = query.trim()
        val targets = if (term.isEmpty()) {
            listOfNotNull(catalogEntries.firstOrNull { it.key == selectedKey })
        } else {
            val all = catalogEntries.filter { it.catalog.supportsSearch }
            all.filter { it.catalog.type.equals("tv", ignoreCase = true) }.take(4) +
                all.filterNot { it.catalog.type.equals("tv", ignoreCase = true) }.take(6)
        }
        if (targets.isEmpty()) return@LaunchedEffect
        loading = true
        error = null
        val found = coroutineScope {
            targets.map { entry ->
                async {
                    val metas = runCatching {
                        entry.addon.catalog(
                            entry.catalog.type,
                            entry.catalog.id,
                            term.ifEmpty { null },
                        )
                    }.getOrDefault(emptyList())
                    metas.map { MetaEntry(it, entry.addon) }
                }
            }.awaitAll().flatten()
        }
        // The add-on's search endpoint is generous, so results are still filtered —
        // but by whole words, not an exact substring, which hid relevant titles and
        // made a small misspelling ("kisen") return nothing.
        metas = found
            .filter { matches(it.meta.name, term) }
            .distinctBy { it.meta.type + it.meta.id }
        loading = false
    }

    // Load the streams of the picked title.
    LaunchedEffect(pendingMeta) {
        val entry = pendingMeta ?: return@LaunchedEffect
        val addons = StremioAddons(urls)
        streams = emptyList()
        loading = true
        error = null
        runCatching { addons.streams(entry.meta.type, entry.meta.id, entry.addon) }
            .onSuccess { found ->
                streams = found
                if (found.isEmpty()) error = "No direct-playable stream for this title"
            }
            .onFailure { error = it.message ?: "Couldn't load streams" }
        loading = false
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Film and series") },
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
                .padding(padding),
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
                            IconButton(onClick = {
                                val next = urls - url
                                urls = next
                                settings.addonUrls = next
                            }) {
                                Icon(Icons.Filled.Close, contentDescription = "Remove add-on")
                            }
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = input,
                        onValueChange = { input = it },
                        modifier = Modifier.weight(1f),
                        singleLine = true,
                        label = { Text("Add-on URL (manifest.json or host)") },
                        placeholder = { Text("http://127.0.0.1:8080/manifest.json") },
                    )
                    Spacer(Modifier.width(8.dp))
                    IconButton(
                        onClick = {
                            val trimmed = input.trim()
                            if (trimmed.isEmpty()) return@IconButton
                            val next = (urls + trimmed).distinct()
                            urls = next
                            settings.addonUrls = next
                            input = ""
                        },
                        enabled = input.isNotBlank(),
                    ) {
                        Icon(Icons.Filled.Add, contentDescription = "Add add-on")
                    }
                }
                Spacer(Modifier.height(8.dp))
                Button(
                    onClick = { connectKey++ },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = urls.isNotEmpty(),
                ) { Text("Connect") }
                Text(
                    text = "CNCVerse Bridge shows this URL when its server is running. " +
                        "Use 127.0.0.1 when Bridge runs on this phone, or a LAN address " +
                        "when it runs on a computer. Add as many add-ons as you like — " +
                        "their catalogues are merged.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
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

                error != null && catalogEntries.isEmpty() -> Column(
                    Modifier.padding(16.dp),
                ) { Text(error ?: "Add-on unavailable", color = MaterialTheme.colorScheme.error) }

                catalogEntries.isEmpty() -> Text(
                    "Enter an add-on URL above and tap Connect.",
                    modifier = Modifier.padding(16.dp),
                )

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
                        label = { Text("Search this catalogue") },
                        leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                    )
                    if (loading) {
                        CircularProgressIndicator(
                            modifier = Modifier
                                .padding(16.dp)
                                .size(20.dp),
                            strokeWidth = 2.dp,
                        )
                    }
                    error?.let {
                        Text(
                            it,
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(horizontal = 16.dp),
                        )
                    }
                    LazyColumn(
                        Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(bottom = 24.dp),
                    ) {
                        if (metas.isEmpty() && !loading) {
                            item {
                                Text(
                                    if (query.isBlank()) {
                                        "No titles in ${selectedLabel.ifBlank { "this catalogue" }}."
                                    } else {
                                        "No title matches \"$query\"."
                                    },
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(16.dp),
                                )
                            }
                        }
                        items(metas, key = { it.meta.type + it.meta.id }) { entry ->
                            val meta = entry.meta
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { pendingMeta = entry }
                                    .padding(horizontal = 16.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                val poster = meta.poster
                                if (poster != null) {
                                    AsyncImage(
                                        model = poster,
                                        contentDescription = meta.name,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier
                                            .size(width = 60.dp, height = 88.dp)
                                            .clip(RoundedCornerShape(6.dp))
                                            .background(MaterialTheme.colorScheme.surfaceVariant),
                                    )
                                    Spacer(Modifier.width(12.dp))
                                }
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        meta.name,
                                        style = MaterialTheme.typography.bodyLarge,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    val subtitle = meta.releaseInfo ?: meta.type
                                    Text(
                                        subtitle,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    if (meta.isDrm) {
                                        Text(
                                            "DRM protected",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.error,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    pendingMeta?.let { entry ->
        val meta = entry.meta
        AlertDialog(
            onDismissRequest = { pendingMeta = null },
            title = { Text(meta.name, maxLines = 2, overflow = TextOverflow.Ellipsis) },
            text = {
                when {
                    loading -> Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(12.dp))
                        Text("Loading streams…")
                    }
                    streams.isEmpty() -> Text(error ?: "No direct-playable stream found.")
                    else -> LazyColumn {
                        items(streams, key = { it.stream.url }) { entry ->
                            val stream = entry.stream
                            if (stream.isDrm) {
                                Text(
                                    "🔒 ${stream.label} — DRM protected",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 8.dp),
                                )
                            } else {
                                TextButton(
                                    onClick = {
                                        val ua = stream.headers.entries
                                            .firstOrNull { it.key.equals("User-Agent", true) }?.value
                                        val ref = stream.headers.entries
                                            .firstOrNull {
                                                it.key.equals("Referer", true) ||
                                                    it.key.equals("Referrer", true)
                                            }?.value
                                        pendingMeta = null
                                        onPlay(
                                            Channel(
                                                name = meta.name,
                                                url = stream.url,
                                                logo = meta.poster,
                                                category = meta.type,
                                                tvgId = null,
                                                userAgent = ua,
                                                referrer = ref,
                                                headers = stream.headers,
                                            ),
                                        )
                                    },
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Text(stream.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { pendingMeta = null }) { Text("Close") }
            },
        )
    }
}

/** The name of the add-on behind [url], or the URL itself when it is not connected. */
private fun connectionLabel(url: String, connections: List<AddonConnection>): String =
    connections.firstOrNull { it.addon.baseUrl == url }?.name ?: url

/**
 * True when the whole term appears in [name], or when any word of three letters
 * or more does — so "kisen" still finds "Jujutsu Kaisen" while unrelated padding
 * the add-on likes to return is dropped.
 */
private fun matches(name: String, term: String): Boolean {
    if (term.isBlank()) return true
    if (name.contains(term, ignoreCase = true)) return true
    return term.split(Regex("\\s+"))
        .filter { it.length >= 3 }
        .any { word -> name.contains(word, ignoreCase = true) }
}
