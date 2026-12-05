package com.indian.iptv.player

import com.indian.iptv.data.remote.HttpClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.ConcurrentHashMap

/** The container a stream actually is, decided from the response, not the URL. */
enum class StreamKind { HLS, DASH, PROGRESSIVE }

/**
 * What a stream URL turned out to be once the server answered.
 *
 * [finalUrl] is the URL after redirects. It matters because JioTV-Go answers
 * `/live/143` with a redirect to `/render.m3u8?auth=…` — the original URL has no
 * extension at all, so the type can only be learned from the response.
 */
data class StreamType(
    val kind: StreamKind,
    val finalUrl: String,
    val contentType: String?,
)

/** The server refused the request. [body] is a short excerpt, never media. */
class StreamHttpException(
    val status: Int,
    val body: String,
    val url: String,
) : Exception("HTTP $status")

/**
 * Finds out what a stream URL really serves before the player is pointed at it.
 *
 * ExoPlayer's `DefaultMediaSourceFactory` picks the media source from the URL
 * extension. JioTV-Go's `/live/{id}` and `/live/mpd/{id}` have none, so without
 * this step the M3U8 playlist (or an MPD, or a JSON error body) is handed to the
 * progressive extractors, which fail with "Error parsing container unsupported".
 *
 * Only URLs whose type is not obvious are probed, so ordinary IPTV, Xtream and
 * add-on playback is completely unaffected.
 */
object StreamTypeResolver {

    private const val SNIFF_BYTES = 4096
    private const val ERROR_BODY_BYTES = 1024
    private const val CACHE_TTL_MS = 10 * 60_000L

    private data class Cached(val at: Long, val type: StreamType)

    private val cache = ConcurrentHashMap<String, Cached>()

    /**
     * A short-timeout client for the probe.
     *
     * Channel zapping must not wait 45 s for an answer, and the shared client's
     * logging interceptor is deliberately removed: JioTV-Go signs every URL with
     * an `auth=` token, and a signed stream URL is a credential that must not end
     * up in logcat.
     */
    private val probeClient: OkHttpClient by lazy {
        HttpClient.okHttp.newBuilder()
            .cache(null)
            .connectTimeout(8, java.util.concurrent.TimeUnit.SECONDS)
            .readTimeout(12, java.util.concurrent.TimeUnit.SECONDS)
            .callTimeout(20, java.util.concurrent.TimeUnit.SECONDS)
            .apply { interceptors().clear() }
            .build()
    }

    /**
     * The type implied by a URL's path, or null when it says nothing useful.
     *
     * `/live/143` returns null here, which is exactly why a probe is needed.
     */
    fun fromUrl(url: String): StreamKind? {
        val path = url.substringBefore('?').substringBefore('#').lowercase()
        return when {
            path.endsWith(".m3u8") -> StreamKind.HLS
            path.endsWith(".mpd") -> StreamKind.DASH
            path.endsWith(".ts") || path.endsWith(".m2ts") ||
                path.endsWith(".mp4") || path.endsWith(".m4v") ||
                path.endsWith(".mkv") || path.endsWith(".avi") ||
                path.endsWith(".mpg") || path.endsWith(".mpeg") ||
                path.endsWith(".mov") || path.endsWith(".flv") ||
                path.endsWith(".webm") || path.endsWith(".3gp") -> StreamKind.PROGRESSIVE
            else -> null
        }
    }

    /** The type implied by an HTTP Content-Type header, if it names a container. */
    fun fromContentType(contentType: String?): StreamKind? {
        val value = contentType.orEmpty().lowercase()
        return when {
            value.contains("mpegurl") || value.contains("vnd.apple.mpegurl") -> StreamKind.HLS
            value.contains("dash+xml") -> StreamKind.DASH
            value.startsWith("video/") || value.startsWith("audio/") -> StreamKind.PROGRESSIVE
            else -> null
        }
    }

    /**
     * Last resort: look at the first bytes of the body.
     *
     * JioTV-Go serves its playlists as `text/plain`, so the Content-Type alone
     * is not enough; the playlist text itself is unambiguous.
     */
    fun sniff(body: String): StreamKind? {
        val head = body.trimStart()
        return when {
            head.startsWith("#EXTM3U") -> StreamKind.HLS
            head.startsWith("<?xml") && head.contains("<MPD") -> StreamKind.DASH
            head.startsWith("<MPD") -> StreamKind.DASH
            else -> null
        }
    }

    /**
     * Resolves [url] to the container the server really serves.
     *
     * Throws [StreamHttpException] when the server answers with an error status,
     * so the caller can explain it instead of feeding an error page to the
     * decoders. Error responses are never cached.
     */
    suspend fun resolve(
        url: String,
        headers: Map<String, String> = emptyMap(),
        client: OkHttpClient = probeClient,
    ): StreamType {
        fromUrl(url)?.let { kind ->
            return StreamType(kind, url, null)
        }
        val now = System.currentTimeMillis()
        cache[url]?.takeIf { now - it.at < CACHE_TTL_MS }?.let { return it.type }

        val probed = probe(url, headers, client)
        cache[url] = Cached(now, probed)
        return probed
    }

    /** Forgets the cached answer, e.g. after a playback failure. */
    fun invalidate(url: String) {
        cache.remove(url)
    }

    /**
     * Reads at most [max] bytes and then stops.
     *
     * Written by hand rather than using `InputStream.readNBytes`, which only
     * exists on API 31+ and would crash on the older devices this app supports.
     */
    private fun readUpTo(stream: java.io.InputStream, max: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream(max.coerceAtLeast(64))
        val buffer = ByteArray(minOf(max, 1024).coerceAtLeast(1))
        var remaining = max
        while (remaining > 0) {
            val read = stream.read(buffer, 0, minOf(buffer.size, remaining))
            if (read < 0) break
            out.write(buffer, 0, read)
            remaining -= read
        }
        return out.toByteArray()
    }

    private suspend fun probe(
        url: String,
        headers: Map<String, String>,
        client: OkHttpClient,
    ): StreamType = withContext(Dispatchers.IO) {
        val request = Request.Builder().url(url).apply {
            headers.forEach { (name, value) -> header(name, value) }
        }.build()
        client.newCall(request).execute().use { response ->
            val finalUrl = response.request.url.toString()
            val contentType = response.header("Content-Type")
            if (!response.isSuccessful) {
                // Read a short excerpt only: this is an error page, not media, and
                // it must never be handed to a decoder or cached as a stream.
                val body = response.body?.byteStream()?.let { readUpTo(it, ERROR_BODY_BYTES) }
                    ?.toString(Charsets.UTF_8).orEmpty()
                throw StreamHttpException(response.code, body, finalUrl)
            }
            val bodyStream = response.body?.byteStream()
            val head = bodyStream?.let { readUpTo(it, SNIFF_BYTES) }?.toString(Charsets.UTF_8).orEmpty()
            val kind = fromContentType(contentType)
                ?: fromUrl(finalUrl)
                ?: sniff(head)
                // Nothing recognised: let ExoPlayer try progressive, as before.
                ?: StreamKind.PROGRESSIVE
            StreamType(kind, finalUrl, contentType)
        }
    }
}
