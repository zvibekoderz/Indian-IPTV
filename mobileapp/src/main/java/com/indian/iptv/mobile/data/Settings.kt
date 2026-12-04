package com.indian.iptv.mobile.data

import android.content.Context

/**
 * Tiny SharedPreferences-backed settings store. Deliberately framework-free:
 * no DataStore, no DI — the mobile app keeps its own simple state.
 */
class Settings(context: Context) {

    private val prefs = context.getSharedPreferences("iptv_mobile", Context.MODE_PRIVATE)

    init {
        // One-time migration: scale mode was persisted during the era of the
        // cycle chip, which could silently leave Zoom (cropped picture)
        // selected. Reset to Fit exactly once after this update.
        if (!prefs.getBoolean(KEY_SCALE_RESET, false)) {
            prefs.edit()
                .putBoolean(KEY_SCALE_RESET, true)
                .putInt(KEY_SCALE_MODE, 0)
                .apply()
        }
    }

    /** Playlist sources, newest first in the UI. One URL per entry. */
    var m3uUrls: List<String>
        get() = prefs.getString(KEY_URLS, null)
            ?.lines()
            ?.map { it.trim() }
            ?.filter { it.isNotBlank() }
            ?.takeIf { it.isNotEmpty() }
            ?: listOf(DEFAULT_URL)
        set(value) {
            prefs.edit()
                .putString(KEY_URLS, value.map { it.trim() }.filter { it.isNotBlank() }.joinToString("\n"))
                .apply()
        }

    /** Favourited channel stream URLs (Live TV tab). */
    var favourites: Set<String>
        get() = prefs.getStringSet(KEY_FAVOURITES, emptySet()).orEmpty()
        set(value) {
            prefs.edit().putStringSet(KEY_FAVOURITES, value).apply()
        }

    /**
     * Favourited Bridge TV channels, keyed by add-on meta ID rather than the
     * stream URL — signed CDN links expire and are reissued, but a channel's
     * meta ID stays the same, so the star survives link refreshes.
     */
    var bridgeFavourites: Set<String>
        get() = prefs.getStringSet(KEY_BRIDGE_FAVOURITES, emptySet()).orEmpty()
        set(value) {
            prefs.edit().putStringSet(KEY_BRIDGE_FAVOURITES, value).apply()
        }

    /**
     * Auto-favourites the user unstarred. Re-adding them on every stream update
     * would make the star impossible to turn off.
     */
    var bridgeFavouriteDismissals: Set<String>
        get() = prefs.getStringSet(KEY_BRIDGE_FAVOURITE_DISMISSALS, emptySet()).orEmpty()
        set(value) {
            prefs.edit().putStringSet(KEY_BRIDGE_FAVOURITE_DISMISSALS, value).apply()
        }

    /** Preferred player scale mode: 0 = Fit, 1 = Fill, 2 = Zoom. */
    var scaleMode: Int
        get() = prefs.getInt(KEY_SCALE_MODE, 0).coerceIn(0, 2)
        set(value) {
            prefs.edit().putInt(KEY_SCALE_MODE, value.coerceIn(0, 2)).apply()
        }

    /**
     * XMLTV guide URLs for Now/Next programme info, comma-separated (blank = off).
     * Defaults to the bundled mitthu786/tvepg feeds on first install; an explicit save
     * (including blank) always wins.
     */
    var epgUrl: String
        get() = prefs.getString(KEY_EPG_URL, null)?.trim() ?: DEFAULT_EPG_URL
        set(value) {
            prefs.edit().putString(KEY_EPG_URL, value.trim()).apply()
        }

    /** Base URL of a Stremio-compatible add-on (e.g. CNCVerse Bridge). Blank = off. */
    var addonUrl: String
        get() = addonUrls.firstOrNull().orEmpty()
        set(value) {
            addonUrls = listOf(value)
        }

