package com.indian.iptv.mobile.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/**
 * Minimal reader for the Stremio addon HTTP protocol, written from scratch
 * against the public manifest/catalog/stream REST contract. No code from
 * CNCVerse Bridge is used — its license forbids copying its codebase.
 *
 * Uses org.json, which ships with Android, so the mobile module keeps its
 * "no serialization library" policy.
 */
class StremioAddon private constructor(private val root: String) {

    data class Catalog(
        val type: String,
        val id: String,
        val name: String,
        /** Extra query parameters the catalogue advertises ("search", "skip", "genre"). */
        val extras: List<String> = emptyList(),
    ) {
        val supportsSearch: Boolean get() = extras.any { it.equals("search", ignoreCase = true) }
    }

    data class Meta(
        val id: String,
        val type: String,
        val name: String,
        val poster: String?,
        val background: String?,
        val description: String?,
        val releaseInfo: String?,
        /** "poster" or "landscape" — the add-on tells us which shape the art has. */
        val posterShape: String? = null,
        /** Direct URL recovered from the add-on's own payload, bypassing any proxy. */
        val directUrl: String? = null,
        /** True when the title is only reachable through a DRM license server. */
        val isDrm: Boolean = false,
        /** Series episodes from the Stremio meta endpoint's `videos` array. */
        val videos: List<Episode> = emptyList(),
        val genres: List<String> = emptyList(),
        val imdbRating: String? = null,
        /** Native EPG schedules are not series episodes and must not be shown as such. */
        val hasScheduledVideos: Boolean = false,
    ) {
        /**
         * Videos suitable for an episode list, regardless of the add-on's type label.
         * CNCVerse Bridge uses "other" for both films and series, so checking only
         * `type == "series"` hides valid episodes even after they were parsed.
         */
        val browsableVideos: List<Episode>
            get() = if (hasScheduledVideos) emptyList() else videos
    }

    /** One episode of a series. Its [id], not the series id, resolves its streams. */
    data class Episode(
        val id: String,
        val title: String,
        val season: Int,
        val episode: Int,
        val released: String?,
        val thumbnail: String? = null,
        val overview: String? = null,
    )

    data class Stream(
        val url: String,
        val label: String,
        val headers: Map<String, String>,
        /** True when the stream is DRM-protected and needs a license/decryption step. */
        val isDrm: Boolean = false,
        /** ClearKey pairs (kid hex -> key hex) when the add-on exposes them. */
        val clearKeys: Map<String, String> = emptyMap(),
        /** ClearKey license endpoint, when the add-on publishes one. */
        val licenseUrl: String? = null,
    )

    data class Manifest(val name: String, val catalogs: List<Catalog>)

    class AddonException(message: String) : Exception(message)

    /** The add-on's root URL, without the trailing slash. */
    val baseUrl: String get() = root

    suspend fun manifest(): Manifest = parseManifest(getJson("$root/manifest.json"))

    suspend fun catalog(type: String, id: String, search: String? = null): List<Meta> {
        // Stremio catalog extras live in the path: /catalog/{type}/{id}/search={term}.json
        val extra = search?.trim()?.takeIf { it.isNotEmpty() }
            ?.let { "/search=${path(it)}" }
            .orEmpty()
        return parseCatalog(getJson("$root/catalog/${path(type)}/${path(id)}$extra.json"), type)
    }

    suspend fun streams(type: String, id: String): List<Stream> =
        parseStreams(getJson("$root/stream/${path(type)}/${path(id)}.json"), root)

    /**
     * Single-title metadata, used to rebuild a card for a saved title that is
     * not part of any currently-open catalogue.
     */
    suspend fun meta(type: String, id: String): Meta? = runCatching {
        parseMeta(
            getJson("$root/meta/${path(type)}/${path(id)}.json").optJSONObject("meta"),
            type,
        )
    }.getOrNull()

