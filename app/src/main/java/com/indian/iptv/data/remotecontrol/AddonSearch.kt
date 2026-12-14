package com.indian.iptv.data.remotecontrol

import com.indian.iptv.data.addon.StremioAddon
import com.indian.iptv.data.remote.HttpClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

/**
 * Add-on search and play for the phone remote.
 *
 * The remote used to search only the channels already imported into Room, which
 * is a small, stale subset of what an add-on publishes. This searches the add-on
 * itself through the Stremio `?search=` catalogue extra — the same endpoint the
 * TV's Add-ons tab uses — and merges it with the local hits.
 */
object AddonSearch {

    data class Result(
        val type: String,
        val id: String,
        val name: String,
        val poster: String?,
        val group: String?,
        val addonBase: String,
    )

    private data class CachedManifest(val at: Long, val manifest: StremioAddon.Manifest)

    private val manifests = ConcurrentHashMap<String, CachedManifest>()
    private const val MANIFEST_TTL_MS = 5 * 60_000L
    /**
     * Both kinds are searched, not just live TV: an add-on keeps films, series and
     * anime in its non-TV catalogues, and a search for one of those must not be
     * silently limited to channels.
     */
    private const val MAX_TV_CATALOGUES = 4
    private const val MAX_OTHER_CATALOGUES = 6

    private suspend fun manifest(addon: StremioAddon): StremioAddon.Manifest? {
        val now = System.currentTimeMillis()
        manifests[addon.baseUrl]?.takeIf { now - it.at < MANIFEST_TTL_MS }?.let { return it.manifest }
        val loaded = runCatching { addon.manifest() }.getOrNull() ?: return null
        manifests[addon.baseUrl] = CachedManifest(now, loaded)
        return loaded
    }

    /** Searches every configured add-on in parallel and merges the hits. */
    suspend fun search(addonUrls: List<String>, query: String, limit: Int): List<Result> =
        withContext(Dispatchers.IO) {
            val term = query.trim()
            if (term.isEmpty()) return@withContext emptyList()
            coroutineScope {
                addonUrls.mapNotNull { StremioAddon.create(it) }.map { addon ->
                    async {
                        val manifest = manifest(addon) ?: return@async emptyList()
                        // A few live-TV catalogues plus a few film/series/anime ones:
                        // restricting a search to live TV is exactly why Jujutsu Kaisen
                        // could not be found even though the add-on publishes it.
                        val all = manifest.catalogs.filter { it.supportsSearch }
                        val searchable = all.filter { it.type.equals("tv", true) }
                            .take(MAX_TV_CATALOGUES) +
                            all.filterNot { it.type.equals("tv", true) }
                                .take(MAX_OTHER_CATALOGUES)
                        searchable.flatMap { catalog ->
                            runCatching { addon.catalog(catalog.type, catalog.id, term) }
                                .getOrDefault(emptyList())
                                .map { meta ->
                                    Result(
                                        type = meta.type,
                                        id = meta.id,
                                        name = meta.name,
                                        poster = meta.poster,
                                        group = catalog.name,
                                        addonBase = addon.baseUrl,
                                    )
                                }
                        }
                    }
                }.awaitAll().flatten()
            }
                .distinctBy { "${it.addonBase}|${it.type}|${it.id}" }
                // The add-on's own search is generous, so results are still filtered —
                // but by whole words, not by an exact substring, which hid relevant
                // titles and made a small misspelling return nothing.
                .filter { matches(it.name, term) }
                .take(limit)
        }

    /**
     * True when the whole term appears in [name], or when any word of three
     * letters or more does. "kisen" therefore still finds "Jujutsu Kaisen",
     * while unrelated titles the add-on likes to pad its answers with are dropped.
     */
    private fun matches(name: String, term: String): Boolean {
        if (name.contains(term, ignoreCase = true)) return true
        return term.split(Regex("\\s+"))
            .filter { it.length >= 3 }
            .any { word -> name.contains(word, ignoreCase = true) }
    }

    /**
     * Resolves a playable stream for a title.
     *
     * The owning add-on is asked first; the others are the fallback. Fresh,
     * non-DRM links are preferred, since a signed link that already expired
     * would only be refused with a 403.
     */
    suspend fun resolvePlayable(
        addonBase: String,
        type: String,
        id: String,
        allAddonUrls: List<String>,
    ): StremioAddon.Stream? = withContext(Dispatchers.IO) {
        val ordered = buildList {
            StremioAddon.create(addonBase)?.let(::add)
            allAddonUrls.filter { it != addonBase }.forEach { raw ->
                StremioAddon.create(raw)?.let(::add)
            }
        }
        for (addon in ordered) {
            val streams = runCatching { addon.streams(type, id) }.getOrDefault(emptyList())
            if (streams.isEmpty()) continue
            val best = streams
                .filter { !it.isDrm }
                .sortedBy { StremioAddon.isExpiredUrl(it.url) }
                .firstOrNull()
            if (best != null) return@withContext best
        }
        null
    }
}
