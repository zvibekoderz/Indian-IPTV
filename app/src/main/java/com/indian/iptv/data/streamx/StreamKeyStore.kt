package com.indian.iptv.data.streamx

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/** The ClearKeys and the cookie a mirror publishes for one stream URL. */
data class StreamCredentials(
    val clearKeys: Map<String, String> = emptyMap(),
    val cookie: String? = null,
)

/**
 * Credentials for channels imported from a workers.dev mirror.
 *
 * Room has no `headers` column, so a channel's cookie would otherwise be lost on
 * the way from the importer to the player. Keeping it here means no schema
 * migration, and the cookie can be replaced with a fresh one when the mirror's
 * signature expires. Never written to logcat.
 */
object StreamKeyStore {

    private val credentials = ConcurrentHashMap<String, StreamCredentials>()
    @Volatile private var file: File? = null

    fun init(context: Context) {
        if (file != null) return
        val target = File(context.filesDir, "streamx_keys.json")
        file = target
        runCatching {
            if (!target.exists()) return
            val json = JSONObject(target.readText())
            json.keys().forEach { url ->
                val entry = json.optJSONObject(url) ?: return@forEach
                val map = mutableMapOf<String, String>()
                entry.optJSONObject("keys")?.let { keys ->
                    keys.keys().forEach { kid -> map[kid] = keys.optString(kid) }
                }
                credentials[url] = StreamCredentials(
                    clearKeys = map,
                    cookie = entry.optString("cookie").takeIf { it.isNotBlank() },
                )
            }
        }
    }

    /** Stores a whole import's credentials with a single write. */
    fun putAll(entries: Map<String, StreamCredentials>) {
        entries.forEach { (url, value) -> credentials[url] = value }
        flush()
    }

    fun put(url: String, value: StreamCredentials) {
        credentials[url] = value
        flush()
    }

    /** The ClearKeys for [url], or null when the stream is clear. */
    fun keysFor(url: String): Map<String, String>? = credentials[url]?.clearKeys

    /** The cookie the mirror requires for [url], if it published one. */
    fun cookieFor(url: String): String? = credentials[url]?.cookie

    fun clear() {
        credentials.clear()
        flush()
    }

    private fun flush() {
        val target = file ?: return
        runCatching {
            val json = JSONObject()
            credentials.forEach { (url, value) ->
                json.put(url, JSONObject()
                    .put("keys", JSONObject(value.clearKeys as Map<*, *>))
                    .put("cookie", value.cookie),
                )
            }
            target.writeText(json.toString())
        }
    }
}