    private suspend fun getJson(url: String): JSONObject = withContext(Dispatchers.IO) {
        // Let OkHttp supply its default headers. An explicit Accept header was
        // removed while investigating empty Bridge catalogues; it was not the
        // cause, but the plain request is simpler and works for every add-on.
        val request = Request.Builder().url(url).build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw AddonException("HTTP ${response.code} from add-on")
            val body = response.body?.string().orEmpty()
            runCatching { JSONObject(body) }
                .getOrElse { throw AddonException("Add-on returned invalid JSON") }
        }
    }

    companion object {
        fun normalize(raw: String?): String? {
            var value = raw?.trim()?.trimEnd('/') ?: return null
            if (value.isEmpty()) return null
            if (!value.contains("://")) value = "http://$value"
            if (!value.startsWith("http://", true) && !value.startsWith("https://", true)) return null
            if (value.endsWith("/manifest.json", true)) {
                value = value.dropLast("/manifest.json".length)
            } else if (value.endsWith("/configure", true)) {
                value = value.dropLast("/configure".length)
            }
            return value.trimEnd('/').takeIf { it.isNotEmpty() }
        }

        fun create(raw: String?): StremioAddon? = normalize(raw)?.let(::StremioAddon)

        internal fun parseManifest(json: JSONObject): Manifest {
            val catalogs = json.optJSONArray("catalogs").orEmpty().mapNotNull { raw ->
                val obj = raw as? JSONObject ?: return@mapNotNull null
                val type = obj.optString("type").trim()
                val id = obj.optString("id").trim()
                if (type.isEmpty() || id.isEmpty()) return@mapNotNull null
                // The extras belong to the catalogue, not to the manifest: the
                // protocol advertises them per catalogue ("search", "skip", …).
                val extras = obj.optJSONArray("extra").orEmpty().mapNotNull { entry ->
                    (entry as? JSONObject)?.optString("name")?.trim()?.takeIf { it.isNotEmpty() }
                }
                Catalog(type, id, obj.optString("name").trim().ifEmpty { id }, extras)
            }
            return Manifest(json.optString("name").trim().ifEmpty { "Add-on" }, catalogs)
        }

        internal fun parseCatalog(json: JSONObject, fallbackType: String): List<Meta> =
            json.optJSONArray("metas").orEmpty().mapNotNull { raw ->
                parseMeta(raw as? JSONObject, fallbackType)
            }

        internal fun parseMeta(obj: JSONObject?, fallbackType: String): Meta? {
            if (obj == null) return null
            val metaId = obj.optString("id").trim()
            if (metaId.isEmpty()) return null
            val hints = obj.optJSONObject("behaviorHints")
            // The add-on smuggles its own playable URL inside a base64 "cnc:" payload,
            // either as the meta id or as behaviorHints.defaultVideoId. Decoding it gives
            // us a direct link that skips the add-on's streaming proxy entirely.
            val payload = decodePayload(hints?.optString("defaultVideoId"))
                ?: decodePayload(metaId)
            return Meta(
                id = metaId,
                type = obj.optString("type").trim().ifEmpty { fallbackType },
                name = obj.optString("name").trim().ifEmpty { metaId },
                poster = obj.optString("poster").trim().takeIf { it.startsWith("http", true) },
                background = obj.optString("background").trim().takeIf { it.startsWith("http", true) },
                description = obj.optString("description").trim().ifEmpty { null },
                releaseInfo = obj.optString("releaseInfo").trim()
                    .ifEmpty { obj.optString("year").trim() }
                    .ifEmpty { null },
                posterShape = obj.optString("posterShape").trim().takeIf { it.isNotEmpty() },
                directUrl = payload?.url,
                isDrm = payload?.isDrm == true,
                videos = parseEpisodes(obj.optJSONArray("videos")),
                genres = obj.optJSONArray("genres").orEmpty().mapNotNull { entry ->
                    entry?.toString()?.trim()?.takeIf { it.isNotEmpty() }
                },
                imdbRating = obj.optString("imdbRating").trim().ifEmpty { null },
                hasScheduledVideos = hints?.optBoolean("hasScheduledVideos") == true,
            )
        }

        /**
         * Parses the `meta.videos` array described by Stremio's meta contract.
         * Cinemeta uses `name` for the episode title and `number` on some entries,
         * so both are accepted in addition to the documented `title`/`episode` keys.
         */
        internal fun parseEpisodes(videos: JSONArray?): List<Episode> =
            videos.orEmpty().mapIndexedNotNull { index, raw ->
                val obj = raw as? JSONObject ?: return@mapIndexedNotNull null
                val videoId = obj.optString("id").trim()
                if (videoId.isEmpty()) return@mapIndexedNotNull null
                val season = obj.optInt("season", 0)
                val episode = obj.optInt("episode", obj.optInt("number", 0))
                val title = obj.optString("title").trim()
                    .ifEmpty { obj.optString("name").trim() }
                    .ifEmpty {
                        when {
                            episode > 0 -> "Episode $episode"
                            else -> "Episode ${index + 1}"
                        }
                    }
                Episode(
                    id = videoId,
                    title = title,
                    season = season,
                    episode = episode,
                    released = obj.optString("released").trim()
                        .ifEmpty { obj.optString("firstAired").trim() }
                        .ifEmpty { null },
                    thumbnail = obj.optString("thumbnail").trim()
                        .takeIf { it.startsWith("http", true) },
                    overview = obj.optString("overview").trim()
                        .ifEmpty { obj.optString("description").trim() }
                        .ifEmpty { null },
                )
            }

        internal fun parseStreams(json: JSONObject, root: String = ""): List<Stream> =
            json.optJSONArray("streams").orEmpty().mapNotNull { raw ->
                val obj = raw as? JSONObject ?: return@mapNotNull null
                val url = obj.optString("url").trim()
                if (!url.startsWith("http://", true) && !url.startsWith("https://", true)) {
                    return@mapNotNull null // torrent/yt streams are not playable here
                }
                val headers = mutableMapOf<String, String>()
                // `h_<Header>` query parameters are the add-on telling us which request
                // headers its CDN needs. Forwarding them as real headers is what makes
                // hotlink-protected links work.
                headers.putAll(headersFromQuery(url))
                // The same headers are also published in the stream object itself.
                // `behaviorHints.proxyHeaders.request` is the Stremio-standard place for
                // "the headers the proxy has to send" and is what the CNCVerse Bridge
                // uses. Missing them is fatal: a hotlink-protected CDN answers 404 and
                // the perfectly good stream gets blacklisted as dead.
                obj.optJSONObject("behaviorHints")?.optJSONObject("proxyHeaders")
                    ?.optJSONObject("request")?.copyInto(headers)
                obj.optJSONObject("behaviorHints")?.optJSONObject("headers")?.copyInto(headers)
                obj.optJSONObject("headers")?.copyInto(headers)
                headers.keys.removeAll { it.lowercase() in IGNORED_REQUEST_HEADERS }
                val label = listOf(obj.optString("name"), obj.optString("title"), obj.optString("description"))
                    .map { it.trim() }
                    .firstOrNull { it.isNotEmpty() }
                    ?: url.substringAfterLast('/').takeIf { it.isNotEmpty() }
                    ?: "Play"
                val clearKeys = clearKeysFrom(obj.optString("clearkey"))
                    .plus(clearKeysFrom(queryParam(url, "clearkey")))
                val payload = decodePayload(obj.optString("defaultVideoId"))
                // A ClearKey published by the add-on is usually the key for the add-on's
                // OWN decrypting proxy: the `clearkey=` parameter on a proxy URL tells
                // the proxy which key to use, and the proxy then serves a clear
                // playlist. Only a raw upstream URL that carries the key needs the
                // player to do the DRM step itself — which the bundled player cannot
                // do, so such a link is genuinely unusable.
                val servedByProxy = root.isNotEmpty() && isAddonProxy(url, root)
                val isDrm = payload?.isDrm == true || (clearKeys.isNotEmpty() && !servedByProxy)
                Stream(
                    url = url,
                    label = label,
                    headers = headers,
                    isDrm = isDrm,
                    clearKeys = clearKeys,
                    licenseUrl = payload?.licenseUrl,
                )
            }.distinctBy { it.url }

        /**
         * True when [url] is served by the add-on's own proxy.
         *
         * Add-ons such as the CNCVerse Bridge expose a `/proxy/...` endpoint that
         * fetches the real source, decrypts it when a key is supplied and serves a
         * plain playlist. A link that goes through that endpoint is therefore playable
         * by any player, even though the upstream itself is encrypted.
         */
        internal fun isAddonProxy(url: String, root: String): Boolean {
            val target = runCatching { URI(url) }.getOrNull() ?: return false
            val base = runCatching { URI(root) }.getOrNull() ?: return false
            if (!target.host.equals(base.host, ignoreCase = true)) return false
            if (effectivePort(target) != effectivePort(base)) return false
            return target.path?.contains("/proxy/") == true
        }

        /**
         * The upstream URL a proxy stream wraps, taken from its `d=` parameter.
         *
         * This is what links a proxy link to the raw source it decrypts: the raw
         * source is the encrypted original and cannot be played on its own.
         */
        internal fun proxySource(url: String): String? {
            val query = url.substringAfter('?', "").substringBefore('#')
            if (query.isEmpty()) return null
            return query.split('&')
                .firstOrNull { it.substringBefore('=').equals("d", ignoreCase = true) }
                ?.substringAfter('=', "")
                ?.takeIf { it.isNotBlank() }
                ?.let { runCatching { URLDecoder.decode(it, "UTF-8") }.getOrDefault(it) }
        }

        private fun effectivePort(uri: URI): Int = when {
            uri.port > 0 -> uri.port
            uri.scheme.equals("https", true) -> 443
            else -> 80
        }

        /**
         * Whether [url] carries a signed token that has already expired.
         *
         * Public add-ons hand out CDN links with a short-lived signature — Hotstar's
         * `hdntl=exp=…~acl=…~hmac=…` for example. A link whose signature is past its
         * expiry is a *likely* 403, but not a certainty: some CDNs keep serving such
         * links for days. So this is only ever used to rank candidates — a fresh link
         * is tried first — never to discard one outright.
         */
        internal fun isExpiredUrl(url: String?, nowSeconds: Long = System.currentTimeMillis() / 1000L): Boolean {
            val value = url?.trim().orEmpty()
            if (value.isEmpty()) return false
            return EXPIRY_PATTERN.findAll(value).any { match ->
                val stamp = match.groupValues[1].toLongOrNull() ?: return@any false
                // Only epoch-seconds timestamps count; anything else is a coincidence
                // in an opaque id and must not be mistaken for an expiry.
                stamp in 1_000_000_000L..4_102_444_800L && stamp < nowSeconds
            }
        }

        /**
         * `exp=1796256014` — also matches `exp%3D…` and `hdntl=exp=…`.
         *
         * The parameter may be percent-encoded (`hdntl%3Dexp%3D…`), which is how a
         * signed URL looks after it has been wrapped in a proxy's `d=` parameter, so
         * the separator in front of `exp` may be `=`, `%3D` or a query delimiter.
         */
        private val EXPIRY_PATTERN = Regex(
            "(?:^|[?&;=]|%3D)exp(?:%3D|=)(\\d{10})(?:[^0-9]|$)",
            RegexOption.IGNORE_CASE,
        )

        /** The playable URL + DRM details carried by a base64 "cnc:<base64>" payload. */
        private data class Payload(
            val url: String?,
            val licenseUrl: String?,
            val isDrm: Boolean,
        )

        /**
         * Decodes the add-on's own payload format. Two shapes are in the wild:
         * `Provider::{...}` (one object) and `Provider:[{...}]` (an array).
         */
        private fun decodePayload(raw: String?): Payload? {
            val value = raw?.trim().orEmpty()
            if (!value.startsWith("cnc:")) return null
            val encoded = value.removePrefix("cnc:")
            // java.util.Base64 instead of android.util.Base64: the JVM decoder is the
            // one that can be unit-tested, and it is available on every API level this
            // app supports.
            val decoded = runCatching {
                String(java.util.Base64.getDecoder().decode(encoded))
            }.recoverCatching {
                // The Bridge publishes its payloads in the URL-safe alphabet
                // (`-`/`_` instead of `+`/`/`), which the strict decoder rejects and
                // the MIME decoder silently drops — corrupting the JSON.
                String(java.util.Base64.getUrlDecoder().decode(encoded))
            }.recoverCatching {
                String(java.util.Base64.getMimeDecoder().decode(encoded))
            }.getOrNull() ?: return null
            val start = decoded.indexOfFirst { it == '{' || it == '[' }
            if (start < 0) return null
            val body = decoded.substring(start)
            val obj = runCatching {
                when (body.first()) {
                    '[' -> JSONArray(body).optJSONObject(0)
                    else -> JSONObject(body)
                }
            }.getOrNull() ?: return null
            val keys = obj.optJSONObject("drmKeys")
            val license = obj.optString("licenseUrl").trim().takeIf { it.startsWith("http", true) }
            return Payload(
                url = obj.optString("url").trim().takeIf { it.startsWith("http", true) },
                licenseUrl = license,
                isDrm = license != null || (keys != null && keys.length() > 0),
            )
        }

        /** `h_User-Agent=...` in the query string means "send this request header". */
        private fun headersFromQuery(url: String): Map<String, String> {
            val query = url.substringAfter('?', "").substringBefore('#')
            if (query.isEmpty()) return emptyMap()
            return query.split('&').mapNotNull { part ->
                val name = part.substringBefore('=')
                if (!name.startsWith("h_")) return@mapNotNull null
                val header = name.removePrefix("h_").trim()
                if (header.isEmpty()) return@mapNotNull null
                if (header.lowercase() in IGNORED_REQUEST_HEADERS) return@mapNotNull null
                header to sanitizeHeaderValue(decodeValue(part.substringAfter('=', "")))
            }.toMap()
        }

        private fun queryParam(url: String, name: String): String? {
            val query = url.substringAfter('?', "").substringBefore('#')
            if (query.isEmpty()) return null
            return query.split('&')
                .firstOrNull { it.substringBefore('=').equals(name, ignoreCase = true) }
                ?.substringAfter('=', "")
                ?.let(::decodeValue)
        }

        /**
         * `kid:key` pairs; the proxy uses them to decrypt the source stream.
         *
         * The key length varies with the provider: a plain ClearKey licence is 16
         * bytes, but some providers hand out a full 256-byte content key. Both are
         * accepted — the pair only has to look like hex.
         */
        private fun clearKeysFrom(text: String?): Map<String, String> {
            val raw = text?.trim().orEmpty()
            if (raw.isEmpty()) return emptyMap()
            return raw.split(',').mapNotNull { pair ->
                val parts = pair.split(':', limit = 2)
                if (parts.size != 2) return@mapNotNull null
                val kid = parts[0].trim().lowercase()
                val key = parts[1].trim().lowercase()
                if (!isHex(kid) || !isHex(key)) return@mapNotNull null
                kid to key
            }.toMap()
        }

        private fun isHex(value: String): Boolean =
            value.length >= 32 && value.length % 2 == 0 && value.all { it in '0'..'9' || it in 'a'..'f' }

        private fun decodeValue(value: String): String = runCatching {
            URLDecoder.decode(value, "UTF-8")
        }.getOrDefault(value)

        /**
         * Strips anything that would make the HTTP client reject the header.
         *
         * A newline inside a header value is a request-smuggling vector and OkHttp
         * throws on it — which would take the whole app down instead of just failing
         * one stream.
         */
        private fun sanitizeHeaderValue(value: String): String =
            value.replace('\r', ' ').replace('\n', ' ').trim()

        /**
         * Headers that must never be forwarded to a media request.
         *
         * Hop-by-hop headers belong to a single connection, and the content/encoding
         * ones would fight with the player, which negotiates its own transfer encoding
         * and transparently gunzips the response.
         */
        private val IGNORED_REQUEST_HEADERS = setOf(
            "connection",
            "keep-alive",
            "proxy-connection",
            "transfer-encoding",
            "upgrade",
            "te",
            "trailer",
            "host",
            "content-length",
            "content-type",
            "content-encoding",
            "accept-encoding",
            "expect",
            "sec-fetch-dest",
            "sec-fetch-mode",
            "sec-fetch-site",
            "sec-ch-ua",
            "sec-ch-ua-mobile",
            "sec-ch-ua-platform",
        )

        private val client = OkHttpClient.Builder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .callTimeout(25, TimeUnit.SECONDS)
            .build()

        private fun path(value: String): String =
            URLEncoder.encode(value, "UTF-8").replace("+", "%20")

        private fun JSONArray?.orEmpty(): List<Any?> =
            if (this == null) emptyList() else (0 until length()).map { opt(it) }

        private fun JSONObject.copyInto(target: MutableMap<String, String>) {
            keys().forEach { key ->
                val value = opt(key)?.toString()?.trim()
                if (!value.isNullOrEmpty()) target[key] = sanitizeHeaderValue(value)
            }
        }
    }
}
