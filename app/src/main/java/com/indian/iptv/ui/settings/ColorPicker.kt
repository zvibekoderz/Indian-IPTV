package com.indian.iptv.ui.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.indian.iptv.R
import com.indian.iptv.ui.theme.FocusStyle
import com.indian.iptv.ui.theme.IptvPalette
import com.indian.iptv.ui.theme.StremioColors
import com.indian.iptv.ui.theme.tvFocus
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * A remote-friendly colour picker for the app's accent colour.
 *
 * Stremio clients let the user recolour everything purple, and that is exactly what this
 * picker does for our app: the chosen accent drives every highlight in the app. Because the
 * picker lives on a TV it is built for a D-pad, not a finger:
 *
 *  - a row of one-tap preset swatches (Stremio's own palette first),
 *  - a **hue** strip: LEFT/RIGHT walks through the colour wheel,
 *  - a **shade** strip: LEFT/RIGHT darkens or lightens the current hue.
 */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun ThemeColorPicker(
    accent: Int,
    onAccent: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val current = Color(accent)
    var hue by remember { mutableFloatStateOf(0f) }
    var saturation by remember { mutableFloatStateOf(0f) }
    var value by remember { mutableFloatStateOf(0f) }
    // Re-seed the working HSV values whenever the stored colour changes underneath us —
    // for example after a preset swatch was pressed. The hue and shade strips emit
    // exactly the HSV they are showing, so re-seeding is a no-op while they are in use.
    LaunchedEffect(accent) {
        val (h, s, v) = colorToHsv(Color(accent))
        hue = h
        saturation = s
        value = v
    }
    val spectrum = remember { hueSpectrum() }

    Column(modifier = modifier.width(720.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .background(current)
                    .border(BorderStroke(2.dp, Color.White.copy(alpha = 0.55f)), CircleShape),
            )
            Spacer(Modifier.width(14.dp))
            Column {
                Text(
                    text = stringResource(R.string.settings_accent_title),
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = IptvPalette.TextPrimary,
                )
                Text(
                    text = "#%06X".format(accent and 0xFFFFFF),
                    style = MaterialTheme.typography.bodySmall,
                    color = IptvPalette.TextSecondary,
                )
            }
        }

        // ── Presets ────────────────────────────────────────────────────────
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            StremioColors.Presets.forEach { preset ->
                val argb = preset.toArgb()
                val selected = argb == accent
                var focused by remember { mutableStateOf(false) }
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(CircleShape)
                        .background(preset)
                        .border(
                            BorderStroke(if (selected) 3.dp else 1.dp, Color.White.copy(alpha = if (selected) 0.95f else 0.30f)),
                            CircleShape,
                        )
                        .focusable()
                        .onFocusChanged { focused = it.isFocused }
                        .tvFocus(focused, CircleShape, FocusStyle.ChipScale)
                        .onPreviewKeyEvent { event ->
                            if (event.nativeKeyEvent.action != android.view.KeyEvent.ACTION_DOWN) {
                                return@onPreviewKeyEvent false
                            }
                            if (event.nativeKeyEvent.keyCode == android.view.KeyEvent.KEYCODE_DPAD_CENTER ||
                                event.nativeKeyEvent.keyCode == android.view.KeyEvent.KEYCODE_ENTER
                            ) {
                                onAccent(argb)
                                true
                            } else {
                                false
                            }
                        },
                )
            }
        }

        // ── Hue strip ──────────────────────────────────────────────────────
        ColorStrip(
            label = stringResource(R.string.settings_accent_hue),
            brush = Brush.horizontalGradient(spectrum),
            marker = hsvToColor(hue, saturation.coerceAtLeast(0.35f), 1f),
            onStep = { delta ->
                hue = wrapHue(hue + delta * 4f)
                onAccent(hsvToColor(hue, saturation.coerceAtLeast(0.35f), value.coerceAtLeast(0.45f)).toArgb())
            },
        )

        // ── Shade strip ────────────────────────────────────────────────────
        ColorStrip(
            label = stringResource(R.string.settings_accent_shade),
            brush = Brush.horizontalGradient(
                listOf(
                    hsvToColor(hue, saturation.coerceAtLeast(0.35f), 0.12f),
                    hsvToColor(hue, saturation.coerceAtLeast(0.35f), 0.55f),
                    hsvToColor(hue, saturation.coerceAtLeast(0.35f), 1f),
                ),
            ),
            marker = current,
            onStep = { delta ->
                value = (value + delta * 0.06f).coerceIn(0.12f, 1f)
                onAccent(hsvToColor(hue, saturation.coerceAtLeast(0.35f), value).toArgb())
            },
        )

        Text(
            text = stringResource(R.string.settings_accent_hint),
            style = MaterialTheme.typography.labelSmall,
            color = IptvPalette.TextTertiary,
        )
    }
}

