package com.indian.iptv.data.addon

import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Disk cache of add-on catalogue listings and search results.
 *
 * A single catalogue can hold a couple of thousand titles and the add-on REST
 * endpoint is slow (often 5-15 s). Re-opening the Add-ons tab or re-running a
 * search therefore has to start from the previous answer instead of from an
 * empty screen, and fall back to the network only as a refresh.
 *
 * Entries are plain JSON files in the app cache directory so a large catalogue
 * never blocks the main thread through SharedPreferences.
 */
object AddonCatalogCache {

    private const val TAG = "AddonCatalogCache"
    private const val DIR = "addon_catalogs"
    private const val CATALOG_TTL_MS = 30 * 60_000L
    private const val SEARCH_TTL_MS = 15 * 60_000L
    private const val MAX_ENTRIES = 80

    private val memory = HashMap<String, TimedMetas>()
    @Volatile private var dir: File? = null

    private data class TimedMetas(val at: Long, val metas: List<StremioAddon.Meta>)

    fun init(context: Context) {
        if (dir != null) return
        dir = File(context.applicationContext.cacheDir, DIR).apply { mkdirs() }
    }

    /** Cached listing for one catalogue of one source. */
    suspend fun catalog(sourceIndex: Int, type: String, catalogId: String): List<StremioAddon.Meta>? =
        read(catalogKey(sourceIndex, type, catalogId), CATALOG_TTL_MS)

    suspend fun putCatalog(
        sourceIndex: Int,
        type: String,
        catalogId: String,
        metas: List<StremioAddon.Meta>,
    ) = write(catalogKey(sourceIndex, type, catalogId), metas, CATALOG_TTL_MS)

    /** Cached search answer for one catalogue and one term. */
    suspend fun search(
        sourceIndex: Int,
        type: String,
        catalogId: String,
        term: String,
    ): List<StremioAddon.Meta>? =
        read(searchKey(sourceIndex, type, catalogId, term), SEARCH_TTL_MS)

    suspend fun putSearch(
        sourceIndex: Int,
        type: String,
        catalogId: String,
        term: String,
        metas: List<StremioAddon.Meta>,
    ) = write(searchKey(sourceIndex, type, catalogId, term), metas, SEARCH_TTL_MS)

    fun clear() {
        synchronized(memory) { memory.clear() }
        dir?.listFiles()?.forEach { runCatching { it.delete() } }
    }

    private suspend fun read(key: String, ttl: Long): List<StremioAddon.Meta>? = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        synchronized(memory) {
            memory[key]?.takeIf { now - it.at <= ttl }?.let { return@withContext it.metas }
        }
        val file = fileFor(key) ?: return@withContext null
        if (!file.exists()) return@withContext null
        val metas = runCatching {
            val root = JSONObject(file.readText())
            if (now - root.optLong("at") > ttl) {
                runCatching { file.delete() }
                return@runCatching null
            }
            val arr = root.optJSONArray("metas") ?: return@runCatching null
            (0 until arr.length()).mapNotNull { arr.optJSONObject(it)?.toMeta() }
        }.getOrNull()
        if (metas.isNullOrEmpty()) {
            runCatching { file.delete() }
            return@withContext null
        }
        synchronized(memory) { memory[key] = TimedMetas(now, metas) }
        metas
    }

    private suspend fun write(
        key: String,
        metas: List<StremioAddon.Meta>,
        ttl: Long,
    ): Unit = withContext(Dispatchers.IO) {
        if (metas.isEmpty()) return@withContext
        synchronized(memory) { memory[key] = TimedMetas(System.currentTimeMillis(), metas) }
        val target = dir ?: return@withContext
        val file = File(target, fileName(key))
        runCatching {
            val arr = JSONArray()
            metas.forEach { arr.put(it.toJson()) }
            val root = JSONObject().put("at", System.currentTimeMillis()).put("ttl", ttl).put("metas", arr)
            // Write to a temp file first: a killed process must not leave a half-written
            // catalogue behind, which would read back as a valid but truncated listing.
            val tmp = File(target, "${fileName(key)}.tmp")
            tmp.writeText(root.toString())
            tmp.renameTo(file)
        }.onFailure { Log.w(TAG, "Couldn't cache $key: ${it.message}") }
        trim()
    }

    /** Keep the cache directory small: drop the oldest entries past the cap. */
    private fun trim() {
        val target = dir ?: return
        val files = target.listFiles { f -> f.isFile && f.name.endsWith(".json") } ?: return
        if (files.size <= MAX_ENTRIES) return
        files.sortedBy { it.lastModified() }
            .take(files.size - MAX_ENTRIES)
            .forEach { runCatching { it.delete() } }
    }

    private fun fileFor(key: String): File? = dir?.let { File(it, fileName(key)) }

    private fun fileName(key: String): String {
        // Keys contain ':' and type names; hash them so the file name is always safe.
        var hash = 17L
        for (char in key) hash = hash * 31 + char.code
        return "c${java.lang.Long.toHexString(hash)}.json"
    }

    private fun catalogKey(sourceIndex: Int, type: String, catalogId: String): String =
        "cat|$sourceIndex|$type|$catalogId"

    private fun searchKey(sourceIndex: Int, type: String, catalogId: String, term: String): String =
        "srch|$sourceIndex|$type|$catalogId|${term.trim().lowercase()}"

    private fun StremioAddon.Meta.toJson(): JSONObject = JSONObject()
        .put("id", id)
        .put("type", type)
        .put("name", name)
        .put("poster", poster)
        .put("background", background)
        .put("description", description)
        .put("releaseInfo", releaseInfo)
        .put("posterShape", posterShape)
        .put("directUrl", directUrl)
        .put("isDrm", isDrm)

    private fun JSONObject.toMeta(): StremioAddon.Meta? {
        val id = optString("id")
        if (id.isBlank()) return null
        return StremioAddon.Meta(
            id = id,
            type = optString("type"),
            name = optString("name").ifBlank { id },
            poster = optString("poster").takeIf { it.startsWith("http", true) },
            background = optString("background").takeIf { it.startsWith("http", true) },
            description = optString("description").takeIf { it.isNotBlank() },
            releaseInfo = optString("releaseInfo").takeIf { it.isNotBlank() },
            posterShape = optString("posterShape").takeIf { it.isNotBlank() },
            directUrl = optString("directUrl").takeIf { it.startsWith("http", true) },
            isDrm = optBoolean("isDrm"),
        )
    }
}
