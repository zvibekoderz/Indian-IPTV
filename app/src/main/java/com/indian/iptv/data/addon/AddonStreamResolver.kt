package com.indian.iptv.data.addon

import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import com.indian.iptv.data.db.AddonDeadStreamEntity
import com.indian.iptv.data.db.ChannelDao

/**
 * Finds the best playable direct stream for one add-on title.
 *
 * Ranking (in order): a stream we can actually decrypt → highest resolution label →
 * successful reachability probe → lowest probe latency. Only direct http(s) URLs from
 * [StremioAddon] are considered; torrent/YouTube-only entries are already discarded by
 * its parser.
 *
 * DRM-protected links are reachable but cannot be decrypted by the bundled player, so
 * they are ranked below every clear stream and are never written to the dead-link
 * store — the link is not broken, the player just cannot open it.
 *
 * Streams that fail the probe are persisted as dead and excluded from every future
 * import/playback. A failed *metadata* request (manifest/catalog/stream JSON) never
 * marks anything dead — only an actual stream probe does.
 */
class AddonStreamResolver(private val dao: ChannelDao) {

    /** The stable identity of one imported add-on title. */
    data class ChannelRef(val sourceIndex: Int, val type: String, val metaId: String)

    private val probePermits = Semaphore(MAX_PARALLEL_PROBES)

    suspend fun deadUrls(): Set<String> = dao.deadAddonUrls().toHashSet()

    /**
     * Resolve [meta]'s streams. When [force] is false a fresh cache hit is reused so a
     * catalogue refresh doesn't re-probe every title. Boot resolution passes true.
     */
    suspend fun resolve(
        addon: StremioAddon,
        sourceIndex: Int,
        type: String,
        meta: StremioAddon.Meta,
        force: Boolean = false,
        dead: Set<String>? = null,
    ): List<ResolvedStream> = withContext(Dispatchers.IO) {
        val combinedDead = dead ?: deadUrls()
        val key = AddonStreamCache.key(sourceIndex, type, meta.id)
        if (!force) {
            val cached = AddonStreamCache.get(key)
                ?.filter { it.url !in combinedDead }
                // A cached link whose signed token has expired is the most likely
                // candidate to answer 403, so it is tried last. It is not dropped:
                // some CDNs keep serving an expired signature for days.
                ?.sortedByDescending { StremioAddon.isExpiredUrl(it.url) }
            if (!cached.isNullOrEmpty()) return@withContext cached
        }

        // A failed add-on request is not evidence that a stream is dead: leave the
        // dead-link store untouched and let the caller keep its last-known best.
        val published = runCatching { addon.streams(meta.type, meta.id) }
            .onFailure { Log.w(TAG, "stream request failed for ${meta.id}: ${it.message}") }
            .getOrNull()
            .orEmpty()
        val streams = published.filter { it.url !in combinedDead }.toMutableList()
        if (streams.isEmpty() && published.isNotEmpty()) {
            // Second chance: every candidate is on the dead list. That list can hold
            // false entries — a link that failed once because the request headers were
            // missing, or during a network hiccup — and a title whose only source is
            // on the list would stay invisible forever. So the dead candidates are
            // retried before the title is written off; one that answers is taken back
            // out of the dead-link store.
            Log.i(TAG, "every candidate of ${meta.id} is on the dead list — retrying them")
            streams += published
        }

        // The add-on also publishes the playable URL inside its own metadata payload.
        // It bypasses the add-on's streaming proxy, so it is worth trying as an extra
        // candidate when the proxy link is missing or broken.
        //
        // That raw URL is usually the *encrypted* original: the add-on hands the key
        // to its own proxy (the `clearkey=` parameter) and serves a decrypted playlist
        // from there. The raw source on its own is a DRM title, and the bundled player
        // cannot open it — so it must never be preferred over the proxy link.
        val proxiedSources = streams.mapNotNull { StremioAddon.proxySource(it.url) }.toSet()
        val titleHasKey = streams.any { it.clearKeys.isNotEmpty() }
        meta.directUrl?.takeIf { direct -> streams.none { it.url == direct } }
            ?.let { direct ->
                streams += StremioAddon.Stream(
                    url = direct,
                    label = "${meta.name} (direct)",
                    headers = emptyMap(),
                    isDrm = meta.isDrm || direct in proxiedSources || titleHasKey,
                )
            }

        if (streams.isEmpty()) {
            // Only trust the cache if the fresh lookup couldn't produce candidates.
            return@withContext if (!force) AddonStreamCache.get(key).orEmpty() else emptyList()
        }

        // Probe the highest-resolution candidates first, but keep enough of them to
        // apply the latency tie-breaker among equally good links.
        val candidates = streams
            .map { stream ->
                val (rank, label) = qualityOf(stream.label, stream.url)
                Candidate(stream, rank, label)
            }
            .sortedWith(
                compareByDescending<Candidate> { !it.stream.isDrm }
                    .thenByDescending { it.rank }
                    .thenBy { it.stream.url.hashCode().toLong() and 0xffff },
            )
            .take(MAX_CANDIDATES)

        val working = coroutineScope {
            candidates.map { candidate ->
                async {
                    probePermits.withPermit {
                        val started = SystemClock.elapsedRealtime()
                        val result = StreamProbe.probe(candidate.stream.url, candidate.stream.headers)
                        val latency = SystemClock.elapsedRealtime() - started
                        if (result.playable) {
                            // A link that answers is alive, even if an earlier attempt
                            // put it on the dead list. Take it back off.
                            if (candidate.stream.url in combinedDead) {
                                dao.removeDeadAddonStream(candidate.stream.url)
                            }
                            candidate to ResolvedStream(
                                url = candidate.stream.url,
                                headers = candidate.stream.headers,
                                qualityLabel = candidate.label,
                                qualityRank = candidate.rank,
                                latencyMs = latency,
                                // The manifest itself is the last word: if it carries a
                                // content-protection element, the title really is DRM
                                // protected, whatever the add-on claimed.
                                isDrm = candidate.stream.isDrm || result.drm,
                            )
                        } else {
                            // A DRM title is reachable but cannot be decrypted here, so it
                            // must not be blacklisted either — the link is not broken.
                            //
                            // Only an outright HTTP rejection proves the link is dead. A
                            // timeout or a DNS failure says nothing about the link, and
                            // blacklisting it on one network hiccup would hide a healthy
                            // channel from every future import.
                            if (result.rejected) {
                                markDead(
                                    candidate.stream.url,
                                    key,
                                    "HTTP ${result.status}",
                                    candidate.stream.isDrm || result.drm,
                                )
                            }
                            null
                        }
                    }
                }
            }.mapNotNull { it.await() }
        }

        // Clear streams first; among equal quality the faster probe wins.
        val ordered = working
            .sortedWith(compareByDescending<Pair<Candidate, ResolvedStream>> { !it.second.isDrm }
                .thenByDescending { it.second.qualityRank }
                .thenBy { it.second.latencyMs })
            .map { it.second }

        AddonStreamCache.put(key, ordered)
        ordered
    }

