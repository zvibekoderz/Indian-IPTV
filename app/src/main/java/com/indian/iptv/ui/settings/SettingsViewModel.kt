package com.indian.iptv.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.filterNotNull
import com.indian.iptv.data.settings.SourceTester
import com.indian.iptv.data.settings.SourceTestResult
import com.indian.iptv.data.settings.PhoneSetupServer
import com.indian.iptv.IptvApp
import com.indian.iptv.R
import com.indian.iptv.data.db.AddonDeadStreamEntity
import com.indian.iptv.data.addon.StremioAddon
import com.indian.iptv.data.settings.DEFAULT_M3U_URL
import com.indian.iptv.data.settings.DEFAULT_GLASS_ENABLED
import com.indian.iptv.data.settings.DEFAULT_RECENTLY_PLAYED_ENABLED
import com.indian.iptv.data.settings.DEFAULT_THEME_ACCENT
import com.indian.iptv.data.settings.SourceConfig
import com.indian.iptv.ui.theme.IptvPalette
import androidx.compose.ui.graphics.Color
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

enum class SourceType { M3u, Xtream }

data class SettingsUiState(
    val type: SourceType = SourceType.M3u,
    /** One entry per playlist; the first is the primary. */
    val m3uUrls: List<String> = listOf(DEFAULT_M3U_URL),
    val host: String = "",
    val username: String = "",
    val password: String = "",
    val categoryFilter: String = "",
    val saving: Boolean = false,
    val savedOnce: Boolean = false,
    val validationError: String? = null,
    val refreshing: Boolean = false,
    val refreshError: String? = null,
    val autoRefreshEnabled: Boolean = false,
    val autoRefreshHour: Int = 3,
    val trailersAutoplay: Boolean = true,
    val hardwareAvSync: Boolean = true,
    val frameRateMatching: Boolean = true,
    val parentalPinSet: Boolean = false,
    val playerAspect: String = "FIT",
    val audioLanguage: String = "",
    val subtitleLanguage: String = "",
    val testing: Boolean = false,
    val testResult: SourceTestResult? = null,
    /** Set when a phone just sent the form, so the screen can say so. */
    val filledFromPhone: Boolean = false,
    // ── Appearance ─────────────────────────────────────────────────────
    /** Accent colour as ARGB; drives the whole app's theme. */
    val themeAccent: Int = DEFAULT_THEME_ACCENT,
    /** Whether the liquid-glass layer is active. */
    val glassEnabled: Boolean = DEFAULT_GLASS_ENABLED,
    /** Whether the "Recently Played" rail is shown on the home screen. */
    val recentlyPlayedEnabled: Boolean = DEFAULT_RECENTLY_PLAYED_ENABLED,
    // ── Add-on sources ────────────────────────────────────────────────
    val addonUrls: List<String> = emptyList(),
    val addonsEnabled: Boolean = false,
    val addonBootResolution: Boolean = true,
    val lastAddonResolution: String = "",
    val deadLinks: List<AddonDeadStreamEntity> = emptyList(),
    val addonTesting: Boolean = false,
    val addonTestResult: String? = null,
    val addonsSaved: Boolean = false,
    // ── JioTV-Go source ───────────────────────────────────────────────
    val jioTvGoEnabled: Boolean = false,
    val jioTvGoUrl: String = "",
    val jioTvGoQuality: String = "auto",
    val jioTvGoTesting: Boolean = false,
    val jioTvGoTestResult: String? = null,
    val jioTvGoSaved: Boolean = false,
    // ── Phone remote control ──────────────────────────────────────────
    val remoteControlEnabled: Boolean = true,
    val remoteToken: String = "",
)

/** Language choices offered for audio and subtitles, as ISO 639-1 codes ("" = no preference). */
val LanguageChoices: List<String> = listOf("", "nl", "en", "de", "fr", "es", "it", "tr", "ar", "pl")

/** Aspect-ratio choices, matching the player's AspectMode names. */
val AspectChoices: List<String> = listOf("FIT", "FILL", "ZOOM")

class SettingsViewModel : ViewModel() {

    private val app = IptvApp.get()
    private val _state = MutableStateFlow(SettingsUiState())
    val state: StateFlow<SettingsUiState> = _state.asStateFlow()

