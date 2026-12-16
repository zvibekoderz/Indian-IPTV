package com.indian.iptv.ui.addons

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.foundation.lazy.grid.TvGridCells
import androidx.tv.foundation.lazy.grid.TvLazyVerticalGrid
import androidx.tv.foundation.lazy.grid.items
import androidx.tv.foundation.lazy.list.TvLazyColumn
import androidx.tv.foundation.lazy.list.TvLazyRow
import androidx.tv.foundation.lazy.list.itemsIndexed as rowItemsIndexed
import androidx.tv.material3.Button
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import coil.compose.AsyncImage
import com.indian.iptv.IptvApp
import com.indian.iptv.R
import com.indian.iptv.data.Channel
import com.indian.iptv.data.ContentType
import com.indian.iptv.data.addon.AddonCatalogCache
import com.indian.iptv.data.addon.AddonEpisodeResolver
import com.indian.iptv.data.addon.AddonStreamCache
import com.indian.iptv.data.addon.AddonStreamResolver
import com.indian.iptv.data.addon.ResolvedStream
import com.indian.iptv.data.addon.StremioAddon
import com.indian.iptv.data.db.toDomain
import com.indian.iptv.ui.channels.PosterCard
import com.indian.iptv.ui.theme.IptvPalette
import com.indian.iptv.ui.theme.glassSurface
import com.indian.iptv.ui.theme.tvFocus
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

private const val SEARCH_DEBOUNCE_MS = 300L
private const val FINISH_THRESHOLD_MS = 30_000L
private const val MAX_SEARCH_RESULTS = 300
private const val MAX_CONTINUE_WATCHING = 60
private const val MAX_PARALLEL_SEARCHES = 6

/** Identifies one catalogue of one source. */
private data class CatalogKey(val sourceIndex: Int, val type: String, val id: String)

private data class CatalogHit(
    val sourceIndex: Int,
    val catalog: StremioAddon.Catalog?,
    val meta: StremioAddon.Meta,
)

private data class ProgressUi(
    val positionMs: Long,
    val fraction: Float,
)

private data class EpisodePickerModel(
    val parent: Channel,
    val meta: StremioAddon.Meta,
    val sourceIndex: Int,
    val protocolType: String,
    val episodes: List<StremioAddon.Episode>,
)

/** Stremio types are free-form; fold everything the player can handle into our three tabs. */
private fun contentTypeFor(type: String): ContentType = when (type.trim().lowercase()) {
    "tv", "live" -> ContentType.TV
    "series", "show", "shows", "episode", "episodes" -> ContentType.SERIES
    else -> ContentType.MOVIE
}

/**
 * Local name match for a search term.
 *
 * The add-on's server-side `?search=` is unreliable: an "other" catalogue happily
 * answers `search=udaya` with forty unrelated titles. Every network hit is therefore
 * filtered against the title name before it is shown. All whitespace-separated words
 * of the term have to appear, so "udaya hd" still finds "Sun Udaya HD".
 */
private fun matchesTerm(name: String, term: String): Boolean {
    val haystack = name.lowercase()
    val words = term.lowercase().split(' ').filter { it.isNotBlank() }
    if (words.isEmpty()) return true
    return words.all { haystack.contains(it) }
}

/** Favourites lead, with JIOTV VIP first, then Udaya, then the rest of the Kannada block. */
private fun favouriteRank(name: String): Int {
    val text = name.lowercase()
    return when {
        listOf("jio vip", "jiotv vip", "vip (jiotv").any { it in text } -> 0
        listOf("udya", "udaya").any { it in text } -> 1
        "kannada" in text -> 2
        else -> 3
    }
}