    /** Persistence + cache bookkeeping for a URL that failed a real probe or playback. */
    suspend fun markDead(
        url: String,
        channelId: String?,
        reason: String,
        isDrm: Boolean = false,
    ) = withContext(Dispatchers.IO) {
        // A DRM link is reachable — it simply cannot be decrypted here. Blacklisting it
        // would hide a working channel from every future import, so leave it alone.
        if (isDrm || AddonStreamCache.isDrm(url)) {
            Log.i(TAG, "Keeping DRM stream out of the dead-link store: ${url.take(80)}")
            return@withContext
        }
        BridgeTvCache.markDead(url)
        dao.addDeadAddonStream(
            AddonDeadStreamEntity(
                url = url,
                channelId = channelId,
                reason = reason,
                checkedAt = System.currentTimeMillis(),
            ),
        )
        if (channelId != null) AddonStreamCache.dropUrl(channelId, url)
    }

    /** Retest a previously dead link. A working retest removes it from the dead store. */
    suspend fun retest(url: String, headers: Map<String, String> = emptyMap()): Boolean =
        withContext(Dispatchers.IO) {
            val ok = StreamProbe.isPlayable(url, headers)
            if (ok) dao.removeDeadAddonStream(url) else markDead(url, null, "Retest failed")
            ok
        }

    suspend fun unmarkDead(url: String) = withContext(Dispatchers.IO) {
        dao.removeDeadAddonStream(url)
    }

    suspend fun clearDead() = withContext(Dispatchers.IO) {
        dao.clearDeadAddonStreams()
        AddonStreamCache.clear()
    }

