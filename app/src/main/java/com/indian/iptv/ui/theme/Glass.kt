package com.indian.iptv.ui.theme

import android.os.Build
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Whether the liquid-glass layer is active.
 *
 * Provided by [IptvTheme] and driven by the "Glass layer" switch in Settings. Every glass
 * surface reads it, so flipping the switch re-draws the whole app between frosted panels
 * and plain opaque surfaces.
 */
val LocalGlassEnabled = compositionLocalOf { false }

/**
 * A frosted "liquid glass" panel.
 *
 * The visual recipe mirrors the one used by the GlassLayer module
 * (github.com/Mahmud0808/GlassLayer): a vibrancy tint, a frost layer, a lens-like
 * highlight and a bright rim. GlassLayer itself is a root + LSPosed module that re-skins
 * Android's *system UI*, and its refraction is powered by Kyant0's AndroidLiquidGlass
 * runtime-shader library, which needs a far newer Kotlin/Compose toolchain than this
 * project is built on. So the effect is reproduced natively here instead:
 *
 *  - **vibrancy** — the panel picks up a wash of the accent colour, the way translucent
 *    material over a coloured backdrop does.
 *  - **frost** — a bright, low-opacity wash that lifts the panel off the background.
 *  - **lens** — a diagonal specular highlight across the top-left corner.
 *  - **depth** — the lower-right corner falls away into shadow, which is what makes a
 *    flat rectangle read as a solid pane of glass rather than a tinted overlay.
 *  - **rim** — a gradient border, bright where the light would hit and fading towards
 *    the bottom-right.
 *
 * The result is cheap enough for the Formuler's GPU: no offscreen layers, no shaders, just
 * a couple of gradients and a border per panel.
 *
 * @param fallback colour to paint when the glass layer is switched off. `null` leaves the
 *   surface untouched — use that when the panel is drawn on top of artwork that should
 *   show through either way.
 */
@Composable
fun Modifier.glassSurface(
    shape: Shape = RoundedCornerShape(16.dp),
    /** Base translucency of the frost layer. */
    tint: Color = Color.White.copy(alpha = 0.12f),
    /** Accent colour mixed into the panel for vibrancy. */
    vibrancy: Color = IptvPalette.Accent,
    /** Rim (border) colour. */
    rim: Color = Color.White.copy(alpha = 0.45f),
    /** How strongly the accent bleeds through; 0 = neutral frost, 1 = full accent wash. */
    vibrancyAmount: Float = 0.22f,
    /** Width of the rim. */
    rimWidth: Dp = 1.5.dp,
    /** Background used when the glass layer is off. */
    fallback: Color? = null,
): Modifier {
    if (!LocalGlassEnabled.current) {
        return if (fallback != null) this.clip(shape).background(fallback) else this
    }
    val accentWash = vibrancy.copy(alpha = vibrancyAmount)
    return this
        .clip(shape)
        .drawBehind {
            // Frost + vibrancy. The gradient runs from a bright top-left (where the
            // light hits) through the accent wash into a shadowed bottom-right corner.
            drawRect(
                brush = Brush.linearGradient(
                    colorStops = arrayOf(
                        0f to tint,
                        0.45f to accentWash,
                        1f to Color.Black.copy(alpha = 0.24f),
                    ),
                    start = Offset.Zero,
                    end = Offset(size.width, size.height),
                ),
            )
            // Lens highlight: a soft diagonal sheen in the upper-left, like light
            // catching the edge of a curved pane. Drawn behind the content so text
            // stays crisp.
            drawRect(
                brush = Brush.linearGradient(
                    colorStops = arrayOf(
                        0f to Color.White.copy(alpha = 0.18f),
                        0.4f to Color.White.copy(alpha = 0.05f),
                        0.75f to Color.Transparent,
                    ),
                    start = Offset.Zero,
                    end = Offset(size.width, size.height),
                ),
            )
            // Inner top highlight — the bright lip a curved glass pane catches along
            // its upper edge.
            drawRect(
                brush = Brush.verticalGradient(
                    colorStops = arrayOf(
                        0f to Color.White.copy(alpha = 0.26f),
                        0.35f to Color.Transparent,
                    ),
                    startY = 0f,
                    endY = (size.height * 0.35f).coerceAtLeast(1f),
                ),
            )
        }
        .border(
            BorderStroke(
                rimWidth,
                Brush.linearGradient(
                    colorStops = arrayOf(
                        0f to rim,
                        0.45f to rim.copy(alpha = rim.alpha * 0.55f),
                        1f to vibrancy.copy(alpha = 0.45f),
                    ),
                    start = Offset.Zero,
                    end = Offset.Infinite,
                ),
            ),
            shape,
        )
}

/**
 * Container colour for a surface that should turn into glass while the glass layer is on.
 *
 * Material surfaces draw their own container, which would cover the glass fill underneath,
 * so the container has to become transparent when the layer is active.
 */
@Composable
fun glassContainerColor(base: Color = IptvPalette.SurfaceElevated): Color =
    if (LocalGlassEnabled.current) Color.Transparent else base

/**
 * Background brush for a surface that should turn into glass while the glass layer is on.
 *
 * Returns [off] when the layer is off and a fully transparent brush when it is on — the
 * frosted fill itself is painted by [glassSurface]. Use this for surfaces that need a
 * gradient (rather than a flat colour) in their non-glass state.
 */
@Composable
fun glassBackground(off: Brush): Brush =
    if (LocalGlassEnabled.current) SolidColor(Color.Transparent) else off

/**
 * Glass variant of the player's dark overlay panels.
 *
 * The player draws its panels on top of the video, so the glass recipe uses a dark base
 * tint (instead of the light frost used on menus) with a restrained accent wash.
 */
@Composable
fun Modifier.glassOverlay(
    shape: Shape,
    /** Background used when the glass layer is off. */
    fallback: Color = IptvPalette.BackgroundDeep.copy(alpha = 0.9f),
): Modifier = glassSurface(
    shape = shape,
    tint = IptvPalette.BackgroundDeep.copy(alpha = 0.55f),
    vibrancyAmount = 0.10f,
    fallback = fallback,
)

/**
 * A ready-made glass panel: a frosted surface with a rim, ready to drop content into.
 *
 * When the glass layer is switched off the panel degrades to a plain opaque surface, so
 * call sites do not need to branch on the setting themselves.
 */
@Composable
fun GlassPanel(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(16.dp),
    tint: Color = Color.White.copy(alpha = 0.12f),
    vibrancy: Color = IptvPalette.Accent,
    rim: Color = Color.White.copy(alpha = 0.45f),
    fallback: Color = IptvPalette.SurfaceElevated,
    content: @Composable BoxScope.() -> Unit,
) {
    Box(
        modifier = modifier.glassSurface(
            shape = shape,
            tint = tint,
            vibrancy = vibrancy,
            rim = rim,
            fallback = fallback,
        ),
        content = content,
    )
}

/**
 * True when the device can actually render a real backdrop blur.
 *
 * `Modifier.blur` needs the platform `RenderEffect`, which only exists from Android 12
 * (API 31). On older boxes the glass layer falls back to translucency only — which still
 * looks right, just without the frosted optics. The frost layer is tuned accordingly:
 * without a real blur the wash has to be a little stronger to read as "frosted".
 */
val deviceSupportsBackdropBlur: Boolean
    get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
