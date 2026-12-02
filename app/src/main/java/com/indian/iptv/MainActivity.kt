package com.indian.iptv

import android.content.Intent
import android.os.Bundle
import android.util.Log
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.indian.iptv.data.Channel
import com.indian.iptv.R
import com.indian.iptv.data.ContentType
import com.indian.iptv.data.catchup.Catchup
import com.indian.iptv.data.settings.SourceConfig
import com.indian.iptv.player.PlayerActivity
import com.indian.iptv.ui.addons.AddonsScreen
import com.indian.iptv.ui.bridgetv.BridgeTvScreen
import com.indian.iptv.ui.categories.CategoriesScreen
import com.indian.iptv.ui.guide.GuideScreen
import com.indian.iptv.ui.channels.ChannelsScreen
import com.indian.iptv.ui.detail.MovieDetailScreen
import com.indian.iptv.ui.seriesdetail.Episode
import com.indian.iptv.ui.seriesdetail.SeriesDetailScreen
import com.indian.iptv.ui.seriesdetail.SeriesRef
import com.indian.iptv.ui.seriesdetail.SeriesSeason
import com.indian.iptv.ui.profilepicker.ProfilePickerScreen
import com.indian.iptv.ui.profiles.ProfilesScreen
import com.indian.iptv.ui.reminders.ReminderHost
import com.indian.iptv.ui.settings.SettingsScreen
import com.indian.iptv.ui.splash.SplashScreen
import com.indian.iptv.ui.theme.IptvTheme
import com.indian.iptv.ui.wizard.WelcomeScreen

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            IptvTheme {
                Box(modifier = Modifier.fillMaxSize()) {
                    AppRoot(
                        onPlay = { channel, list, resumeMs -> openPlayer(channel, list, resumeMs) },
                        onPlayEpisode = { ep, season, series, resumeMs -> openPlayerForEpisode(ep, season, series, resumeMs) },
                        onPlayDirect = ::onPlayDirect,
                        onPlayAddon = ::openAddonStream,
                    )
                    ReminderHost(onWatch = ::openLiveChannel)
                }
            }
        }
    }

    /**
     * Workaround for androidx.tv.foundation:1.0.0-alpha10 focus-search crash.
     *
     * Clicking an EpisodeRow fires startActivity() for PlayerActivity synchronously on the
     * main thread. That begins tearing down Compose nodes in the TvLazyColumn while the
     * D-pad DPAD_CENTER event is still dispatching. The focus traversal code then calls
     * `focusRect()` on a node whose LayoutCoordinates are already detached, throwing
     * `IllegalStateException: LayoutCoordinate operations are only valid when isAttached is true`
     * — which kills the process before the transition completes.
     *
     * Swallowing the exception here lets the activity transition finish cleanly; the user
     * sees PlayerActivity as intended. The proper fix is upgrading `tv-foundation` (the bug
     * is addressed in later alphas), but that needs a Compose BOM bump and broader testing.
     */
    override fun dispatchKeyEvent(event: KeyEvent): Boolean = try {
        super.dispatchKeyEvent(event)
    } catch (e: IllegalStateException) {
        if (e.message?.contains("isAttached", ignoreCase = true) == true) {
            Log.w(TAG, "Suppressed Compose focus-search crash during key dispatch", e)
            true
        } else {
            throw e
        }
    }

    private fun openPlayer(channel: Channel, all: List<Channel>, resumeMs: Long) {
        // Add-on rows are imported as metadata first. If this one has no verified stream
        // yet, resolve the best working direct link on demand and play it immediately.
        if (channel.id.startsWith("addon:") && channel.streamUrl == null) {
            resolveAndPlayAddon(channel)
            return
        }
        val intent = Intent(this, PlayerActivity::class.java).apply {
            putExtra(PlayerActivity.EXTRA_CHANNEL_ID, channel.id)
            // Tens of thousands of ids blow the 1 MB binder limit; let the player query instead.
            if (all.size > PlayerActivity.MAX_INTENT_IDS) {
                putExtra(PlayerActivity.EXTRA_SCOPE_TYPE, channel.type.name)
            } else {
                putExtra(PlayerActivity.EXTRA_CHANNEL_IDS, all.map { it.id }.toTypedArray())
            }
            if (resumeMs > 0L) putExtra(PlayerActivity.EXTRA_RESUME_POSITION_MS, resumeMs)
        }
        startActivity(intent)
    }

    /** Play a direct stream URL resolved from a Stremio-compatible add-on. */
    private fun openAddonStream(
        url: String,
        title: String,
        headers: Map<String, String>,
        channelId: String? = null,
        resumeMs: Long = 0L,
    ) {
        val id = channelId ?: "addon:${url.hashCode()}"
        val userAgent = headers.entries.firstOrNull { it.key.equals("User-Agent", true) }?.value
        val referrer = headers.entries.firstOrNull {
            it.key.equals("Referer", true) || it.key.equals("Referrer", true)
        }?.value
        startActivity(
            Intent(this, PlayerActivity::class.java).apply {
                putExtra(PlayerActivity.EXTRA_CHANNEL_ID, id)
                putExtra(PlayerActivity.EXTRA_ADHOC_IDS, arrayOf(id))
                putExtra(PlayerActivity.EXTRA_ADHOC_URLS, arrayOf(url))
                putExtra(PlayerActivity.EXTRA_ADHOC_NAMES, arrayOf(title))
                putExtra(PlayerActivity.EXTRA_ADHOC_TYPE, ContentType.MOVIE.name)
                putExtra(PlayerActivity.EXTRA_ADHOC_USER_AGENTS, arrayOf(userAgent))
                putExtra(PlayerActivity.EXTRA_ADHOC_REFERRERS, arrayOf(referrer))
                if (resumeMs > 0L) putExtra(PlayerActivity.EXTRA_RESUME_POSITION_MS, resumeMs)
                putExtra(
                    PlayerActivity.EXTRA_ADHOC_HEADER_NAMES,
                    ArrayList(headers.entries.map { it.key }),
                )
                putExtra(
                    PlayerActivity.EXTRA_ADHOC_HEADER_VALUES,
                    ArrayList(headers.entries.map { it.value }),
                )
            },
        )
    }

    /** Resolve and play the best working stream for a metadata-only add-on row. */
    private fun resolveAndPlayAddon(channel: Channel) {
        val ref = com.indian.iptv.data.addon.AddonStreamResolver.parseChannelId(channel.id) ?: return
        lifecycleScope.launch {
            val app = IptvApp.get()
            val urls = app.settings.addonUrls.first()
            val addon = urls.getOrNull(ref.sourceIndex)
                ?.let { com.indian.iptv.data.addon.StremioAddon.create(it) }
            if (addon == null) return@launch
            val meta = com.indian.iptv.data.addon.StremioAddon.Meta(
                id = ref.metaId,
                type = ref.type.lowercase(),
                name = channel.name,
                poster = channel.logoUrl,
                background = null,
                description = null,
                releaseInfo = null,
            )
            val cacheKey = com.indian.iptv.data.addon.AddonStreamCache.keyForChannelId(channel.id)
            var best = cacheKey?.let { com.indian.iptv.data.addon.AddonStreamCache.best(it) }
            if (best == null) {
                // Fast path: pick the highest-labelled direct URL immediately. A full
                // probe can take many seconds on a TV network; play first, then verify
                // and upgrade in the background. Dead links stay excluded.
                val dead = app.addonStreamResolver.deadUrls()
                val direct = runCatching { addon.streams(meta.type, meta.id) }
                    .getOrDefault(emptyList())
                    .filter { it.url !in dead }
                    // A clear stream always beats a DRM one: the bundled player cannot
                    // decrypt the protected variant.
                    .sortedWith(
                        compareByDescending<com.indian.iptv.data.addon.StremioAddon.Stream> { !it.isDrm }
                            .thenByDescending {
                                com.indian.iptv.data.addon.AddonStreamResolver.qualityOf(it.label, it.url).first
                            },
                    )
                    .firstOrNull()
                if (direct != null) {
                    val (rank, label) = com.indian.iptv.data.addon.AddonStreamResolver.qualityOf(
                        direct.label, direct.url,
                    )
                    best = com.indian.iptv.data.addon.ResolvedStream(
                        url = direct.url,
                        headers = direct.headers,
                        qualityLabel = label,
                        qualityRank = rank,
                        latencyMs = -1L,
                        isDrm = direct.isDrm,
                    )
                }
            }
            val chosen = best
            android.util.Log.i(TAG, "addon play ${channel.name}: best=${chosen?.url?.take(120)}")
            if (chosen == null) {
                withContext(kotlinx.coroutines.Dispatchers.Main) {
                    android.widget.Toast.makeText(
                        this@MainActivity, "No working direct stream found for ${channel.name}",
                        android.widget.Toast.LENGTH_SHORT,
                    ).show()
                }
                return@launch
            }
            if (chosen.isDrm) {
                withContext(kotlinx.coroutines.Dispatchers.Main) {
                    android.widget.Toast.makeText(
                        this@MainActivity,
                        "${channel.name} is DRM-protected and can't be played by the built-in player.",
                        android.widget.Toast.LENGTH_LONG,
                    ).show()
                }
                return@launch
            }
            // Remember the choice so the next tap starts instantly and so a DRM link
            // is never mistaken for a broken one. An existing list is kept as-is so the
            // fallback candidates survive.
            if (cacheKey != null && com.indian.iptv.data.addon.AddonStreamCache.get(cacheKey).isNullOrEmpty()) {
                com.indian.iptv.data.addon.AddonStreamCache.put(cacheKey, listOf(chosen))
            }
            // Room writes must be off the main thread — doing this inside the Main
            // context aborted the coroutine before the player could be opened.
            withContext(kotlinx.coroutines.Dispatchers.IO) {
                app.database.channelDao().updateStream(channel.id, chosen.url, chosen.userAgent, chosen.referrer)
            }
            openAddonStream(chosen.url, channel.name, chosen.headers, channel.id)

            // Verify and upgrade in the background. The user is already watching the
            // instant choice, so a slow probe never holds them on a black screen.
            if (cacheKey != null) {
                app.appScope.launch {
                    val verified = app.addonStreamResolver
                        .resolve(addon, ref.sourceIndex, ref.type, meta, force = true)
                        .firstOrNull { !it.isDrm }
                    if (verified != null && verified.url != chosen.url) {
                        withContext(kotlinx.coroutines.Dispatchers.IO) {
                            app.database.channelDao().updateStream(
                                channel.id, verified.url, verified.userAgent, verified.referrer,
                            )
                        }
                    }
                }
            }
        }
    }

    private fun openLiveChannel(channelId: String) {
        startActivity(
            Intent(this, PlayerActivity::class.java).apply {
                putExtra(PlayerActivity.EXTRA_CHANNEL_ID, channelId)
                putExtra(PlayerActivity.EXTRA_SCOPE_TYPE, ContentType.TV.name)
            },
        )
    }

    private fun openPlayerForEpisode(episode: Episode, season: SeriesSeason, series: SeriesRef, resumeMs: Long) {
        val orderedEpisodes = season.episodes
        val intent = Intent(this, PlayerActivity::class.java).apply {
            putExtra(PlayerActivity.EXTRA_SERIES_CHANNEL_ID, series.channelId)
            putExtra(PlayerActivity.EXTRA_SERIES_NAME, series.name)
            putExtra(PlayerActivity.EXTRA_SERIES_COVER, series.cover)
            putExtra(PlayerActivity.EXTRA_SERIES_SEASON, season.number)
            putExtra(PlayerActivity.EXTRA_SERIES_EPISODE_NUMBERS, orderedEpisodes.map { it.episodeNumber }.toIntArray())
            putExtra(PlayerActivity.EXTRA_SERIES_EPISODE_COVERS, orderedEpisodes.map { it.coverUrl.orEmpty() }.toTypedArray())
            putExtra(PlayerActivity.EXTRA_SERIES_EPISODE_DURATIONS, orderedEpisodes.map { it.durationSecs }.toLongArray())
            putExtra(PlayerActivity.EXTRA_CHANNEL_ID, episode.id)
            putExtra(PlayerActivity.EXTRA_ADHOC_IDS, orderedEpisodes.map { it.id }.toTypedArray())
            putExtra(PlayerActivity.EXTRA_ADHOC_URLS, orderedEpisodes.map { it.streamUrl }.toTypedArray())
            putExtra(PlayerActivity.EXTRA_ADHOC_NAMES, orderedEpisodes.map { it.title }.toTypedArray())
            putExtra(PlayerActivity.EXTRA_ADHOC_TYPE, ContentType.SERIES.name)
            if (resumeMs > 0L) putExtra(PlayerActivity.EXTRA_RESUME_POSITION_MS, resumeMs)
        }
        startActivity(intent)
    }

    /**
     * "Continue watching" click: look up saved progress, then launch the player directly,
     * routing ad-hoc extras for episodes (not in Room) vs. normal extras for movies.
     */
    private fun onPlayDirect(channel: Channel) {
        if (channel.id.startsWith("addon:") && channel.streamUrl == null) {
            resolveAndPlayAddon(channel)
            return
        }
        lifecycleScope.launch {
            val app = IptvApp.get()
            val dao = app.database.channelDao()
            val resumeMs = dao.getProgress(app.activeProfileId.value, channel.id)?.positionMs ?: 0L
            val intent = Intent(this@MainActivity, PlayerActivity::class.java).apply {
                putExtra(PlayerActivity.EXTRA_CHANNEL_ID, channel.id)
                if (Catchup.isCatchupId(channel.id)) {
                    val url = channel.streamUrl ?: return@apply
                    putExtra(PlayerActivity.EXTRA_ADHOC_IDS, arrayOf(channel.id))
                    putExtra(PlayerActivity.EXTRA_ADHOC_URLS, arrayOf(url))
                    putExtra(PlayerActivity.EXTRA_ADHOC_NAMES, arrayOf(channel.name))
                    putExtra(PlayerActivity.EXTRA_ADHOC_TYPE, ContentType.MOVIE.name)
                } else if (channel.id.startsWith("xt-episode:")) {
                    // Ad-hoc path — episode isn't in channels table.
                    val url = channel.streamUrl ?: return@apply
                    putExtra(PlayerActivity.EXTRA_ADHOC_IDS, arrayOf(channel.id))
                    putExtra(PlayerActivity.EXTRA_ADHOC_URLS, arrayOf(url))
                    putExtra(PlayerActivity.EXTRA_ADHOC_NAMES, arrayOf(channel.name))
                    putExtra(PlayerActivity.EXTRA_ADHOC_TYPE, ContentType.SERIES.name)
                } else {
                    putExtra(PlayerActivity.EXTRA_CHANNEL_IDS, arrayOf(channel.id))
                }
                if (resumeMs > 0L) putExtra(PlayerActivity.EXTRA_RESUME_POSITION_MS, resumeMs)
            }
            startActivity(intent)
        }
    }

    private companion object {
        const val TAG = "MainActivity"
    }
}

