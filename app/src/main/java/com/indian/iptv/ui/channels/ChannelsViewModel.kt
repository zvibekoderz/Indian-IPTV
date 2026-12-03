package com.indian.iptv.ui.channels

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.indian.iptv.IptvApp
import com.indian.iptv.data.AdultContent
import com.indian.iptv.data.repo.PlaylistRefreshUseCase
import com.indian.iptv.data.Channel
import com.indian.iptv.data.ContentType
import com.indian.iptv.data.LanguageGroups
import com.indian.iptv.data.db.WatchedEpisodeEntity
import com.indian.iptv.data.db.toDomain
import com.indian.iptv.data.tmdb.MovieMatcher
import com.indian.iptv.data.tmdb.SeriesMatcher
import com.indian.iptv.data.tmdb.TmdbPopularRepository

data class Rail(
    val title: String,
    val channels: List<Channel>,
    /**
     * When true, clicks on items in this rail skip the detail screen and play directly
     * (with auto-resume if saved progress exists). Used for the "Continue Watching" rail.
     */
    val isDirectPlay: Boolean = false,
)

data class ChannelsUiState(
    val loading: Boolean = true,
    val refreshing: Boolean = false,
    /** Stage/count of a running import, shown on the first-run loading screen. */
    val importProgress: com.indian.iptv.data.repo.ImportProgress? = null,
    val selectedType: ContentType = ContentType.TV,
    /** Channels for the currently selected tab only. Keeps peak memory bounded. */
    val channels: List<Channel> = emptyList(),
    /**
     * [channels] narrowed down by the language/genre filters. Kept separate from
     * [channels] so clearing a filter restores the full catalogue instead of leaving
     * the app stuck on the filtered subset.
     */
    val filteredChannels: List<Channel> = emptyList(),
    /** Categories for the currently selected tab only. */
    val categories: List<String> = emptyList(),
    val searchQuery: String = "",
    val searchResults: List<Channel> = emptyList(),
    val hasAnyChannels: Boolean = false,
    /**
     * Total channels in the Room cache (all tabs combined). Used by the screen to keep
     * the skeleton up until the initial bulk insert has pushed past a meaningful
     * threshold — `hasAnyChannels` flips true on the very first inserted row, which
     * otherwise lets the skeleton vanish and reappear as rows flood in.
     */
    val totalChannelCount: Int = 0,
    val lastRefreshAtMs: Long = 0L,
    val lastWatchedId: String? = null,
    /**
     * Ids of the user's favourites, in the order the user chose.
     *
     * This is a **List**, not a Set: the order is part of the value. A Set compares
     * equal regardless of order, and `MutableStateFlow.update` skips the write when the
     * new value equals the old one — so with a Set a reorder was silently dropped and
     * the rail never moved.
     */
    val favoriteIds: List<String> = emptyList(),
    /** Ids the user saved in the "Watchlist" (per profile). */
    val watchlistIds: Set<String> = emptySet(),
    /** Map of EPG channel key (tvg-id) → currently-airing programme title. */
    val nowPlayingByEpgId: Map<String, String> = emptyMap(),
    /**
     * EPG channel key → fraction (0..1) of the currently-airing programme that has elapsed.
     * Drives the thin "how far into the show" bar on live-TV cards.
     */
    val epgProgressByEpgId: Map<String, Float> = emptyMap(),
    /**
     * Movies AND series episodes the user has started but not finished, sorted by most
     * recently updated. Episodes are represented as Channel objects with id prefixed
     * `xt-episode:` so MainActivity's click router sends them straight to the player.
     * Movies carry ContentType.MOVIE, episodes ContentType.SERIES — the rail filters by
     * the current tab so each tab only shows its own "Continue Watching" items.
     */
    val continueWatching: List<Channel> = emptyList(),
    /**
     * Channels the user played most recently, newest first.
     *
     * Unlike [continueWatching] this is *not* filtered on "started but unfinished": live
     * TV has no resume point, yet the channels the user just watched still belong on the
     * home screen. Sourced straight from the `watch_progress` table joined with
     * `channels`, so a channel outside the capped home list is still shown.
     */
    val recentlyPlayed: List<Channel> = emptyList(),
    /**
     * Whether the "Recently Played" rail is shown at all.
     *
     * Driven by the Settings switch. The data is still collected — the hero banner uses
     * it as a fallback — only the rail is hidden.
     */
    val recentlyPlayedEnabled: Boolean = true,
    /**
     * Id → progress fraction (0..1) for items with saved watch progress. Used by the card
     * rendering path to draw a thin progress bar across the bottom of any card whose id
     * appears here — regardless of whether it's on the "Continue Watching" rail.
     */
    val progressById: Map<String, Float> = emptyMap(),
    /**
     * TMDB-popular series intersected with the user's catalogue, in TMDB popularity order.
     * Only populated when the Series tab is active. Empty when TMDB isn't configured or
     * when no popular titles exist on the user's provider.
     */
    val popularSeries: List<Channel> = emptyList(),
    /**
     * TMDB-popular movies intersected with the user's catalogue, in TMDB popularity order.
     * Mirrors [popularSeries]: only populated when the Movies tab is active.
     */
    val popularMovies: List<Channel> = emptyList(),
    /** "New in Catalogue" — items added in the past 14 days (Phase 6). */
    val recentlyAdded: List<Channel> = emptyList(),
    /** Ids from [recentlyAdded]; lets cards draw a "new" badge without rescanning the list. */
    val newlyAddedIds: Set<String> = emptySet(),
    val managingFavorites: Boolean = false,
    val recentSearches: List<String> = emptyList(),
    /** Hero trailers autoplay (Settings → Weergave). */
    val trailersAutoplay: Boolean = true,
    val error: String? = null,
    /**
     * Channels with `streamUrl != null`, derived once per channels-update so click handlers
     * don't re-filter the catalogue (~40k items) on every recompose.
     */
    val playableChannels: List<Channel> = emptyList(),
    /**
     * The user's favourites for the current tab, in their chosen order.
     *
     * Read straight from the `favorites` table (joined with `channels`) so a favourite
     * is never missing just because it falls outside the capped home-screen list.
     */
    val favoriteChannels: List<Channel> = emptyList(),
    val hero: Channel? = null,
    /**
     * Featured rotation for the hero banner. Netflix-style: the first slot is the user's
     * last-watched item (when present), the rest are drawn from the Popular Now rail and
     * the first items of the main category rails. Capped so the carousel stays short
     * enough that every slot gets meaningful screen time.
     */
    val heroes: List<Channel> = emptyList(),
    val rails: List<Rail> = emptyList(),
    /** Display name of the currently active profile, or null while we're still resolving it. */
    val activeProfileName: String? = null,
    val activeProfileColorArgb: Int? = null,
    val activeProfileEmoji: String? = null,
    /** Available languages for filtering (TV tab only). */
    val availableLanguages: List<String> = emptyList(),
    /** Currently selected language filter (TV tab only). */
    val selectedLanguage: String? = null,
    /** Available genres for filtering (TV tab only). */
    val availableGenres: List<String> = emptyList(),
    /** Currently selected genre filter (TV tab only). */
    val selectedGenre: String? = null,
) {
    val isSearching: Boolean get() = searchQuery.isNotBlank()

    companion object {
        const val UNCATEGORIZED = "Other"
        const val MY_LIST = "My List"
        const val WATCHLIST = "Watchlist"
        const val FAVORITES = "Favorites"
        const val CONTINUE_WATCHING = "Continue Watching"
        const val RECENTLY_PLAYED = "Recently Played"
        const val POPULAR_NOW = "Popular Now"
        const val MAX_PER_RAIL = 200
        const val MAX_RAILS = 60
    }
}

