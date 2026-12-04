package com.indian.iptv.mobile.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import com.indian.iptv.mobile.data.Settings

/**
 * The mobile app's palette.
 *
 * The colours are Stremio's: a near-black purple background, slightly lighter
 * violet surfaces and one vivid accent for everything the user can act on. The
 * accent is the only user-configurable colour — picking another one in Settings
 * re-tints the whole app.
 */
object StremioColors {

    /** The vivid purple Stremio uses for interactive elements in its own clients. */
    val Purple = Color(0xFF685CEE)

    // stremio-colors tokens
    val Primary = Color(0xFF664181)
    val PrimaryVariant = Color(0xFFA970CD)
    val Secondary = Color(0xFF3B4B81)
    val SecondaryVariant = Color(0xFF8497CD)
    val Background = Color(0xFF2A2843)
    val Accent1 = Color(0xFFFF7070)
    val Accent2 = Color(0xFFE65535)
    val Accent3 = Color(0xFF22B365)
    val Accent4 = Color(0xFF16D998)
    val Accent5 = Color(0xFFFFBA19)

    /** Preset swatches offered by the colour picker in Settings. */
    val Presets: List<Color> = listOf(
        Purple,
        Accent1,
        Accent2,
        Accent3,
        Accent4,
        Accent5,
        SecondaryVariant,
        PrimaryVariant,
    )
}

/** Linear blend between two colours; [amount] 0 = [this], 1 = [other]. */
fun Color.mix(other: Color, amount: Float): Color {
    val t = amount.coerceIn(0f, 1f)
    return Color(
        red = red + (other.red - red) * t,
        green = green + (other.green - green) * t,
        blue = blue + (other.blue - blue) * t,
        alpha = alpha + (other.alpha - alpha) * t,
    )
}

/**
 * The colour as hue (0..360), saturation (0..1) and brightness (0..1).
 *
 * Written out by hand rather than using a platform helper so the conversion
 * behaves identically on every device and can be unit-tested.
 */
fun colorToHsv(color: Color): FloatArray {
    val r = color.red
    val g = color.green
    val b = color.blue
    val max = maxOf(r, g, b)
    val min = minOf(r, g, b)
    val delta = max - min
    var hue = 0f
    when {
        delta == 0f -> hue = 0f
        max == r -> hue = 60f * (((g - b) / delta) % 6f)
        max == g -> hue = 60f * (((b - r) / delta) + 2f)
        else -> hue = 60f * (((r - g) / delta) + 4f)
    }
    if (hue < 0f) hue += 360f
    val saturation = if (max == 0f) 0f else delta / max
    return floatArrayOf(hue, saturation, max)
}

/** The inverse of [colorToHsv]. */
fun hsvToColor(hue: Float, saturation: Float, brightness: Float): Color {
    val h = ((hue % 360f) + 360f) % 360f
    val s = saturation.coerceIn(0f, 1f)
    val v = brightness.coerceIn(0f, 1f)
    val c = v * s
    val x = c * (1f - kotlin.math.abs((h / 60f) % 2f - 1f))
    val m = v - c
    val (r, g, b) = when {
        h < 60f -> Triple(c, x, 0f)
        h < 120f -> Triple(x, c, 0f)
        h < 180f -> Triple(0f, c, x)
        h < 240f -> Triple(0f, x, c)
        h < 300f -> Triple(x, 0f, c)
        else -> Triple(c, 0f, x)
    }
    return Color(
        red = (r + m).coerceIn(0f, 1f),
        green = (g + m).coerceIn(0f, 1f),
        blue = (b + m).coerceIn(0f, 1f),
    )
}

/**
 * The live theme state.
 *
 * SharedPreferences is not observable, so a colour picked in Settings would not
 * repaint the app. The chosen accent and the light/dark mode are therefore kept
 * in Compose state as well; the store remains the source of truth across
 * restarts. Reading [accent] or [mode] inside a composable subscribes that
 * composable to theme changes.
 */
object MobileTheme {