private sealed interface Route {
    data object Welcome : Route
    data object Channels : Route
    data object Settings : Route
    data object Profiles : Route
    data object ProfilePicker : Route
    data class MovieDetail(val channelId: String, val preview: Channel? = null) : Route
    data class SeriesDetail(val seriesId: String, val preview: Channel? = null) : Route
    data class Categories(val type: ContentType, val category: String?) : Route
    data object Guide : Route
    data object Addons : Route
    data object BridgeTv : Route
    data class PinGate(val target: Route) : Route
}

/** Skip the cold-start profile picker if the user picked a profile within this window. */
private const val PROFILE_SESSION_WINDOW_MS: Long = 8L * 3600 * 1000

@Composable
private fun AppRoot(
    onPlay: (Channel, List<Channel>, Long) -> Unit,
    onPlayEpisode: (Episode, SeriesSeason, SeriesRef, Long) -> Unit,
    onPlayDirect: (Channel) -> Unit,
    onPlayAddon: (String, String, Map<String, String>, String?, Long) -> Unit,
) {
    val app = IptvApp.get()
    // Sentinel wrapper for "first emit hasn't arrived yet" vs "emit arrived but null".
    // Without this the very first frame routes to Welcome even for users with a valid
    // source, producing a visible flash. `null` on the outer Optional = unresolved.
    val sourceSlot by app.settings.sourceConfig
        .collectAsState(initial = UNRESOLVED_SOURCE)
    val resolved = sourceSlot !== UNRESOLVED_SOURCE
    val source = if (resolved) sourceSlot as SourceConfig? else null

    // Keep a short minimum so the splash doesn't flash-and-vanish on warm starts where
    // DataStore resolves in <100ms, but don't steal visible time from the user every
    // launch. 180ms reads as a soft fade rather than a branding pause.
    var minSplashElapsed by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(MIN_SPLASH_DURATION_MS)
        minSplashElapsed = true
    }

    // Cold-start profile-picker gate: only show the picker on a fresh launch when there
    // is more than one profile AND the user hasn't picked one within the session window.
    // null = unresolved (suspended query hasn't returned); the splash is held until then
    // so we don't flash Channels and then yank into the picker.
    val profilePickerNeeded: Boolean? by produceState<Boolean?>(initialValue = null, source) {
        if (source == null) {
            value = false
            return@produceState
        }
        value = runCatching {
            val count = app.database.profileDao().allProfiles().size
            val lastSession = app.settings.lastProfileSessionAt.first()
            count > 1 && (System.currentTimeMillis() - lastSession) > PROFILE_SESSION_WINDOW_MS
        }.getOrDefault(false)
    }

    val parentalPin by app.settings.parentalPin.collectAsState(initial = "")

    val showSplash = !resolved || !minSplashElapsed || (source != null && profilePickerNeeded == null)

    // Simple back stack on top of the computed root route (Welcome / ProfilePicker /
    // Channels), so BACK from a related title returns to the previous detail screen.
    //
    // Back contract (D-pad remote first):
    //   * Detail screens (MovieDetail / SeriesDetail / Categories / Guide / Settings /
    //     Profiles / ProfilePicker) push onto the stack; BACK pops to the previous route.
    //   * Navigating to Channels clears the stack (home is the root).
    //   * Settings / Profiles open behind PinGate when kids mode is locked.
    //   * PlayerActivity is launched via intent (outside this Compose stack). BACK from the
    //     player finishes PlayerActivity; MainActivity resumes on whichever route was
    //     active before the player launched. Detail screens should pass onBack so the user
    //     returns to Channels, not straight to the home screen.
    val backStack = remember { mutableStateListOf<Route>() }
    var pickerDismissed by remember { mutableStateOf(false) }

    // Single active route — detail screens REPLACE the ChannelsScreen in the composition
    // tree rather than overlaying on top of it. Overlaying kept ChannelsScreen focusable
    // underneath, which caused D-pad events inside a detail screen to leak through to the
    // series/movie cards beneath, randomly opening another detail view. ChannelsViewModel
    // is activity-scoped so its per-type cache survives this swap; only LazyListState
    // (scroll position) resets on back, which is a fair trade for correctness.
    val route: Route = backStack.lastOrNull()
        ?: when {
            source == null -> Route.Welcome
            profilePickerNeeded == true && !pickerDismissed -> Route.ProfilePicker
            else -> Route.Channels
        }

    // Crossfade between splash and the real app so the swap is a smooth dissolve rather
    // than a pop. `targetState = showSplash` keys on a Boolean so Compose only transitions
    // once per state flip, not on every recomposition.
    AnimatedContent(
        targetState = showSplash,
        transitionSpec = { fadeIn(tween(260)) togetherWith fadeOut(tween(260)) },
        label = "splash-swap",
        modifier = Modifier.fillMaxSize(),
    ) { splash ->
        if (splash) {
            SplashScreen()
        } else {
            AppRouteHost(
                route = route,
                onNavigate = { next ->
                    when {
                        next == Route.Channels -> {
                            pickerDismissed = true
                            backStack.clear()
                        }
                        (next == Route.Settings || next == Route.Profiles) &&
                            app.kidsMode.value && parentalPin.isNotEmpty() ->
                            backStack.add(Route.PinGate(next))
                        else -> backStack.add(next)
                    }
                },
                onReplace = { next ->
                    if (backStack.isNotEmpty()) backStack[backStack.lastIndex] = next else backStack.add(next)
                },
                onBack = { if (backStack.isNotEmpty()) backStack.removeAt(backStack.lastIndex) },
                onPlay = onPlay,
                onPlayEpisode = onPlayEpisode,
                onPlayDirect = onPlayDirect,
                onPlayAddon = onPlayAddon,
            )
        }
    }
}