    private var initialSource: SourceConfig? = null
    private var initialCategoryFilter: String = ""
    /** True while the user is editing add-on URLs; stored values must not replace them. */
    private var addonUrlsDirty = false
    /** True while the user is editing the JioTV-Go address. */
    private var jioTvGoUrlDirty = false

    init {
        viewModelScope.launch {
            val current = app.settings.sourceConfig.first()
            initialSource = current
            when (current) {
                is SourceConfig.M3u -> _state.update {
                    it.copy(type = SourceType.M3u, m3uUrls = current.urls)
                }
                is SourceConfig.Xtream -> _state.update {
                    it.copy(
                        type = SourceType.Xtream,
                        host = current.host,
                        username = current.username,
                        password = current.password,
                    )
                }
                null -> Unit
            }
            initialCategoryFilter = app.settings.categoryFilter.first()
            _state.update {
                it.copy(
                    categoryFilter = initialCategoryFilter,
                    autoRefreshEnabled = app.settings.autoRefreshEnabled.first(),
                    autoRefreshHour = app.settings.autoRefreshHour.first(),
                    trailersAutoplay = app.settings.trailersAutoplay.first(),
                    hardwareAvSync = app.settings.hardwareAvSync.first(),
                    frameRateMatching = app.settings.frameRateMatching.first(),
                    parentalPinSet = app.settings.parentalPin.first().isNotEmpty(),
                    playerAspect = app.settings.playerAspect.first(),
                    audioLanguage = app.settings.preferredAudioLanguage.first(),
                    subtitleLanguage = app.settings.preferredSubtitleLanguage.first(),
                )
            }
            // Only after the stored values are in: a phone submission must win over them.
            PhoneSetupServer.submission
                .filterNotNull()
                .onEach { applyPhoneSubmission(it) }
                .launchIn(viewModelScope)
        }
        app.refreshUseCase.refreshing
            .onEach { r -> _state.update { it.copy(refreshing = r) } }
            .launchIn(viewModelScope)
        app.refreshUseCase.lastError
            .onEach { e -> _state.update { it.copy(refreshError = e) } }
            .launchIn(viewModelScope)

        // Appearance: the accent colour and the glass layer are applied to the live
        // palette straight away, so the Settings screen previews the change and every
        // other screen picks it up on the next frame.
        app.settings.themeAccent
            .onEach { argb ->
                val color = Color(argb)
                IptvPalette.setAccent(color)
                _state.update { it.copy(themeAccent = argb) }
            }
            .launchIn(viewModelScope)
        app.settings.glassEnabled
            .onEach { enabled ->
                IptvPalette.setGlassEnabled(enabled)
                _state.update { it.copy(glassEnabled = enabled) }
            }
            .launchIn(viewModelScope)
        app.settings.recentlyPlayedEnabled
            .onEach { enabled ->
                _state.update { it.copy(recentlyPlayedEnabled = enabled) }
            }
            .launchIn(viewModelScope)

        // Phone remote control: the switch and the token the phone needs.
        app.settings.remoteControlEnabled
            .onEach { v -> _state.update { it.copy(remoteControlEnabled = v) } }
            .launchIn(viewModelScope)
        app.settings.remoteToken
            .onEach { v -> _state.update { it.copy(remoteToken = v) } }
            .launchIn(viewModelScope)

        // JioTV-Go: the typed address wins over the stored one until it is saved.
        app.settings.jioTvGoUrl
            .onEach { url ->
                if (!jioTvGoUrlDirty) _state.update { it.copy(jioTvGoUrl = url) }
            }
            .launchIn(viewModelScope)
        app.settings.jioTvGoEnabled
            .onEach { v -> _state.update { it.copy(jioTvGoEnabled = v) } }
            .launchIn(viewModelScope)
        app.settings.jioTvGoQuality
            .onEach { v -> _state.update { it.copy(jioTvGoQuality = v) } }
            .launchIn(viewModelScope)

        // Add-on sources + persistent dead-link list.
        app.settings.addonUrls
            .onEach { urls ->
                // DataStore re-emits after every write. Unsaved typed URLs must win,
                // otherwise pressing Test/Save can silently restore old stored URLs.
                if (!addonUrlsDirty) {
                    _state.update { it.copy(addonUrls = urls.ifEmpty { listOf("") }) }
                }
            }
            .launchIn(viewModelScope)
        app.settings.addonsEnabled
            .onEach { v -> _state.update { it.copy(addonsEnabled = v) } }
            .launchIn(viewModelScope)
        app.settings.addonBootResolution
            .onEach { v -> _state.update { it.copy(addonBootResolution = v) } }
            .launchIn(viewModelScope)
        app.settings.lastAddonResolution
            .onEach { v -> _state.update { it.copy(lastAddonResolution = v) } }
            .launchIn(viewModelScope)
        app.database.channelDao().observeDeadAddonStreams()
            .onEach { v -> _state.update { it.copy(deadLinks = v) } }
            .launchIn(viewModelScope)
        app.addonBootResolver.state
            .onEach { s ->
                if (s.running) {
                    _state.update {
                        it.copy(lastAddonResolution = "${s.working} working · ${s.dead} dead · ${s.done}/${s.total} checked")
                    }
                }
            }
            .launchIn(viewModelScope)
    }

