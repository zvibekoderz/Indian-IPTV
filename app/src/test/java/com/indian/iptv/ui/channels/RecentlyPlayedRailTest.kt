package com.indian.iptv.ui.channels

import com.indian.iptv.data.Channel
import com.indian.iptv.data.ContentType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Regression tests for the "Recently Played" rail on the home screen.
 *
 * The bug this covers: the home screen had no "Recently Played" rail at all. Live TV was
 * explicitly excluded from the continue-watching rail (a live channel has no meaningful
 * resume point), and `PlayerActivity` skipped writing any progress for TV channels — so
 * the channels the user actually watched never surfaced anywhere on the main UI.
 *
 * The rail is therefore sourced from the database (`watch_progress` ⋈ `channels`) rather
 * than from the capped home-screen channel list, which means:
 *
 *  - it survives an empty or fully filtered catalogue, and
 *  - it still contains channels that fall outside the 15k home-list window.
 */
class RecentlyPlayedRailTest {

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
    fun `recently played rail exists on the tv tab`() {
        val rails = ChannelsDerivations.rails(
            selectedType = ContentType.TV,
            channels = listOf(channel("a"), channel("b")),
            categories = listOf("News"),
            favoriteChannels = emptyList(),
            continueWatching = emptyList(),
            popularSeries = emptyList(),
            popularMovies = emptyList(),
            recentlyPlayed = listOf(channel("c")),
        )

        val rail = rails.firstOrNull { it.title == ChannelsUiState.RECENTLY_PLAYED }
        assertTrue("the Recently Played rail must exist", rail != null)
        assertEquals(listOf("c"), rail!!.channels.map { it.id })
    }

    @Test
    fun `recently played rail keeps the newest first order`() {
        val rails = ChannelsDerivations.rails(
            selectedType = ContentType.TV,
            channels = listOf(channel("a")),
            categories = listOf("News"),
            favoriteChannels = emptyList(),
            continueWatching = emptyList(),
            popularSeries = emptyList(),
            popularMovies = emptyList(),
            recentlyPlayed = listOf(channel("newest"), channel("older"), channel("oldest")),
        )

        val rail = rails.first { it.title == ChannelsUiState.RECENTLY_PLAYED }
        assertEquals(listOf("newest", "older", "oldest"), rail.channels.map { it.id })
    }

    @Test
    fun `recently played rail contains channels outside the home list`() {
        // The home list is capped; a channel the user played may sit far beyond it.
        val homeList = listOf(channel("a"), channel("b"))
        val played = listOf(channel("addon:0:TV:far-away"))

        val rails = ChannelsDerivations.rails(
            selectedType = ContentType.TV,
            channels = homeList,
            categories = listOf("News"),
            favoriteChannels = emptyList(),
            continueWatching = emptyList(),
            popularSeries = emptyList(),
            popularMovies = emptyList(),
            recentlyPlayed = played,
        )

        val rail = rails.first { it.title == ChannelsUiState.RECENTLY_PLAYED }
        assertEquals(listOf("addon:0:TV:far-away"), rail.channels.map { it.id })
    }

    @Test
    fun `recently played rail survives an empty catalogue`() {
        val rails = ChannelsDerivations.rails(
            selectedType = ContentType.TV,
            channels = emptyList(),
            categories = emptyList(),
            favoriteChannels = emptyList(),
            continueWatching = emptyList(),
            popularSeries = emptyList(),
            popularMovies = emptyList(),
            recentlyPlayed = listOf(channel("c")),
        )

        val rail = rails.firstOrNull { it.title == ChannelsUiState.RECENTLY_PLAYED }
        assertTrue(rail != null)
        assertEquals(listOf("c"), rail!!.channels.map { it.id })
    }

    @Test
    fun `no recently played channels means no recently played rail`() {
        val rails = ChannelsDerivations.rails(
            selectedType = ContentType.TV,
            channels = listOf(channel("a")),
            categories = listOf("News"),
            favoriteChannels = emptyList(),
            continueWatching = emptyList(),
            popularSeries = emptyList(),
            popularMovies = emptyList(),
            recentlyPlayed = emptyList(),
        )

        assertTrue(rails.none { it.title == ChannelsUiState.RECENTLY_PLAYED })
    }

    @Test
    fun `recently played comes before the category rails`() {
        val rails = ChannelsDerivations.rails(
            selectedType = ContentType.TV,
            channels = listOf(channel("a"), channel("b")),
            categories = listOf("News"),
            favoriteChannels = emptyList(),
            continueWatching = emptyList(),
            popularSeries = emptyList(),
            popularMovies = emptyList(),
            recentlyPlayed = listOf(channel("c")),
        )

        val titles = rails.map { it.title }
        val recentIndex = titles.indexOf(ChannelsUiState.RECENTLY_PLAYED)
        val newsIndex = titles.indexOf("News")
        assertTrue(recentIndex >= 0)
        assertTrue(newsIndex >= 0)
        assertTrue(
            "Recently Played must be above the category rails",
            recentIndex < newsIndex,
        )
    }