/**
 * Pure derivations from raw state — no I/O, no allocation amplification. Hoisted out of
 * the data class so the ViewModel can run them off-main once per input change instead of
 * Compose re-evaluating them on every recomposition.
 *
 * Internal rather than private so the unit tests can exercise the rail building.
 */
internal object ChannelsDerivations {
    fun playable(channels: List<Channel>): List<Channel> =
        channels.filter { it.streamUrl != null }

    fun hero(
        selectedType: ContentType,
        channels: List<Channel>,
        lastWatchedId: String?,
        recentlyPlayed: List<Channel> = emptyList(),
    ): Channel? {
        if (lastWatchedId != null) {
            channels.firstOrNull { it.id == lastWatchedId }?.let { return it }
        }
        // The last-watched channel often lives outside the capped home list (add-on
        // rows carry high sort indices), so the lookup above misses it. The Recently
        // Played list comes straight from the database and therefore still knows it —
        // use it as the fallback so the hero shows what the user actually watched.
        recentlyPlayed.firstOrNull()?.let { return it }
        // Series rows carry a null streamUrl — clicking one opens the detail screen, not
        // the player. Requiring streamUrl here would blank the Series tab entirely.
        return if (selectedType == ContentType.SERIES) channels.firstOrNull()
        else channels.firstOrNull { it.streamUrl != null }
    }

    /**
     * Up to [HERO_CAROUSEL_MAX] featured titles for the rotating hero banner. Dedup by id,
     * prefer posters with artwork (logoUrl) so the carousel has visual weight on each slot.
     * Order: last-watched first, then popular rail, then the first representative card from
     * each category. Live-TV tab keeps the single-item behaviour (no carousel) because live
     * channel logos don't carry the kind of hero-quality artwork posters do.
     */
    fun heroes(
        selectedType: ContentType,
        channels: List<Channel>,
        lastWatchedId: String?,
        popularMovies: List<Channel>,
        popularSeries: List<Channel>,
        continueWatching: List<Channel>,
        recentlyPlayed: List<Channel> = emptyList(),
    ): List<Channel> {
        if (channels.isEmpty() && recentlyPlayed.isEmpty()) return emptyList()
        if (selectedType == ContentType.TV) {
            return listOfNotNull(hero(selectedType, channels, lastWatchedId, recentlyPlayed))
        }
        val seen = HashSet<String>()
        val out = mutableListOf<Channel>()
        fun tryAdd(ch: Channel?) {
            if (ch == null) return
            if (out.size >= HERO_CAROUSEL_MAX) return
            if (!seen.add(ch.id)) return
            // Hero banner relies on a backdrop image — drop anything without one so the
            // carousel never rotates into a flat gradient slot mid-cycle.
            if (ch.logoUrl.isNullOrBlank()) return
            out.add(ch)
        }
        // 1. Last-watched (if it's in this tab's channel list).
        if (lastWatchedId != null) {
            tryAdd(channels.firstOrNull { it.id == lastWatchedId })
        }
        // 2. Most recently played item in this tab.
        tryAdd(recentlyPlayed.firstOrNull { it.type == selectedType })
        // 3. Most recently started item in this tab.
        continueWatching.firstOrNull { it.type == selectedType }?.let(::tryAdd)
        // 4. Top of the Popular Now rail for this tab.
        val popular = when (selectedType) {
            ContentType.MOVIE -> popularMovies
            ContentType.SERIES -> popularSeries
            else -> emptyList()
        }
        popular.take(3).forEach(::tryAdd)
        // 5. Representative first item from a diverse set of categories. `distinctBy`
        //    groupTitle keeps the carousel visually varied.
        channels.asSequence()
            .filter { !it.logoUrl.isNullOrBlank() }
            .distinctBy { it.groupTitle }
            .take(HERO_CAROUSEL_MAX)
            .forEach(::tryAdd)
        if (out.isEmpty()) hero(selectedType, channels, lastWatchedId, recentlyPlayed)?.let(::tryAdd)
        return out
    }

