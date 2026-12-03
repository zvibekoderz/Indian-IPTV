package com.indian.iptv.data.addon

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URI
import java.util.concurrent.TimeUnit

/**
 * Reachability check for an add-on stream URL.
 *
 * A 200 on an HLS master playlist is not enough — providers routinely serve a
 * valid playlist whose segments 403/404. So for playlists we also resolve and
 * probe the first few media entries; any one answering keeps the channel.
 */
object StreamProbe {

    /**
     * The outcome of one probe.
     *
     * [drm] is the interesting part: it is read from the manifest itself rather than
     * from a hint in the add-on's answer. A DASH manifest with `<ContentProtection>`
     * or an HLS playlist with a `SAMPLE-AES` key really is encrypted, while a link
     * that merely *mentions* a ClearKey (because the add-on's own proxy is the one
     * decrypting it) is perfectly playable.
     *
     * [status] carries the HTTP status the server answered with, if it answered at
     * all. A 403/404 is proof that the link is broken; a timeout or a DNS failure
     * says nothing about the link and must not be treated as one.
     */
    data class Result(
        val playable: Boolean,
        val drm: Boolean = false,
        val status: Int? = null,
    ) {
        /** True when the server actively rejected the request. */
        val rejected: Boolean get() = status != null && status >= 400
    }

    // Dead CDN links are the norm on public add-ons. Keep the per-request
    // ceiling low so one unreachable host can't stall the whole search; the
    // caller also enforces an overall time budget.
    private val client = OkHttpClient.Builder()
        .connectTimeout(4, TimeUnit.SECONDS)
        .readTimeout(5, TimeUnit.SECONDS)
        .callTimeout(7, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    /** True when the manifest is protected by a DRM system the player cannot open. */
    fun isDrmManifest(body: String): Boolean {
        if (body.contains("<ContentProtection", ignoreCase = true)) return true
        return body.lineSequence().any { line ->
            val key = line.trim()
            if (!key.startsWith("#EXT-X-KEY:", ignoreCase = true)) return@any false
            val encrypted = key.contains("METHOD=SAMPLE-AES", ignoreCase = true) ||
                key.contains("METHOD=SAMPLE-AES-CTR", ignoreCase = true)
            // KEYFORMAT="identity" is plain AES-128, which the player handles.
            encrypted && !key.contains("KEYFORMAT=\"identity\"", ignoreCase = true)
        }
    }

    suspend fun probe(url: String, headers: Map<String, String> = emptyMap()): Result =
        withContext(Dispatchers.IO) {
            runCatching {
                val request = requestFor(url, headers)
                client.newCall(request).execute().use { response ->
                    if (!isSuccess(response.code)) {
                        return@withContext Result(false, status = response.code)
                    }
                    val isPlaylist = response.header("Content-Type").orEmpty()
                        .contains("mpegurl", true) ||
                        url.substringBefore('?').endsWith(".m3u8", true) ||
                        url.substringBefore('?').endsWith(".mpd", true)
                    if (!isPlaylist) return@withContext Result(true)

                    val body = response.body?.string().orEmpty()
                    if (body.isBlank()) return@withContext Result(false)
                    if (!body.contains("#EXTM3U", true) && !body.contains("<MPD", true)) {
                        return@withContext Result(false)
                    }
                    val drm = isDrmManifest(body)

                    // Providers often publish several variants. A broken first entry
                    // must not condemn an otherwise playable channel, so try a few.
                    val entries = body.lineSequence()
                        .map { it.trim() }
                        .filter { it.isNotEmpty() && !it.startsWith("#") }
                        .take(MAX_PLAYLIST_ENTRIES)
                        .mapNotNull { entry ->
                            runCatching {
                                URI.create(entry).takeIf { it.isAbsolute }?.toString()
                                    ?: URI.create(url).resolve(entry).toString()
                            }.getOrNull()
                        }
                        .toList()
                    if (entries.isEmpty()) return@withContext Result(false, drm)

                    val playable = entries.any { absolute ->
                        runCatching {
                            client.newCall(requestFor(absolute, headers)).execute().use { segment ->
                                isSuccess(segment.code)
                            }
                        }.getOrDefault(false)
                    }
                    Result(playable, drm)
                }
            }.getOrDefault(Result(false))
        }

    suspend fun isPlayable(url: String, headers: Map<String, String> = emptyMap()): Boolean =
        probe(url, headers).playable

    private fun requestFor(url: String, headers: Map<String, String>): Request =
        Request.Builder().url(url).apply {
            // Match the player's request: signed links may reject a probe that only
            // forwards User-Agent/Referer.
            headers.forEach { (name, value) -> header(name, value) }
            if (headers.keys.none { it.equals("User-Agent", ignoreCase = true) }) {
                header("User-Agent", DEFAULT_USER_AGENT)
            }
            header("Range", "bytes=0-0")
        }.build()

    /** 416 means the resource exists but is smaller than the requested range. */
    private fun isSuccess(code: Int): Boolean = code in 200..399 || code == 416

    private const val MAX_PLAYLIST_ENTRIES = 3

    private const val DEFAULT_USER_AGENT =
        "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36"
}
