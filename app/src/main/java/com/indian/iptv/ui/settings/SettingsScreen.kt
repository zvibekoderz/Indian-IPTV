package com.indian.iptv.ui.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.tv.material3.Button
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import com.indian.iptv.R
import com.indian.iptv.ui.parental.PinPad
import com.indian.iptv.data.settings.SourceTestResult
import com.indian.iptv.ui.theme.FocusStyle
import com.indian.iptv.ui.theme.IptvPalette
import com.indian.iptv.ui.theme.LocalGlassEnabled
import com.indian.iptv.ui.theme.glassContainerColor
import com.indian.iptv.ui.theme.glassSurface
import com.indian.iptv.ui.theme.tvFocus

@Composable
fun SettingsScreen(
    onSaved: () -> Unit,
    onBack: () -> Unit,
    onOpenProfiles: () -> Unit,
    vm: SettingsViewModel = viewModel(),
) {
    val state by vm.state.collectAsState()
    var pinDialog by remember { mutableStateOf(false) }

    // BACK goes back without saving — matches the "Terug"-labelled button below, so the
    // remote BACK key is no longer a no-op on this screen.
    BackHandler(enabled = true, onBack = onBack)

    Box(modifier = Modifier.fillMaxSize().background(IptvPalette.BackgroundDeep)) {
        // Ambient accent blooms behind the frosted setting rows — without something
        // colourful underneath, translucent panels have nothing to refract and the
        // glass layer reads as flat grey.
        if (LocalGlassEnabled.current) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.radialGradient(
                            colors = listOf(
                                IptvPalette.Accent.copy(alpha = 0.18f),
                                Color.Transparent,
                            ),
                            center = Offset(160f, 80f),
                            radius = 1000f,
                        )
                    )
            )
        }
        // Scrollable: on a 1080p TV (960×540 dp) the lower sections don't fit otherwise.
        Column(
            modifier = Modifier
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 64.dp, vertical = 36.dp),
            verticalArrangement = Arrangement.spacedBy(28.dp),
        ) {
            Text(
                stringResource(R.string.settings_screen_title),
                style = MaterialTheme.typography.headlineLarge.copy(fontWeight = FontWeight.Bold),
                color = IptvPalette.TextPrimary,
            )

            SettingsSection(title = stringResource(R.string.settings_section_source)) {
                SourceSection(state = state, vm = vm, onSaved = onSaved, onBack = onBack)
            }

            SettingsSection(title = "Add-ons") {
                AddonsSection(state = state, vm = vm)
            }

            SettingsSection(title = "JioTV-Go") {
                JioTvGoSection(state = state, vm = vm)
            }

            SettingsSection(title = "Remote control") {
                RemoteControlSection(state = state, vm = vm)
            }

            SettingsSection(title = stringResource(R.string.settings_section_appearance)) {
                Text(
                    stringResource(R.string.settings_theme_title),
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = IptvPalette.TextPrimary,
                )
                Text(
                    stringResource(R.string.settings_theme_body),
                    style = MaterialTheme.typography.bodyMedium,
                    color = IptvPalette.TextSecondary,
                )
                ThemeColorPicker(
                    accent = state.themeAccent,
                    onAccent = vm::setThemeAccent,
                )
                SwitchRow(
                    title = stringResource(R.string.settings_glass_title),
                    body = stringResource(R.string.settings_glass_body),
                    checked = state.glassEnabled,
                    onToggle = { vm.setGlassEnabled(!state.glassEnabled) },
                )
                SwitchRow(
                    title = stringResource(R.string.settings_recently_played_title),
                    body = stringResource(R.string.settings_recently_played_body),
                    checked = state.recentlyPlayedEnabled,
                    onToggle = { vm.setRecentlyPlayedEnabled(!state.recentlyPlayedEnabled) },
                )
            }

            SettingsSection(title = stringResource(R.string.settings_section_display)) {
                SwitchRow(
                    title = stringResource(R.string.settings_trailers_title),
                    body = stringResource(R.string.settings_trailers_body),
                    checked = state.trailersAutoplay,
                    onToggle = { vm.setTrailersAutoplay(!state.trailersAutoplay) },
                )
                SwitchRow(
                    title = stringResource(R.string.settings_av_sync_title),
                    body = stringResource(R.string.settings_av_sync_body),
                    checked = state.hardwareAvSync,
                    onToggle = { vm.setHardwareAvSync(!state.hardwareAvSync) },
                )
                SwitchRow(
                    title = stringResource(R.string.settings_afr_title),
                    body = stringResource(R.string.settings_afr_body),
                    checked = state.frameRateMatching,
                    onToggle = { vm.setFrameRateMatching(!state.frameRateMatching) },
                )
                ChoiceRow(
                    title = stringResource(R.string.settings_aspect_title),
                    value = aspectLabel(state.playerAspect),
                    onClick = vm::cycleAspect,
                )
                ChoiceRow(
                    title = stringResource(R.string.settings_audio_lang_title),
                    value = languageLabel(state.audioLanguage),
                    onClick = vm::cycleAudioLanguage,
                )
                ChoiceRow(
                    title = stringResource(R.string.settings_subtitle_lang_title),
                    value = languageLabel(state.subtitleLanguage),
                    onClick = vm::cycleSubtitleLanguage,
                )
            }

            SettingsSection(title = stringResource(R.string.settings_section_refresh)) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Button(onClick = { vm.refreshNow() }) {
                        Text(
                            if (state.refreshing) stringResource(R.string.status_refreshing)
                            else stringResource(R.string.settings_refresh_now),
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                        )
                    }
                    if (state.refreshing) {
                        androidx.compose.material3.CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                        )
                    }
                    if (state.refreshError != null && !state.refreshing) {
                        Text(
                            text = state.refreshError ?: "",
                            style = MaterialTheme.typography.bodySmall,
                            color = IptvPalette.Accent,
                        )
                    }
                }
                Text(
                    stringResource(R.string.settings_refresh_body),
                    style = MaterialTheme.typography.bodySmall,
                    color = IptvPalette.TextSecondary,
                )
                SwitchRow(
                    title = stringResource(R.string.settings_auto_refresh_title),
                    body = stringResource(R.string.settings_auto_refresh_body),
                    checked = state.autoRefreshEnabled,
                    onToggle = { vm.setAutoRefreshEnabled(!state.autoRefreshEnabled) },
                )
                if (state.autoRefreshEnabled) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Button(onClick = { vm.bumpAutoRefreshHour(-1) }) {
                            Text(stringResource(R.string.settings_auto_refresh_hour_prev))
                        }
                        Text(
                            stringResource(R.string.settings_auto_refresh_hour, state.autoRefreshHour),
                            style = MaterialTheme.typography.titleMedium,
                            color = IptvPalette.TextPrimary,
                        )
                        Button(onClick = { vm.bumpAutoRefreshHour(1) }) {
                            Text(stringResource(R.string.settings_auto_refresh_hour_next))
                        }
                    }
                }
            }

            SettingsSection(title = stringResource(R.string.profiles_title)) {
                Text(
                    stringResource(R.string.profiles_body),
                    style = MaterialTheme.typography.bodyMedium,
                    color = IptvPalette.TextSecondary,
                )
                Button(onClick = onOpenProfiles) {
                    Text(
                        stringResource(R.string.profiles_manage),
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                    )
                }
                ChoiceRow(
                    title = stringResource(R.string.settings_pin_title),
                    value = stringResource(if (state.parentalPinSet) R.string.settings_pin_set else R.string.settings_pin_unset),
                    onClick = { pinDialog = true },
                )
                Text(
                    stringResource(R.string.settings_pin_body),
                    style = MaterialTheme.typography.bodySmall,
                    color = IptvPalette.TextSecondary,
                )
                if (state.parentalPinSet) {
                    Button(onClick = { vm.setParentalPin("") }) {
                        Text(
                            stringResource(R.string.settings_pin_remove),
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                        )
                    }
                }
            }

            // About + required attributions. The TMDB disclaimer wording is dictated by
            // their API terms of use.
            SettingsSection(title = stringResource(R.string.about_title)) {
                listOf(
                    R.string.about_open_source,
                    R.string.about_tmdb_credit,
                    R.string.about_tmdb_disclaimer,
                    R.string.about_formuler_disclaimer,
                ).forEach { res ->
                    Text(
                        stringResource(res),
                        style = MaterialTheme.typography.bodySmall,
                        color = IptvPalette.TextSecondary,
                    )
                }
            }
        }
        if (pinDialog) {
            PinPad(
                title = stringResource(R.string.pin_new),
                error = null,
                onComplete = { pin ->
                    vm.setParentalPin(pin)
                    pinDialog = false
                },
                onCancel = { pinDialog = false },
            )
        }
    }
}

