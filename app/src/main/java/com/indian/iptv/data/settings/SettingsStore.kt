package com.indian.iptv.data.settings

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.dataStore by preferencesDataStore(name = "settings")

/** Shipped default playlist: iptv-org's India-only list (~220 KB). */
const val DEFAULT_M3U_URL = "https://iptv-org.github.io/iptv/countries/in.m3u"

/** No add-on source is pre-filled; all URLs come from the user's Settings form. */
val DEFAULT_ADDON_URLS: List<String> = emptyList()

/** Stremio's brand purple — the default accent colour of the app. */
const val DEFAULT_THEME_ACCENT: Int = 0xFF685CEE.toInt()

/** The liquid-glass layer is on out of the box; the Settings switch turns it off. */
const val DEFAULT_GLASS_ENABLED: Boolean = true

/** The "Recently Played" rail is on out of the box; the Settings switch hides it. */
const val DEFAULT_RECENTLY_PLAYED_ENABLED: Boolean = true

class SettingsStore(private val context: Context) {

    val sourceConfig: Flow<SourceConfig?> = context.dataStore.data.map { prefs ->
        when (prefs[TYPE]) {
            TYPE_M3U -> prefs.playlistUrls().takeIf { it.isNotEmpty() }?.let { SourceConfig.M3u(it) }
            TYPE_XTREAM -> {
                val host = prefs[XT_HOST]?.trim().orEmpty()
                val user = prefs[XT_USER].orEmpty()
                val pass = prefs[XT_PASS].orEmpty()
                if (host.isNotBlank() && user.isNotBlank()) {
                    SourceConfig.Xtream(host, user, pass)
                } else null
            }
            else -> null
        }
    }

    val playlistEtag: Flow<String?> = context.dataStore.data.map { it[PLAYLIST_ETAG] }
    val playlistLastModified: Flow<String?> = context.dataStore.data.map { it[PLAYLIST_LAST_MODIFIED] }

    /** Every configured M3U playlist, in order. Empty when only an Xtream source exists. */
    val m3uUrls: Flow<List<String>> = context.dataStore.data.map { it.playlistUrls() }

    /** New list first; falls back to the legacy single-URL key written by older builds. */
    private fun Preferences.playlistUrls(): List<String> {
        val list = this[M3U_URLS]
            ?.split('\n')
            ?.map { it.trim() }
            ?.filter { it.isNotBlank() }
        if (!list.isNullOrEmpty()) return list
        return listOfNotNull(this[M3U_URL]?.takeIf { it.isNotBlank() })
    }

    /**
     * Currently-active profile. Defaults to the built-in "default" profile seeded by
     * the database; anything the app reads before the user has picked a different profile
     * points at that one, so behaviour is identical to the pre-profile build.
     */
    val activeProfileId: Flow<String> =
        context.dataStore.data.map { it[ACTIVE_PROFILE_ID] ?: DEFAULT_PROFILE_ID }

    suspend fun setActiveProfile(id: String) {
        context.dataStore.edit { prefs -> prefs[ACTIVE_PROFILE_ID] = id }
    }

    /**
     * Per-profile last-watched channel id. Each profile gets its own key so switching
     * profiles instantly swaps the hero banner without a single read of the others'
     * history. Returns null for profiles that have never played anything.
     */
    fun lastWatchedChannelId(profileId: String): Flow<String?> =
        context.dataStore.data.map { it[lastWatchedKey(profileId)] }

    suspend fun setLastWatched(profileId: String, channelId: String) {
        context.dataStore.edit { prefs -> prefs[lastWatchedKey(profileId)] = channelId }
    }

    /**
     * Per-profile recent search queries, newest first, capped to RECENT_SEARCHES_MAX.
     * Stored as a single \n-separated string — DataStore Preferences has no list
     * primitive and Proto DataStore would be overkill for five strings per profile.
     */
    fun recentSearches(profileId: String): Flow<List<String>> =
        context.dataStore.data.map { prefs ->
            prefs[recentSearchesKey(profileId)]
                ?.split('\n')
                ?.filter { it.isNotBlank() }
                ?: emptyList()
        }

