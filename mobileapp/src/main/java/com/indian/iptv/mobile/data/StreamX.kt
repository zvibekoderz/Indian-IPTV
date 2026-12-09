package com.indian.iptv.mobile.data

import org.json.JSONArray
import org.json.JSONObject

/**
 * Reader for the JSON channel lists served by Cloudflare-Workers IPTV mirrors
 * (for example `*.streamxlive.workers.dev`).
 *
 * Entries carry `id`, `url`, `logo`, `name`, `all_keys` (ClearKey pairs) and a
 * `cookie`. The keys are published by the service for its own streams, so using
 * them is exactly what the mirror intends — nothing is bypassed.
 */
object StreamX {

    data class Entry(
        val id: String,
        val name: String,
        val logo: String?,
        val url: String,
        val category: String?,
        val cookie: String?,
        val clearKeys: Map<String, String>,
    )

    /** True when the body is this JSON list rather than an M3U playlist. */
    fun looksLike(body: String): Boolean {
        val head = body.trimStart()
        return head.startsWith("[") && head.contains("\"url\"") && head.contains("\"name\"")
    }

    fun parse(body: String): List<Entry> {
        val array = runCatching { JSONArray(body) }.getOrNull() ?: return emptyList()
        return (0 until array.length()).mapNotNull { index ->
            val obj = array.optJSONObject(index) ?: return@mapNotNull null
            val url = obj.optString("url").trim()
            val name = obj.optString("name").trim()
            if (!url.startsWith("http", true) || name.isEmpty()) return@mapNotNull null
            Entry(
                id = obj.opt("id")?.toString()?.trim().orEmpty().ifEmpty { name },
                name = name,
                logo = obj.optString("logo").trim().takeIf { it.startsWith("http", true) },
                url = url,
                category = obj.optString("category").trim().ifEmpty { null },
                cookie = obj.optString("cookie").trim().ifEmpty { null },
                clearKeys = parseKeys(obj.optString("all_keys")),
            )
        }
    }

    internal fun parseKeys(raw: String?): Map<String, String> {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return emptyMap()
        return text.split(',').mapNotNull { pair ->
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

    /** Maps an entry onto the mobile channel model, keeping its cookie as a header. */
    fun Entry.toChannel(): Channel = Channel(
        name = name,
        url = url,
        logo = logo,
        category = category?.let { "StreamX · $it" } ?: "StreamX",
        tvgId = null,
        userAgent = null,
        referrer = null,
        headers = cookie?.let { mapOf("Cookie" to it) } ?: emptyMap(),
    )

    /** The ClearKey license response ExoPlayer expects (base64url kid/k values). */
    fun licenseJson(clearKeys: Map<String, String>): String {
        val keys = JSONArray()
        clearKeys.forEach { (kidHex, keyHex) ->
            keys.put(JSONObject()
                .put("kty", "oct")
                .put("kid", hexToBase64Url(kidHex))
                .put("k", hexToBase64Url(keyHex)),
            )
        }
        return JSONObject().put("keys", keys).toString()
    }

    private fun hexToBase64Url(hex: String): String {
        val bytes = ByteArray(hex.length / 2) { index ->
            ((hex[index * 2].digitToInt(16) shl 4) or hex[index * 2 + 1].digitToInt(16)).toByte()
        }
        return java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }
}