    private fun applyPhoneSubmission(sub: PhoneSetupServer.Submission) {
        PhoneSetupServer.consume()
        _state.update { state ->
            val base = if (sub.type.equals("m3u", ignoreCase = true)) {
                // Every line of the form is a playlist. Only replace the list when the
                // submission actually carried some — an add-on-only form must not wipe
                // the playlists that are already configured.
                val submitted = sub.m3uUrls.ifEmpty {
                    listOf(sub.m3uUrl).filter { it.isNotBlank() }
                }
                state.copy(
                    type = SourceType.M3u,
                    m3uUrls = if (submitted.isNotEmpty()) submitted else state.m3uUrls,
                )
            } else {
                state.copy(
                    type = SourceType.Xtream,
                    host = sub.host,
                    username = sub.username,
                    password = sub.password,
                )
            }
            // Add-on URLs are independent of the primary source type and can be sent
            // alongside either M3U or Xtream from the same QR form.
            if (sub.addonUrls.isNotEmpty()) {
                addonUrlsDirty = true
                base.copy(
                    addonUrls = sub.addonUrls,
                    addonsEnabled = true,
                    filledFromPhone = true,
                    validationError = null,
                    testResult = null,
                )
            } else {
                base.copy(filledFromPhone = true, validationError = null, testResult = null)
            }
        }
        val addonUrls = sub.addonUrls
        if (addonUrls.isNotEmpty()) {
            viewModelScope.launch {
                app.settings.setAddonUrls(addonUrls)
                app.settings.setAddonsEnabled(true)
                addonUrlsDirty = false
                _state.update { it.copy(addonUrls = addonUrls) }
            }
        }
    }

    fun setType(type: SourceType) { _state.update { it.copy(type = type, validationError = null, testResult = null) } }
    fun setM3uUrl(index: Int, value: String) {
        _state.update { state ->
            val urls = state.m3uUrls.toMutableList()
            if (index !in urls.indices) return@update state
            urls[index] = value
            state.copy(m3uUrls = urls, validationError = null)
        }
    }

    fun addM3uUrl() {
        _state.update { it.copy(m3uUrls = it.m3uUrls + "", validationError = null) }
    }

    fun removeM3uUrl(index: Int) {
        _state.update { state ->
            val urls = state.m3uUrls.toMutableList()
            if (index !in urls.indices) return@update state
            urls.removeAt(index)
            state.copy(
                // Keep at least one editable row so the field never disappears.
                m3uUrls = urls.ifEmpty { listOf("") },
                validationError = null,
            )
        }
    }
    fun setHost(v: String) { _state.update { it.copy(host = v, validationError = null) } }
    fun setUsername(v: String) { _state.update { it.copy(username = v, validationError = null) } }
    fun setPassword(v: String) { _state.update { it.copy(password = v, validationError = null) } }
    fun setCategoryFilter(v: String) { _state.update { it.copy(categoryFilter = v) } }