    suspend fun pushRecentSearch(profileId: String, query: String) {
        val q = query.trim()
        if (q.isBlank()) return
        val key = recentSearchesKey(profileId)
        context.dataStore.edit { prefs ->
            val existing = prefs[key]
                ?.split('\n')
                ?.filter { it.isNotBlank() && !it.equals(q, ignoreCase = true) }
                ?: emptyList()
            prefs[key] = (listOf(q) + existing).take(RECENT_SEARCHES_MAX).joinToString("\n")
        }
    }

    suspend fun clearRecentSearches(profileId: String) {
        context.dataStore.edit { prefs -> prefs.remove(recentSearchesKey(profileId)) }
    }

    /** Drop every per-profile key when a profile is deleted — no orphan prefs. */
    suspend fun wipeProfilePrefs(profileId: String) {
        context.dataStore.edit { prefs ->
            prefs.remove(lastWatchedKey(profileId))
            prefs.remove(recentSearchesKey(profileId))
        }
    }

    private fun lastWatchedKey(profileId: String) =
        stringPreferencesKey("last_watched_id::$profileId")

    private fun recentSearchesKey(profileId: String) =
        stringPreferencesKey("recent_searches::$profileId")

    /**
     * Base URL of a Stremio-compatible add-on (CNCVerse Bridge runs one on
     * http://127.0.0.1:8080). Blank = add-on screen disabled.
     */
    val addonUrl: Flow<String> = context.dataStore.data.map { it[ADDON_URL].orEmpty() }

    /**
     * Every configured Stremio-compatible add-on manifest URL, in order.
     * Migrates the older single-URL key on first read so existing Bridge users
     * keep their source. The index in this list is part of the add-on channel id,
     * so reordering changes identity (reordering sources is rare).
     */
    val addonUrls: Flow<List<String>> = context.dataStore.data.map { prefs ->
        val multi = prefs[ADDON_URLS]
            ?.split('\n')
            ?.map { it.trim() }
            ?.filter { it.isNotBlank() }
        if (!multi.isNullOrEmpty()) multi
        else listOfNotNull(prefs[ADDON_URL]?.trim()?.takeIf { it.isNotBlank() })
    }

    val addonUrlsMigrated: Flow<Boolean> =
        context.dataStore.data.map { it[ADDON_URLS_MIGRATED] ?: false }

    suspend fun markAddonUrlsMigrated() {
        context.dataStore.edit { prefs -> prefs[ADDON_URLS_MIGRATED] = true }
    }

    /**
     * Whether the dead-link store has already been cleared for the missing-headers bug.
     *
     * Add-ons publish the request headers their CDN needs in
     * `behaviorHints.proxyHeaders.request`. The player used to ignore that block, so
     * hotlink-protected CDNs answered 404 and perfectly good streams were written to
     * the dead-link store. Those entries are false negatives: the links are fine, the
     * probe simply did not look like a browser. They have to be dropped once, otherwise
     * the affected titles stay invisible ("no streams found") forever.
     */
    val deadLinksHeadersReset: Flow<Boolean> =
        context.dataStore.data.map { it[DEAD_LINKS_HEADERS_RESET] ?: false }

    suspend fun markDeadLinksHeadersReset() {
        context.dataStore.edit { prefs -> prefs[DEAD_LINKS_HEADERS_RESET] = true }
    }

    /**
     * Whether the dead-link store still holds entries from *before* the request
     * headers were forwarded.
     *
     * The first reset ran when the header fix landed, but the links that failed
     * before it are only known to be bad once they have been retried — and the
     * retest happens while the app is in use. This second flag therefore drops the
     * leftovers once more, so a link that only ever failed for the sake of a
     * missing header is not written off for good.
     */
    val deadLinksSecondChanceReset: Flow<Boolean> =
        context.dataStore.data.map { it[DEAD_LINKS_SECOND_CHANCE_RESET] ?: false }

