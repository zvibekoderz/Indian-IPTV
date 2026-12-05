package com.indian.iptv.data.jiotv

import com.indian.iptv.data.Channel
import com.indian.iptv.data.ContentType
import com.indian.iptv.data.remote.HttpClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.URI

/**
 * Client for a self-hosted **JioTV-Go** server.
 *
 * JioTV-Go is a small Go web wrapper around the JioTV Android app. Once it is
 * running and signed in with a Jio number it publishes, on its own host:
 *
 *  - `GET /channels` — the whole channel list as JSON
 *  - `GET /live/{id}.m3u8` and `GET /live/{quality}/{id}.m3u8` — the HLS streams
 *  - `GET /jtvimage/{file}` — the channel logos
 *  - `GET /epg.xml.gz` — an XMLTV guide
 *
 * The app only ever talks to the server the user configures; the JioTV API
 * itself stays behind JioTV-Go. Nothing from the JioTV-Go codebase is copied —
 * this is an independent reader of its public HTTP contract.
 */
object JioTvGo {

    /** One channel as the server publishes it, already resolved to playable URLs. */
    data class ServerChannel(
        val id: String,
        val name: String,
        val logoUrl: String?,
        val category: String?,
        val language: String?,
        val languageCode: String?,
        val isHd: Boolean,
        val streamUrl: String,
    )

    /** Quality levels the server accepts in `/live/{quality}/{id}.m3u8`. */
    val qualities: List<String> = listOf("auto", "high", "medium", "low")

    /**
     * Accepts `http://host:5001`, a trailing slash, or a URL that points at one
     * of the server's own pages (`/channels`, `/playlist.m3u`, `/play/123`).
     *
     * Returns null when the value cannot be a server address.
     */
    fun normalize(raw: String?): String? {
        var value = raw?.trim()?.trimEnd('/') ?: return null
        if (value.isEmpty()) return null
        if (!value.contains("://")) value = "http://$value"
        if (!value.startsWith("http://", true) && !value.startsWith("https://", true)) return null
        // Someone pasting the playlist or a player page means the same server.
        listOf("/playlist.m3u", "/channels", "/epg.xml.gz").forEach { suffix ->
            if (value.endsWith(suffix, true)) value = value.dropLast(suffix.length)
        }
        if (value.contains("/live/") || value.contains("/play/") || value.contains("/player/")) {
            value = value.substringBefore("/live/").substringBefore("/play/").substringBefore("/player/")
        }
        return value.trimEnd('/').takeIf { it.isNotEmpty() }
    }

    /** The HLS stream of one channel; [quality] is one of [qualities]. */
    fun streamUrl(baseUrl: String, channelId: String, quality: String = "auto"): String {
        val base = baseUrl.trimEnd('/')
        val q = quality.trim().lowercase()
        return if (q.isEmpty() || q == "auto") {
            "$base/live/$channelId.m3u8"
        } else {
            "$base/live/$q/$channelId.m3u8"
        }
    }

    /** The logo of one channel. The server publishes only the file name. */
    fun logoUrl(baseUrl: String, logoFile: String): String =
        "${baseUrl.trimEnd('/')}/jtvimage/${logoFile.trim().trimStart('/')}"

    /** The server's own XMLTV guide. */
    fun epgUrl(baseUrl: String): String = "${baseUrl.trimEnd('/')}/epg.xml.gz"

    /**
     * Rewrites a JioTV-Go DASH entry to its HLS equivalent.
     *
     * `/live/mpd/{id}` serves a Widevine-protected MPD that needs a DRM license
     * exchange this player does not perform. The same channel is always also
     * available as plain HLS at `/live/{id}`, which plays without any DRM step.
     *
     * Any other URL is returned untouched, so ordinary DASH sources keep working.
     * The query string is preserved: JioTV-Go puts the signed auth token there.
     */
    fun hlsFallback(url: String): String {
        val query = url.substringAfter('?', "")
        val path = url.substringBefore('?')
        if (!path.contains("/live/mpd/")) return url
        val rewritten = path.replace("/live/mpd/", "/live/")
        return if (query.isEmpty()) rewritten else "$rewritten?$query"
    }

    /** True when [url] is a JioTV-Go DASH entry that needs the HLS fallback. */
    fun needsHlsFallback(url: String): Boolean = hlsFallback(url) != url