    const val HERO_CAROUSEL_MAX: Int = 5

    fun rails(
        selectedType: ContentType,
        channels: List<Channel>,
        categories: List<String>,
        favoriteChannels: List<Channel>,
        continueWatching: List<Channel>,
        popularSeries: List<Channel>,
        popularMovies: List<Channel>,
        recentlyPlayed: List<Channel> = emptyList(),
        watchlistIds: Set<String> = emptySet(),
        showRecentlyPlayed: Boolean = true,
    ): List<Rail> {
        // The favourites rail is built from the favourites table, not from the
        // (capped, filterable) home list — otherwise a starred channel outside that
        // window would silently never appear. It is prepared before the early return
        // below so it survives an empty or fully filtered catalogue.
        val favouriteRail = if (favoriteChannels.isNotEmpty()) {
            val title = if (selectedType == ContentType.TV) ChannelsUiState.FAVORITES else ChannelsUiState.MY_LIST
            Rail(title, favoriteChannels.take(ChannelsUiState.MAX_PER_RAIL))
        } else null
        // "Recently Played" comes from the database (watch_progress ⋈ channels), so it
        // also survives an empty or fully filtered catalogue — and it is the only rail
        // the live-TV tab gets, because live TV has no resume points.
        //
        // On the VOD tabs the unfinished titles are already covered by "Continue
        // Watching", so they are dropped here: the two rails then complement each other
        // (still running vs. finished) instead of showing the same titles twice.
        val inProgress = continueWatching.filter { it.type == selectedType }
            .mapTo(HashSet()) { it.id }
        val recentForRail = recentlyPlayed.filter { it.id !in inProgress }
        val recentlyPlayedRail = if (showRecentlyPlayed && recentForRail.isNotEmpty()) {
            Rail(
                title = ChannelsUiState.RECENTLY_PLAYED,
                channels = recentForRail.take(ChannelsUiState.MAX_PER_RAIL),
                isDirectPlay = true,
            )
        } else null
        if (channels.isEmpty()) return listOfNotNull(favouriteRail, recentlyPlayedRail)
        return buildList {
            if (selectedType != ContentType.TV) {
                val cw = continueWatching.filter { it.type == selectedType }
                if (cw.isNotEmpty()) {
                    add(
                        Rail(
                            title = ChannelsUiState.CONTINUE_WATCHING,
                            channels = cw.take(ChannelsUiState.MAX_PER_RAIL),
                            isDirectPlay = true,
                        ),
                    )
                }
            }
            recentlyPlayedRail?.let { add(it) }
            if (selectedType == ContentType.SERIES && popularSeries.isNotEmpty()) {
                add(Rail(ChannelsUiState.POPULAR_NOW, popularSeries.take(ChannelsUiState.MAX_PER_RAIL)))
            }
            if (selectedType == ContentType.MOVIE && popularMovies.isNotEmpty()) {
                add(Rail(ChannelsUiState.POPULAR_NOW, popularMovies.take(ChannelsUiState.MAX_PER_RAIL)))
            }
            // The favourites rail is built from the favourites table, not from the
            // (capped, filterable) home list — otherwise a starred channel outside that
            // window would silently never appear.
            favouriteRail?.let { add(it) }
            // "Watchlist" is separate from favourites: a save-for-later queue that keeps
            // the curated list short. Only meaningful for VOD — TV has favourites already.
            if (selectedType != ContentType.TV && watchlistIds.isNotEmpty()) {
                val saved = channels.filter { it.id in watchlistIds }
                if (saved.isNotEmpty()) {
                    add(Rail(ChannelsUiState.WATCHLIST, saved.take(ChannelsUiState.MAX_PER_RAIL)))
                }
            }
            val grouped = channels.groupBy { it.groupTitle ?: ChannelsUiState.UNCATEGORIZED }
            val categoryRails = buildList {
                categories.forEach { cat -> grouped[cat]?.let { add(cat to it) } }
                grouped[ChannelsUiState.UNCATEGORIZED]?.let { add(ChannelsUiState.UNCATEGORIZED to it) }
                grouped.forEach { (cat, chs) ->
                    if (cat != ChannelsUiState.UNCATEGORIZED && cat !in categories) add(cat to chs)
                }
            }
                // Language-named rails ("Hindi", "Tamil", …) bury the real genres on the
                // home screen — drop them here; the channels stay reachable via Categories.
                .filterNot { (title, _) -> LanguageGroups.isLanguageTitle(title) }
                .map { (title, chs) -> Rail(title, chs.take(ChannelsUiState.MAX_PER_RAIL)) }
            addAll(categoryRails.take(ChannelsUiState.MAX_RAILS - size))
        }.distinctBy { it.title }
    }

    fun filterByLanguageAndGenre(
        channels: List<Channel>,
        selectedLanguage: String?,
        selectedGenre: String?,
    ): List<Channel> {
        if (selectedLanguage == null && selectedGenre == null) return channels
        return channels.filter { ch ->
            val langMatch = selectedLanguage == null || ch.languages.contains(selectedLanguage)
            val genreMatch = selectedGenre == null || ch.genres.contains(selectedGenre)
            langMatch && genreMatch
        }
    }
}

data class RailFocusMemory(
    val railKey: String,
    val itemId: String,
    val itemIndex: Int,
    val listIndex: Int,
    val listOffset: Int,
)

@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
class ChannelsViewModel : ViewModel() {

    private val app = IptvApp.get()
    private val dao = app.database.channelDao()
    private val profileDao = app.database.profileDao()

    private val _state = MutableStateFlow(ChannelsUiState())
    val state: StateFlow<ChannelsUiState> = _state.asStateFlow()