    suspend fun markDeadLinksSecondChanceReset() {
        context.dataStore.edit { prefs -> prefs[DEAD_LINKS_SECOND_CHANCE_RESET] = true }
    }

    suspend fun setAddonUrls(urls: List<String>) {
        val clean = urls.map { it.trim() }.filter { it.isNotBlank() }.distinct()
        context.dataStore.edit { prefs ->
            if (clean.isEmpty()) {
                prefs.remove(ADDON_URLS)
                prefs.remove(ADDON_URL)
            } else {
                prefs[ADDON_URLS] = clean.joinToString("\n")
                prefs[ADDON_URL] = clean.first()
            }
        }
    }

    /** Whether add-on streams are imported into the main catalogue at all. */
    val addonsEnabled: Flow<Boolean> = context.dataStore.data.map { it[ADDONS_ENABLED] ?: false }

    suspend fun setAddonsEnabled(enabled: Boolean) {
        context.dataStore.edit { prefs -> prefs[ADDONS_ENABLED] = enabled }
    }

    // ── JioTV-Go ────────────────────────────────────────────────────────

    /** Whether the JioTV-Go server is imported into the main catalogue. */
    val jioTvGoEnabled: Flow<Boolean> = context.dataStore.data.map { it[JIO_TV_GO_ENABLED] ?: false }

    suspend fun setJioTvGoEnabled(enabled: Boolean) {
        context.dataStore.edit { prefs -> prefs[JIO_TV_GO_ENABLED] = enabled }
    }

    /** Address of the user's own JioTV-Go server, e.g. `http://192.168.1.10:5001`. */
    val jioTvGoUrl: Flow<String> = context.dataStore.data.map { it[JIO_TV_GO_URL].orEmpty() }

    suspend fun setJioTvGoUrl(value: String) {
        context.dataStore.edit { prefs ->
            val clean = value.trim()
            if (clean.isEmpty()) prefs.remove(JIO_TV_GO_URL) else prefs[JIO_TV_GO_URL] = clean
        }
    }

    /** Stream quality requested from the server: auto, high, medium or low. */
    val jioTvGoQuality: Flow<String> = context.dataStore.data.map { it[JIO_TV_GO_QUALITY] ?: "auto" }

    suspend fun setJioTvGoQuality(value: String) {
        val clean = value.trim().lowercase().takeIf { it in JIO_TV_GO_QUALITIES } ?: "auto"
        context.dataStore.edit { prefs -> prefs[JIO_TV_GO_QUALITY] = clean }
    }

    // ── Phone remote control ───────────────────────────────────────────

    /** Whether the phone remote-control server is running. */
    val remoteControlEnabled: Flow<Boolean> =
        context.dataStore.data.map { it[REMOTE_CONTROL_ENABLED] ?: true }

    suspend fun setRemoteControlEnabled(enabled: Boolean) {
        context.dataStore.edit { prefs -> prefs[REMOTE_CONTROL_ENABLED] = enabled }
    }

    /**
     * The token the phone app has to send with every remote request.
     *
     * Read [ensureRemoteToken] once at startup to create it on first use; a
     * write inside the `data` flow would deadlock DataStore.
     */
    val remoteToken: Flow<String> = context.dataStore.data.map { it[REMOTE_TOKEN].orEmpty() }

    /** Returns the stored token, generating and persisting it on first use. */
    suspend fun ensureRemoteToken(): String {
        val existing = context.dataStore.data.map { it[REMOTE_TOKEN] }.first()
        if (!existing.isNullOrBlank()) return existing
        val generated = newRemoteToken()
        context.dataStore.edit { it[REMOTE_TOKEN] = generated }
        return generated
    }

