package com.indian.iptv.data.live

import com.indian.iptv.data.Channel
import com.indian.iptv.data.ContentType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Regression tests for the favourites list inside the player.
 *
 * The bug: the player's favourites group was built from the *playable* channels
 * only, so every add-on favourite whose stream had not been resolved yet was
 * missing from it — while the very same favourite was on the home rail and in the
 * "Manage channels" list. The three lists looked out of sync.
 *
 * The favourites group now holds exactly the favourites the rail shows, in the
 * user's own order; picking one that has no URL yet resolves it first.
 */
class LiveFavoritesGroupTest {

    private fun channel(id: String, group: String = "News", playable: Boolean = true) = Channel(
        id = id,
        name = "Channel $id",
        logoUrl = null,
        groupTitle = group,
        streamUrl = if (playable) "http://example/$id" else null,
        epgChannelId = null,
        type = ContentType.TV,
    )

    @Test
    fun `the favourites group holds every favourite, not only the playable ones`() {
        // "unresolved" is an add-on title the user starred before its stream was
        // known. It is on the rail, so it has to be in the player's list too.
        val favorites = listOf(channel("a"), channel("unresolved", playable = false))
        val all = listOf(channel("a"), channel("b"))

        val groups = LiveChannelIndex.buildGroups(
            favorites = favorites,
            all = all,
            categoryOrder = listOf("News"),
            favoritesLabel = "Favorites",
            uncategorizedLabel = "Uncategorized",
        )

        val group = groups.first { it.title == "Favorites" }
        assertEquals(listOf("a", "unresolved"), group.channels.map { it.id })
    }

    @Test
    fun `the favourites group keeps the user's own order`() {
        val favorites = listOf(channel("c"), channel("a"), channel("b"))

        val groups = LiveChannelIndex.buildGroups(
            favorites = favorites,
            all = listOf(channel("a"), channel("b"), channel("c")),
            categoryOrder = listOf("News"),
            favoritesLabel = "Favorites",
            uncategorizedLabel = "Uncategorized",
        )

        val group = groups.first { it.title == "Favorites" }
        assertEquals(listOf("c", "a", "b"), group.channels.map { it.id })
    }

    @Test
    fun `no favourites means no favourites group`() {
        val groups = LiveChannelIndex.buildGroups(
            favorites = emptyList(),
            all = listOf(channel("a")),
            categoryOrder = listOf("News"),
            favoritesLabel = "Favorites",
            uncategorizedLabel = "Uncategorized",
        )

        assertTrue(groups.none { it.title == "Favorites" })
    }

    @Test
    fun `the fixed numbering only holds channels that can be played right away`() {
        // An unresolved favourite has no number — it cannot be played without a
        // lookup — but it is still in the favourites group.
        val favorites = listOf(channel("a"), channel("unresolved", playable = false))
        val all = listOf(channel("a"), channel("b"))

        val numbered = LiveChannelIndex.buildNumbered(favorites, all)

        assertEquals(listOf("a", "b"), numbered.map { it.id })
    }

    @Test
    fun `the fixed numbering puts the playable favourites first`() {
        // "b" was starred before "a", so it comes first — the numbering follows the
        // user's order, not the catalogue order.
        val favorites = listOf(channel("b"), channel("a"))
        val all = listOf(channel("a"), channel("b"), channel("c"))

        val numbered = LiveChannelIndex.buildNumbered(favorites, all)

        assertEquals(listOf("b", "a", "c"), numbered.map { it.id })
    }
}