    /** Downloads and parses the channel list. */
    suspend fun channels(
        baseUrl: String,
        quality: String = "auto",
        client: OkHttpClient = HttpClient.okHttp,
    ): List<ServerChannel> = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url("${baseUrl.trimEnd('/')}/channels")
            .header("User-Agent", USER_AGENT)
            .build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw JioTvGoException("HTTP ${response.code} from JioTV-Go")
            val body = response.body?.string().orEmpty()
            val json = runCatching { JSONObject(body) }
                .getOrElse { throw JioTvGoException("JioTV-Go returned invalid JSON") }
            val channels = parseChannels(json, baseUrl, quality)
            if (channels.isEmpty() && json.optJSONArray("result") == null) {
                // A server that is not signed in answers with an error object instead
                // of a channel list; say so rather than importing nothing silently.
                throw JioTvGoException("No channel list from JioTV-Go — is the server signed in?")
            }
            channels
        }
    }

    class JioTvGoException(message: String) : Exception(message)

    /**
     * Parses the `/channels` payload.
     *
     * `channel_id` is a number in the JioTV API and a string in others, so both
     * are accepted. Category and language arrive as ids and are translated with
     * the same tables the server uses.
     */
    fun parseChannels(json: JSONObject, baseUrl: String, quality: String = "auto"): List<ServerChannel> {
        val result = json.optJSONArray("result") ?: return emptyList()
        return (0 until result.length()).mapNotNull { index ->
            val obj = result.optJSONObject(index) ?: return@mapNotNull null
            // optString() would render a JSON number fine, but not a missing field.
            val id = obj.opt("channel_id")?.toString()?.trim().orEmpty()
            val name = obj.optString("channel_name").trim()
            if (id.isEmpty() || name.isEmpty()) return@mapNotNull null
            val categoryId = obj.optInt("channelCategoryId", 0)
            val languageId = obj.optInt("channelLanguageId", 0)
            val logoFile = obj.optString("logoUrl").trim()
            ServerChannel(
                id = id,
                name = name,
                logoUrl = if (logoFile.startsWith("http", true)) {
                    logoFile
                } else if (logoFile.isNotEmpty()) {
                    logoUrl(baseUrl, logoFile)
                } else {
                    null
                },
                category = categories[categoryId],
                language = languages[languageId],
                languageCode = languageCodes[languageId],
                isHd = obj.optBoolean("isHD") || name.contains("HD", ignoreCase = true),
                streamUrl = streamUrl(baseUrl, id, quality),
            )
        }
    }

    /** The same category names JioTV-Go uses in its M3U output. */
    val categories: Map<Int, String> = mapOf(
        5 to "Entertainment",
        6 to "Movies",
        7 to "Kids",
        8 to "Sports",
        9 to "Lifestyle",
        10 to "Infotainment",
        12 to "News",
        13 to "Music",
        15 to "Devotional",
        16 to "Business",
        17 to "Educational",
        18 to "Shopping",
        19 to "JioDarshan",
    )

    /** The same language names JioTV-Go uses. */
    val languages: Map<Int, String> = mapOf(
        1 to "Hindi",
        2 to "Marathi",
        3 to "Punjabi",
        4 to "Urdu",
        5 to "Bengali",
        6 to "English",
        7 to "Malayalam",
        8 to "Tamil",
        9 to "Gujarati",
        10 to "Odia",
        11 to "Telugu",
        12 to "Bhojpuri",
        13 to "Kannada",
        14 to "Assamese",
        15 to "Nepali",
        16 to "French",
        18 to "Other",
    )

    /** ISO 639 codes for the language filter, derived from the language id. */
    val languageCodes: Map<Int, String> = mapOf(
        1 to "hi",
        2 to "mr",
        3 to "pa",
        4 to "ur",
        5 to "bn",
        6 to "en",
        7 to "ml",
        8 to "ta",
        9 to "gu",
        10 to "or",
        11 to "te",
        12 to "bho",
        13 to "kn",
        14 to "as",
        15 to "ne",
        16 to "fr",
    )

    /**
     * Maps a server channel onto the app's catalogue model.
     *
     * The id is prefixed so a JioTV-Go channel never collides with an M3U or
     * add-on channel of the same name, and it is stable across refreshes, so a
     * favourite survives them.
     */
    fun ServerChannel.toDomain(): Channel = Channel(
        id = "jiotv:$id",
        name = name,
        logoUrl = logoUrl,
        groupTitle = category?.let { "JioTV Go · $it" } ?: "JioTV Go",
        streamUrl = streamUrl,
        // The server's own XMLTV guide uses the JioTV channel ids.
        epgChannelId = id,
        type = ContentType.TV,
        languages = listOfNotNull(languageCode),
        genres = listOfNotNull(category),
        isHd = isHd,
    )

    /** True when [url] points at the given server, ignoring a trailing slash. */
    fun isSameServer(url: String, baseUrl: String): Boolean {
        val target = runCatching { URI(url) }.getOrNull() ?: return false
        val base = runCatching { URI(baseUrl) }.getOrNull() ?: return false
        return target.host.equals(base.host, true) && target.port == base.port
    }

    private const val USER_AGENT = "IndianIPTV/1.0 (Android TV)"
}