    private fun newRemoteToken(): String {
        val alphabet = "abcdefghjkmnpqrstuvwxyz23456789"
        val random = java.security.SecureRandom()
        return (1..8).map { alphabet[random.nextInt(alphabet.length)] }.joinToString("")
    }


    /** Re-probe and upgrade add-on streams in the background whenever the TV boots. */
    val addonBootResolution: Flow<Boolean> = context.dataStore.data.map { it[ADDON_BOOT_RESOLUTION] ?: true }

    suspend fun setAddonBootResolution(enabled: Boolean) {
        context.dataStore.edit { prefs -> prefs[ADDON_BOOT_RESOLUTION] = enabled }
    }

    /**
     * Result of the last boot / manual add-on stream resolution, shown in Settings.
     * Format: "working|dead|total".
     */
    val lastAddonResolution: Flow<String> = context.dataStore.data.map { it[LAST_ADDON_RESOLUTION].orEmpty() }

    suspend fun setLastAddonResolution(working: Int, dead: Int, total: Int) {
        context.dataStore.edit { prefs ->
            prefs[LAST_ADDON_RESOLUTION] = "$working|$dead|$total"
            prefs[LAST_ADDON_RESOLUTION_AT] = System.currentTimeMillis()
        }
    }

    /** Epoch millis of the last stream-resolution pass; 0 = never. */
    val lastAddonResolutionAt: Flow<Long> =
        context.dataStore.data.map { it[LAST_ADDON_RESOLUTION_AT] ?: 0L }

    suspend fun setAddonUrl(value: String) {
        context.dataStore.edit { prefs ->
            val clean = value.trim()
            if (clean.isEmpty()) prefs.remove(ADDON_URL) else prefs[ADDON_URL] = clean
        }
    }

    /**
     * Bridge TV favourites, keyed by the add-on's `meta.id` (stable across
     * catalogs and signed-URL changes). Stored as a newline-separated string
     * because DataStore Preferences has no set primitive.
     */
    val bridgeFavourites: Flow<Set<String>> = context.dataStore.data.map { prefs ->
        prefs[BRIDGE_FAVOURITES]
            ?.split('\n')
            ?.map { it.trim() }
            ?.filter { it.isNotEmpty() }
            ?.toSet()
            ?: emptySet()
    }

    suspend fun setBridgeFavourites(ids: Set<String>) {
        context.dataStore.edit { prefs ->
            val clean = ids.map { it.trim() }.filter { it.isNotEmpty() }.toSet()
            if (clean.isEmpty()) prefs.remove(BRIDGE_FAVOURITES)
            else prefs[BRIDGE_FAVOURITES] = clean.joinToString("\n")
        }
    }

    /**
     * Auto-favourites the user explicitly unstarred. Without this, the next
     * Kannaḍa/Udaya row update would immediately re-add the same id.
     */
    val bridgeFavouriteDismissals: Flow<Set<String>> = context.dataStore.data.map { prefs ->
        prefs[BRIDGE_FAVOURITE_DISMISSALS]
            ?.split('\n')
            ?.map { it.trim() }
            ?.filter { it.isNotEmpty() }
            ?.toSet()
            ?: emptySet()
    }

    suspend fun setBridgeFavouriteDismissals(ids: Set<String>) {
        context.dataStore.edit { prefs ->
            val clean = ids.map { it.trim() }.filter { it.isNotEmpty() }.toSet()
            if (clean.isEmpty()) prefs.remove(BRIDGE_FAVOURITE_DISMISSALS)
            else prefs[BRIDGE_FAVOURITE_DISMISSALS] = clean.joinToString("\n")
        }
    }

    /**
     * Whether CNCVerse Bridge should be opened automatically after the TV boots.
     * Bridge itself has no boot receiver and its licence forbids modifying it, so
     * our app performs the best-effort auto-launch instead.
     */
    val bridgeAutoLaunch: Flow<Boolean> = context.dataStore.data.map { it[BRIDGE_AUTO_LAUNCH] ?: true }

