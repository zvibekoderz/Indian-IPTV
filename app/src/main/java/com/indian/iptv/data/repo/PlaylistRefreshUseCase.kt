package com.indian.iptv.data.repo

import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import com.indian.iptv.data.db.CategoryEntity
import com.indian.iptv.data.db.ChannelDao
import com.indian.iptv.data.db.ProgrammeEntity
import com.indian.iptv.data.db.toDomain
import com.indian.iptv.data.db.toEntity
import com.indian.iptv.data.remote.HttpClient
import com.indian.iptv.data.addon.AddonStreamResolver
import com.indian.iptv.data.settings.SettingsStore
import com.indian.iptv.data.settings.SourceConfig
import com.indian.iptv.data.xtream.CategoryFilter

/**
 * Single entry point for catalogue refreshes (home screen, settings, nightly worker).
 * Serialised with a mutex so two screens can't run two 2-minute bulk inserts at once;
 * [refreshing] and [lastError] are shared so every screen shows the same status.
 */
class PlaylistRefreshUseCase(
    private val settings: SettingsStore,
    private val dao: ChannelDao,
    private val addonResolver: AddonStreamResolver,
    private val onCatalogueChanged: () -> Unit = {},
) {

    private val mutex = Mutex()
    private val epgMutex = Mutex()

    private val _refreshing = MutableStateFlow(false)
    /** True while the catalogue (not the EPG) is being fetched and written. */
    val refreshing: StateFlow<Boolean> = _refreshing.asStateFlow()

    private val _lastError = MutableStateFlow<String?>(null)
    val lastError: StateFlow<String?> = _lastError.asStateFlow()

    private val _progress = MutableStateFlow<ImportProgress?>(null)
    /** Stage + count of the running refresh; null when idle. */
    val progress: StateFlow<ImportProgress?> = _progress.asStateFlow()

    /**
     * @param onCatalogueReady invoked as soon as channels + categories are persisted, BEFORE
     *   the EPG write runs, so the UI can drop its spinner while the EPG persists.
     */
    suspend operator fun invoke(
        force: Boolean = false,
        onCatalogueReady: () -> Unit = {},
    ): Result<Unit> {
        if (!mutex.tryLock()) {
            // Another refresh is already running: wait for it instead of starting a second one.
            mutex.withLock { }
            onCatalogueReady()
            return _lastError.value?.let { Result.failure(IllegalStateException(it)) } ?: Result.success(Unit)
        }
        try {
            _refreshing.value = true
            _lastError.value = null
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    refresh(force) {
                        _refreshing.value = false
                        onCatalogueReady()
                    }
                }
            }
            result.exceptionOrNull()?.let { err ->
                Log.w(TAG, "Refresh failed", err)
                _lastError.value = err.message?.takeIf { it.isNotBlank() } ?: err.javaClass.simpleName
            }
            return result
        } finally {
            _refreshing.value = false
            _progress.value = null
            mutex.unlock()
        }
    }

    /**
     * Refreshes only the EPG (no channels, films or series). Skipped when a full refresh is
     * running, since that one writes the EPG too.
     */
    suspend fun refreshEpg(): Result<Unit> {
        if (mutex.isLocked || !epgMutex.tryLock()) return Result.success(Unit)
        return try {
            withContext(Dispatchers.IO) {
                runCatching {
                    val repos = repositories()
                    if (repos.isEmpty()) error("No source configured.")
                    writeEpg(repos)
                }.onFailure { Log.w(TAG, "EPG refresh failed", it) }
            }
        } finally {
            epgMutex.unlock()
        }
    }

    /**
     * Fills Now/Next from every configured source.
     *
     * The main source comes first, so its programmes win over a duplicate from an
     * extra source (JioTV-Go's own guide, for example). A source without a guide
     * simply contributes nothing.
     */
    private suspend fun writeEpg(repos: List<PlaylistRepository>) {
        val keys = dao.liveEpgKeys().toHashSet()
        if (keys.isEmpty()) return
        val merged = LinkedHashMap<Pair<String, Long>, ProgrammeEntity>()
        for (repo in repos) {
            val programmes = runCatching { repo.fetchProgrammes(keys) }
                .onFailure { Log.w(TAG, "EPG source failed: ${it.message}") }
                .getOrNull() ?: continue
            for (programme in programmes) {
                val key = programme.channelKey to programme.startMs
                if (!merged.containsKey(key)) merged[key] = programme
            }
        }
        if (merged.isEmpty()) return
        dao.replaceProgrammes(merged.values.toList())
        settings.markEpgRefresh()
        Log.i(TAG, "EPG refreshed: ${merged.size} programmes")
    }

    private suspend fun primaryRepository(): PlaylistRepository? =
        when (val config = settings.sourceConfig.first()) {
            null -> null
            is SourceConfig.M3u -> M3uPlaylistRepository(config.urls, HttpClient.okHttp)
            is SourceConfig.Xtream -> XtreamPlaylistRepository(
                config.host,
                config.username,
                config.password,
                CategoryFilter.parse(settings.categoryFilter.first()),
            )
        }

    /** Main source first (its validators/EPG are authoritative), add-ons appended. */
    private suspend fun repositories(): List<PlaylistRepository> {
        val repos = ArrayList<PlaylistRepository>()
        primaryRepository()?.let(repos::add)
        val addonUrls = settings.addonUrls.first()
        if (settings.addonsEnabled.first() && addonUrls.isNotEmpty()) {
            repos += AddonPlaylistRepository(addonUrls, dao, settings, addonResolver)
        }
        // JioTV-Go is another independent source: its channels are merged into the
        // same catalogue instead of replacing anything.
        val jioUrl = settings.jioTvGoUrl.first()
        if (settings.jioTvGoEnabled.first()) {
            val base = com.indian.iptv.data.jiotv.JioTvGo.normalize(jioUrl)
            if (base != null) {
                repos += JioTvGoPlaylistRepository(base, settings.jioTvGoQuality.first())
            }
        }
        return repos
    }

    /**
     * Merges [snapshots] and writes them to the database.
     *
     * Rows belonging to an enabled extra source that this pass did not produce are
     * kept, so a source that is slow or offline never wipes channels it imported
     * earlier — and the early write of the main source cannot empty the add-ons.
     */
    private suspend fun persistChannels(
        snapshots: List<PlaylistSnapshot>,
        repos: List<PlaylistRepository>,
    ) {
        val t0 = SystemClock.elapsedRealtime()
        val domainChannels = snapshots.flatMap { it.channels }.toMutableList()
        if (repos.size > 1) {
            val preserveAddons = repos.any { it is AddonPlaylistRepository }
            val preserveJio = repos.any { it is JioTvGoPlaylistRepository }
            val existing = runCatching {
                buildList {
                    if (preserveAddons) addAll(dao.addonChannels().map { it.toDomain() })
                    if (preserveJio) addAll(dao.jioTvGoChannels().map { it.toDomain() })
                }
            }.getOrDefault(emptyList())
            val produced = domainChannels.mapTo(HashSet()) { it.id }
            domainChannels += existing.filterNot { it.id in produced }
        }
        val channels = domainChannels.mapIndexed { i, c -> c.toEntity(i) }
        val categories = domainChannels
            .mapNotNull { c -> c.groupTitle?.let { it to c.type.name } }
            .distinct()
            .mapIndexed { i, (name, type) ->
                CategoryEntity(id = name, name = name, sortIndex = i, type = type)
            }
        val t1 = SystemClock.elapsedRealtime()
        Log.i(TAG, "Built ${channels.size} entities + ${categories.size} categories in ${t1 - t0}ms")

        _progress.value = ImportProgress(ImportProgress.Stage.Saving, channels.size)
        dao.replaceAll(channels, categories)
        val t2 = SystemClock.elapsedRealtime()
        Log.i(TAG, "replaceAll persisted ${channels.size} rows in ${t2 - t1}ms")
    }

    private suspend fun refresh(force: Boolean, onCatalogueReady: () -> Unit) {
        val repos = repositories()
        if (repos.isEmpty()) error("No source configured.")
        val primary = repos.first()

        // When merging multiple sources, the primary snapshot must always be a full
        // list. A 304 "not modified" response would otherwise contribute zero channels
        // while add-ons contribute thousands — replaceAll() would then wipe the M3U/Xtream
        // catalogue. The default M3U is small, so re-fetching it is cheap.
        val fetchPrimaryFresh = force || repos.size > 1
        val etag = if (fetchPrimaryFresh) null else settings.playlistEtag.first()
        val lastMod = if (fetchPrimaryFresh) null else settings.playlistLastModified.first()

        // The main source is fetched and persisted FIRST, on its own. Add-on catalogues
        // can take many minutes (a busy Bridge answers some of them only after several
        // retries), and writing everything in one go at the end meant a newly added M3U
        // link appeared to do nothing for the best part of an hour. Now the playlists are
        // visible as soon as they are downloaded; the add-ons merge in when they finish.
        val primarySnapshot = primary.fetch(etag, lastMod) { p -> _progress.value = p }
        val snapshots = mutableListOf(primarySnapshot)
        if (!primarySnapshot.notModified) {
            persistChannels(snapshots, repos)
            onCatalogueChanged()
        }

        for (repo in repos.drop(1)) {
            // An extra source (add-ons, JioTV-Go) is best-effort: a server that is
            // offline must not sink the refresh of the main source.
            val snapshot = runCatching { repo.fetch(null, null) { p -> _progress.value = p } }
                .onFailure { Log.w(TAG, "Extra source failed: ${it.message}") }
                .getOrDefault(PlaylistSnapshot(channels = emptyList()))
            snapshots += snapshot
        }
        if (snapshots.all { it.notModified }) {
            settings.markRefreshSuccess()
            onCatalogueReady()
            epgMutex.withLock { runCatching { writeEpg(repos) } }
            return
        }

        val programmes = snapshots.flatMap { it.programmes }
        persistChannels(snapshots, repos)

        // Commit the catalogue + validators now so a crash during the EPG write doesn't
        // force a full re-fetch on next launch.
        settings.savePlaylistValidators(primarySnapshot.etag, primarySnapshot.lastModified)
        settings.markRefreshSuccess()
        settings.setCatalogueVersion(CATALOGUE_VERSION)
        onCatalogueChanged()
        onCatalogueReady()

        if (programmes.isNotEmpty()) {
            dao.replaceProgrammes(programmes)
            settings.markEpgRefresh()
            Log.i(TAG, "persisted ${programmes.size} EPG programmes")
        } else {
            // M3U snapshots carry no guide. Populate Now/Next from the bundled tvepg
            // feeds in the same refresh, now that the enriched epgChannelIds are stored.
            epgMutex.withLock { runCatching { writeEpg(repos) } }
        }
    }

    companion object {
        private const val TAG = "PlaylistRefresh"
        /** Bump when the stored catalogue gains data that only a full reload fills in. */
        const val CATALOGUE_VERSION = 23
        const val EPG_MAX_AGE_MS: Long = 6L * 3_600_000L
    }
}