@Composable
private fun SourceSection(
    state: SettingsUiState,
    vm: SettingsViewModel,
    onSaved: () -> Unit,
    onBack: () -> Unit,
) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        SegmentPill(
            label = stringResource(R.string.settings_source_m3u),
            selected = state.type == SourceType.M3u,
            onClick = { vm.setType(SourceType.M3u) },
        )
        SegmentPill(
            label = stringResource(R.string.settings_source_xtream),
            selected = state.type == SourceType.Xtream,
            onClick = { vm.setType(SourceType.Xtream) },
        )
    }
    if (state.filledFromPhone) {
        Text(
            stringResource(R.string.phone_setup_received),
            style = MaterialTheme.typography.bodyMedium,
            color = IptvPalette.AccentSoft,
        )
    }
    when (state.type) {
        SourceType.M3u -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            state.m3uUrls.forEachIndexed { index, url ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedTextField(
                        value = url,
                        onValueChange = { vm.setM3uUrl(index, it) },
                        label = {
                            androidx.compose.material3.Text(
                                stringResource(
                                    if (index == 0) R.string.settings_m3u_url
                                    else R.string.settings_m3u_extra,
                                ),
                            )
                        },
                        singleLine = true,
                        modifier = Modifier.width(600.dp),
                    )
                    Button(onClick = { vm.removeM3uUrl(index) }) {
                        Text(stringResource(R.string.settings_remove))
                    }
                }
            }
            Button(onClick = vm::addM3uUrl) {
                Text(stringResource(R.string.settings_add_playlist))
            }
        }
        SourceType.Xtream -> Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedTextField(
                value = state.host,
                onValueChange = vm::setHost,
                label = { androidx.compose.material3.Text(stringResource(R.string.settings_xtream_host)) },
                singleLine = true,
                modifier = Modifier.width(720.dp),
            )
            OutlinedTextField(
                value = state.username,
                onValueChange = vm::setUsername,
                label = { androidx.compose.material3.Text(stringResource(R.string.settings_xtream_user)) },
                singleLine = true,
                modifier = Modifier.width(720.dp),
            )
            OutlinedTextField(
                value = state.password,
                onValueChange = vm::setPassword,
                label = { androidx.compose.material3.Text(stringResource(R.string.settings_xtream_pass)) },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                modifier = Modifier.width(720.dp),
            )
            OutlinedTextField(
                value = state.categoryFilter,
                onValueChange = vm::setCategoryFilter,
                label = { androidx.compose.material3.Text(stringResource(R.string.settings_category_filter)) },
                supportingText = {
                    androidx.compose.material3.Text(stringResource(R.string.settings_category_filter_hint))
                },
                singleLine = true,
                modifier = Modifier.width(720.dp),
            )
        }
    }

    state.validationError?.let {
        Text(text = it, style = MaterialTheme.typography.bodyMedium, color = IptvPalette.Accent)
    }

    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Button(onClick = { vm.save(onSaved) }) { Text(stringResource(R.string.settings_save)) }
        Button(onClick = vm::testConnection) {
            Text(stringResource(if (state.testing) R.string.settings_testing else R.string.settings_test))
        }
        // Label matches BackHandler above — "Terug" is unambiguous about whether edits are
        // saved (they're not).
        Button(onClick = onBack) { Text(stringResource(R.string.detail_back)) }
        if (state.testing) {
            androidx.compose.material3.CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
        }
    }
    state.testResult?.let { TestResultLine(it) }

    Spacer(Modifier.height(4.dp))
    PhoneSetupPanel()
}