    // Hover-focused channel for the hero-backdrop swap (Phase 2). Set when a rail card
    // gains focus, cleared on focus-loss. Kept separate from `_state` so rapid focus
    // changes during a scroll don't churn the main UI state.
    private val _hoverChannel = MutableStateFlow<Channel?>(null)
    val hoverChannel: StateFlow<Channel?> = _hoverChannel.asStateFlow()

    /** URLs confirmed dead; add-on rows using one are hidden from lists and search. */
    @Volatile private var deadStreamUrls: Set<String> = emptySet()

    /**
     * Debounced hover for the hero backdrop swap: fast D-pad scrolling passes over many
     * cards, and only the one the user settles on should repaint the hero.
     */
    val settledHoverChannel: StateFlow<Channel?> = _hoverChannel
        .debounce(HOVER_SETTLE_MS)
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    // Last focused rail card per tab, so returning from a detail screen (which disposes the
    // ChannelsScreen composition) lands the user where they left off. Plain map: it's only
    // read once when the rails view is recreated, so it doesn't need to be observable.
    private val focusMemories = mutableMapOf<ContentType, RailFocusMemory>()

    fun focusMemoryFor(type: ContentType): RailFocusMemory? = focusMemories[type]

    private class SearchIndex(
        val ids: Array<String>,
        val names: Array<String>,
        val types: Array<String>,
        val groups: Array<String>,
    )

    private val searchIndexFlow: StateFlow<SearchIndex?> = dao.observeChannelCount()
        .distinctUntilChanged()
        .debounce(500)
        .map {
            val rows = dao.searchIndexRows()
            SearchIndex(
                ids = Array(rows.size) { i -> rows[i].id },
                names = Array(rows.size) { i -> normalizeForSearch(rows[i].name) },
                types = Array(rows.size) { i -> rows[i].type },
                groups = Array(rows.size) { i -> normalizeForSearch(rows[i].groupTitle.orEmpty()) },
            )
        }
        .flowOn(Dispatchers.IO)
        .stateIn(viewModelScope, SharingStarted.Lazily, null)

    private suspend fun runSearch(index: SearchIndex, query: String): List<Channel> {
        val needle = normalizeForSearch(query)
        if (needle.isEmpty()) return emptyList()
        val hits = ArrayList<String>()
        for (i in index.ids.indices) {
            if (!index.names[i].contains(needle) && !index.groups[i].contains(needle)) continue
            hits += index.ids[i]
            if (hits.size >= SEARCH_LIMIT_PER_TYPE) break
        }
        if (hits.isEmpty()) return emptyList()
        val byId = hits.chunked(500)
            .flatMap { dao.getChannelsByIds(it) }
            .associateBy { it.id }
        return AdultContent.filterChannels(hits.mapNotNull { byId[it]?.toDomain() }, app.kidsMode.value) { it.groupTitle }
            .filterNot { it.id.startsWith("addon:") && it.streamUrl in deadStreamUrls }
    }

    fun rememberFocus(type: ContentType, memory: RailFocusMemory?) {
        if (memory == null) focusMemories.remove(type) else focusMemories[type] = memory
    }

    fun onHoverChannel(channel: Channel?) {
        _hoverChannel.value = channel
    }

    // Dedicated flows so Room queries only re-subscribe when selection / query actually change.
    private val selectedTypeFlow = MutableStateFlow(ContentType.TV)
    private val searchQueryFlow = MutableStateFlow("")
    private val activeProfileIdFlow = app.activeProfileId

    // Keep one hot StateFlow per content type so tab switches are instant after the first
    // load. `flatMapLatest` on selectedType would otherwise cancel the previous query and
    // force Room to re-read 20–40k rows each time the user flips tabs. Eager `stateIn` keeps
    // all three warm; memory cost is bounded by `limitFor` plus the country filter.
    private val channelsByType: Map<ContentType, StateFlow<List<Channel>>> =
        ContentType.values().associateWith { type ->
            combine(
                dao.observeChannelsByType(type.name, limitFor(type)),
                app.kidsMode,
                dao.observeDeadAddonUrls(),
            ) { rows, kids, dead ->
                deadStreamUrls = dead.toHashSet()
                AdultContent.filterChannels(rows.map { it.toDomain() }, kids) { it.groupTitle }
                    .filterNot { it.id.startsWith("addon:") && it.streamUrl in deadStreamUrls }
                    .distinctBy { it.id }
            }
                .flowOn(Dispatchers.Default)
                .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
        }

    private val categoriesByType: Map<ContentType, StateFlow<List<String>>> =
        ContentType.values().associateWith { type ->
            combine(dao.observeCategoriesByType(type.name), app.kidsMode) { rows, kids ->
                rows.map { it.name }.distinct().filterNot { kids && AdultContent.isAdultCategory(it) }
            }
                .flowOn(Dispatchers.Default)
                .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
        }

    /**
     * The user's favourites for each content type, straight from the `favorites` table.
     *
     * Kept per type so switching tabs swaps the favourites rail instantly, and so the
     * rail never depends on the capped home-screen channel list.
     */
    private val favoriteChannelsByType: Map<ContentType, StateFlow<List<Channel>>> =
        ContentType.values().associateWith { type ->
            activeProfileIdFlow
                .flatMapLatest { profileId -> dao.observeFavoriteChannels(profileId, type.name) }
                .map { rows -> rows.map { it.toDomain() } }
                .flowOn(Dispatchers.Default)
                .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
        }