    /** Validated source from the form fields, or null after setting a validation error. */
    private fun buildSource(): SourceConfig? {
        val s = _state.value
        return when (s.type) {
            SourceType.M3u -> {
                val urls = s.m3uUrls.mapNotNull { normaliseUrl(it) }
                if (urls.isEmpty()) {
                    fail(R.string.settings_invalid_m3u)
                    return null
                }
                SourceConfig.M3u(urls)
            }
            SourceType.Xtream -> {
                val host = normaliseUrl(s.host) ?: run { fail(R.string.settings_invalid_host); return null }
                if (s.username.isBlank()) { fail(R.string.settings_invalid_user); return null }
                SourceConfig.Xtream(host.trimEnd('/'), s.username.trim(), s.password)
            }
        }
    }

    fun testConnection() {
        if (_state.value.testing) return
        val source = buildSource() ?: return
        _state.update { it.copy(testing = true, testResult = null, validationError = null) }
        viewModelScope.launch {
            val result = SourceTester.test(source)
            _state.update { it.copy(testing = false, testResult = result) }
        }
    }

    fun setTrailersAutoplay(enabled: Boolean) {
        _state.update { it.copy(trailersAutoplay = enabled) }
        viewModelScope.launch { app.settings.setTrailersAutoplay(enabled) }
    }

    fun setParentalPin(pin: String) {
        _state.update { it.copy(parentalPinSet = pin.isNotEmpty()) }
        viewModelScope.launch { app.settings.setParentalPin(pin) }
    }

    fun setFrameRateMatching(enabled: Boolean) {
        _state.update { it.copy(frameRateMatching = enabled) }
        viewModelScope.launch { app.settings.setFrameRateMatching(enabled) }
    }

    fun setHardwareAvSync(enabled: Boolean) {
        _state.update { it.copy(hardwareAvSync = enabled) }
        viewModelScope.launch { app.settings.setHardwareAvSync(enabled) }
    }

    /** Re-tints the app around a new accent colour. */
    fun setThemeAccent(argb: Int) {
        _state.update { it.copy(themeAccent = argb) }
        IptvPalette.setAccent(Color(argb))
        viewModelScope.launch { app.settings.setThemeAccent(argb) }
    }

    /** Turns the liquid-glass layer on or off. */
    fun setGlassEnabled(enabled: Boolean) {
        _state.update { it.copy(glassEnabled = enabled) }
        IptvPalette.setGlassEnabled(enabled)
        viewModelScope.launch { app.settings.setGlassEnabled(enabled) }
    }

    /** Shows or hides the "Recently Played" rail on the home screen. */
    fun setRecentlyPlayedEnabled(enabled: Boolean) {
        _state.update { it.copy(recentlyPlayedEnabled = enabled) }
        viewModelScope.launch { app.settings.setRecentlyPlayedEnabled(enabled) }
    }

    fun cycleAspect() {
        val next = AspectChoices[(AspectChoices.indexOf(_state.value.playerAspect) + 1).mod(AspectChoices.size)]
        _state.update { it.copy(playerAspect = next) }
        viewModelScope.launch { app.settings.setPlayerAspect(next) }
    }

    fun cycleAudioLanguage() {
        val next = LanguageChoices[(LanguageChoices.indexOf(_state.value.audioLanguage) + 1).mod(LanguageChoices.size)]
        _state.update { it.copy(audioLanguage = next) }
        viewModelScope.launch { app.settings.setPreferredAudioLanguage(next) }
    }

    /** Cycles no preference → off → each language. */
    fun cycleSubtitleLanguage() {
        val options = listOf("", "off") + LanguageChoices.drop(1)
        val next = options[(options.indexOf(_state.value.subtitleLanguage) + 1).mod(options.size)]
        _state.update { it.copy(subtitleLanguage = next) }
        viewModelScope.launch { app.settings.setPreferredSubtitleLanguage(next) }
    }