    @Test
    fun `hero falls back to the most recently played channel`() {
        // The last-watched channel often lives outside the capped home list, so the
        // lookup by id misses it. The recently-played list comes straight from the
        // database and still knows it.
        val played = channel("addon:0:TV:far-away")
        val hero = ChannelsDerivations.hero(
            selectedType = ContentType.TV,
            channels = listOf(channel("a")),
            lastWatchedId = "addon:0:TV:far-away",
            recentlyPlayed = listOf(played),
        )

        assertEquals("addon:0:TV:far-away", hero?.id)
    }

    @Test
    fun `hero prefers an in-list last watched channel over the recently played one`() {
        val hero = ChannelsDerivations.hero(
            selectedType = ContentType.TV,
            channels = listOf(channel("a"), channel("b")),
            lastWatchedId = "b",
            recentlyPlayed = listOf(channel("z")),
        )

        assertEquals("b", hero?.id)
    }

    @Test
    fun `hero without a last watched channel uses the first playable one`() {
        val hero = ChannelsDerivations.hero(
            selectedType = ContentType.TV,
            channels = listOf(channel("a"), channel("b")),
            lastWatchedId = null,
            recentlyPlayed = emptyList(),
        )

        assertEquals("a", hero?.id)
    }

    @Test
    fun `hero is null without channels and without recently played entries`() {
        val hero = ChannelsDerivations.hero(
            selectedType = ContentType.TV,
            channels = emptyList(),
            lastWatchedId = null,
            recentlyPlayed = emptyList(),
        )

        assertNull(hero)
    }

    @Test
    fun `unfinished titles are not repeated in the recently played rail`() {
        // On the VOD tabs "Continue Watching" already lists the unfinished titles, so
        // the two rails must not show the same movie twice.
        val inProgress = channel("unfinished", ContentType.MOVIE)
        val finished = channel("finished", ContentType.MOVIE)

        val rails = ChannelsDerivations.rails(
            selectedType = ContentType.MOVIE,
            channels = listOf(inProgress, finished),
            categories = listOf("News"),
            favoriteChannels = emptyList(),
            continueWatching = listOf(inProgress),
            popularSeries = emptyList(),
            popularMovies = emptyList(),
            recentlyPlayed = listOf(inProgress, finished),
        )

        val recent = rails.first { it.title == ChannelsUiState.RECENTLY_PLAYED }
        assertEquals(listOf("finished"), recent.channels.map { it.id })
    }

    @Test
    fun `live tv titles are never treated as continue watching`() {
        // Live TV has no resume point, so nothing on the TV tab is filtered out of the
        // recently played rail.
        val played = channel("tv1")
        val rails = ChannelsDerivations.rails(
            selectedType = ContentType.TV,
            channels = listOf(played),
            categories = listOf("News"),
            favoriteChannels = emptyList(),
            continueWatching = emptyList(),
            popularSeries = emptyList(),
            popularMovies = emptyList(),
            recentlyPlayed = listOf(played),
        )

        val recent = rails.first { it.title == ChannelsUiState.RECENTLY_PLAYED }
        assertEquals(listOf("tv1"), recent.channels.map { it.id })
    }

    @Test
    fun `the recently played rail can be switched off`() {
        // The Settings switch hides the rail without touching the data, so switching
        // it back on brings the same entries straight back.
        val rails = ChannelsDerivations.rails(
            selectedType = ContentType.TV,
            channels = listOf(channel("a")),
            categories = listOf("News"),
            favoriteChannels = emptyList(),
            continueWatching = emptyList(),
            popularSeries = emptyList(),
            popularMovies = emptyList(),
            recentlyPlayed = listOf(channel("c")),
            showRecentlyPlayed = false,
        )

        assertTrue(rails.none { it.title == ChannelsUiState.RECENTLY_PLAYED })
        // The rest of the home screen is untouched.
        assertTrue(rails.any { it.title == "News" })
    }

    @Test
    fun `the recently played rail is shown again when it is switched back on`() {
        val rails = ChannelsDerivations.rails(
            selectedType = ContentType.TV,
            channels = listOf(channel("a")),
            categories = listOf("News"),
            favoriteChannels = emptyList(),
            continueWatching = emptyList(),
            popularSeries = emptyList(),
            popularMovies = emptyList(),
            recentlyPlayed = listOf(channel("c")),
            showRecentlyPlayed = true,
        )

        val rail = rails.firstOrNull { it.title == ChannelsUiState.RECENTLY_PLAYED }
        assertTrue(rail != null)
        assertEquals(listOf("c"), rail!!.channels.map { it.id })
    }
}