    init {
        app.settings.trailersAutoplay
            .onEach { on -> _state.update { it.copy(trailersAutoplay = on) } }
            .launchIn(viewModelScope)

        // Emit the cached slice for the selected tab. Because each `channelsByType` entry is
        // a warm StateFlow, switching tabs re-emits the already-computed list synchronously —
        // the expensive Room query + entity mapping only runs once per type, in the background.
        selectedTypeFlow
            .flatMapLatest { type -> channelsByType.getValue(type) }
            .onEach { channels ->
                _state.update { it.copy(loading = false, channels = channels) }
            }
            .launchIn(viewModelScope)

        selectedTypeFlow
            .flatMapLatest { type -> categoriesByType.getValue(type) }
            .onEach { cats -> _state.update { it.copy(categories = cats) } }
            .launchIn(viewModelScope)

        // Compute available languages and genres from channels for TV tab filter chips
        selectedTypeFlow
            .flatMapLatest { type -> channelsByType.getValue(type) }
            .map { channels ->
                val langs = channels.flatMap { it.languages }.distinct().sorted()
                val genres = channels.flatMap { it.genres }.distinct().sorted()
                langs to genres
            }
            .flowOn(Dispatchers.Default)
            .onEach { (langs, genres) ->
                _state.update { it.copy(availableLanguages = langs, availableGenres = genres) }
            }
            .launchIn(viewModelScope)

        // "New in Catalogue": observe channels added in the last 14 days. Window is
        // computed once at subscription — fine since the rail is informative, not strict.
        val cutoff = System.currentTimeMillis() - RECENTLY_ADDED_WINDOW_MS
        selectedTypeFlow
            .flatMapLatest { type -> dao.observeRecentlyAdded(type = type.name, cutoff = cutoff, limit = 30) }
            .map { rows -> AdultContent.filterChannels(rows.map { it.toDomain() }, app.kidsMode.value) { it.groupTitle } }
            .flowOn(Dispatchers.Default)
            .onEach { items ->
                _state.update {
                    it.copy(
                        recentlyAdded = items,
                        newlyAddedIds = items.mapTo(HashSet()) { ch -> ch.id },
                    )
                }
            }
            .launchIn(viewModelScope)

        // Global search over every type, accent-insensitive. The index is built lazily on the
        // first non-blank query and rebuilt when the catalogue size changes.
        searchQueryFlow.debounce(200)
            .map { it.trim() }
            .distinctUntilChanged()
            .flatMapLatest { q ->
                if (q.isBlank()) flowOf(emptyList())
                else searchIndexFlow.filterNotNull().map { index -> runSearch(index, q) }
            }
            .flowOn(Dispatchers.Default)
            .onEach { results -> _state.update { it.copy(searchResults = results) } }
            .launchIn(viewModelScope)

        // Favourites / last-watched / recent searches are per-profile: re-subscribe whenever
        // the active profile id changes so switching profiles swaps these lists atomically.
        activeProfileIdFlow
            .flatMapLatest { dao.observeFavoriteIds(it) }
            // Ordered, not a Set: the user's chosen order is part of the value, and a Set
            // would make `MutableStateFlow.update` swallow a reorder as "no change".
            .onEach { ids -> _state.update { it.copy(favoriteIds = ids) } }
            .launchIn(viewModelScope)

        // The favourite channels of the current tab, in the user's order. This is what
        // the favourites rail renders.
        selectedTypeFlow
            .flatMapLatest { type -> favoriteChannelsByType.getValue(type) }
            .onEach { channels -> _state.update { it.copy(favoriteChannels = channels) } }
            .launchIn(viewModelScope)

        // Watchlist ("save for later") is per-profile, same pattern as favourites.
        activeProfileIdFlow
            .flatMapLatest { dao.observeWatchlistIds(it) }
            .map { it.toSet() }
            .onEach { ids -> _state.update { it.copy(watchlistIds = ids) } }
            .launchIn(viewModelScope)

        activeProfileIdFlow
            .flatMapLatest { app.settings.lastWatchedChannelId(it) }
            .onEach { id -> _state.update { it.copy(lastWatchedId = id) } }
            .launchIn(viewModelScope)

        activeProfileIdFlow
            .flatMapLatest { app.settings.recentSearches(it) }
            .onEach { list -> _state.update { it.copy(recentSearches = list) } }
            .launchIn(viewModelScope)

        // Active-profile name for the TopBar chip. Looks up the name by id so the chip
        // always reflects the current row in the profiles table, even after a rename.
        combine(activeProfileIdFlow, profileDao.observeProfiles()) { id, profiles ->
            profiles.firstOrNull { it.id == id }
        }
            .onEach { p ->
                _state.update {
                    it.copy(
                        activeProfileName = p?.name,
                        activeProfileColorArgb = p?.colorArgb,
                        activeProfileEmoji = p?.avatarEmoji,
                    )
                }
            }
            .launchIn(viewModelScope)

        app.settings.lastRefreshSuccessAt
            .onEach { ts -> _state.update { it.copy(lastRefreshAtMs = ts) } }
            .launchIn(viewModelScope)

        // Refresh status is owned by the shared use case, so a refresh started from the
        // settings screen or the nightly worker shows up here too.
        app.refreshUseCase.refreshing
            .onEach { r -> _state.update { it.copy(refreshing = r) } }
            .launchIn(viewModelScope)
        app.refreshUseCase.lastError
            .onEach { e -> _state.update { it.copy(error = e) } }
            .launchIn(viewModelScope)
        app.refreshUseCase.progress
            .onEach { p -> _state.update { it.copy(importProgress = p) } }
            .launchIn(viewModelScope)

        // EPG "now playing" per channel. We tick the clock every minute so the list stays
        // current without needing to refetch XMLTV — the table is static, only the
        // `now` cutoff moves.
        val nowTicker = flow {
            while (true) {
                emit(System.currentTimeMillis())
                delay(EPG_TICK_MS)
            }
        }
        nowTicker
            .flatMapLatest { now ->
                dao.observeNowPlaying(now).map { programmes ->
                    val titles = programmes.associate { it.channelKey to it.title }
                    val fractions = programmes.associate { p ->
                        val span = (p.stopMs - p.startMs).coerceAtLeast(1L)
                        p.channelKey to ((now - p.startMs).toFloat() / span).coerceIn(0f, 1f)
                    }
                    titles to fractions
                }
            }
            .flowOn(Dispatchers.Default)
            .onEach { (titles, fractions) ->
                _state.update {
                    it.copy(nowPlayingByEpgId = titles, epgProgressByEpgId = fractions)
                }
            }
            .launchIn(viewModelScope)

        dao.observeChannelCount()
            .onEach { count ->
                _state.update {
                    it.copy(hasAnyChannels = count > 0, totalChannelCount = count)
                }
            }
            .launchIn(viewModelScope)

        // Continue-watching list, merged across movies + series episodes. The Movies and
        // Series tabs each filter this list to their own type before rendering, so both
        // tabs get a "Continue Watching" rail populated from the same source of truth.
        activeProfileIdFlow.flatMapLatest { profileId ->
            combine(
                dao.observeContinueWatching(
                    profileId = profileId,
                    type = ContentType.MOVIE.name,
                    finishThresholdMs = CONTINUE_FINISH_THRESHOLD_MS,
                    limit = CONTINUE_LIMIT,
                ),
                dao.observeContinueWatchingEpisodes(
                    profileId = profileId,
                    finishThresholdMs = CONTINUE_FINISH_THRESHOLD_MS,
                    limit = CONTINUE_LIMIT,
                ),
            ) { movieRows, episodeRows -> movieRows to episodeRows }
        }.map { (movieRows, episodeRows) ->
            val progress = mutableMapOf<String, Float>()
            val items = buildList<Pair<Channel, Long>> {
                movieRows.forEach { row ->
                    val ch = row.channel.toDomain()
                    progress[ch.id] = fraction(row.positionMs, row.durationMs)
                    add(ch to row.progressUpdatedAt)
                }
                episodeRows.forEach { row ->
                    val ch = row.episode.toContinueWatchingChannel()
                    progress[ch.id] = fraction(row.positionMs, row.durationMs)
                    add(ch to row.progressUpdatedAt)
                }
            }
            items.sortedByDescending { it.second }
                .map { it.first }
                .take(CONTINUE_LIMIT) to progress.toMap()
        }
            .flowOn(Dispatchers.Default)
            .onEach { (list, progress) ->
                _state.update { it.copy(continueWatching = list, progressById = progress) }
            }
            .launchIn(viewModelScope)

        // "Recently Played" — the channels the user actually watched, newest first.
        // Unlike continue-watching this is not limited to unfinished VOD: live TV has no
        // resume point, but the channels the user just watched still belong on the home
        // screen. The query joins `watch_progress` with `channels`, so entries outside
        // the capped home list are included too.
        app.settings.recentlyPlayedEnabled
            .onEach { enabled -> _state.update { it.copy(recentlyPlayedEnabled = enabled) } }
            .launchIn(viewModelScope)
        combine(activeProfileIdFlow, selectedTypeFlow) { profileId, type -> profileId to type }
            .flatMapLatest { (profileId, type) ->
                dao.observeRecentlyPlayed(profileId, type.name, RECENT_LIMIT)
            }
            .map { rows -> rows.map { it.toDomain() } }
            .flowOn(Dispatchers.Default)
            .onEach { list -> _state.update { it.copy(recentlyPlayed = list) } }
            .launchIn(viewModelScope)

        // "Popular Now" rails (Movies + Series). Two layers of caching:
        //  1. The matched-IDs cache (24h) lets the rail render at cold start as soon as the
        //     catalogue Flow emits — no waiting on TMDB or 32k-row title normalisation.
        //  2. If the cache is stale/missing, we fetch TMDB and re-run matching in the
        //     background, then overwrite the cache and re-emit. Fresh users still get the
        //     rail on first launch, just after the usual one-time match.
        setupPopularRail(
            type = ContentType.MOVIE,
            cacheKey = TmdbPopularRepository.KEY_MATCHED_POPULAR_MOVIES,
            fetchTmdb = { app.tmdbPopular.getPopularMovies() },
            match = { tmdb, chans -> MovieMatcher.match(tmdb, chans) },
            emit = { list -> _state.update { it.copy(popularMovies = list) } },
        )
        setupPopularRail(
            type = ContentType.SERIES,
            cacheKey = TmdbPopularRepository.KEY_MATCHED_POPULAR_SERIES,
            fetchTmdb = { app.tmdbPopular.getPopularTv() },
            match = { tmdb, chans -> SeriesMatcher.match(tmdb, chans) },
            emit = { list -> _state.update { it.copy(popularSeries = list) } },
        )

        // Derived view fields (rails, hero, favoriteChannels, playableChannels). Computed
        // off-main once per input change, NOT per recompose. Crucially, the EPG ticker
        // (which writes nowPlayingByEpgId) is not in the input set, so rails don't get
        // rebuilt every minute just because "Now on" labels updated.
        _state
            .map { s ->
                DerivationInputs(
                    selectedType = s.selectedType,
                    channels = s.channels,
                    categories = s.categories,
                    favoriteChannels = s.favoriteChannels,
                    continueWatching = s.continueWatching,
                    popularSeries = s.popularSeries,
                    popularMovies = s.popularMovies,
                    recentlyPlayed = s.recentlyPlayed,
                    recentlyPlayedEnabled = s.recentlyPlayedEnabled,
                    lastWatchedId = s.lastWatchedId,
                    selectedLanguage = s.selectedLanguage,
                    selectedGenre = s.selectedGenre,
                    watchlistIds = s.watchlistIds,
                )
            }
            .distinctUntilChanged()
            .map { inputs ->
                val filtered = ChannelsDerivations.filterByLanguageAndGenre(
                    inputs.channels,
                    inputs.selectedLanguage,
                    inputs.selectedGenre,
                )
                DerivedFields(
                    playable = ChannelsDerivations.playable(inputs.channels),
                    hero = ChannelsDerivations.hero(
                        inputs.selectedType,
                        inputs.channels,
                        inputs.lastWatchedId,
                        inputs.recentlyPlayed,
                    ),
                    heroes = ChannelsDerivations.heroes(
                        inputs.selectedType,
                        inputs.channels,
                        inputs.lastWatchedId,
                        inputs.popularMovies,
                        inputs.popularSeries,
                        inputs.continueWatching,
                        inputs.recentlyPlayed,
                    ),
                    rails = ChannelsDerivations.rails(
                        inputs.selectedType,
                        filtered,
                        inputs.categories,
                        inputs.favoriteChannels,
                        inputs.continueWatching,
                        inputs.popularSeries,
                        inputs.popularMovies,
                        inputs.recentlyPlayed,
                        inputs.watchlistIds,
                        showRecentlyPlayed = inputs.recentlyPlayedEnabled,
                    ),
                    filteredChannels = filtered,
                )
            }
            .flowOn(Dispatchers.Default)
            .onEach { d ->
                _state.update {
                    it.copy(
                        playableChannels = d.playable,
                        hero = d.hero,
                        heroes = d.heroes,
                        rails = d.rails,
                        // NOTE: `channels` deliberately keeps the *unfiltered* list. It
                        // used to be overwritten with the filtered one, which made the
                        // filter impossible to undo and fed the derivation its own
                        // output. The filtered view lives in `filteredChannels`.
                        filteredChannels = d.filteredChannels,
                    )
                }
                // Warm TMDB cache for the hero rail so the trailer-key is ready when the
                // hero carousel rotates to a MOVIE item (no per-rotation network stall).
                app.tmdbHeroPreloader.warm(d.heroes)
            }
            .launchIn(viewModelScope)

        // Only refresh when the cached catalogue is stale. Running the 30-60s Xtream pull
        // on every cold start makes the Formuler feel sluggish. When we DO refresh, it
        // runs in the background — the user browses cached data immediately while the
        // source-status pill shows "Refresh…".
        viewModelScope.launch {
            val last = app.settings.lastRefreshSuccessAt.first()
            val ageMs = System.currentTimeMillis() - last
            val outdated = last != 0L &&
                app.settings.catalogueVersion.first() < PlaylistRefreshUseCase.CATALOGUE_VERSION
            val epgAge = System.currentTimeMillis() - app.settings.lastEpgRefreshAt.first()
            when {
                outdated -> app.appScope.launch { app.refreshUseCase(force = true) }
                last == 0L || ageMs > FRESH_THRESHOLD_MS -> refresh()
                epgAge > PlaylistRefreshUseCase.EPG_MAX_AGE_MS -> app.appScope.launch { app.refreshUseCase.refreshEpg() }
            }
        }
    }

