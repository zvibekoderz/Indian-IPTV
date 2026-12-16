package com.indian.iptv.player

import com.indian.iptv.data.Channel
import com.indian.iptv.data.ContentType
import org.junit.Assert.assertEquals
import org.junit.Test

class PlaybackSelectionTest {

    private val channels = listOf("first", "selected", "third").map { id ->
        Channel(
            id = id,
            name = id,
            logoUrl = null,
            groupTitle = null,
            streamUrl = "https://example.com/$id.m3u8",
            epgChannelId = null,
            type = ContentType.TV,
        )
    }

    @Test
    fun selectsTheExactRequestedChannelRatherThanItsPositionInSearch() {
        assertEquals(1, requestedChannelIndex(channels, "selected"))
        assertEquals(2, requestedChannelIndex(channels, "third"))
    }

    @Test
    fun missingChannelNeverFallsBackToTheFirstChannel() {
        assertEquals(-1, requestedChannelIndex(channels, "not-in-the-playlist"))
        assertEquals(-1, requestedChannelIndex(emptyList(), "selected"))
    }
}
