package com.indian.iptv.mobile

import androidx.compose.ui.graphics.Color
import com.indian.iptv.mobile.ui.colorToHsv
import com.indian.iptv.mobile.ui.hsvToColor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ThemeColorTest {

    @Test
    fun hsvRoundTripKeepsTheColour() {
        val samples = listOf(
            Color(0xFF685CEE),
            Color(0xFFFF7070),
            Color(0xFF22B365),
            Color(0xFF000000),
            Color(0xFFFFFFFF),
        )
        samples.forEach { color ->
            val hsv = colorToHsv(color)
            val back = hsvToColor(hsv[0], hsv[1], hsv[2])
            assertEquals(color.red, back.red, 0.01f)
            assertEquals(color.green, back.green, 0.01f)
            assertEquals(color.blue, back.blue, 0.01f)
        }
    }

    @Test
    fun hueIsReportedInDegrees() {
        val hsv = colorToHsv(Color(0xFFFF0000))
        assertEquals(0f, hsv[0], 0.5f)
        assertEquals(1f, hsv[1], 0.01f)
        assertEquals(1f, hsv[2], 0.01f)

        val green = colorToHsv(Color(0xFF00FF00))
        assertEquals(120f, green[0], 0.5f)

        val blue = colorToHsv(Color(0xFF0000FF))
        assertEquals(240f, blue[0], 0.5f)
    }

    @Test
    fun onlyTheHueMovesWhenTheSliderIsDragged() {
        val start = Color(0xFF685CEE)
        val hsv = colorToHsv(start)
        val moved = hsvToColor(200f, hsv[1], hsv[2])
        val movedHsv = colorToHsv(moved)
        assertEquals(200f, movedHsv[0], 0.5f)
        assertEquals(hsv[1], movedHsv[1], 0.01f)
        assertEquals(hsv[2], movedHsv[2], 0.01f)
    }

    @Test
    fun aGreyColourHasNoSaturation() {
        val hsv = colorToHsv(Color(0xFF808080))
        assertEquals(0f, hsv[1], 0.001f)
        assertTrue(hsv[2] > 0f)
    }
}