    fun selectType(type: ContentType) {
        if (selectedTypeFlow.value == type) return
        selectedTypeFlow.value = type
        searchQueryFlow.value = ""
        _state.update {
            it.copy(
                selectedType = type,
                // Leaving manage mode when switching away from TV is less confusing.
                managingFavorites = if (type == ContentType.TV) it.managingFavorites else false,
                searchQuery = "",
                searchResults = emptyList(),
                // Clear TV-specific filters when switching away from TV
                selectedLanguage = if (type == ContentType.TV) it.selectedLanguage else null,
                selectedGenre = if (type == ContentType.TV) it.selectedGenre else null,
            )
        }
    }

    fun setSearchQuery(query: String) {
        searchQueryFlow.value = query
        _state.update { it.copy(searchQuery = query) }
    }

    /** Promote the current query to "recents". Called when the user picks a result. */
    fun rememberCurrentSearch() {
        val q = _state.value.searchQuery.trim()
        if (q.isBlank()) return
        viewModelScope.launch {
            app.settings.pushRecentSearch(activeProfileIdFlow.value, q)
        }
    }

    fun clearRecentSearches() {
        viewModelScope.launch {
            app.settings.clearRecentSearches(activeProfileIdFlow.value)
        }
    }

    fun setManagingFavorites(enabled: Boolean) {
        if (_state.value.managingFavorites == enabled) return
        _state.update { it.copy(managingFavorites = enabled) }
    }