@Composable
private fun RemoteControlSection(state: SettingsUiState, vm: SettingsViewModel) {
    Text(
        "Drive this TV from the Indian IPTV Remote phone app on the same Wi-Fi.",
        style = MaterialTheme.typography.bodyMedium,
        color = IptvPalette.TextSecondary,
    )
    SwitchRow(
        title = "Phone remote control",
        body = "Runs a small server on this TV (port 8766) that the phone app talks to.",
        checked = state.remoteControlEnabled,
        onToggle = { vm.setRemoteControlEnabled(!state.remoteControlEnabled) },
    )
    if (state.remoteControlEnabled) {
        val address = remember { com.indian.iptv.data.remotecontrol.RemoteControl.lanAddress() }
        // The QR carries the same two values, so the phone can pair by scanning
        // instead of typing an IP address and a token by hand.
        val payload = remember(address, state.remoteToken) {
            address?.let { "iptvremote://connect?host=$it:8766&token=${state.remoteToken}" }
        }
        val qr = remember(payload) { payload?.let(::encodeQrBitmap) }
        if (qr != null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Image(
                    bitmap = qr,
                    contentDescription = "Scan with the IPTV Remote phone app",
                    filterQuality = FilterQuality.None,
                    modifier = Modifier
                        .size(150.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color.White)
                        .padding(8.dp),
                )
                Spacer(Modifier.width(16.dp))
                Column {
                    Text(
                        "Scan with IPTV Remote",
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = IptvPalette.TextPrimary,
                    )
                    Text(
                        "Point the phone's Scan QR button at this code — it fills in the address and token for you.",
                        style = MaterialTheme.typography.bodySmall,
                        color = IptvPalette.TextSecondary,
                        modifier = Modifier.width(420.dp),
                    )
                }
            }
        }
        Text(
            "Address: ${address ?: "this TV's IP"}:8766",
            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
            color = IptvPalette.TextPrimary,
        )
        Text(
            "Token: ${state.remoteToken}",
            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
            color = IptvPalette.AccentSoft,
        )
        Text(
            "Enter both in the phone app. The token is required, so nobody else on " +
                "your Wi-Fi can change the channel. Keep the app (or the player) open — " +
                "the server runs inside it.",
            style = MaterialTheme.typography.bodySmall,
            color = IptvPalette.TextSecondary,
        )
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun JioTvGoSection(state: SettingsUiState, vm: SettingsViewModel) {
    Text(
        "Import the channels of your own JioTV-Go server into the main UI.",
        style = MaterialTheme.typography.bodyMedium,
        color = IptvPalette.TextSecondary,
    )
    SwitchRow(
        title = "Import JioTV-Go channels",
        body = "The server's channels appear as normal rails, with logos, categories and its programme guide.",
        checked = state.jioTvGoEnabled,
        onToggle = { vm.setJioTvGoEnabled(!state.jioTvGoEnabled) },
    )
    OutlinedTextField(
        value = state.jioTvGoUrl,
        onValueChange = vm::setJioTvGoUrl,
        label = { androidx.compose.material3.Text("JioTV-Go server address") },
        placeholder = { androidx.compose.material3.Text("http://192.168.1.10:5001") },
        singleLine = true,
        modifier = Modifier.width(640.dp),
    )
    ChoiceRow(
        title = "Stream quality",
        value = when (state.jioTvGoQuality) {
            "high" -> "High"
            "medium" -> "Medium"
            "low" -> "Low"
            else -> "Auto"
        },
        onClick = vm::cycleJioTvGoQuality,
    )
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Button(onClick = vm::testJioTvGo) { Text(if (state.jioTvGoTesting) "Testing…" else "Test") }
        Button(onClick = vm::saveJioTvGo) { Text("Save & import") }
    }
    state.jioTvGoTestResult?.let {
        Text(it, style = MaterialTheme.typography.bodySmall, color = IptvPalette.AccentSoft)
    }
    if (state.jioTvGoSaved) {
        Text(
            "Server saved. Channels are importing in the background.",
            style = MaterialTheme.typography.bodySmall,
            color = IptvPalette.AccentSoft,
        )
    }
    Text(
        "JioTV-Go must already be running and signed in with your Jio number. " +
            "Use 127.0.0.1:5001 when it runs on this device, or its LAN address when it runs elsewhere. " +
            "Lower the quality if streams buffer.",
        style = MaterialTheme.typography.bodySmall,
        color = IptvPalette.TextSecondary,
    )
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun AddonsSection(state: SettingsUiState, vm: SettingsViewModel) {
    SwitchRow(
        title = "Import add-ons into main UI",
        body = "Add-on catalogues appear as normal rails alongside M3U/Xtream.",
        checked = state.addonsEnabled,
        onToggle = { vm.setAddonsEnabled(!state.addonsEnabled) },
    )
    SwitchRow(
        title = "Resolve streams on boot",
        body = "Re-probe and upgrade to the best working link in the background. Home opens with the last-known best.",
        checked = state.addonBootResolution,
        onToggle = { vm.setAddonBootResolution(!state.addonBootResolution) },
    )

    state.addonUrls.forEachIndexed { index, url ->
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedTextField(
                value = url,
                onValueChange = { vm.setAddonUrl(index, it) },
                label = {
                    androidx.compose.material3.Text(
                        if (index == 0) "Add-on manifest URL" else "Additional add-on URL",
                    )
                },
                placeholder = { androidx.compose.material3.Text("http://<bridge-ip>:8080/manifest.json") },
                singleLine = true,
                modifier = Modifier.width(640.dp),
            )
            Button(onClick = { vm.removeAddonUrl(index) }) {
                Text(stringResource(R.string.settings_remove))
            }
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Button(onClick = vm::addAddonUrl) { Text("Add add-on URL") }
        Button(onClick = vm::testAddonUrl) { Text(if (state.addonTesting) "Testing…" else "Test") }
        Button(onClick = { vm.saveAddons() }) { Text("Save add-ons") }
        Button(onClick = vm::resolveAddonStreamsNow) { Text("Resolve now") }
    }
    state.addonTestResult?.let {
        Text(it, style = MaterialTheme.typography.bodySmall, color = IptvPalette.AccentSoft)
    }
    if (state.lastAddonResolution.isNotBlank()) {
        Text(
            "Last resolution: ${state.lastAddonResolution}",
            style = MaterialTheme.typography.bodySmall,
            color = IptvPalette.TextSecondary,
        )
    }
    if (state.addonsSaved) {
        Text("Add-on sources saved. Catalogues are importing in the background.",
            style = MaterialTheme.typography.bodySmall, color = IptvPalette.AccentSoft)
    }

    Spacer(Modifier.height(4.dp))
    Text(
        "Dead / non-working links (${state.deadLinks.size})",
        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
        color = IptvPalette.TextPrimary,
    )
    Text(
        "Confirmed-dead links are never used again unless you retest them.",
        style = MaterialTheme.typography.bodySmall,
        color = IptvPalette.TextSecondary,
    )
    state.deadLinks.take(8).forEach { dead ->
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = dead.url.take(90),
                style = MaterialTheme.typography.bodySmall,
                color = IptvPalette.TextPrimary,
                maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                modifier = Modifier.width(480.dp),
            )
            Text(
                text = dead.reason.orEmpty(),
                style = MaterialTheme.typography.bodySmall,
                color = IptvPalette.TextSecondary,
                modifier = Modifier.width(140.dp),
            )
            Button(onClick = { vm.retestDeadLink(dead.url) }) { Text("Retest") }
            Button(onClick = { vm.removeDeadLink(dead.url) }) { Text("Remove") }
        }
    }
    if (state.deadLinks.isNotEmpty()) {
        Button(onClick = vm::clearDeadLinks) { Text("Clear all dead links") }
    }

    Spacer(Modifier.height(8.dp))
    PhoneSetupPanel()
}

