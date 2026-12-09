package com.indian.iptv

import android.app.Application
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.disk.DiskCache
import coil.memory.MemoryCache
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import com.indian.iptv.data.addon.AddonBootResolver
import com.indian.iptv.data.addon.AddonCatalogCache
import com.indian.iptv.data.addon.AddonStreamCache
import com.indian.iptv.data.addon.AddonStreamResolver
import com.indian.iptv.data.addon.BridgeTvCache
import com.indian.iptv.data.db.IptvDatabase
import com.indian.iptv.data.remote.HttpClient
import com.indian.iptv.data.reminders.Reminders
import com.indian.iptv.data.repo.EpgRefreshWorker
import com.indian.iptv.data.repo.PlaylistRefreshScheduler
import com.indian.iptv.data.repo.PlaylistRefreshUseCase
import com.indian.iptv.data.settings.DEFAULT_ADDON_URLS
import com.indian.iptv.data.settings.SettingsStore
import com.indian.iptv.data.tmdb.TmdbHeroPreloader
import com.indian.iptv.data.tmdb.TmdbMovieDetailsRepository
import com.indian.iptv.data.tmdb.TmdbPopularRepository
import com.indian.iptv.data.tvepg.TvepgCatalogue

/**
 * Poor man's DI. For a weekend-sized project a handful of lazy singletons beats
 * pulling in Hilt and its compiler round-trip. Swap later if it stops fitting.
 */
class IptvApp : Application(), ImageLoaderFactory {

    val settings: SettingsStore by lazy { SettingsStore(this) }
    val database: IptvDatabase by lazy { IptvDatabase.get(this) }
    val addonStreamResolver: AddonStreamResolver by lazy { AddonStreamResolver(database.channelDao()) }
    val addonBootResolver: AddonBootResolver by lazy { AddonBootResolver(this) }
    val refreshUseCase: PlaylistRefreshUseCase by lazy {
        PlaylistRefreshUseCase(
            settings = settings,
            dao = database.channelDao(),
            addonResolver = addonStreamResolver,
            onCatalogueChanged = { tmdbMovieDetails.invalidateMovieIndex() },
        )
    }
    val reminders: Reminders by lazy { Reminders(database.channelDao(), appScope) }
    val tmdbPopular: TmdbPopularRepository by lazy {
        TmdbPopularRepository(database.channelDao())
    }
    val tmdbMovieDetails: TmdbMovieDetailsRepository by lazy {
        TmdbMovieDetailsRepository()
    }
    val tmdbHeroPreloader: TmdbHeroPreloader by lazy {
        TmdbHeroPreloader(tmdbMovieDetails)
    }

    /**
     * App-scoped coroutine context for long-lived collectors — the one below keeps the
     * active-profile StateFlow hot so any `.value` read elsewhere returns immediately
     * instead of blocking on a first-emit from DataStore.
     */
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** The phone remote-control server, started when the setting allows it. */
    private var remoteServer: com.indian.iptv.data.remotecontrol.RemoteControlServer? = null