    fun removeFromContinueWatching(channelId: String) {
        val profileId = activeProfileIdFlow.value
        viewModelScope.launch { dao.clearProgress(profileId, channelId) }
    }

    fun markWatched(channelId: String) {
        val profileId = activeProfileIdFlow.value
        viewModelScope.launch {
            val existing = dao.getProgress(profileId, channelId)
            val duration = existing?.durationMs?.takeIf { it > 0 } ?: 1L
            dao.saveProgress(
                com.indian.iptv.data.db.WatchProgressEntity(
                    profileId = profileId,
                    channelId = channelId,
                    positionMs = duration,
                    durationMs = duration,
                    updatedAt = System.currentTimeMillis(),
                ),
            )
        }
    }

    fun moveFavorite(channelId: String, delta: Int) {
        val profileId = activeProfileIdFlow.value
        viewModelScope.launch { dao.moveFavorite(profileId, channelId, delta) }
    }

    fun toggleFavorite(channelId: String) {
        val isFav = channelId in _state.value.favoriteIds
        val profileId = activeProfileIdFlow.value
        viewModelScope.launch {
            if (isFav) dao.removeFavorite(profileId, channelId)
            else dao.addFavorite(profileId, channelId)
        }
    }

    /** Save/remove a VOD item in the per-profile "Watchlist" (separate from favourites). */
    fun toggleWatchlist(channelId: String) {
        val isSaved = channelId in _state.value.watchlistIds
        val profileId = activeProfileIdFlow.value
        viewModelScope.launch {
            if (isSaved) dao.removeWatchlist(profileId, channelId)
            else dao.addWatchlist(profileId, channelId)
        }
    }