/**
 * Full-grid add-on browser for movie / series / live catalogues exposed by the configured
 * Stremio-compatible add-ons (torrent-backed or otherwise). It reads catalogue metadata
 * directly from the manifest so non-TV types are no longer forced into "movies".
 *
 * OK plays the best working direct stream immediately — there is no blocking stream-picker.
 * Long-press (or the Menu key) opens stream options and the favourite toggle. The channel id
 * is passed to the player, so watch progress survives and can be resumed from the
 * "Continue" filter.
 *
 * Search answers from the local database first (instant, every source at once) and then
 * refines with the add-on's own `?search=` sweep in the background.
 */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun AddonsScreen(
    onBack: () -> Unit,
    onPlay: (
        url: String,
        title: String,
        headers: Map<String, String>,
        channelId: String,
        resumeMs: Long,
    ) -> Unit,
) {
    val app = IptvApp.get()
    val dao = remember { app.database.channelDao() }
    val scope = rememberCoroutineScope()
    val profileId by app.activeProfileId.collectAsState()
    val urls by app.settings.addonUrls.collectAsState(initial = emptyList())
    val favouriteIds by dao.observeFavoriteIds(profileId).collectAsState(initial = emptyList())
    val progressRows by dao.observeAddonProgress(
        profileId,
        FINISH_THRESHOLD_MS,
        MAX_CONTINUE_WATCHING,
    ).collectAsState(initial = emptyList())
    val tvRows by dao.observeAddonChannels(ContentType.TV.name, 20_000).collectAsState(initial = emptyList())
    val movieRows by dao.observeAddonChannels(ContentType.MOVIE.name, 5_000).collectAsState(initial = emptyList())
    val seriesRows by dao.observeAddonChannels(ContentType.SERIES.name, 5_000).collectAsState(initial = emptyList())
    val deadUrls by dao.observeDeadAddonUrls().collectAsState(initial = emptyList())
    val deadSet = remember(deadUrls) { deadUrls.toHashSet() }
    val roomChannels = remember(tvRows, movieRows, seriesRows) {
        (tvRows + movieRows + seriesRows).map { it.toDomain() }
    }

    var activeIndex by remember { mutableIntStateOf(0) }
    var manifests by remember { mutableStateOf<Map<Int, StremioAddon.Manifest>>(emptyMap()) }
    var loadedAddons by remember { mutableStateOf<Map<Int, StremioAddon>>(emptyMap()) }
    var selectedCatalog by remember { mutableStateOf<Pair<Int, StremioAddon.Catalog>?>(null) }
    var metas by remember { mutableStateOf<List<StremioAddon.Meta>>(emptyList()) }
    var channels by remember { mutableStateOf<List<Channel>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var query by remember { mutableStateOf("") }
    var favouritesOnly by remember { mutableStateOf(false) }
    var continueOnly by remember { mutableStateOf(false) }
    var optionsFor by remember { mutableStateOf<Channel?>(null) }
    var episodePicker by remember { mutableStateOf<EpisodePickerModel?>(null) }
    var loadingEpisodesFor by remember { mutableStateOf<String?>(null) }
    var optionsStreams by remember { mutableStateOf<List<ResolvedStream>>(emptyList()) }
    var searchHits by remember { mutableStateOf<List<CatalogHit>>(emptyList()) }
    var searching by remember { mutableStateOf(false) }
    var searchFailed by remember { mutableStateOf(false) }
    var continued by remember { mutableStateOf<List<Channel>>(emptyList()) }

    // Every catalogue listing we already know about, keyed by source + catalogue. Used to
    // answer a search instantly (locally) before the network sweep refines it.
    var loadedCatalogs by remember { mutableStateOf<Map<CatalogKey, List<StremioAddon.Meta>>>(emptyMap()) }
    // Metadata per rendered card, so the poster shape and the direct URL survive a
    // catalogue reload.
    var metaByChannelId by remember { mutableStateOf<Map<String, StremioAddon.Meta>>(emptyMap()) }
    // Channels whose best link is DRM-protected.
    var drmChannelIds by remember { mutableStateOf<Set<String>>(emptySet()) }

    // Small metadata cache so the continue-watching filter can reconstruct titles that
    // never entered the main channels table (series catalogues, for example).
    val metaCache = remember { mutableMapOf<String, StremioAddon.Meta>() }
    val episodeCache = remember { mutableMapOf<String, List<StremioAddon.Episode>>() }

    fun channelFromMeta(
        index: Int,
        catalog: StremioAddon.Catalog?,
        meta: StremioAddon.Meta,
    ): Channel {
        val protocolType = meta.type.ifEmpty { catalog?.type.orEmpty() }.ifEmpty { "other" }
        val type = contentTypeFor(protocolType)
        val key = AddonStreamCache.key(index, protocolType, meta.id)
        val best = AddonStreamCache.best(key)
        return Channel(
            id = AddonStreamResolver.channelId(index, protocolType, meta.id),
            name = meta.name,
            logoUrl = meta.poster,
            groupTitle = catalog?.name ?: "Add-ons",
            streamUrl = best?.url,
            epgChannelId = null,
            type = type,
            userAgent = best?.userAgent,
            referrer = best?.referrer,
        )
    }

    // One manifest per configured source. Every source is fetched in parallel so a single
    // unreachable URL cannot hold up the others, and a failed source is skipped without
    // affecting any other source or any stored dead-link state.
    LaunchedEffect(urls) {
        val built = LinkedHashMap<Int, StremioAddon>()
        val found = LinkedHashMap<Int, StremioAddon.Manifest>()
        coroutineScope {
            urls.mapIndexed { index, raw -> async {
                val addon = StremioAddon.create(raw) ?: return@async
                runCatching { addon.manifest() }.onSuccess { manifest ->
                    built[index] = addon
                    found[index] = manifest
                }
            } }.awaitAll()
        }
        loadedAddons = built
        manifests = found
        metaCache.clear()
        searchHits = emptyList()
        val firstSource = built.keys.firstOrNull() ?: 0
        if (activeIndex !in built) activeIndex = firstSource
        val first = found[activeIndex]?.catalogs?.firstOrNull()
        selectedCatalog = first?.let { activeIndex to it }
    }

    val sourceCatalogs: List<Pair<Int, StremioAddon.Catalog>> = remember(manifests, activeIndex) {
        manifests[activeIndex]?.catalogs?.map { activeIndex to it }.orEmpty()
    }

    LaunchedEffect(selectedCatalog) {
        val current = selectedCatalog
        val addon = current?.let { loadedAddons[it.first] }
        if (current == null || addon == null) {
            metas = emptyList()
            return@LaunchedEffect
        }
        val (index, catalog) = current
        loading = true
        error = null
        // Show the cached listing straight away — the add-on REST endpoint is slow and
        // the previous answer is usually good enough to start browsing.
        val key = CatalogKey(index, catalog.type, catalog.id)
        val cached = AddonCatalogCache.catalog(index, catalog.type, catalog.id)
        if (cached != null) {
            metas = cached
            loadedCatalogs = loadedCatalogs + (key to cached)
        }
        runCatching { addon.catalog(catalog.type, catalog.id) }
            .onSuccess { fresh ->
                metas = fresh
                loadedCatalogs = loadedCatalogs + (key to fresh)
                scope.launch { AddonCatalogCache.putCatalog(index, catalog.type, catalog.id, fresh) }
            }
            .onFailure {
                if (cached == null) error = it.message ?: "Couldn't load catalogue"
            }
        loading = false
    }

    // Build lightweight cards from the last-known best stream cache. Resolution is done
    // on demand (OK or long-press) so browsing stays instant. Room rows remain the
    // fallback while the network catalogue is unavailable.
    LaunchedEffect(metas, selectedCatalog, roomChannels, deadSet) {
        val index = selectedCatalog?.first ?: 0
        val catalog = selectedCatalog?.second
        val fromNetwork = metas.map { channelFromMeta(index, catalog, it) }
        val cards = if (fromNetwork.isNotEmpty()) {
            fromNetwork
        } else {
            roomChannels.filter { catalog == null || it.groupTitle == catalog.name }
        }
        metaByChannelId = cards.mapNotNull { card ->
            val ref = AddonStreamResolver.parseChannelId(card.id) ?: return@mapNotNull null
            val meta = metas.firstOrNull { it.id == ref.metaId } ?: metaCache[card.id]
            meta?.let { card.id to it }
        }.toMap()
        drmChannelIds = cards.filter { card ->
            val key = AddonStreamCache.keyForChannelId(card.id) ?: return@filter false
            AddonStreamCache.best(key)?.isDrm == true
        }.map { it.id }.toSet()
        channels = cards
    }

    // A channel is hidden only when every link we know for it is dead. A card without a
    // known stream is not known-dead and stays visible.
    fun isDead(card: Channel): Boolean {
        val key = AddonStreamCache.keyForChannelId(card.id)
        if (key == null) return card.streamUrl != null && card.streamUrl in deadSet
        val cached = AddonStreamCache.get(key).orEmpty()
        if (cached.isEmpty()) return card.streamUrl != null && card.streamUrl in deadSet
        return cached.all { it.url in deadSet }
    }

    // Instant answer from the catalogues we already loaded and from the local database.
    val term = query.trim()
    val localHits: List<CatalogHit> = remember(term, loadedCatalogs, manifests) {
        if (term.isEmpty()) {
            emptyList()
        } else {
            loadedCatalogs.flatMap { (key, list) ->
                val catalog = manifests[key.sourceIndex]?.catalogs?.firstOrNull {
                    it.id == key.id && it.type == key.type
                }
                list.filter { matchesTerm(it.name, term) }
                    .map { CatalogHit(key.sourceIndex, catalog, it) }
            }
        }
    }
    val dbRows by remember(term) {
        if (term.isEmpty()) {
            kotlinx.coroutines.flow.flowOf(emptyList<com.indian.iptv.data.db.ChannelEntity>())
        } else {
            dao.searchAddonChannels(term)
        }
    }.collectAsState(initial = emptyList())

    // Real add-on-side search: Stremio puts the term in the catalog path
    // (`/catalog/{type}/{id}/search={term}.json`). The server's answer is filtered by
    // title name locally, because several "other" catalogues answer with unrelated rows.
    LaunchedEffect(query, manifests, loadedAddons) {
        val currentTerm = query.trim()
        if (currentTerm.isEmpty()) {
            searching = false
            searchFailed = false
            searchHits = emptyList()
            return@LaunchedEffect
        }
        delay(SEARCH_DEBOUNCE_MS)
        searching = true
        searchFailed = false
        // Writes are scoped to this search, not to the composition: a superseded
        // search must stop writing caches instead of piling up one file write per
        // catalogue and per keystroke.
        val searchScope = this
        try {
            val permits = Semaphore(MAX_PARALLEL_SEARCHES)
            val allCatalogs = manifests.entries
                .sortedBy { it.key }
                .flatMap { (index, manifest) -> manifest.catalogs.map { index to it } }
            val hits = coroutineScope {
                allCatalogs.map { (index, catalog) ->
                    async {
                        permits.withPermit {
                            val addon = loadedAddons[index]
                                ?: return@withPermit emptyList<CatalogHit>()
                            val cached = AddonCatalogCache.search(index, catalog.type, catalog.id, currentTerm)
                            val remote = runCatching {
                                addon.catalog(catalog.type, catalog.id, currentTerm)
                            }.getOrDefault(emptyList<StremioAddon.Meta>())
                            if (remote.isNotEmpty()) {
                                searchScope.launch {
                                    AddonCatalogCache.putSearch(
                                        index, catalog.type, catalog.id, currentTerm, remote,
                                    )
                                }
                            }
                            val merged = (cached.orEmpty() + remote)
                                .distinctBy { it.id }
                                // The add-on returns titles that do not match the term.
                                .filter { matchesTerm(it.name, currentTerm) }
                            merged.map { CatalogHit(index, catalog, it) }
                        }
                    }
                }.awaitAll().flatten()
            }
            searchHits = hits
                .distinctBy { hit ->
                    val type = contentTypeFor(hit.meta.type.ifEmpty { hit.catalog?.type.orEmpty() })
                    "${hit.sourceIndex}:${type.name}:${hit.meta.id}"
                }
                .take(MAX_SEARCH_RESULTS)
            searchFailed = hits.isEmpty() && localHits.isEmpty() && dbRows.isEmpty()
        } finally {
            searching = false
        }
    }

    // Keep the metadata of search hits too, so a search result keeps its poster shape
    // and its direct (proxy-free) URL.
    LaunchedEffect(searchHits, localHits) {
        val extra = (searchHits + localHits).mapNotNull { hit ->
            val protocolType = hit.meta.type.ifEmpty { hit.catalog?.type.orEmpty() }
            AddonStreamResolver.channelId(hit.sourceIndex, protocolType, hit.meta.id) to hit.meta
        }.toMap()
        if (extra.isNotEmpty()) metaByChannelId = metaByChannelId + extra
    }

    // Continue watching is driven by watch_progress rows whose ids are stable add-on ids.
    // Movies/live rows already in Room can be reused directly; other types are rebuilt
    // from the add-on's /meta endpoint.
    LaunchedEffect(progressRows, loadedAddons, roomChannels) {
        val rows = progressRows
        val stored = dao.getChannelsByIds(rows.map { it.channelId }).associateBy { it.id }
        val rebuilt = ArrayList<Channel>()
        rows.forEach { row ->
            val existing = stored[row.channelId]
            if (existing != null) {
                rebuilt += existing.toDomain()
                return@forEach
            }
            val ref = AddonStreamResolver.parseChannelId(row.channelId) ?: return@forEach
            val addon = loadedAddons[ref.sourceIndex] ?: return@forEach
            val meta = metaCache[row.channelId]
                ?: runCatching { addon.meta(ref.type, ref.metaId) }.getOrNull()
                ?: return@forEach
            metaCache[row.channelId] = meta
            rebuilt += channelFromMeta(ref.sourceIndex, null, meta).copy(
                id = row.channelId,
                groupTitle = "Continue watching",
            )
        }
        continued = rebuilt
    }

    val progressById = remember(progressRows) {
        progressRows.associate { row ->
            row.channelId to ProgressUi(
                positionMs = row.positionMs,
                fraction = (row.positionMs.toFloat() / row.durationMs.coerceAtLeast(1L))
                    .coerceIn(0f, 1f),
            )
        }
    }

    // Search results come from three places: the local database (every imported source),
    // the catalogues we already have in memory, and the add-on's own search endpoint.
    val searchCards: List<Channel> = remember(searchHits, localHits, dbRows, deadSet) {
        val merged = LinkedHashMap<String, Channel>()
        dbRows.forEach { row ->
            val card = row.toDomain()
            merged[card.id] = card
        }
        localHits.forEach { hit ->
            val card = channelFromMeta(hit.sourceIndex, hit.catalog, hit.meta)
            merged[card.id] = card
        }
        searchHits.forEach { hit ->
            val card = channelFromMeta(hit.sourceIndex, hit.catalog, hit.meta)
            merged[card.id] = card
        }
        merged.values.toList()
    }

    val source = if (term.isNotEmpty()) searchCards else channels
    val visible = when {
        continueOnly -> continued
        favouritesOnly -> source.filter { it.id in favouriteIds }
        else -> source
    }
        .filterNot { isDead(it) }
        .let { list ->
            if (favouritesOnly) {
                list.sortedBy { favouriteRank(it.name) }
            } else {
                list
            }
        }

    fun resumeMsFor(channel: Channel): Long = progressById[channel.id]?.positionMs ?: 0L

    fun streamHeaders(best: ResolvedStream): Map<String, String> = buildMap {
        best.headers.forEach { (name, value) -> put(name, value) }
        if (keys.none { it.equals("User-Agent", ignoreCase = true) }) {
            best.userAgent?.let { put("User-Agent", it) }
        }
        if (keys.none { it.equals("Referer", ignoreCase = true) }) {
            best.referrer?.let { put("Referer", it) }
        }
    }

    /** Resolve if needed, then play the best working link directly. */
    fun playNow(channel: Channel) {
        val key = AddonStreamCache.keyForChannelId(channel.id) ?: return
        val resumeMs = resumeMsFor(channel)
        val cached = AddonStreamCache.best(key)
        if (cached != null) {
            onPlay(cached.url, channel.name, streamHeaders(cached), channel.id, resumeMs)
            return
        }
        scope.launch {
            loading = true
            val ref = AddonStreamResolver.parseChannelId(channel.id)
            val addon = loadedAddons[ref?.sourceIndex] ?: loadedAddons.values.firstOrNull()
            if (addon == null || ref == null) {
                loading = false
                return@launch
            }
            val known = metaByChannelId[channel.id]
            val meta = StremioAddon.Meta(
                id = ref.metaId,
                type = known?.type?.takeIf { it.isNotBlank() } ?: ref.type.lowercase(),
                name = channel.name,
                poster = channel.logoUrl, background = null, description = null, releaseInfo = null,
                posterShape = known?.posterShape,
                directUrl = known?.directUrl,
                isDrm = known?.isDrm == true,
            )
            var best = app.addonStreamResolver.resolve(
                addon, ref.sourceIndex, ref.type, meta, force = false,
            ).firstOrNull()
            if (best == null) {
                // Every provider of this exact title is dead. The same channel is
                // often published by another provider under a slightly different
                // name ("… Cinema" vs "… Cinema Digital"), and that one usually
                // still works.
                best = runCatching {
                    app.addonStreamResolver.resolveForChannel(
                        channelId = channel.id,
                        name = channel.name,
                        addonUrls = app.settings.addonUrls.first(),
                    )
                }.getOrNull()
            }
            if (best == null) {
                val dead = app.addonStreamResolver.deadUrls()
                val direct = runCatching { addon.streams(meta.type, meta.id) }
                    .getOrDefault(emptyList())
                    .filter { it.url.startsWith("http") && it.url !in dead }
                    .sortedWith(
                        compareByDescending<StremioAddon.Stream> { !it.isDrm }
                            .thenByDescending { AddonStreamResolver.qualityOf(it.label, it.url).first },
                    )
                    .firstOrNull()
                if (direct != null) {
                    val (rank, label) = AddonStreamResolver.qualityOf(direct.label, direct.url)
                    best = ResolvedStream(
                        url = direct.url,
                        headers = direct.headers,
                        qualityLabel = label,
                        qualityRank = rank,
                        latencyMs = -1L,
                        isDrm = direct.isDrm,
                    )
                }
            }
            loading = false
            if (best == null) {
                error = "No working direct stream found for ${channel.name}"
            } else if (best.isDrm) {
                // The add-on only offers a protected variant for this title. The
                // bundled player cannot decrypt it, so say so instead of opening a
                // player that is guaranteed to fail.
                error = "${channel.name} is DRM-protected and can't be played by the built-in player."
            } else {
                // Remember the choice: the next tap starts instantly and a DRM link is
                // never mistaken for a broken one. An existing list is kept as-is so the
                // fallback candidates survive.
                if (AddonStreamCache.get(key).isNullOrEmpty()) {
                    AddonStreamCache.put(key, listOf(best))
                }
                onPlay(best.url, channel.name, streamHeaders(best), channel.id, resumeMs)
            }
        }
    }

    fun openEpisodePicker(channel: Channel, episodes: List<StremioAddon.Episode>) {
        val ref = AddonStreamResolver.parseChannelId(channel.id) ?: return
        val known = metaByChannelId[channel.id]
        val protocolType = known?.type?.takeIf { it.isNotBlank() } ?: ref.type.lowercase()
        val meta = known ?: StremioAddon.Meta(
            id = ref.metaId,
            type = protocolType,
            name = channel.name,
            poster = channel.logoUrl,
        )
        episodePicker = EpisodePickerModel(
            parent = channel,
            meta = meta,
            sourceIndex = ref.sourceIndex,
            protocolType = protocolType,
            episodes = episodes,
        )
    }

    /** OK opens episodes when meta.videos exists; otherwise it plays the title itself. */
    fun play(channel: Channel) {
        if (channel.type == ContentType.TV) {
            playNow(channel)
            return
        }
        episodeCache[channel.id]?.takeIf { it.isNotEmpty() }?.let { episodes ->
            openEpisodePicker(channel, episodes)
            return
        }
        val ref = AddonStreamResolver.parseChannelId(channel.id) ?: return
        if (loadingEpisodesFor == channel.id) return
        val known = metaByChannelId[channel.id]
        val protocolType = known?.type?.takeIf { it.isNotBlank() } ?: ref.type.lowercase()
        scope.launch {
            loadingEpisodesFor = channel.id
            loading = true
            try {
                val addon = loadedAddons[ref.sourceIndex] ?: loadedAddons.values.firstOrNull()
                val episodes = AddonEpisodeResolver.resolve(
                    addons = loadedAddons.values.toList(),
                    preferred = addon,
                    type = protocolType,
                    id = ref.metaId,
                )
                if (episodes.isEmpty()) {
                    playNow(channel)
                } else {
                    episodeCache[channel.id] = episodes
                    openEpisodePicker(channel, episodes)
                }
            } finally {
                loading = false
                loadingEpisodesFor = null
            }
        }
    }

    fun showOptions(channel: Channel) {
        optionsFor = channel
        optionsStreams = AddonStreamCache.get(AddonStreamCache.keyForChannelId(channel.id).orEmpty()).orEmpty()
        scope.launch {
            val ref = AddonStreamResolver.parseChannelId(channel.id) ?: return@launch
            val addon = loadedAddons[ref.sourceIndex] ?: return@launch
            val known = metaByChannelId[channel.id]
            val meta = StremioAddon.Meta(
                id = ref.metaId,
                type = known?.type?.takeIf { it.isNotBlank() } ?: ref.type.lowercase(),
                name = channel.name,
                poster = channel.logoUrl, background = null, description = null, releaseInfo = null,
                posterShape = known?.posterShape,
                directUrl = known?.directUrl,
                isDrm = known?.isDrm == true,
            )
            val streams = app.addonStreamResolver.resolve(addon, ref.sourceIndex, ref.type, meta, force = true)
            optionsStreams = streams
        }
    }

    BackHandler {
        when {
            episodePicker != null -> episodePicker = null
            optionsFor != null -> optionsFor = null
            query.isNotBlank() -> query = ""
            favouritesOnly || continueOnly -> {
                favouritesOnly = false
                continueOnly = false
            }
            else -> onBack()
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.radialGradient(
                    colors = listOf(IptvPalette.AccentDeep.copy(alpha = 0.24f), IptvPalette.BackgroundDeep),
                    radius = 1400f,
                ),
            ),
    ) {
        Column(Modifier.fillMaxSize().padding(horizontal = 48.dp, vertical = 20.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "ADD-ONS",
                    style = MaterialTheme.typography.headlineSmall.copy(
                        fontWeight = FontWeight.Black,
                        color = IptvPalette.Accent,
                        letterSpacing = 2.sp,
                    ),
                )
                Spacer(Modifier.weight(1f))
                if (loading || searching) {
                    CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                }
                var backFocused by remember { mutableStateOf(false) }
                Surface(
                    onClick = onBack,
                    shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(12.dp)),
                    colors = ClickableSurfaceDefaults.colors(
                        containerColor = IptvPalette.SurfaceElevated.copy(alpha = 0.6f),
                        focusedContainerColor = IptvPalette.Accent,
                        contentColor = Color.White,
                        focusedContentColor = Color.White,
                    ),
                    scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
                    modifier = Modifier
                        .size(44.dp)
                        .onFocusChanged { backFocused = it.isFocused }
                        .tvFocus(backFocused, RoundedCornerShape(12.dp)),
                ) {
                    Icon(
                        Icons.Filled.ArrowBack,
                        contentDescription = stringResourceSafe(R.string.icon_desc_back),
                        tint = Color.White,
                        modifier = Modifier.align(Alignment.Center).size(24.dp),
                    )
                }
            }
            Spacer(Modifier.height(10.dp))

            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    label = { androidx.compose.material3.Text("Search all add-ons") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(0.5f),
                )
                Spacer(Modifier.width(12.dp))
                if (searching) {
                    Text(
                        "Searching…",
                        style = MaterialTheme.typography.bodySmall,
                        color = IptvPalette.TextSecondary,
                    )
                    Spacer(Modifier.width(12.dp))
                }
                FilterPill("All", !favouritesOnly && !continueOnly) {
                    favouritesOnly = false
                    continueOnly = false
                }
                Spacer(Modifier.width(8.dp))
                FilterPill("Favourites", favouritesOnly) {
                    favouritesOnly = true
                    continueOnly = false
                }
                Spacer(Modifier.width(8.dp))
                FilterPill("Continue", continueOnly) {
                    continueOnly = true
                    favouritesOnly = false
                }
            }
            Spacer(Modifier.height(10.dp))

            // One chip per configured source, so it is always clear which add-on the
            // catalogue below belongs to.
            if (manifests.size > 1) {
                TvLazyRow(
                    contentPadding = PaddingValues(vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    rowItemsIndexed(manifests.entries.sortedBy { it.key }) { _, entry ->
                        val index = entry.key
                        FilterPill(
                            entry.value.name.ifBlank { "Add-on ${index + 1}" },
                            activeIndex == index,
                        ) {
                            activeIndex = index
                            selectedCatalog = entry.value.catalogs.firstOrNull()?.let { index to it }
                        }
                    }
                }
                Spacer(Modifier.height(6.dp))
            }

            // The catalogue rail only lists the active source. Flattening all sources
            // into one rail made it unusable on a TV remote.
            if (sourceCatalogs.isNotEmpty()) {
                TvLazyRow(
                    contentPadding = PaddingValues(vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    rowItemsIndexed(sourceCatalogs) { _, (sourceIndex, catalog) ->
                        val active = selectedCatalog?.first == sourceIndex &&
                            selectedCatalog?.second?.id == catalog.id
                        FilterPill("${catalog.name} · ${catalog.type}", active) {
                            selectedCatalog = sourceIndex to catalog
                        }
                    }
                }
            }
            Spacer(Modifier.height(8.dp))

            error?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = IptvPalette.Accent)
            }
            if (term.isNotEmpty() && searchFailed) {
                Text(
                    "No matching titles — the add-on search returned nothing for \"$term\".",
                    style = MaterialTheme.typography.bodySmall,
                    color = IptvPalette.TextSecondary,
                )
            }
            if (manifests.isEmpty() && channels.isEmpty() && continued.isEmpty()) {
                Text(
                    "No add-on sources configured. Add a manifest URL in Settings → Add-ons.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = IptvPalette.TextSecondary,
                )
            } else {
                TvLazyVerticalGrid(
                    columns = TvGridCells.Adaptive(168.dp),
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = 48.dp),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalArrangement = Arrangement.spacedBy(20.dp),
                ) {
                    items(visible, key = { it.id }) { channel ->
                        PosterCard(
                            channel = channel,
                            progressFraction = progressById[channel.id]?.fraction,
                            landscape = metaByChannelId[channel.id]?.posterShape
                                ?.equals("landscape", ignoreCase = true) == true,
                            badge = if (channel.id in drmChannelIds) "DRM" else null,
                            onClick = { play(channel) },
                            onLongClick = { showOptions(channel) },
                        )
                    }
                }
            }
        }

        episodePicker?.let { picker ->
            EpisodePickerOverlay(
                model = picker,
                onDismiss = { episodePicker = null },
                onEpisode = { episode ->
                    val label = episodeLabel(episode)
                    val displayName = listOf(picker.parent.name, label, episode.title)
                        .filter { it.isNotBlank() }
                        .joinToString(" · ")
                    val episodeId = AddonStreamResolver.channelId(
                        picker.sourceIndex,
                        picker.protocolType,
                        episode.id,
                    )
                    val episodeMeta = picker.meta.copy(
                        id = episode.id,
                        type = picker.protocolType,
                        name = displayName,
                        poster = episode.thumbnail ?: picker.meta.poster,
                        directUrl = null,
                        isDrm = false,
                    )
                    metaByChannelId = metaByChannelId + (episodeId to episodeMeta)
                    val episodeChannel = picker.parent.copy(
                        id = episodeId,
                        name = displayName,
                        logoUrl = episode.thumbnail ?: picker.parent.logoUrl,
                        groupTitle = picker.parent.name,
                        streamUrl = null,
                        type = ContentType.SERIES,
                        userAgent = null,
                        referrer = null,
                        headers = emptyMap(),
                    )
                    episodePicker = null
                    playNow(episodeChannel)
                },
            )
        }

        optionsFor?.let { channel ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(IptvPalette.BackgroundDeep.copy(alpha = 0.86f)),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth(0.5f)
                        .glassSurface(
                            shape = RoundedCornerShape(16.dp),
                            fallback = IptvPalette.SurfaceElevated,
                        )
                        .padding(24.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        channel.name,
                        style = MaterialTheme.typography.titleLarge.copy(color = IptvPalette.TextPrimary),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        "${channel.type.name} · ${channel.groupTitle ?: "Add-ons"}",
                        style = MaterialTheme.typography.bodySmall,
                        color = IptvPalette.AccentSoft,
                    )
                    Text(
                        "OK plays the best working stream. Long-press opens these options.",
                        style = MaterialTheme.typography.bodySmall,
                        color = IptvPalette.TextSecondary,
                    )
                    if (optionsStreams.isEmpty()) {
                        Text(
                            if (loading) "Checking streams…" else "No working direct stream found.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = IptvPalette.AccentSoft,
                        )
                    } else {
                        optionsStreams.take(6).forEach { stream ->
                            val isBest = stream.url == optionsStreams.first().url
                            var focused by remember(stream.url) { mutableStateOf(false) }
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Surface(
                                    onClick = {
                                        onPlay(
                                            stream.url,
                                            channel.name,
                                            streamHeaders(stream),
                                            channel.id,
                                            resumeMsFor(channel),
                                        )
                                        optionsFor = null
                                    },
                                    shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(8.dp)),
                                    colors = ClickableSurfaceDefaults.colors(
                                        containerColor = if (isBest) IptvPalette.SurfaceLift else IptvPalette.SurfaceElevated,
                                        focusedContainerColor = IptvPalette.Accent,
                                        contentColor = IptvPalette.TextPrimary,
                                        focusedContentColor = Color.White,
                                    ),
                                    scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(42.dp)
                                        .onFocusChanged { focused = it.isFocused }
                                        .tvFocus(focused, RoundedCornerShape(8.dp)),
                                ) {
                                    Row(
                                        Modifier.fillMaxSize().padding(horizontal = 12.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        Icon(
                                            Icons.Filled.PlayArrow,
                                            null,
                                            tint = Color.White,
                                            modifier = Modifier.size(20.dp),
                                        )
                                        Text(
                                            buildString {
                                                append(stream.qualityLabel)
                                                append(" · ")
                                                append(stream.latencyMs)
                                                append(" ms")
                                                if (isBest) append(" · best")
                                                if (stream.isDrm) append(" · DRM")
                                            },
                                            style = MaterialTheme.typography.labelMedium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                                // Per-link dead toggle: the user picks the exact link that
                                // is broken instead of the app guessing which one failed.
                                DeadToggle(
                                    dead = stream.url in deadSet,
                                    onToggle = {
                                        scope.launch {
                                            if (stream.url in deadSet) {
                                                app.addonStreamResolver.unmarkDead(stream.url)
                                            } else {
                                                app.addonStreamResolver.markDead(
                                                    stream.url, channel.id, "Marked by user",
                                                )
                                            }
                                        }
                                    },
                                )
                            }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Button(onClick = { showOptions(channel) }) { Text("Refresh streams") }
                        Button(onClick = {
                            scope.launch {
                                if (channel.id in favouriteIds) dao.removeFavorite(profileId, channel.id)
                                else dao.addFavorite(profileId, channel.id)
                            }
                        }) {
                            Text(if (channel.id in favouriteIds) "Unmark favourite" else "Mark favourite")
                        }
                        Button(onClick = {
                            // Mark every known link of this channel dead in one go.
                            val urls = AddonStreamCache.get(AddonStreamCache.keyForChannelId(channel.id).orEmpty())
                                .orEmpty().map { it.url }
                            scope.launch {
                                urls.forEach {
                                    app.addonStreamResolver.markDead(it, channel.id, "Marked by user")
                                }
                            }
                            optionsFor = null
                        }) { Text("Mark all dead") }
                    }
                    Button(onClick = { optionsFor = null }) { Text("Close") }
                }
            }
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun EpisodePickerOverlay(
    model: EpisodePickerModel,
    onDismiss: () -> Unit,
    onEpisode: (StremioAddon.Episode) -> Unit,
) {
    val seasons = remember(model.episodes) { model.episodes.map { it.season }.distinct().sorted() }
    val defaultSeason = seasons.firstOrNull { it > 0 } ?: seasons.firstOrNull() ?: 1
    var selectedSeason by remember(model.parent.id) { mutableIntStateOf(defaultSeason) }
    val visibleEpisodes = remember(model.episodes, selectedSeason) {
        model.episodes.filter { it.season == selectedSeason }
            .sortedWith(compareBy<StremioAddon.Episode> { it.episode }.thenBy { it.title })
    }
    val firstEpisodeFocus = remember { FocusRequester() }
    LaunchedEffect(model.parent.id, selectedSeason) {
        if (visibleEpisodes.isNotEmpty()) firstEpisodeFocus.requestFocus()
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(IptvPalette.BackgroundDeep),
    ) {
        Column(Modifier.fillMaxSize().padding(horizontal = 48.dp, vertical = 20.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Button(onClick = onDismiss) { Text("Back") }
                Spacer(Modifier.width(18.dp))
                Text(
                    model.parent.name,
                    style = MaterialTheme.typography.headlineSmall.copy(
                        color = IptvPalette.TextPrimary,
                        fontWeight = FontWeight.Bold,
                    ),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(18.dp))
                Text(
                    "${model.episodes.size} episodes",
                    style = MaterialTheme.typography.bodyMedium,
                    color = IptvPalette.AccentSoft,
                )
            }
            Spacer(Modifier.height(14.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                model.meta.poster?.let { poster ->
                    AsyncImage(
                        model = poster,
                        contentDescription = model.parent.name,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(width = 86.dp, height = 118.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(IptvPalette.SurfaceElevated),
                    )
                    Spacer(Modifier.width(18.dp))
                }
                Column(Modifier.weight(1f)) {
                    Text(
                        model.meta.type.uppercase(),
                        style = MaterialTheme.typography.labelLarge,
                        color = IptvPalette.Accent,
                    )
                    model.meta.description?.let { description ->
                        Text(
                            description,
                            style = MaterialTheme.typography.bodyMedium,
                            color = IptvPalette.TextSecondary,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            if (seasons.size > 1) {
                Spacer(Modifier.height(14.dp))
                TvLazyRow(
                    contentPadding = PaddingValues(vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    rowItemsIndexed(seasons) { _, season ->
                        FilterPill(
                            if (season == 0) "Specials" else "Season $season",
                            selectedSeason == season,
                        ) { selectedSeason = season }
                    }
                }
            }
            Spacer(Modifier.height(14.dp))
            TvLazyColumn(
                modifier = Modifier.fillMaxWidth().weight(1f),
                contentPadding = PaddingValues(bottom = 36.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                rowItemsIndexed(visibleEpisodes, key = { _, episode -> episode.id }) { index, episode ->
                    EpisodeSurface(
                        episode = episode,
                        onClick = { onEpisode(episode) },
                        modifier = if (index == 0) Modifier.focusRequester(firstEpisodeFocus) else Modifier,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun EpisodeSurface(
    episode: StremioAddon.Episode,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(12.dp)
    Surface(
        onClick = onClick,
        shape = ClickableSurfaceDefaults.shape(shape),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = IptvPalette.SurfaceLift,
            focusedContainerColor = IptvPalette.AccentDeep,
            contentColor = IptvPalette.TextPrimary,
            focusedContentColor = Color.White,
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
        modifier = modifier
            .fillMaxWidth()
            .height(112.dp)
            .onFocusChanged { focused = it.isFocused }
            .tvFocus(focused, shape),
    ) {
        Row(
            Modifier.fillMaxSize().padding(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier
                    .size(width = 146.dp, height = 88.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(IptvPalette.SurfaceElevated),
                contentAlignment = Alignment.Center,
            ) {
                if (episode.thumbnail != null) {
                    AsyncImage(
                        model = episode.thumbnail,
                        contentDescription = episode.title,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    Text(episodeLabel(episode), color = IptvPalette.AccentSoft)
                }
            }
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    listOf(episodeLabel(episode), episode.title)
                        .filter { it.isNotBlank() }
                        .joinToString(" · "),
                    style = MaterialTheme.typography.titleMedium.copy(
                        fontWeight = FontWeight.SemiBold,
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                episode.released?.let { released ->
                    Text(
                        released.substringBefore('T'),
                        style = MaterialTheme.typography.labelSmall,
                        color = IptvPalette.AccentSoft,
                    )
                }
                episode.overview?.let { overview ->
                    Text(
                        overview,
                        style = MaterialTheme.typography.bodySmall,
                        color = IptvPalette.TextSecondary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Spacer(Modifier.width(12.dp))
            Icon(
                Icons.Filled.PlayArrow,
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(28.dp),
            )
        }
    }
}

private fun episodeLabel(episode: StremioAddon.Episode): String = when {
    episode.season > 0 && episode.episode > 0 ->
        "S${episode.season.toString().padStart(2, '0')} E${episode.episode.toString().padStart(2, '0')}"
    episode.season > 0 -> "Season ${episode.season}"
    episode.episode > 0 && episode.season == 0 -> "Special ${episode.episode}"
    episode.episode > 0 -> "Episode ${episode.episode}"
    else -> ""
}

/** Small cross button that blacklists (or restores) one specific stream link. */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun DeadToggle(dead: Boolean, onToggle: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(8.dp)
    Surface(
        onClick = onToggle,
        shape = ClickableSurfaceDefaults.shape(shape),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = if (dead) IptvPalette.AccentDeep else IptvPalette.SurfaceLift,
            focusedContainerColor = IptvPalette.Accent,
            contentColor = Color.White,
            focusedContentColor = Color.White,
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
        modifier = Modifier
            .size(42.dp)
            .onFocusChanged { focused = it.isFocused }
            .tvFocus(focused, shape),
    ) {
        Text(
            if (dead) "↺" else "✕",
            style = MaterialTheme.typography.labelLarge.copy(color = Color.White),
            modifier = Modifier.align(Alignment.Center),
        )
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun FilterPill(label: String, selected: Boolean, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(20.dp)
    Surface(
        onClick = onClick,
        shape = ClickableSurfaceDefaults.shape(shape),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = if (selected) IptvPalette.Accent else IptvPalette.SurfaceLift,
            focusedContainerColor = if (selected) IptvPalette.AccentDeep else IptvPalette.SurfaceElevated,
            contentColor = if (selected) Color.White else IptvPalette.TextPrimary,
            focusedContentColor = Color.White,
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
        modifier = Modifier
            .onFocusChanged { focused = it.isFocused }
            .tvFocus(focused, shape),
    ) {
        Text(
            label,
            style = MaterialTheme.typography.bodyMedium.copy(
                color = if (selected || focused) Color.White else IptvPalette.TextPrimary,
                fontWeight = if (selected || focused) FontWeight.Bold else FontWeight.Normal,
            ),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        )
    }
}

@Composable
private fun stringResourceSafe(id: Int): String = androidx.compose.ui.res.stringResource(id)