    /** Called when a stream fails during playback: remember it, then use the next best. */
    suspend fun onPlaybackFailure(channelId: String, failedUrl: String): ResolvedStream? {
        val key = AddonStreamCache.keyForChannelId(channelId) ?: return null
        val drm = AddonStreamCache.isDrm(failedUrl)
        val next = AddonStreamCache.nextAfter(key, failedUrl)
        if (drm) {
            // Not a broken link — just a stream this player cannot decrypt. Keep it in
            // the cache (it may become usable) but never add it to the dead-link store.
            Log.i(TAG, "Playback failed on a DRM stream; keeping the link alive")
        } else {
            markDead(failedUrl, key, "Playback failed")
        }
        return next
    }

    /**
     * Asks the add-on for a brand-new link for [channelId] and probes it.
     *
     * Public add-ons hand out signed CDN links that expire: Hotstar's `hdntl` token is
     * good for a few hours, most others for a day or two. A URL that answered with 403
     * yesterday is worthless today, and the add-on is the only party that can mint a
     * fresh one — so a rejected stream has to be resolved again rather than retried.
     *
     * The resolution probes every candidate the add-on offers for the title, so a
     * title with several providers (one expired, another healthy) still ends up with
     * a link that works. The URL that just failed stays excluded.
     */
    suspend fun refresh(
        channelId: String,
        failedUrl: String?,
        addonUrls: List<String>,
        name: String = "",
    ): ResolvedStream? = withContext(Dispatchers.IO) {
        val ref = parseChannelId(channelId) ?: return@withContext null
        val addon = addonUrls.getOrNull(ref.sourceIndex)
            ?.let { StremioAddon.create(it) }
            ?: return@withContext null
        val dead = deadUrls().toMutableSet()
        val meta = StremioAddon.Meta(
            id = ref.metaId,
            type = ref.type.lowercase(),
            name = name.ifBlank { ref.metaId },
        )
        val candidates = runCatching {
            resolve(addon, ref.sourceIndex, ref.type, meta, force = true, dead = dead)
        }.getOrElse {
            Log.w(TAG, "refresh failed for $channelId: ${it.message}")
            emptyList()
        }
        candidates.firstOrNull { !it.isDrm && it.url != failedUrl }
    }

    /**
     * A working link for a *different* imported title that carries the same programme.
     */
    data class SiblingSource(
        val channelId: String,
        val name: String,
        val stream: ResolvedStream,
    )

    /**
     * Looks for another imported add-on channel that carries the same programme.
     *
     * The CNCVerse Bridge publishes the same channel under several providers, and
     * every provider is a separate title: "Colors Kannada Cinema" and "Colors
     * Kannada Cinema Digital" are the same channel on two different CDNs. Providers
     * go down independently — one of them keeps serving while the other has been
     * rejecting requests with HTTP 403 for days — so a title whose own provider is
     * dead can usually be played from a sibling.
     *
     * Only titles whose name differs solely by a trailing qualifier ("Digital",
     * "HD", "UHD", …) are considered, so a channel that merely starts with the same
     * words is never substituted for another one.
     */
    suspend fun findSiblingSource(
        channelId: String,
        name: String,
        addonUrls: List<String>,
    ): SiblingSource? = withContext(Dispatchers.IO) {
        val base = baseName(name)
        if (base.isBlank()) return@withContext null
        val dead = deadUrls()
        val candidates = dao.addonChannelsLike(base, channelId, limit = SIBLING_SCAN_LIMIT)
            // A sibling whose last known link was rejected is tried later, not
            // skipped: the dead-link list can hold false entries, and the probe is
            // the authority on whether a link works.
            .sortedBy { row -> row.streamUrl != null && row.streamUrl in dead }
        for (row in candidates) {
            if (baseName(row.name) != base) continue
            val ref = parseChannelId(row.id) ?: continue
            val addon = addonUrls.getOrNull(ref.sourceIndex)
                ?.let { StremioAddon.create(it) }
                ?: continue
            val siblingMeta = StremioAddon.Meta(
                id = ref.metaId,
                type = ref.type.lowercase(),
                name = row.name,
            )
            val stream = resolveSafely(addon, ref.sourceIndex, ref.type, siblingMeta)
                ?: continue
            Log.i(TAG, "using sibling source '${row.name}' for '$name'")
            return@withContext SiblingSource(row.id, row.name, stream)
        }
        null
    }