    suspend fun setBridgeAutoLaunch(enabled: Boolean) {
        context.dataStore.edit { prefs -> prefs[BRIDGE_AUTO_LAUNCH] = enabled }
    }

    /** Epoch millis of the last successful catalogue refresh. 0 = never. */
    val lastRefreshSuccessAt: Flow<Long> = context.dataStore.data.map { it[LAST_REFRESH_AT] ?: 0L }

    suspend fun markRefreshSuccess(nowMs: Long = System.currentTimeMillis()) {
        context.dataStore.edit { prefs -> prefs[LAST_REFRESH_AT] = nowMs }
    }

    val lastEpgRefreshAt: Flow<Long> = context.dataStore.data.map { it[LAST_EPG_REFRESH_AT] ?: 0L }

    suspend fun markEpgRefresh(nowMs: Long = System.currentTimeMillis()) {
        context.dataStore.edit { prefs -> prefs[LAST_EPG_REFRESH_AT] = nowMs }
    }

    /** Version of the catalogue format stored in Room; below the app's version forces a full reload. */
    val catalogueVersion: Flow<Int> = context.dataStore.data.map { it[CATALOGUE_VERSION] ?: 0 }

    suspend fun setCatalogueVersion(version: Int) {
        context.dataStore.edit { prefs -> prefs[CATALOGUE_VERSION] = version }
    }

    /**
     * Epoch millis of the last time the user picked a profile (cold start picker or the
     * "Switch profile" shortcut). Used to gate the cold-start profile picker —
     * within [PROFILE_SESSION_WINDOW_MS] of the last pick the picker is skipped and the
     * app boots straight into Channels.
     */
    val lastProfileSessionAt: Flow<Long> =
        context.dataStore.data.map { it[LAST_PROFILE_SESSION_AT] ?: 0L }

    suspend fun setLastProfileSessionAt(nowMs: Long = System.currentTimeMillis()) {
        context.dataStore.edit { prefs -> prefs[LAST_PROFILE_SESSION_AT] = nowMs }
    }

    /**
     * Automatic nightly refresh. Disabled by default so we don't silently burn the user's
     * bandwidth if they never open Settings. Hour is 0..23 in local time; minutes are
     * always :00 — a single knob is enough and avoids a fiddly minute-picker on the remote.
     */
    val autoRefreshEnabled: Flow<Boolean> =
        context.dataStore.data.map { it[AUTO_REFRESH_ENABLED] ?: false }

    val autoRefreshHour: Flow<Int> =
        context.dataStore.data.map { (it[AUTO_REFRESH_HOUR] ?: DEFAULT_AUTO_REFRESH_HOUR).coerceIn(0, 23) }

    /** Hero trailers start by themselves after a short idle; users on slow boxes can opt out. */
    val trailersAutoplay: Flow<Boolean> =
        context.dataStore.data.map { it[TRAILERS_AUTOPLAY] ?: true }

    suspend fun setTrailersAutoplay(enabled: Boolean) {
        context.dataStore.edit { prefs -> prefs[TRAILERS_AUTOPLAY] = enabled }
    }

    /** Four-digit parental PIN; empty when none is set. */
    val parentalPin: Flow<String> = context.dataStore.data.map { it[PARENTAL_PIN].orEmpty() }

    suspend fun setParentalPin(pin: String) {
        context.dataStore.edit { prefs -> if (pin.isBlank()) prefs.remove(PARENTAL_PIN) else prefs[PARENTAL_PIN] = pin }
    }

    /** Tunneled playback: the video hardware keeps audio and video in sync. */
    val hardwareAvSync: Flow<Boolean> =
        context.dataStore.data.map { it[HARDWARE_AV_SYNC] ?: true }

    suspend fun setHardwareAvSync(enabled: Boolean) {
        context.dataStore.edit { prefs -> prefs[HARDWARE_AV_SYNC] = enabled }
    }

