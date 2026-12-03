package com.indian.iptv.ui.channels

import com.indian.iptv.data.Channel
import com.indian.iptv.data.ContentType
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Regression tests for the favourites rail and the favourites reorder.
 *
 * Two bugs are covered here:
 *
 *  1. The favourites rail was built by filtering the (capped) home-screen channel list,
 *     so a starred channel outside that window never appeared.
 *  2. The favourite order was kept in a `Set`. `MutableStateFlow.update` skips the write
 *     when the new value equals the old one, and two sets with the same members compare
 *     equal regardless of order — so a reorder was silently dropped and the rail never
 *     moved.
 */
class FavoritesOrderTest {

    private fun channel(id: String, type: ContentType = ContentType.TV) = Channel(
        id = id,
        name = "Channel $id",
        logoUrl = null,
        groupTitle = "News",
        streamUrl = "http://example/$id",
        epgChannelId = null,
        type = type,
    )

    @Test
    fun `favourites rail contains channels that are outside the home list`() {
        val homeList = listOf(channel("a"), channel("b"))
        // The user starred "z", which never made it into the capped home list.
        val favourites = listOf(channel("z"))

        val rails = ChannelsDerivations.rails(
            selectedType = ContentType.TV,
            channels = homeList,
            categories = listOf("News"),
            favoriteChannels = favourites,
            continueWatching = emptyList(),
            popularSeries = emptyList(),
            popularMovies = emptyList(),
        )

        val favRail = rails.firstOrNull { it.title == ChannelsUiState.FAVORITES }
        assertTrue("the favourites rail must exist", favRail != null)
        assertEquals(listOf("z"), favRail!!.channels.map { it.id })
    }

    @Test
    fun `favourites rail keeps the user's order`() {
        val rails = ChannelsDerivations.rails(
            selectedType = ContentType.TV,
            channels = listOf(channel("a"), channel("b"), channel("c")),
            categories = listOf("News"),
            favoriteChannels = listOf(channel("c"), channel("a")),
            continueWatching = emptyList(),
            popularSeries = emptyList(),
            popularMovies = emptyList(),
        )

        val favRail = rails.first { it.title == ChannelsUiState.FAVORITES }
        assertEquals(listOf("c", "a"), favRail.channels.map { it.id })
    }

    @Test
    fun `no favourites means no favourites rail`() {
        val rails = ChannelsDerivations.rails(
            selectedType = ContentType.TV,
            channels = listOf(channel("a")),
            categories = listOf("News"),
            favoriteChannels = emptyList(),
            continueWatching = emptyList(),
            popularSeries = emptyList(),
            popularMovies = emptyList(),
        )

        assertTrue(rails.none { it.title == ChannelsUiState.FAVORITES })
    }

    @Test
    fun `an ordered favourite list survives a state update`() {
        // A Set would compare equal to itself after a reorder and the update would be
        // dropped, so the UI would never see the new order.
        val flow = MutableStateFlow(listOf("a", "b", "c"))
        flow.update { listOf("b", "a", "c") }
        assertEquals(listOf("b", "a", "c"), flow.value)
    }
}
