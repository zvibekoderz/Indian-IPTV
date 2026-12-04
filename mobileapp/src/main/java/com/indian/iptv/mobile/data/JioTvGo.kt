package com.indian.iptv.mobile.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit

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

    /** Quality levels the server accepts in `/live/{quality}/{id}.m3u8`. */
    val qualities: List<String> = listOf("auto", "high", "medium", "low")

    class JioTvGoException(message: String) : Exception(message)

    /**
     * Accepts `http://host:5001`, a trailing slash, or a URL that points at one
     * of the server's own pages (`/channels`, `/playlist.m3u`, `/play/123`).
     */
    fun normalize(raw: String?): String? {
        var value = raw?.trim()?.trimEnd('/') ?: return null
        if (value.isEmpty()) return null
        if (!value.contains("://")) value = "http://$value"
        if (!value.startsWith("http://", true) && !value.startsWith("https://", true)) return null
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

    /** The server's own XMLTV guide, merged with the other EPG sources. */
    fun epgUrl(baseUrl: String): String = "${baseUrl.trimEnd('/')}/epg.xml.gz"

    /**
     * Parses the `/channels` payload into playable channels.
     *
     * `channel_id` is a number in the JioTV API and a string in others, so both
     * are accepted. Category and language arrive as ids and are translated with
     * the same tables the server uses.
     */
    fun parseChannels(json: JSONObject, baseUrl: String, quality: String = "auto"): List<Channel> {
        val result = json.optJSONArray("result") ?: return emptyList()
        return (0 until result.length()).mapNotNull { index ->
            val obj = result.optJSONObject(index) ?: return@mapNotNull null
            val id = obj.opt("channel_id")?.toString()?.trim().orEmpty()
            val name = obj.optString("channel_name").trim()
            if (id.isEmpty() || name.isEmpty()) return@mapNotNull null
            val logoFile = obj.optString("logoUrl").trim()
            val category = categories[obj.optInt("channelCategoryId", 0)]
            Channel(
                name = name,
                url = streamUrl(baseUrl, id, quality),
                logo = when {
                    logoFile.startsWith("http", true) -> logoFile
                    logoFile.isNotEmpty() -> logoUrl(baseUrl, logoFile)
                    else -> null
                },
                category = category?.let { "JioTV Go · $it" } ?: "JioTV Go",
                // The server's own XMLTV guide uses the JioTV channel ids.
                tvgId = id,
                userAgent = null,
                referrer = null,
            )
        }
    }

    /**
     * Loads the channel list, from cache when possible.
     *
     * The JSON is cached in internal storage, so the channels open instantly on
     * the next launch and stay available when the server is briefly offline —
     * the same behaviour the M3U playlists have.
     */
    suspend fun load(
        context: Context,
        baseUrl: String,
        quality: String = "auto",
        forceRefresh: Boolean = false,
    ): List<Channel> = withContext(Dispatchers.IO) {
        val cacheFile = File(File(context.filesDir, "jiotvgo").apply { mkdirs() }, "channels.json")
        if (!forceRefresh) {
            val cached = runCatching { cacheFile.takeIf { it.length() > 0 }?.readText() }.getOrNull()
            if (cached != null) {
                val parsed = runCatching { parseChannels(JSONObject(cached), baseUrl, quality) }
                    .getOrDefault(emptyList())
                if (parsed.isNotEmpty()) return@withContext parsed
            }
        }
        try {
            val request = Request.Builder()
                .url("${baseUrl.trimEnd('/')}/channels")
                .header("User-Agent", USER_AGENT)
                .build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) throw JioTvGoException("HTTP ${response.code} from JioTV-Go")
                val body = response.body?.string().orEmpty()
                if (body.isBlank()) throw JioTvGoException("JioTV-Go returned an empty channel list")
                val json = runCatching { JSONObject(body) }
                    .getOrElse { throw JioTvGoException("JioTV-Go returned invalid JSON") }
                val channels = parseChannels(json, baseUrl, quality)
                if (channels.isEmpty() && json.optJSONArray("result") == null) {
                    // A server that is not signed in answers with an error object
                    // instead of a channel list; say so instead of importing nothing.
                    throw JioTvGoException("No channel list from JioTV-Go — is the server signed in?")
                }
                cacheFile.writeText(body)
                channels
            }
        } catch (e: Exception) {
            // The server is offline: keep the channels we already had rather than
            // dropping the whole source.
            val cached = runCatching { cacheFile.takeIf { it.length() > 0 }?.readText() }.getOrNull()
            if (cached != null) {
                runCatching { parseChannels(JSONObject(cached), baseUrl, quality) }
                    .getOrDefault(emptyList())
            } else {
                throw e
            }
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

    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .callTimeout(30, TimeUnit.SECONDS)
        .build()

    private const val USER_AGENT = "IptvMobile/1.0 (Android)"
}
