package com.indian.iptv.data.addon

import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/**
 * Minimal reader for the Stremio addon HTTP protocol.
 *
 * This is an independent implementation of the public addon REST contract
 * (manifest.json -> catalog.json -> stream.json). It deliberately does NOT
 * reuse, copy or link any code from CNCVerse Bridge, whose license forbids
 * copying/modifying its codebase.
 *
 * Only direct http(s) streams are returned. Torrent-only and YouTube-only
 * streams are ignored because this app's player cannot play them.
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

    suspend fun manifest(): Manifest = parseManifest(getJson("$root/manifest.json"))

    suspend fun catalog(type: String, id: String, search: String? = null): List<Meta> {
        // Stremio catalog extras live in the path: /catalog/{type}/{id}/search={term}.json
        val extra = search?.trim()?.takeIf { it.isNotEmpty() }
            ?.let { "/search=${path(it)}" }
            .orEmpty()
        return parseCatalog(getJson("$root/catalog/${path(type)}/${path(id)}$extra.json"), type)
    }

    suspend fun streams(type: String, id: String): List<Stream> =
        parseStreams(getJson("$root/stream/${path(type)}/${path(id)}.json"))

    /**
     * Single-title metadata. Used by the Add-ons continue-watching row to rebuild a card
     * for a saved channel id even when the title is not part of any currently-open
     * catalogue (series, for example, are not imported into the main channels table).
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
        val request = Request.Builder()
            .url(url)
            .build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw AddonException("HTTP ${response.code} from add-on")
            }
            val body = response.body?.string().orEmpty()
            runCatching { JSONObject(body) }
                .getOrElse { throw AddonException("Add-on returned invalid JSON") }
        }
    }

    companion object {
        /** Accept a manifest URL, a root URL, or a bare host:port. Returns null when unusable. */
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
                releaseInfo = obj.optString("releaseInfo").trim().ifEmpty { null },
                posterShape = obj.optString("posterShape").trim().takeIf { it.isNotEmpty() },
                directUrl = payload?.url,
                isDrm = payload?.isDrm == true,
            )
        }

        internal fun parseStreams(json: JSONObject): List<Stream> =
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
                obj.optJSONObject("behaviorHints")?.optJSONObject("headers")?.copyInto(headers)
                obj.optJSONObject("headers")?.copyInto(headers)
                val label = listOf(obj.optString("name"), obj.optString("title"), obj.optString("description"))
                    .map { it.trim() }
                    .firstOrNull { it.isNotEmpty() }
                    ?: url.substringAfterLast('/').takeIf { it.isNotEmpty() }
                    ?: "Play"
                val clearKeys = clearKeysFrom(obj.optString("clearkey"))
                    .plus(clearKeysFrom(queryParam(url, "clearkey")))
                val payload = decodePayload(obj.optString("defaultVideoId"))
                val isDrm = clearKeys.isNotEmpty() || payload?.isDrm == true
                Stream(
                    url = url,
                    label = label,
                    headers = headers,
                    isDrm = isDrm,
                    clearKeys = clearKeys,
                    licenseUrl = payload?.licenseUrl,
                )
            }.distinctBy { it.url }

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
            val decoded = runCatching {
                String(Base64.decode(value.removePrefix("cnc:"), Base64.DEFAULT))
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
                header to decodeValue(part.substringAfter('=', ""))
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

        /** `kid:key` pairs; the proxy uses them to decrypt the source stream. */
        private fun clearKeysFrom(text: String?): Map<String, String> {
            val raw = text?.trim().orEmpty()
            if (raw.isEmpty()) return emptyMap()
            return raw.split(',').mapNotNull { pair ->
                val parts = pair.split(':', limit = 2)
                if (parts.size != 2) return@mapNotNull null
                val kid = parts[0].trim().lowercase()
                val key = parts[1].trim().lowercase()
                if (kid.length != 32 || key.length != 32) return@mapNotNull null
                kid to key
            }.toMap()
        }

        private fun decodeValue(value: String): String = runCatching {
            URLDecoder.decode(value, "UTF-8")
        }.getOrDefault(value)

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
                if (!value.isNullOrEmpty()) target[key] = value
            }
        }
    }
}