    /** Switch the display refresh rate to the stream's frame rate while playing. */
    val frameRateMatching: Flow<Boolean> =
        context.dataStore.data.map { it[FRAME_RATE_MATCHING] ?: true }

    suspend fun setFrameRateMatching(enabled: Boolean) {
        context.dataStore.edit { prefs -> prefs[FRAME_RATE_MATCHING] = enabled }
    }

    /**
     * Accent colour of the app, as an ARGB int.
     *
     * Defaults to Stremio's brand purple. The value is applied by the theme to every
     * accent-driven surface in the app (rails, cards, overlays, focus highlights), so
     * changing it re-themes everything at once.
     */
    val themeAccent: Flow<Int> =
        context.dataStore.data.map { it[THEME_ACCENT] ?: DEFAULT_THEME_ACCENT }

    suspend fun setThemeAccent(argb: Int) {
        context.dataStore.edit { prefs -> prefs[THEME_ACCENT] = argb }
    }

    /**
     * Whether the "Recently Played" rail is shown on the home screen.
     *
     * On by default: the rail is how the user gets back to what they just watched.
     * The switch in Settings hides it for people who prefer the plain catalogue.
     * The data itself is never deleted — switching the rail back on brings it
     * straight back.
     */
    val recentlyPlayedEnabled: Flow<Boolean> =
        context.dataStore.data.map { it[RECENTLY_PLAYED_ENABLED] ?: DEFAULT_RECENTLY_PLAYED_ENABLED }

    suspend fun setRecentlyPlayedEnabled(enabled: Boolean) {
        context.dataStore.edit { prefs -> prefs[RECENTLY_PLAYED_ENABLED] = enabled }
    }

    /**
     * Whether the liquid-glass layer is active.
     *
     * On by default: the app is built around frosted panels, so a fresh install should
     * show them. The "Glass layer" switch in Settings turns the effect off (and back on)
     * without a restart — the setting is persisted here and applied by the theme.
     *
     * Read from the versioned key (see [GLASS_ENABLED_V2]) so installs that still carry
     * the old, always-false value start out with the layer visible again.
     */
    val glassEnabled: Flow<Boolean> =
        context.dataStore.data.map { it[GLASS_ENABLED_V2] ?: DEFAULT_GLASS_ENABLED }

    suspend fun setGlassEnabled(enabled: Boolean) {
        context.dataStore.edit { prefs ->
            prefs[GLASS_ENABLED_V2] = enabled
            // Drop the stale key so it cannot resurface if the setting is ever renamed
            // back. Keeping it around only invites confusion.
            prefs.remove(GLASS_ENABLED)
        }
    }

    /** Player defaults. Aspect: "FIT" | "FILL" | "ZOOM". Languages: ISO 639-1, "" = no preference. */
    val playerAspect: Flow<String> = context.dataStore.data.map { it[PLAYER_ASPECT] ?: "FIT" }
    val preferredAudioLanguage: Flow<String> = context.dataStore.data.map { it[AUDIO_LANGUAGE] ?: "" }
    /** "" = no preference, "off" = subtitles off by default, else an ISO 639-1 code. */
    val preferredSubtitleLanguage: Flow<String> = context.dataStore.data.map { it[SUBTITLE_LANGUAGE] ?: "" }

    suspend fun setPlayerAspect(value: String) {
        context.dataStore.edit { prefs -> prefs[PLAYER_ASPECT] = value }
    }

    suspend fun setPreferredAudioLanguage(value: String) {
        context.dataStore.edit { prefs -> prefs[AUDIO_LANGUAGE] = value }
    }

    suspend fun setPreferredSubtitleLanguage(value: String) {
        context.dataStore.edit { prefs -> prefs[SUBTITLE_LANGUAGE] = value }
    }