/** Sentinel distinguishing "no source configured" from "DataStore hasn't emitted yet". */
private val UNRESOLVED_SOURCE = Any()

private const val MIN_SPLASH_DURATION_MS: Long = 180L

@Composable
private fun AppRouteHost(
    route: Route,
    onNavigate: (Route) -> Unit,
    onBack: () -> Unit,
    onReplace: (Route) -> Unit,
    onPlay: (Channel, List<Channel>, Long) -> Unit,
    onPlayEpisode: (Episode, SeriesSeason, SeriesRef, Long) -> Unit,
    onPlayDirect: (Channel) -> Unit,
    onPlayAddon: (String, String, Map<String, String>, String?, Long) -> Unit,
) {
    // Keyed on the route so two consecutive screens of the same kind (film → related film)
    // don't share remembered state such as the initial focus request.
    Box(modifier = Modifier.fillMaxSize()) { key(route) {
        when (route) {
            Route.Welcome -> WelcomeScreen(onConfigure = { onNavigate(Route.Settings) })
            Route.Settings -> SettingsScreen(
                onSaved = { onNavigate(Route.Channels) },
                onBack = onBack,
                onOpenProfiles = { onNavigate(Route.Profiles) },
            )
            Route.Profiles -> ProfilesScreen(
                onBack = onBack,
                onPicked = { onNavigate(Route.Channels) },
            )
            Route.ProfilePicker -> ProfilePickerScreen(
                onPicked = { onNavigate(Route.Channels) },
                onManageProfiles = { onNavigate(Route.Profiles) },
            )
            Route.Channels -> ChannelsScreen(
                onOpenSettings = { onNavigate(Route.Settings) },
                onOpenCategories = { type, category -> onNavigate(Route.Categories(type, category)) },
                onOpenGuide = { onNavigate(Route.Guide) },
                onOpenAddons = { onNavigate(Route.Addons) },
                onOpenProfiles = { onNavigate(Route.Profiles) },
                onPlay = { channel, list ->
                    when (channel.type) {
                        ContentType.MOVIE -> onNavigate(Route.MovieDetail(channel.id, channel))
                        ContentType.SERIES -> {
                            val raw = channel.id.removePrefix("xt-series:")
                            onNavigate(Route.SeriesDetail(raw, channel))
                        }
                        ContentType.TV -> onPlay(channel, list, 0L)
                    }
                },
                onPlayDirect = onPlayDirect,
                onOpenDetail = { channel ->
                    when (channel.type) {
                        ContentType.MOVIE -> onNavigate(Route.MovieDetail(channel.id, channel))
                        ContentType.SERIES -> {
                            val raw = channel.id.removePrefix("xt-series:")
                            onNavigate(Route.SeriesDetail(raw, channel))
                        }
                        ContentType.TV -> Unit
                    }
                },
            )
            is Route.MovieDetail -> MovieDetailScreen(
                channelId = route.channelId,
                preview = route.preview,
                onBack = onBack,
                onPlay = { channel, resumeMs -> onPlay(channel, listOf(channel), resumeMs) },
                onPickRelated = { channel ->
                    when (channel.type) {
                        ContentType.MOVIE -> onNavigate(Route.MovieDetail(channel.id, channel))
                        ContentType.SERIES ->
                            onNavigate(Route.SeriesDetail(channel.id.removePrefix("xt-series:"), channel))
                        ContentType.TV -> Unit // no-op: TV isn't shown in VOD related rails
                    }
                },
            )
            is Route.PinGate -> PinGateScreen(
                onUnlocked = { onReplace(route.target) },
                onCancel = onBack,
            )
            Route.Guide -> GuideScreen(
                onBack = onBack,
                onPlay = { channel, list -> onPlay(channel, list, 0L) },
                onPlayItem = onPlayDirect,
            )
            Route.Addons -> AddonsScreen(
                onBack = onBack,
                onPlay = onPlayAddon,
            )
            Route.BridgeTv -> BridgeTvScreen(
                onBack = onBack,
                onPlay = { url, title, headers -> onPlayAddon(url, title, headers, null, 0L) },
            )
            is Route.Categories -> CategoriesScreen(
                type = route.type,
                initialCategory = route.category,
                onBack = onBack,
                onOpen = { channel, list ->
                    when (channel.type) {
                        ContentType.MOVIE -> onNavigate(Route.MovieDetail(channel.id, channel))
                        ContentType.SERIES ->
                            onNavigate(Route.SeriesDetail(channel.id.removePrefix("xt-series:"), channel))
                        ContentType.TV -> onPlay(channel, list, 0L)
                    }
                },
            )
            is Route.SeriesDetail -> SeriesDetailScreen(
                seriesId = route.seriesId,
                preview = route.preview,
                onBack = onBack,
                onPlayEpisode = onPlayEpisode,
            )
        }
    } }
}

@Composable
private fun PinGateScreen(onUnlocked: () -> Unit, onCancel: () -> Unit) {
    val pin by IptvApp.get().settings.parentalPin.collectAsState(initial = "")
    var error by remember { mutableStateOf<String?>(null) }
    val wrong = androidx.compose.ui.res.stringResource(R.string.pin_wrong)
    com.indian.iptv.ui.parental.PinPad(
        title = androidx.compose.ui.res.stringResource(R.string.pin_enter),
        error = error,
        onComplete = { entered -> if (entered == pin) onUnlocked() else error = wrong },
        onCancel = onCancel,
    )
}
