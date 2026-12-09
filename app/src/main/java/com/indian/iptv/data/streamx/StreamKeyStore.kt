package com.indian.iptv.data.streamx

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * ClearKeys for the channels imported from a workers.dev mirror, keyed by their
 * stream URL.
 *
 * The channel rows in Room deliberately stay free of DRM details, so no schema
 * migration is needed: the importer writes the keys here and the player reads
 * them back when it builds the media item. Persisted in internal storage so the
 * channels keep playing offline-after-a-refresh, and never written to logcat.
 */
object StreamKeyStore {

    private val keys = ConcurrentHashMap<String, Map<String, String>>()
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
                entry.keys().forEach { kid -> map[kid] = entry.optString(kid) }
                if (map.isNotEmpty()) keys[url] = map
            }
        }
    }

    fun put(url: String, clearKeys: Map<String, String>) {
        if (clearKeys.isEmpty()) return
        keys[url] = clearKeys
        flush()
    }

    /** The ClearKeys for [url], or null when the stream is clear. */
    fun keysFor(url: String): Map<String, String>? = keys[url]

    fun clear() {
        keys.clear()
        flush()
    }

    private fun flush() {
        val target = file ?: return
        runCatching {
            val json = JSONObject()
            keys.forEach { (url, map) -> json.put(url, JSONObject(map as Map<*, *>)) }
            target.writeText(json.toString())
        }
    }
}
