package com.indian.iptv.data.live

import kotlinx.coroutines.flow.first
import com.indian.iptv.data.AdultContent
import com.indian.iptv.data.Channel
import com.indian.iptv.data.ContentType
import com.indian.iptv.data.db.ChannelDao
import com.indian.iptv.data.db.toDomain

/** A named zap list: the user's favourites or one category. */
data class LiveGroup(val title: String, val channels: List<Channel>)

/**
 * Live-TV lookup shared by the player and the guide: a fixed channel numbering (favourites
 * first in the user's own order, then the rest in catalogue order) and the zap groups
 * (favourites, then every category in catalogue order).
 */
data class LiveChannelIndex(
    val numbered: List<Channel>,
    val numberById: Map<String, Int>,
    val groups: List<LiveGroup>,
    /** True when the first group is the favourites group. */
    val hasFavorites: Boolean,
) {
    companion object {
        /**
         * The user's TV favourites, in their own order.
         *
         * This is the one list the home rail, the "Manage channels" list and the
         * player's favourites group all show — they must not drift apart.
         *
         * Every favourite is included, even an add-on title whose stream has not
         * been resolved yet: such a title is played by asking the add-on for a
         * link when it is picked.
         */
        suspend fun loadFavorites(
            dao: ChannelDao,
            profileId: String,
            hideAdult: Boolean = false,
        ): List<Channel> = AdultContent.filterChannels(
            dao.observeFavoriteChannels(profileId, ContentType.TV.name).first()
                .map { it.toDomain() },
            hideAdult,
        ) { it.groupTitle }

        suspend fun load(
            dao: ChannelDao,
            profileId: String,
            favoritesLabel: String,
            uncategorizedLabel: String,
            hideAdult: Boolean = false,
        ): LiveChannelIndex {
            val all = AdultContent.filterChannels(
                dao.playableByType(ContentType.TV.name).map { it.toDomain() },
                hideAdult,
            ) { it.groupTitle }
            val favorites = loadFavorites(dao, profileId, hideAdult)
            val numbered = buildNumbered(favorites, all)
            val categoryOrder = dao.observeCategoriesByType(ContentType.TV.name).first().map { it.name }
            val groups = buildGroups(
                favorites = favorites,
                all = all,
                categoryOrder = categoryOrder,
                favoritesLabel = favoritesLabel,
                uncategorizedLabel = uncategorizedLabel,
            )
            return LiveChannelIndex(
                numbered = numbered,
                numberById = numbered.withIndex().associate { (i, ch) -> ch.id to (i + 1) },
                groups = groups,
                hasFavorites = favorites.isNotEmpty(),
            )
        }

        /**
         * The fixed live numbering: the favourites that can be played right away
         * first, then every other playable channel in catalogue order.
         *
         * A favourite whose stream is not known yet cannot be played straight away,
         * so it stays out of the numbering — it is still in the favourites group,
         * where picking it resolves the stream first.
         */
        internal fun buildNumbered(favorites: List<Channel>, all: List<Channel>): List<Channel> {
            val playableIds = all.mapTo(HashSet()) { it.id }
            val favSet = favorites.mapTo(HashSet()) { it.id }
            val playableFavorites = favorites.filter { it.id in playableIds }
            return playableFavorites + all.filter { it.id !in favSet }
        }

        /**
         * The zap groups: the favourites first, then every category in catalogue order.
         *
         * The favourites group holds *every* favourite, in the user's own order —
         * the same list the home rail and the "Manage channels" screen show.
         */
        internal fun buildGroups(
            favorites: List<Channel>,
            all: List<Channel>,
            categoryOrder: List<String>,
            favoritesLabel: String,
            uncategorizedLabel: String,
        ): List<LiveGroup> {
            val grouped = all.groupBy { it.groupTitle ?: uncategorizedLabel }
            val orderedTitles = categoryOrder.filter { it in grouped } +
                grouped.keys.filter { it !in categoryOrder }
            return buildList {
                if (favorites.isNotEmpty()) add(LiveGroup(favoritesLabel, favorites))
                orderedTitles.forEach { title -> add(LiveGroup(title, grouped.getValue(title))) }
            }
        }
    }
}