    /**
     * Every configured Stremio-compatible add-on, one URL per entry.
     *
     * Several add-ons can be connected at once: their catalogues are merged into
     * one browsable list and a title that one add-on cannot resolve is looked up
     * in the others. Newest first in the UI, so the most recently added add-on
     * is the one that is tried first.
     */
    var addonUrls: List<String>
        get() {
            val stored = prefs.getString(KEY_ADDON_URLS, null)
            if (stored != null) {
                return stored.lines().map { it.trim() }.filter { it.isNotBlank() }
            }
            // One-time migration: the single add-on URL used to live in its own key.
            val legacy = prefs.getString(KEY_ADDON_URL, "").orEmpty().trim()
            return if (legacy.isEmpty()) emptyList() else listOf(legacy)
        }
        set(value) {
            val cleaned = value.map { it.trim() }.filter { it.isNotBlank() }.distinct()
            prefs.edit().putString(KEY_ADDON_URLS, cleaned.joinToString("\n")).apply()
        }

    /** Theme mode: [THEME_SYSTEM], [THEME_LIGHT] or [THEME_DARK]. */
    var themeMode: Int
        get() = prefs.getInt(KEY_THEME_MODE, THEME_SYSTEM).coerceIn(THEME_SYSTEM, THEME_DARK)
        set(value) {
            prefs.edit().putInt(KEY_THEME_MODE, value.coerceIn(THEME_SYSTEM, THEME_DARK)).apply()
        }

    /** Address of the user's own JioTV-Go server. Blank = the source is off. */
    var jioTvGoUrl: String
        get() = prefs.getString(KEY_JIO_TV_GO_URL, "").orEmpty()
        set(value) {
            prefs.edit().putString(KEY_JIO_TV_GO_URL, value.trim()).apply()
        }

    /** Stream quality requested from the JioTV-Go server: auto, high, medium or low. */
    var jioTvGoQuality: String
        get() = prefs.getString(KEY_JIO_TV_GO_QUALITY, "auto") ?: "auto"
        set(value) {
            val clean = value.trim().lowercase().takeIf { it in JIO_TV_GO_QUALITIES } ?: "auto"
            prefs.edit().putString(KEY_JIO_TV_GO_QUALITY, clean).apply()
        }


    /** Accent colour of the app, as an ARGB int. Defaults to Stremio's brand purple. */
    var themeAccent: Int
        get() = prefs.getInt(KEY_THEME_ACCENT, DEFAULT_THEME_ACCENT)
        set(value) {
            prefs.edit().putInt(KEY_THEME_ACCENT, value).apply()
        }

    fun resetUrls() {
        prefs.edit().remove(KEY_URLS).apply()
    }

    fun resetEpgUrl() {
        prefs.edit().remove(KEY_EPG_URL).apply()
    }

    companion object {
        const val DEFAULT_URL = "https://iptv-org.github.io/iptv/countries/in.m3u"
        const val DEFAULT_EPG_URL =
            "https://avkb.short.gy/epg.xml.gz,https://avkb.short.gy/jioepg.xml.gz,https://avkb.short.gy/tsepg.xml.gz"

        /** Follow the phone's light/dark setting. */
        const val THEME_SYSTEM = 0
        /** Always light. */
        const val THEME_LIGHT = 1
        /** Always dark. */
        const val THEME_DARK = 2

        /** Stremio's brand purple — the default accent colour of the app. */
        const val DEFAULT_THEME_ACCENT: Int = 0xFF685CEE.toInt()

        /** Quality levels accepted by a JioTV-Go server. */
        val JIO_TV_GO_QUALITIES = setOf("auto", "high", "medium", "low")

        private const val KEY_URLS = "m3u_urls"
        private const val KEY_FAVOURITES = "favourite_urls"
        private const val KEY_BRIDGE_FAVOURITES = "bridge_favourites"
        private const val KEY_BRIDGE_FAVOURITE_DISMISSALS = "bridge_favourite_dismissals"
        private const val KEY_SCALE_MODE = "scale_mode"
        private const val KEY_SCALE_RESET = "scale_mode_reset_v2"
        private const val KEY_EPG_URL = "epg_url"
        private const val KEY_ADDON_URL = "stremio_addon_url"
        private const val KEY_ADDON_URLS = "stremio_addon_urls"
        private const val KEY_THEME_MODE = "theme_mode"
        private const val KEY_THEME_ACCENT = "theme_accent"
        private const val KEY_JIO_TV_GO_URL = "jiotv_go_url"
        private const val KEY_JIO_TV_GO_QUALITY = "jiotv_go_quality"
    }
}