    fun save(onDone: () -> Unit) {
        val s = _state.value
        val newSource: SourceConfig = buildSource() ?: return
        viewModelScope.launch {
            _state.update { it.copy(saving = true, validationError = null) }
            when (newSource) {
                is SourceConfig.M3u -> app.settings.saveM3uUrls(newSource.urls)
                is SourceConfig.Xtream ->
                    app.settings.saveXtream(newSource.host, newSource.username, newSource.password)
            }
            val filterChanged = s.categoryFilter.trim() != initialCategoryFilter.trim()
            if (filterChanged) app.settings.setCategoryFilter(s.categoryFilter)
            // A new source (or filter) makes the cached catalogue wrong; refresh right away
            // instead of waiting for the 6h staleness check on the home screen.
            if (newSource != initialSource || filterChanged) {
                initialSource = newSource
                initialCategoryFilter = s.categoryFilter.trim()
                app.appScope.launch { app.refreshUseCase() }
            }
            _state.update { it.copy(saving = false, savedOnce = true) }
            onDone()
        }
    }

    private fun fail(messageRes: Int) {
        _state.update { it.copy(validationError = app.getString(messageRes)) }
    }

    fun setAutoRefreshEnabled(enabled: Boolean) {
        _state.update { it.copy(autoRefreshEnabled = enabled) }
        viewModelScope.launch { app.settings.setAutoRefreshEnabled(enabled) }
    }

    /** Cycles 0..23 for both buttons so remote-only users can reach any hour in ≤12 presses. */
    fun bumpAutoRefreshHour(delta: Int) {
        val next = ((_state.value.autoRefreshHour + delta) % 24 + 24) % 24
        _state.update { it.copy(autoRefreshHour = next) }
        viewModelScope.launch { app.settings.setAutoRefreshHour(next) }
    }

    fun refreshNow() {
        if (_state.value.refreshing) return
        app.appScope.launch { app.refreshUseCase() }
    }

    // ── Add-on sources ────────────────────────────────────────────────

    fun setAddonUrl(index: Int, value: String) {
        addonUrlsDirty = true
        _state.update { state ->
            val urls = state.addonUrls.toMutableList()
            if (index !in urls.indices) return@update state
            urls[index] = value
            state.copy(addonUrls = urls, addonsSaved = false)
        }
    }

    fun addAddonUrl() {
        addonUrlsDirty = true
        _state.update { it.copy(addonUrls = it.addonUrls + "", addonsSaved = false) }
    }

    fun removeAddonUrl(index: Int) {
        addonUrlsDirty = true
        _state.update { state ->
            val urls = state.addonUrls.toMutableList()
            if (index !in urls.indices) return@update state
            urls.removeAt(index)
            state.copy(addonUrls = urls.ifEmpty { listOf("") }, addonsSaved = false)
        }
    }

    fun setAddonsEnabled(enabled: Boolean) {
        _state.update { it.copy(addonsEnabled = enabled, addonsSaved = false) }
        viewModelScope.launch { app.settings.setAddonsEnabled(enabled) }
    }

    fun setAddonBootResolution(enabled: Boolean) {
        _state.update { it.copy(addonBootResolution = enabled) }
        viewModelScope.launch { app.settings.setAddonBootResolution(enabled) }
    }

    /** Persist the add-on source list and immediately import its catalogues when enabled. */
    fun saveAddons(onDone: () -> Unit = {}) {
        val urls = _state.value.addonUrls.map { it.trim() }.filter { it.isNotBlank() }
        viewModelScope.launch {
            app.settings.setAddonUrls(urls)
            if (urls.isNotEmpty() && !_state.value.addonsEnabled) {
                app.settings.setAddonsEnabled(true)
                _state.update { it.copy(addonsEnabled = true) }
            }
            // Saved now: allow stored values to resync on the next emission.
            addonUrlsDirty = false
            _state.update {
                it.copy(
                    addonUrls = urls.ifEmpty { listOf("") },
                    addonsSaved = true,
                    addonTestResult = null,
                )
            }
            if (urls.isNotEmpty()) app.appScope.launch { app.refreshUseCase(force = true) }
            onDone()
        }
    }

    fun testAddonUrl() {
        val raw = _state.value.addonUrls.firstOrNull { it.isNotBlank() }.orEmpty()
        val addon = StremioAddon.create(raw)
        if (addon == null) {
            _state.update { it.copy(addonTestResult = "Enter a valid http(s) add-on URL") }
            return
        }
        _state.update { it.copy(addonTesting = true, addonTestResult = null) }
        viewModelScope.launch {
            val result = runCatching { addon.manifest() }
                .map { m -> "Reachable · ${m.name} · ${m.catalogs.size} catalogues" }
                .getOrElse { "Unreachable: ${it.message ?: "unknown error"}" }
            _state.update { it.copy(addonTesting = false, addonTestResult = result) }
        }
    }