@Composable
private fun TestResultLine(result: SourceTestResult) {
    val (text, color) = when (result) {
        is SourceTestResult.Ok -> stringResource(
            R.string.settings_test_ok,
            formatCount(result.live),
            formatCount(result.movies),
            formatCount(result.series),
        ) to IptvPalette.TextPrimary
        is SourceTestResult.Failed -> {
            val reason = when (result.reason) {
                SourceTestResult.Reason.BadLogin -> stringResource(R.string.settings_test_bad_login)
                SourceTestResult.Reason.HostUnreachable -> stringResource(R.string.settings_test_unreachable)
                SourceTestResult.Reason.Timeout -> stringResource(R.string.settings_test_timeout)
                SourceTestResult.Reason.NotAPlaylist -> stringResource(R.string.settings_test_not_playlist)
                SourceTestResult.Reason.HttpError,
                SourceTestResult.Reason.Other,
                -> stringResource(R.string.settings_test_other, result.detail ?: "")
            }
            reason to IptvPalette.Accent
        }
    }
    Text(text = text, style = MaterialTheme.typography.bodyMedium, color = color)
}

private fun formatCount(n: Int): String =
    java.text.NumberFormat.getIntegerInstance(java.util.Locale.getDefault()).format(n)

@Composable
private fun SettingsSection(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
            color = IptvPalette.TextPrimary,
        )
        Box(
            modifier = Modifier
                .width(56.dp)
                .height(3.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(IptvPalette.Accent),
        )
        content()
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
internal fun SwitchRow(title: String, body: String?, checked: Boolean, onToggle: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(12.dp)
    Surface(
        onClick = onToggle,
        shape = ClickableSurfaceDefaults.shape(shape),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = glassContainerColor(IptvPalette.SurfaceLift),
            contentColor = IptvPalette.TextPrimary,
            focusedContainerColor = FocusStyle.Fill,
            focusedContentColor = IptvPalette.TextPrimary,
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
        modifier = Modifier
            .width(720.dp)
            .glassSurface(shape)
            .onFocusChanged { focused = it.isFocused }
            .tvFocus(focused, shape),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 18.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleSmall)
                body?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = IptvPalette.TextSecondary)
                }
            }
            Spacer(Modifier.width(16.dp))
            SwitchVisual(checked)
        }
    }
}