    suspend fun setAutoRefreshEnabled(enabled: Boolean) {
        context.dataStore.edit { prefs -> prefs[AUTO_REFRESH_ENABLED] = enabled }
    }

    suspend fun setAutoRefreshHour(hour: Int) {
        context.dataStore.edit { prefs -> prefs[AUTO_REFRESH_HOUR] = hour.coerceIn(0, 23) }
    }

    /**
     * Comma-separated country/language codes matched against Xtream category prefixes
     * ("┃NL┃ …", "|UK| …"). Blank = keep the whole catalogue.
     */
    val categoryFilter: Flow<String> =
        context.dataStore.data.map { it[CATEGORY_FILTER] ?: DEFAULT_CATEGORY_FILTER }

    suspend fun setCategoryFilter(raw: String) {
        context.dataStore.edit { prefs ->
            prefs[CATEGORY_FILTER] = raw.trim()
            prefs.remove(PLAYLIST_ETAG); prefs.remove(PLAYLIST_LAST_MODIFIED)
        }
    }

    suspend fun saveM3u(url: String) = saveM3uUrls(listOf(url))

    /**
     * Persists one or more M3U playlists. Downstream code always sees [SourceConfig.M3u.urls];
     * the legacy single-URL key is kept in sync with the first entry so an older build reading
     * the same preferences still works.
     */
    suspend fun saveM3uUrls(urls: List<String>) {
        val clean = urls.map { it.trim() }.filter { it.isNotBlank() }
        context.dataStore.edit { prefs ->
            prefs[TYPE] = TYPE_M3U
            if (clean.isEmpty()) {
                prefs.remove(M3U_URL)
                prefs.remove(M3U_URLS)
            } else {
                prefs[M3U_URLS] = clean.joinToString("\n")
                prefs[M3U_URL] = clean.first()
            }
            prefs.remove(XT_HOST); prefs.remove(XT_USER); prefs.remove(XT_PASS)
            prefs.remove(PLAYLIST_ETAG); prefs.remove(PLAYLIST_LAST_MODIFIED)
        }
    }

    suspend fun saveXtream(host: String, username: String, password: String) {
        context.dataStore.edit { prefs ->
            prefs[TYPE] = TYPE_XTREAM
            prefs[XT_HOST] = host.trim().trimEnd('/')
            prefs[XT_USER] = username.trim()
            prefs[XT_PASS] = password
            prefs.remove(M3U_URL)
            prefs.remove(PLAYLIST_ETAG); prefs.remove(PLAYLIST_LAST_MODIFIED)
        }
    }

    suspend fun savePlaylistValidators(etag: String?, lastModified: String?) {
        context.dataStore.edit { prefs ->
            if (etag != null) prefs[PLAYLIST_ETAG] = etag else prefs.remove(PLAYLIST_ETAG)
            if (lastModified != null) prefs[PLAYLIST_LAST_MODIFIED] = lastModified
            else prefs.remove(PLAYLIST_LAST_MODIFIED)
        }
    }

