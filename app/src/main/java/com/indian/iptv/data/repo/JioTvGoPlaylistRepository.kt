package com.indian.iptv.data.repo

import com.indian.iptv.data.Channel
import com.indian.iptv.data.db.ProgrammeEntity
import com.indian.iptv.data.epg.TvepgEpg
import com.indian.iptv.data.jiotv.JioTvGo
import com.indian.iptv.data.jiotv.JioTvGo.toDomain
import com.indian.iptv.data.remote.HttpClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Imports the channel list of a self-hosted JioTV-Go server into the main
 * catalogue, next to the M3U/Xtream source and the Stremio add-ons.
 *
 * The channels are ordinary TV rows — they appear in the rails, can be
 * favourited, searched and played like any other channel. Only the stream URL
 * points at the user's own JioTV-Go server.
 */
class JioTvGoPlaylistRepository(
    private val baseUrl: String,
    private val quality: String = "auto",
) : PlaylistRepository {

    override suspend fun fetch(
        etag: String?,
        lastModified: String?,
        onProgress: (ImportProgress) -> Unit,
    ): PlaylistSnapshot = withContext(Dispatchers.IO) {
        onProgress(ImportProgress(ImportProgress.Stage.Downloading, 1))
        // The channel list is small and cheap; a conditional request is not worth
        // the extra state — the server always answers with the full list.
        val channels: List<Channel> = JioTvGo.channels(baseUrl, quality).map { it.toDomain() }
        onProgress(ImportProgress(ImportProgress.Stage.Live, channels.size))
        PlaylistSnapshot(channels = channels)
    }

    /**
     * The server's own XMLTV guide, restricted to the channels we imported.
     *
     * Best-effort: a server that is not logged in, or that has no guide, simply
     * contributes nothing and the bundled tvepg feeds keep filling Now/Next.
     */
    override suspend fun fetchProgrammes(epgKeys: Set<String>): List<ProgrammeEntity> =
        TvepgEpg.fetch(epgKeys, feeds = listOf(JioTvGo.epgUrl(baseUrl)))
}
