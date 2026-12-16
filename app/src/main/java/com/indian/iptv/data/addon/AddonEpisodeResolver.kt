package com.indian.iptv.data.addon

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Resolves Stremio episode metadata independently from stream resolution. */
object AddonEpisodeResolver {

    /**
     * Try the title's add-on first, then the other configured metadata providers.
     * CNC "other" is kept as the requested type. IMDb ids additionally get a series
     * lookup and a Cinemeta fallback, matching Stremio's metadata/stream split.
     */
    suspend fun resolve(
        addons: List<StremioAddon>,
        preferred: StremioAddon?,
        type: String,
        id: String,
    ): List<StremioAddon.Episode> = withContext(Dispatchers.IO) {
        if (id.isBlank()) return@withContext emptyList()
        val ordered = buildList {
            preferred?.let(::add)
            addAll(addons)
            if (id.startsWith("tt", ignoreCase = true)) {
                StremioAddon.create(CINEMETA_ROOT)?.let(::add)
            }
        }.distinctBy { it.baseUrl }
        val types = buildList {
            add(type.ifBlank { "other" })
            if (id.startsWith("tt", ignoreCase = true)) add("series")
        }.distinct()

        for (addon in ordered) {
            for (candidateType in types) {
                val episodes = runCatching { addon.episodes(candidateType, id) }
                    .getOrDefault(emptyList())
                if (episodes.isNotEmpty()) return@withContext episodes
            }
        }
        emptyList()
    }

    private const val CINEMETA_ROOT = "https://v3-cinemeta.strem.io"
}