    /**
     * Starts the phone remote server and tracks the foreground activity, which is
     * what the DPAD keys are dispatched to.
     */
    private fun initRemoteControl() {
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityResumed(activity: android.app.Activity) {
                com.indian.iptv.data.remotecontrol.RemoteControl.activity = activity
            }
            override fun onActivityPaused(activity: android.app.Activity) {
                if (com.indian.iptv.data.remotecontrol.RemoteControl.activity === activity) {
                    com.indian.iptv.data.remotecontrol.RemoteControl.activity = null
                }
            }
            override fun onActivityCreated(a: android.app.Activity, b: android.os.Bundle?) {}
            override fun onActivityStarted(a: android.app.Activity) {}
            override fun onActivityStopped(a: android.app.Activity) {}
            override fun onActivitySaveInstanceState(a: android.app.Activity, b: android.os.Bundle) {}
            override fun onActivityDestroyed(a: android.app.Activity) {}
        })
        appScope.launch {
            if (!settings.remoteControlEnabled.first()) return@launch
            val token = settings.ensureRemoteToken()
            val server = com.indian.iptv.data.remotecontrol.RemoteControlServer(this@IptvApp, token)
            remoteServer = server
            server.start()
        }
    }

    /** Starts or stops the phone remote server when the Settings switch changes. */
    fun setRemoteControlEnabled(enabled: Boolean) {
        appScope.launch {
            settings.setRemoteControlEnabled(enabled)
            if (enabled) {
                if (remoteServer == null) {
                    val token = settings.ensureRemoteToken()
                    remoteServer = com.indian.iptv.data.remotecontrol.RemoteControlServer(
                        this@IptvApp, token,
                    ).also { it.start() }
                }
            } else {
                remoteServer?.stop()
                remoteServer = null
            }
        }
    }


    /**
     * Active profile id as a hot StateFlow. Seeded with the built-in "default" id so
     * the very first read (which can happen before DataStore has emitted anything)
     * resolves to a sensible, existing profile row instead of null.
     */
    val activeProfileId: StateFlow<String> by lazy {
        settings.activeProfileId.stateIn(
            scope = appScope,
            started = SharingStarted.Eagerly,
            initialValue = IptvDatabase.DEFAULT_PROFILE_ID,
        )
    }

    /** True while the active profile is a kids profile. */
    val kidsMode: StateFlow<Boolean> by lazy {
        combine(activeProfileId, database.profileDao().observeProfiles()) { id, profiles ->
            profiles.firstOrNull { it.id == id }?.isKids == true
        }.distinctUntilChanged().stateIn(appScope, SharingStarted.Eagerly, false)
    }

    override fun onCreate() {
        super.onCreate()
        instance = this
        // Must wire up OkHttp before anyone touches it — repositories grab it via
        // HttpClient.okHttp for Retrofit construction, and Coil below reuses the same
        // instance so connection pools aren't fragmented.
        HttpClient.init(this)
        initRemoteControl()
        // Persistent cache for the Bridge TV tab (probe + search results).
        BridgeTvCache.init(this)
        // Cache of probed add-on streams (best + instant playback fallbacks).
        AddonStreamCache.init(this)
        // ClearKeys for channels imported from a workers.dev mirror.
        com.indian.iptv.data.streamx.StreamKeyStore.init(this)
        // Cache of add-on catalogue listings, so the Add-ons tab opens instantly.
        AddonCatalogCache.init(this)
        // Bundled mitthu786/tvepg name -> id/logo map used to enrich M3U channels.
        TvepgCatalogue.load(this)

        // Restore the full add-on source list (the QR form can overwrite it with only
        // the last submitted URLs). Runs once per install.
        appScope.launch {
            if (!settings.addonUrlsMigrated.first()) {
                settings.setAddonUrls(DEFAULT_ADDON_URLS)
                settings.setAddonsEnabled(true)
                settings.markAddonUrlsMigrated()
            }
        }

        // Drop the add-on links that were blacklisted while the player still ignored
        // the request headers published by the add-on. Those "dead" links are fine —
        // the probe simply looked unlike a browser — and keeping them would hide the
        // affected titles for good. Runs once.
        appScope.launch {
            if (!settings.deadLinksHeadersReset.first()) {
                runCatching { addonStreamResolver.clearDead() }
                    .onFailure { android.util.Log.w("IptvApp", "Dead-link reset failed", it) }
                settings.markDeadLinksHeadersReset()
            }
        }

        // The same thing once more: the first reset ran before the app had a chance
        // to retest the links that had failed, so a few false entries survived it.
        // They are dropped now — every link that is really dead is written back the
        // moment it fails again.
        appScope.launch {
            if (!settings.deadLinksSecondChanceReset.first()) {
                runCatching { addonStreamResolver.clearDead() }
                    .onFailure { android.util.Log.w("IptvApp", "Second dead-link reset failed", it) }
                settings.markDeadLinksSecondChanceReset()
            }
        }

        // Apply the nightly-refresh schedule on every app start AND reapply whenever the
        // user toggles the switch or changes the hour. Distinct-until-changed means that
        // incidental DataStore emissions don't re-enqueue the worker unnecessarily.
        appScope.launch {
            combine(settings.autoRefreshEnabled, settings.autoRefreshHour, ::Pair)
                .distinctUntilChanged()
                .collect { (enabled, hour) ->
                    PlaylistRefreshScheduler.apply(this@IptvApp, enabled, hour)
                }
        }
        EpgRefreshWorker.schedule(this)
        reminders.start()

        // Boot/app-start stream resolution is background and upgrade-only: the home
        // screen opens on the last-known best link and rows are upgraded as probes finish.
        // A short delay keeps the first frame and catalogue refresh uncontended.
        appScope.launch {
            kotlinx.coroutines.delay(3_000L)
            runCatching { addonBootResolver.resolveAllIfEnabled() }
                .onFailure { android.util.Log.w("IptvApp", "Boot resolution failed", it) }
        }
    }


    /**
     * Explicit Coil configuration. Defaults allocate ~15% of heap to memory cache
     * unbounded in absolute terms — on a 4 GB Formuler that can mean 300+ MB of poster
     * bitmaps squatting on the heap. We cap it at 64 MB (enough for one full screen
     * plus one look-ahead rail of posters) and 200 MB on disk so re-scrolling a rail
     * is instant. Shares the app's OkHttp so the connection pool is one, not two.
     */
    override fun newImageLoader(): ImageLoader = ImageLoader.Builder(this)
        .okHttpClient { HttpClient.okHttp }
        .memoryCache {
            MemoryCache.Builder(this)
                .maxSizeBytes(64 * 1024 * 1024)
                .build()
        }
        .diskCache {
            DiskCache.Builder()
                .directory(cacheDir.resolve("image_cache"))
                .maxSizeBytes(200L * 1024 * 1024)
                .build()
        }
        .crossfade(true)
        .respectCacheHeaders(false)
        .build()

    companion object {
        private lateinit var instance: IptvApp
        fun get(): IptvApp = instance
    }
}
