package com.indian.iptv.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Typography
import androidx.tv.material3.darkColorScheme
import androidx.compose.material3.MaterialTheme as M3MaterialTheme
import androidx.compose.material3.darkColorScheme as m3DarkColorScheme

/**
 * Official Stremio palette, taken from github.com/Stremio/stremio-colors.
 *
 * Stremio's clients are built around a muted violet: a near-black purple background,
 * slightly lighter violet surfaces, and a vivid purple accent for anything the user can
 * act on. We reuse those tokens so the app reads as "Stremio" at a glance instead of the
 * generic red-on-black it used to be.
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
    val Surface = Color(0xFFBFBFBF)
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

/**
 * The full set of colours the app paints with.
 *
 * Only [accent] is user-configurable; the soft/deep variants are derived from it so a
 * single pick in Settings re-tints highlights, glows, focus rings and the ambient
 * backdrop at once. The neutral tokens are the Stremio surfaces and stay put.
 */
@Immutable
data class IptvColors(
    val accent: Color = StremioColors.Purple,
    val accentSoft: Color = StremioColors.PrimaryVariant,
    val accentDeep: Color = Color(0xFF3E274E),
    val backgroundDeep: Color = Color(0xFF151327),
    val backgroundLift: Color = Color(0xFF1E1B36),
    val surfaceLift: Color = StremioColors.Background,
    val surfaceElevated: Color = Color(0xFF373452),
    val textPrimary: Color = Color(0xFFF6F5FB),
    val textSecondary: Color = Color(0xFFC7C3DC),
    // Lifted from #7A7E8A (~4.0:1 contrast on the old background) to ~6:1 so metadata
    // lines in the detail screens stay legible from the couch.
    val textTertiary: Color = Color(0xFF9A95B5),
)

/** Builds the palette for a given accent colour. */
fun stremioColors(accent: Color = StremioColors.Purple): IptvColors = IptvColors(
    accent = accent,
    accentSoft = accent.mix(Color.White, 0.45f),
    accentDeep = accent.mix(Color.Black, 0.45f),
)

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
 * The app's colour palette.
 *
 * The palette used to be a set of hard-coded constants. Every screen referenced them
 * directly (`IptvPalette.Accent` and friends), so a theme change meant touching ~450
 * call sites. Instead the palette now lives behind a Compose [androidx.compose.runtime.State]:
 * reading any token inside a composable subscribes that composable to palette changes, so
 * picking a new accent in Settings repaints the entire app — rails, cards, overlays, the
 * player, the wizard — without a single call site having to change.
 *
 * Tokens are also read outside compositions (for example when building a colour list);
 * that still works, it simply is not tracked for recomposition there.
 */
object IptvPalette {

    private val _colors = mutableStateOf(stremioColors())
    // The glass layer ships ON: the whole app is built around frosted panels, and a
    // feature the user cannot see is a feature they will report as missing. The
    // "Glass layer" switch in Settings turns it off (and back on) live.
    private val _glassEnabled = mutableStateOf(true)

    /** The live palette. */
    val colors: IptvColors get() = _colors.value

    /** Whether the liquid-glass layer is active. */
    val glassEnabled: Boolean get() = _glassEnabled.value

    /** Re-tints the whole app around a new accent colour. */
    fun setAccent(accent: Color) {
        _colors.value = stremioColors(accent)
    }

    /** Turns the liquid-glass layer on or off. */
    fun setGlassEnabled(enabled: Boolean) {
        _glassEnabled.value = enabled
    }

    val BackgroundDeep: Color get() = colors.backgroundDeep
    val BackgroundLift: Color get() = colors.backgroundLift
    val SurfaceLift: Color get() = colors.surfaceLift
    val SurfaceElevated: Color get() = colors.surfaceElevated
    val Accent: Color get() = colors.accent
    val AccentSoft: Color get() = colors.accentSoft
    val AccentDeep: Color get() = colors.accentDeep
    val TextPrimary: Color get() = colors.textPrimary
    val TextSecondary: Color get() = colors.textSecondary
    val TextTertiary: Color get() = colors.textTertiary
}

// TV-material3 defaults target ~2m viewing; the Formuler sits ~3m from a couch. A 10–15 %
// bump on body / label sizes reads comfortably without overflowing any fixed-size cards.
// Headlines are already large enough — leaving them at defaults avoids hero/rails reflows.
private val TvTypography = Typography(
    bodySmall = TextStyle(fontSize = 15.sp, lineHeight = 20.sp),
    bodyMedium = TextStyle(fontSize = 17.sp, lineHeight = 24.sp),
    bodyLarge = TextStyle(fontSize = 19.sp, lineHeight = 26.sp),
    labelSmall = TextStyle(fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium),
    labelMedium = TextStyle(fontSize = 13.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium),
    labelLarge = TextStyle(fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium),
)

private fun tvScheme(colors: IptvColors) = darkColorScheme(
    primary = colors.accent,
    onPrimary = Color.White,
    primaryContainer = colors.accentDeep,
    onPrimaryContainer = colors.accentSoft,
    secondary = colors.accentSoft,
    onSecondary = Color.White,
    surface = colors.surfaceLift,
    onSurface = colors.textPrimary,
    surfaceVariant = colors.surfaceElevated,
    onSurfaceVariant = colors.textSecondary,
    background = colors.backgroundDeep,
    onBackground = colors.textPrimary,
    border = Color(0x22FFFFFF),
    borderVariant = Color(0x11FFFFFF),
)

// OutlinedTextField (and other compose-material3 widgets) read from the compose-material3
// theme — not the tv-material3 theme we use elsewhere. Without this mirror the text field
// falls back to the default light scheme and input text is nearly invisible on our dark
// background. Mirroring onSurface → white keeps every current and future text input
// readable without per-call-site overrides.
private fun m3Scheme(colors: IptvColors) = m3DarkColorScheme(
    primary = colors.accent,
    onPrimary = Color.White,
    surface = colors.surfaceLift,
    onSurface = Color.White,
    surfaceVariant = colors.surfaceElevated,
    onSurfaceVariant = colors.textSecondary,
    background = colors.backgroundDeep,
    onBackground = Color.White,
)

@Composable
fun IptvTheme(content: @Composable () -> Unit) {
    // Tracked read: a new accent rebuilds both colour schemes and repaints the tree.
    val colors = IptvPalette.colors
    val scheme = remember(colors) { tvScheme(colors) }
    val m3 = remember(colors) { m3Scheme(colors) }
    MaterialTheme(colorScheme = scheme, typography = TvTypography) {
        M3MaterialTheme(colorScheme = m3) {
            CompositionLocalProvider(LocalGlassEnabled provides IptvPalette.glassEnabled) {
                content()
            }
        }
    }
}