/** Track + thumb drawn in app colours; the whole row is the focus/click target. */
@Composable
private fun SwitchVisual(checked: Boolean) {
    Box(
        modifier = Modifier
            .size(width = 48.dp, height = 26.dp)
            .clip(RoundedCornerShape(999.dp))
            .background(if (checked) IptvPalette.Accent else IptvPalette.SurfaceElevated)
            .padding(3.dp),
        contentAlignment = if (checked) Alignment.CenterEnd else Alignment.CenterStart,
    ) {
        Box(
            modifier = Modifier
                .size(20.dp)
                .clip(RoundedCornerShape(999.dp))
                .background(Color.White),
        )
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun ChoiceRow(title: String, value: String, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(12.dp)
    Surface(
        onClick = onClick,
        shape = ClickableSurfaceDefaults.shape(shape),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = glassContainerColor(IptvPalette.SurfaceLift),
            contentColor = IptvPalette.TextPrimary,
            focusedContainerColor = FocusStyle.Fill,
            focusedContentColor = IptvPalette.TextPrimary,
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
        modifier = Modifier
            .width(720.dp)
            .glassSurface(shape)
            .onFocusChanged { focused = it.isFocused }
            .tvFocus(focused, shape),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 18.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(title, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
            Text(
                text = "$value  ›",
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                color = IptvPalette.AccentSoft,
            )
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun SegmentPill(label: String, selected: Boolean, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(999.dp)
    Surface(
        onClick = onClick,
        shape = ClickableSurfaceDefaults.shape(shape),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = if (selected) IptvPalette.Accent else glassContainerColor(IptvPalette.SurfaceLift),
            contentColor = if (selected) Color.White else IptvPalette.TextSecondary,
            focusedContainerColor = if (selected) IptvPalette.Accent else FocusStyle.Fill,
            focusedContentColor = Color.White,
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
        modifier = Modifier
            .then(if (selected) Modifier else Modifier.glassSurface(shape))
            .onFocusChanged { focused = it.isFocused }
            .tvFocus(focused, shape, FocusStyle.ChipScale),
    ) {
        Text(
            label,
            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
            modifier = Modifier.padding(horizontal = 22.dp, vertical = 10.dp),
        )
    }
}

@Composable
private fun aspectLabel(value: String): String = stringResource(
    when (value) {
        "FILL" -> R.string.player_aspect_fill
        "ZOOM" -> R.string.player_aspect_zoom
        else -> R.string.player_aspect_fit
    },
)

@Composable
private fun languageLabel(code: String): String = when (code) {
    "" -> stringResource(R.string.settings_lang_none)
    "off" -> stringResource(R.string.settings_lang_off)
    else -> java.util.Locale(code).getDisplayLanguage(java.util.Locale.getDefault())
        .replaceFirstChar { it.uppercase() }
}