    private companion object {
        val TYPE = stringPreferencesKey("source_type")
        val M3U_URL = stringPreferencesKey("m3u_url")
        val M3U_URLS = stringPreferencesKey("m3u_urls")
        val XT_HOST = stringPreferencesKey("xt_host")
        val XT_USER = stringPreferencesKey("xt_user")
        val XT_PASS = stringPreferencesKey("xt_pass")
        val PLAYLIST_ETAG = stringPreferencesKey("playlist_etag")
        val PLAYLIST_LAST_MODIFIED = stringPreferencesKey("playlist_last_modified")
        val ADDON_URL = stringPreferencesKey("stremio_addon_url")
        val ADDON_URLS = stringPreferencesKey("stremio_addon_urls")
        val ADDONS_ENABLED = booleanPreferencesKey("addons_enabled")
        val JIO_TV_GO_ENABLED = booleanPreferencesKey("jiotv_go_enabled")
        val JIO_TV_GO_URL = stringPreferencesKey("jiotv_go_url")
        val JIO_TV_GO_QUALITY = stringPreferencesKey("jiotv_go_quality")
        val REMOTE_CONTROL_ENABLED = booleanPreferencesKey("remote_control_enabled")
        val REMOTE_TOKEN = stringPreferencesKey("remote_control_token")
        val JIO_TV_GO_QUALITIES = setOf("auto", "high", "medium", "low")
        val ADDON_BOOT_RESOLUTION = booleanPreferencesKey("addon_boot_resolution")
        val LAST_ADDON_RESOLUTION = stringPreferencesKey("last_addon_resolution")
        val ADDON_URLS_MIGRATED = booleanPreferencesKey("addon_urls_migrated")
        val DEAD_LINKS_HEADERS_RESET = booleanPreferencesKey("dead_links_headers_reset")
        val DEAD_LINKS_SECOND_CHANCE_RESET = booleanPreferencesKey("dead_links_second_chance_reset")
        val RECENTLY_PLAYED_ENABLED = booleanPreferencesKey("recently_played_enabled")
        val LAST_ADDON_RESOLUTION_AT = longPreferencesKey("last_addon_resolution_at")
        val BRIDGE_FAVOURITES = stringPreferencesKey("bridge_tv_favourites")
        val BRIDGE_FAVOURITE_DISMISSALS = stringPreferencesKey("bridge_tv_favourite_dismissals")
        val BRIDGE_AUTO_LAUNCH = booleanPreferencesKey("bridge_auto_launch")
        val LAST_REFRESH_AT = longPreferencesKey("last_refresh_at")
        val LAST_EPG_REFRESH_AT = longPreferencesKey("last_epg_refresh_at")
        val CATALOGUE_VERSION = androidx.datastore.preferences.core.intPreferencesKey("catalogue_version")
        val LAST_PROFILE_SESSION_AT = longPreferencesKey("last_profile_session_at")
        val ACTIVE_PROFILE_ID = stringPreferencesKey("active_profile_id")
        val AUTO_REFRESH_ENABLED = booleanPreferencesKey("auto_refresh_enabled")
        val TRAILERS_AUTOPLAY = booleanPreferencesKey("trailers_autoplay")
        val HARDWARE_AV_SYNC = booleanPreferencesKey("hardware_av_sync")
        val PARENTAL_PIN = stringPreferencesKey("parental_pin")
        val FRAME_RATE_MATCHING = booleanPreferencesKey("frame_rate_matching")
        val PLAYER_ASPECT = stringPreferencesKey("player_aspect")
        val AUDIO_LANGUAGE = stringPreferencesKey("audio_language")
        val SUBTITLE_LANGUAGE = stringPreferencesKey("subtitle_language")
        val AUTO_REFRESH_HOUR = intPreferencesKey("auto_refresh_hour")
        val CATEGORY_FILTER = stringPreferencesKey("category_filter")
        val THEME_ACCENT = intPreferencesKey("theme_accent")
        val GLASS_ENABLED = booleanPreferencesKey("glass_enabled")
        /**
         * Current home of the glass-layer switch.
         *
         * The original `glass_enabled` key was written while the layer still defaulted
         * to OFF, so every install that has ever opened the app has `false` stored
         * under it — the effect was invisible and the switch had nothing to show. The
         * setting moved to a versioned key so existing installs pick up the new
         * default (ON) exactly once, while the switch keeps working from then on.
         */
        val GLASS_ENABLED_V2 = booleanPreferencesKey("glass_enabled_v2")
        const val TYPE_M3U = "m3u"
        const val TYPE_XTREAM = "xtream"
        const val RECENT_SEARCHES_MAX = 6
        const val DEFAULT_PROFILE_ID = "default"
        const val DEFAULT_AUTO_REFRESH_HOUR = 3
        const val DEFAULT_CATEGORY_FILTER = "IN, EN, HI"
    }
}