    fun resolveAddonStreamsNow() {
        app.appScope.launch { app.addonBootResolver.resolveAll() }
    }

    fun retestDeadLink(url: String) {
        app.appScope.launch { app.addonStreamResolver.retest(url) }
    }

    fun removeDeadLink(url: String) {
        app.appScope.launch { app.addonStreamResolver.unmarkDead(url) }
    }

    fun clearDeadLinks() {
        app.appScope.launch { app.addonStreamResolver.clearDead() }
    }

    // ── Phone remote control ──────────────────────────────────────────

    fun setRemoteControlEnabled(enabled: Boolean) {
        _state.update { it.copy(remoteControlEnabled = enabled) }
        app.setRemoteControlEnabled(enabled)
    }

    // ── JioTV-Go source ───────────────────────────────────────────────

    fun setJioTvGoUrl(value: String) {
        jioTvGoUrlDirty = true
        _state.update { it.copy(jioTvGoUrl = value, jioTvGoSaved = false) }
    }

    fun setJioTvGoEnabled(enabled: Boolean) {
        _state.update { it.copy(jioTvGoEnabled = enabled, jioTvGoSaved = false) }
        viewModelScope.launch {
            app.settings.setJioTvGoEnabled(enabled)
            // Switching the source off removes its channels on the next refresh;
            // switching it on imports them straight away.
            app.appScope.launch { app.refreshUseCase(force = true) }
        }
    }

    fun cycleJioTvGoQuality() {
        val qualities = com.indian.iptv.data.jiotv.JioTvGo.qualities
        val current = _state.value.jioTvGoQuality
        val next = qualities[(qualities.indexOf(current) + 1).mod(qualities.size)]
        _state.update { it.copy(jioTvGoQuality = next, jioTvGoSaved = false) }
        viewModelScope.launch { app.settings.setJioTvGoQuality(next) }
    }

    /** Persist the server address and import its channels when the source is on. */
    fun saveJioTvGo() {
        val raw = _state.value.jioTvGoUrl.trim()
        val base = com.indian.iptv.data.jiotv.JioTvGo.normalize(raw)
        if (raw.isNotEmpty() && base == null) {
            _state.update { it.copy(jioTvGoTestResult = "Enter a valid http(s) server address") }
            return
        }
        viewModelScope.launch {
            app.settings.setJioTvGoUrl(base.orEmpty())
            jioTvGoUrlDirty = false
            _state.update {
                it.copy(jioTvGoUrl = base.orEmpty(), jioTvGoSaved = true, jioTvGoTestResult = null)
            }
            if (base != null && !_state.value.jioTvGoEnabled) {
                app.settings.setJioTvGoEnabled(true)
                _state.update { it.copy(jioTvGoEnabled = true) }
            }
            app.appScope.launch { app.refreshUseCase(force = true) }
        }
    }

    /** Reads the channel list once and reports how many channels the server offers. */
    fun testJioTvGo() {
        val base = com.indian.iptv.data.jiotv.JioTvGo.normalize(_state.value.jioTvGoUrl)
        if (base == null) {
            _state.update { it.copy(jioTvGoTestResult = "Enter a valid http(s) server address") }
            return
        }
        _state.update { it.copy(jioTvGoTesting = true, jioTvGoTestResult = null) }
        viewModelScope.launch {
            val result = runCatching { com.indian.iptv.data.jiotv.JioTvGo.channels(base) }
                .map { "Reachable · ${it.size} channels" }
                .getOrElse { "Unreachable: ${it.message ?: "unknown error"}" }
            _state.update { it.copy(jioTvGoTesting = false, jioTvGoTestResult = result) }
        }
    }

    private companion object {
        /** Adds `http://` when the scheme is missing; null when the result isn't a valid URL. */
        fun normaliseUrl(raw: String): String? {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return null
            val withScheme = if (trimmed.contains("://")) trimmed else "http://$trimmed"
            return withScheme.takeIf { it.toHttpUrlOrNull() != null }
        }
    }
}