    private val _accent = mutableStateOf(Color(Settings.DEFAULT_THEME_ACCENT))
    private val _mode = mutableStateOf(Settings.THEME_SYSTEM)

    /** The accent every interactive element is painted with. */
    val accent: Color get() = _accent.value

    /** [Settings.THEME_SYSTEM], [Settings.THEME_LIGHT] or [Settings.THEME_DARK]. */
    val mode: Int get() = _mode.value

    /** Re-tints the app around a new accent colour. */
    fun setAccent(argb: Int) {
        val next = Color(argb)
        if (next != _accent.value) _accent.value = next
    }

    /** Switches between "follow the system", light and dark. */
    fun setMode(mode: Int) {
        if (mode != _mode.value) _mode.value = mode
    }

    /** The accent as an ARGB int — the value persisted in the settings store. */
    val accentArgb: Int get() = _accent.value.toArgb()

    /**
     * Loads the persisted accent and mode into the live state.
     *
     * Called once at startup, so the very first frame already uses the colours
     * the user picked, and again whenever Settings saves a new theme.
     */
    fun applyStored(settings: Settings) {
        setAccent(settings.themeAccent)
        setMode(settings.themeMode)
    }
}

/** The neutral tokens the palette is built on; the accent is layered on top. */
@Immutable
data class IptvColors(
    val accent: Color = StremioColors.Purple,
    val backgroundDeep: Color = Color(0xFF151327),
    val backgroundLift: Color = Color(0xFF1E1B36),
    val surfaceLift: Color = Color(0xFF23203C),
    val surfaceElevated: Color = Color(0xFF373452),
    val textPrimary: Color = Color(0xFFF6F5FB),
    val textSecondary: Color = Color(0xFFC7C3DC),
    val textTertiary: Color = Color(0xFF9A95B5),
)

private fun darkScheme(accent: Color) = darkColorScheme(
    primary = accent,
    onPrimary = Color.White,
    primaryContainer = accent.mix(Color.Black, 0.45f),
    onPrimaryContainer = accent.mix(Color.White, 0.45f),
    secondary = StremioColors.PrimaryVariant,
    onSecondary = Color.Black,
    surface = Color(0xFF23203C),
    onSurface = Color(0xFFF6F5FB),
    surfaceVariant = Color(0xFF373452),
    onSurfaceVariant = Color(0xFFC7C3DC),
    background = Color(0xFF151327),
    onBackground = Color(0xFFF6F5FB),
    outline = Color(0xFF6E6A8C),
    outlineVariant = Color(0xFF3A3757),
    error = Color(0xFFFF8A80),
)

private fun lightScheme(accent: Color) = lightColorScheme(
    primary = accent.mix(Color.Black, 0.15f),
    onPrimary = Color.White,
    primaryContainer = accent.mix(Color.White, 0.80f),
    onPrimaryContainer = accent.mix(Color.Black, 0.55f),
    secondary = StremioColors.Secondary,
    onSecondary = Color.White,
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF1A1730),
    surfaceVariant = Color(0xFFE6E3F2),
    onSurfaceVariant = Color(0xFF4A4663),
    background = Color(0xFFF4F2FA),
    onBackground = Color(0xFF1A1730),
    outline = Color(0xFFB4B0C9),
    outlineVariant = Color(0xFFDCD8EA),
    error = Color(0xFFB3261E),
)

/**
 * The app theme.
 *
 * The mode follows the phone by default but can be pinned to light or dark in
 * Settings, and the accent can be changed there as well — both repaint the app
 * immediately, without a restart.
 */
@Composable
fun IptvTheme(content: @Composable () -> Unit) {
    // Tracked reads: a new accent or mode rebuilds the scheme and repaints the tree.
    val accent = MobileTheme.accent
    val mode = MobileTheme.mode

    val systemDark = isSystemInDarkTheme()
    val dark = when (mode) {
        Settings.THEME_DARK -> true
        Settings.THEME_LIGHT -> false
        else -> systemDark
    }
    val scheme = if (dark) darkScheme(accent) else lightScheme(accent)
    MaterialTheme(colorScheme = scheme, content = content)
}
