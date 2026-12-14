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
    /** A handful of searchable catalogues per add-on is enough and stays responsive. */
    private const val MAX_CATALOGUES_PER_ADDON = 6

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
                        // TV catalogues first: the remote is mostly used for live channels,
                        // and it keeps the request count low on a busy add-on.
                        val searchable = manifest.catalogs
                            .filter { it.supportsSearch }
                            .sortedByDescending { it.type.equals("tv", true) }
                            .take(MAX_CATALOGUES_PER_ADDON)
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
                // The add-on's own search is generous and returns unrelated titles, so
                // the same name filter the TV applies locally is applied here too.
                .filter { it.name.contains(term, ignoreCase = true) }
                .take(limit)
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