/**
 * A focusable horizontal strip that reports left/right steps.
 *
 * The strip is a plain focusable box rather than a Material slider so it can carry a
 * colour gradient and a marker without fighting the tv-material widget styling.
 */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun ColorStrip(
    label: String,
    brush: Brush,
    marker: Color,
    onStep: (Float) -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = IptvPalette.TextSecondary,
        )
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(28.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(brush)
                .border(
                    BorderStroke(if (focused) 2.dp else 1.dp, Color.White.copy(alpha = if (focused) 0.9f else 0.25f)),
                    RoundedCornerShape(14.dp),
                )
                .focusable()
                .onFocusChanged { focused = it.isFocused }
                .onPreviewKeyEvent { event ->
                    if (event.nativeKeyEvent.action != android.view.KeyEvent.ACTION_DOWN) {
                        return@onPreviewKeyEvent false
                    }
                    when (event.nativeKeyEvent.keyCode) {
                        android.view.KeyEvent.KEYCODE_DPAD_LEFT -> {
                            onStep(-1f)
                            true
                        }
                        android.view.KeyEvent.KEYCODE_DPAD_RIGHT -> {
                            onStep(1f)
                            true
                        }
                        else -> false
                    }
                },
        ) {
            Box(
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .padding(start = 6.dp)
                    .size(16.dp)
                    .clip(CircleShape)
                    .background(marker)
                    .border(BorderStroke(2.dp, Color.White), CircleShape),
            )
        }
    }
}

/** The classic hue wheel as a horizontal gradient. */
private fun hueSpectrum(): List<Color> = listOf(
    Color(0xFFFF0000), Color(0xFFFF00FF), Color(0xFF0000FF),
    Color(0xFF00FFFF), Color(0xFF00FF00), Color(0xFFFFFF00),
    Color(0xFFFF0000),
)

private fun wrapHue(hue: Float): Float {
    val h = hue % 360f
    return if (h < 0f) h + 360f else h
}

/** Converts an HSV triple to an opaque colour. */
internal fun hsvToColor(hue: Float, saturation: Float, value: Float): Color {
    val h = wrapHue(hue)
    val s = saturation.coerceIn(0f, 1f)
    val v = value.coerceIn(0f, 1f)
    val c = v * s
    val x = c * (1f - abs((h / 60f) % 2f - 1f))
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
        alpha = 1f,
    )
}

/** Converts a colour to an HSV triple (hue in degrees, saturation and value in 0..1). */
internal fun colorToHsv(color: Color): Triple<Float, Float, Float> {
    val r = color.red
    val g = color.green
    val b = color.blue
    val max = max(r, max(g, b))
    val min = min(r, min(g, b))
    val delta = max - min
    val hue = when {
        delta == 0f -> 0f
        max == r -> 60f * (((g - b) / delta) % 6f)
        max == g -> 60f * (((b - r) / delta) + 2f)
        else -> 60f * (((r - g) / delta) + 4f)
    }
    val sat = if (max == 0f) 0f else delta / max
    return Triple(wrapHue(hue), sat, max)
}
