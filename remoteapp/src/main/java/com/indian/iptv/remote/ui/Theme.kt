package com.indian.iptv.remote.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/** Same Stremio-purple look as the TV and phone players. */
private val scheme = darkColorScheme(
    primary = Color(0xFF685CEE),
    onPrimary = Color.White,
    primaryContainer = Color(0xFF3A2585),
    onPrimaryContainer = Color(0xFFA970CD),
    secondary = Color(0xFFA970CD),
    background = Color(0xFF151327),
    onBackground = Color(0xFFF6F5FB),
    surface = Color(0xFF23203C),
    onSurface = Color(0xFFF6F5FB),
    surfaceVariant = Color(0xFF373452),
    onSurfaceVariant = Color(0xFFC7C3DC),
    outline = Color(0xFF6E6A8C),
)

@Composable
fun RemoteTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = scheme, content = content)
}