    /**
     * The best playable link for [channelId], with a sibling source as the fallback.
     *
     * The title's own providers are tried first; when none of them works, another
     * provider of the same channel is used (see [findSiblingSource]). This is the
     * one place all three play paths — the home screen, the add-ons tab and the
     * player — go through, so they all agree on which link a channel plays.
     */
    suspend fun resolveForChannel(
        channelId: String,
        name: String,
        addonUrls: List<String>,
    ): ResolvedStream? = withContext(Dispatchers.IO) {
        val ref = parseChannelId(channelId) ?: return@withContext null
        val addon = addonUrls.getOrNull(ref.sourceIndex)
            ?.let { StremioAddon.create(it) }
            ?: return@withContext null
        val meta = StremioAddon.Meta(
            id = ref.metaId,
            type = ref.type.lowercase(),
            name = name.ifBlank { ref.metaId },
        )
        val own = resolveSafely(addon, ref.sourceIndex, ref.type, meta)
        if (own != null) return@withContext own
        findSiblingSource(channelId, name, addonUrls)?.stream
    }

    /** [resolve] without letting a failing add-on request escape. */
    private suspend fun resolveSafely(
        addon: StremioAddon,
        sourceIndex: Int,
        type: String,
        meta: StremioAddon.Meta,
    ): ResolvedStream? {
        val candidates = runCatching {
            resolve(addon, sourceIndex, type, meta, force = false)
        }.getOrElse {
            Log.w(TAG, "resolve failed for ${meta.id}: ${it.message}")
            emptyList()
        }
        // A clear stream always beats a DRM one: the bundled player cannot decrypt
        // the protected variant.
        return candidates.firstOrNull { !it.isDrm } ?: candidates.firstOrNull()
    }

    private data class Candidate(
        val stream: StremioAddon.Stream,
        val rank: Int,
        val label: String,
    )

    companion object {
        private const val TAG = "AddonResolver"
        private const val MAX_CANDIDATES = 4
        private const val MAX_PARALLEL_PROBES = 4

        /** How many sibling channels are tried before giving up on a fallback. */
        private const val SIBLING_SCAN_LIMIT = 30

        /**
         * Trailing words that qualify a channel without changing the programme.
         *
         * They are stripped when looking for a sibling source, so "Colors Kannada
         * Cinema Digital" finds "Colors Kannada Cinema".
         */
        private val NAME_QUALIFIERS = setOf(
            "digital",
            "hd",
            "hd2",
            "fhd",
            "uhd",
            "sd",
            "4k",
            "plus",
            "ott",
            "raw",
            "backup",
        )

        fun qualityOf(label: String, url: String): Pair<Int, String> {
            val text = "$label $url".lowercase()
            return when {
                Regex("\\b(4k|2160p?|uhd)\\b").containsMatchIn(text) -> 4 to "4K"
                Regex("\\b1080p?\\b").containsMatchIn(text) -> 3 to "1080p"
                Regex("\\b720p?\\b").containsMatchIn(text) -> 2 to "720p"
                Regex("\\b(480p?|576p?)\\b").containsMatchIn(text) -> 1 to "SD"
                else -> 0 to "Direct"
            }
        }

        /**
         * The channel name without a trailing quality qualifier.
         *
         * "Colors Kannada Cinema Digital" and "Colors Kannada Cinema" are the same
         * channel; "Zee Kannada HD" and "Zee Kannada" are the same channel. The
         * qualifier is only stripped from the end, and never from a one-word name, so
         * a channel whose name *is* the qualifier keeps its identity.
         */
        internal fun baseName(name: String): String {
            val words = name.trim().split(Regex("\\s+")).filter { it.isNotBlank() }
            if (words.size < 2) return name.trim().lowercase()
            var end = words.size
            while (end > 1 && words[end - 1].lowercase() in NAME_QUALIFIERS) end--
            return words.take(end).joinToString(" ").lowercase()
        }

        /**
         * Stable add-on identity using the protocol type, not the UI category.
         * This keeps CNC "other" titles as OTHER so later stream refreshes do not
         * accidentally request them as movies.
         */
        fun channelId(sourceIndex: Int, protocolType: String, metaId: String): String {
            val type = protocolType.trim().ifEmpty { "other" }.uppercase()
            return "addon:$sourceIndex:$type:$metaId"
        }

        /** Parse the stable id produced by [AddonPlaylistRepository]. */
        fun parseChannelId(id: String): ChannelRef? {
            val parts = id.split(':', limit = 4)
            if (parts.size != 4 || parts[0] != "addon") return null
            val index = parts[1].toIntOrNull() ?: return null
            return ChannelRef(index, parts[2], parts[3])
        }
    }
}