    fun setSelectedLanguage(language: String?) {
        if (_state.value.selectedLanguage == language) return
        _state.update { it.copy(selectedLanguage = language) }
    }

    fun setSelectedGenre(genre: String?) {
        if (_state.value.selectedGenre == genre) return
        _state.update { it.copy(selectedGenre = genre) }
    }

    fun clearFilters() {
        _state.update { it.copy(selectedLanguage = null, selectedGenre = null) }
    }

    fun refresh() {
        if (_state.value.refreshing) return
        // App scope: the refresh (and its EPG write) must survive leaving this screen.
        app.appScope.launch { app.refreshUseCase() }
    }

    /**
     * Sets up a cache-first "Popular Now" rail. The matched channel IDs are the source of
     * truth: seeded from the 24h cache on launch (so the rail appears the instant Room
     * emits channels), then refreshed in the background when stale. Each refresh overwrites
     * the IDs Flow, which fans out through the hydration combine below and re-emits the
     * latest order/contents.
     */
    private fun <T> setupPopularRail(
        type: ContentType,
        cacheKey: String,
        fetchTmdb: suspend () -> List<T>,
        match: (List<T>, List<Channel>) -> List<Channel>,
        emit: (List<Channel>) -> Unit,
    ) {
        val idsFlow = MutableStateFlow<List<String>>(emptyList())

        // Hydrate cached/fresh IDs against the currently-loaded catalogue. Missing IDs are
        // silently dropped (e.g. after a source change renamed or removed the entry).
        combine(idsFlow, channelsByType.getValue(type)) { ids, channels ->
            if (ids.isEmpty() || channels.isEmpty()) emptyList()
            else {
                val byId = channels.associateBy { it.id }
                ids.mapNotNull { byId[it] }
            }
        }
            .distinctUntilChanged()
            .flowOn(Dispatchers.Default)
            .onEach(emit)
            .launchIn(viewModelScope)

        viewModelScope.launch {
            val cached = runCatching { app.tmdbPopular.readMatchedIds(cacheKey) }.getOrNull()
            if (cached != null && cached.ids.isNotEmpty()) {
                // Paint the rail from yesterday's result immediately — even if stale, a
                // stale rail beats a blank one while we decide whether to refresh.
                idsFlow.value = cached.ids
            }
            if (cached != null && app.tmdbPopular.isFresh(cached)) return@launch

            // Stale or missing: wait for the catalogue to populate, then do the real work.
            val channels = channelsByType.getValue(type).first { it.isNotEmpty() }
            val tmdb = runCatching { fetchTmdb() }.getOrElse { return@launch }
            if (tmdb.isEmpty()) return@launch
            val matched = withContext(Dispatchers.Default) { match(tmdb, channels) }
            val newIds = matched.map { it.id }
            runCatching { app.tmdbPopular.writeMatchedIds(cacheKey, newIds) }
            idsFlow.value = newIds
        }
    }

    private fun limitFor(type: ContentType): Int = when (type) {
        // Home rails show at most MAX_RAILS * MAX_PER_RAIL items. Keep the query bounded;
        // Categories and search use uncapped queries, so no channel becomes unreachable.
        ContentType.TV -> 15_000
        ContentType.MOVIE, ContentType.SERIES -> 8_000
    }

    private companion object {
        const val SEARCH_LIMIT_PER_TYPE = 5_000
        const val HOVER_SETTLE_MS = 350L
        const val CONTINUE_LIMIT = 20
        const val CONTINUE_FINISH_THRESHOLD_MS = 30_000L
        // "Recently Played" keeps a longer tail than continue-watching: the user may
        // want to jump back to a channel they watched earlier today.
        const val RECENT_LIMIT = 30
        // One EPG tick per minute keeps the "Now on" labels live without hammering Room.
        const val EPG_TICK_MS = 60_000L
        // Catalogue cache older than this triggers an automatic refresh; newer is reused.
        const val FRESH_THRESHOLD_MS: Long = 6L * 3_600_000L
        // Window for "New in Catalogue" rail — items added within the last 14 days.
        const val RECENTLY_ADDED_WINDOW_MS: Long = 14L * 24 * 3_600_000L
    }
}

private fun WatchedEpisodeEntity.toContinueWatchingChannel(): Channel = Channel(
    id = episodeId,
    name = "$seriesName \u2014 S${seasonNumber}E${episodeNumber}: $episodeTitle",
    logoUrl = coverUrl,
    groupTitle = seriesName,
    streamUrl = streamUrl,
    epgChannelId = null,
    type = ContentType.SERIES,
)

private fun fraction(position: Long, duration: Long): Float =
    if (duration <= 0L) 0f else (position.toFloat() / duration).coerceIn(0f, 1f)

private data class DerivationInputs(
    val selectedType: ContentType,
    val channels: List<Channel>,
    val categories: List<String>,
    val favoriteChannels: List<Channel>,
    val continueWatching: List<Channel>,
    val popularSeries: List<Channel>,
    val popularMovies: List<Channel>,
    val recentlyPlayed: List<Channel>,
    val recentlyPlayedEnabled: Boolean,
    val lastWatchedId: String?,
    val selectedLanguage: String?,
    val selectedGenre: String?,
    val watchlistIds: Set<String>,
)

private data class DerivedFields(
    val playable: List<Channel>,
    val hero: Channel?,
    val heroes: List<Channel>,
    val rails: List<Rail>,
    val filteredChannels: List<Channel>,
)

internal fun normalizeForSearch(text: String): String =
    java.text.Normalizer.normalize(text, java.text.Normalizer.Form.NFD)
        .replace(COMBINING_MARKS, "")
        .lowercase()
        .trim()

private val COMBINING_MARKS = Regex("\\p{M}+")

