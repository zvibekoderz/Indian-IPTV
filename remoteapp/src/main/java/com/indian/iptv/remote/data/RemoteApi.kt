package com.indian.iptv.remote.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/** One channel as the TV reports it. */
data class RemoteChannel(
    val id: String,
    val name: String,
    val logo: String?,
    val group: String?,
    val number: Int?,
    val isHd: Boolean,
)

/** One add-on search result, including the add-on it came from. */
data class AddonResult(
    val type: String,
    val id: String,
    val name: String,
    val poster: String?,
    val group: String?,
    val addonBase: String,
)

/** One episode of a series, from the add-on's meta endpoint. */
data class AddonEpisode(
    val id: String,
    val title: String,
    val season: Int,
    val episode: Int,
    val released: String?,
    val thumbnail: String? = null,
    val overview: String? = null,
)

/** One playable source for a title, used when no episode metadata exists. */
data class AddonSource(
    val url: String,
    val label: String,
    val isDrm: Boolean,
    val headers: Map<String, String>,
)

/** A title's episode list, plus its sources when there are no episodes. */
data class AddonMeta(
    val type: String,
    val id: String,
    val addonBase: String,
    val episodes: List<AddonEpisode>,
    val sources: List<AddonSource> = emptyList(),
)

/** What the TV is playing right now. */
data class NowPlaying(
    val id: String?,
    val name: String?,
    val logo: String?,
    val state: String,
)

/** One installed app that the TV can open for the phone. */
data class RemoteApp(
    val packageName: String,
    val activityName: String,
    val label: String,
)

/** TV power setup and the network details cached for phone-side Wake-on-LAN. */
data class PowerInfo(
    val adminActive: Boolean,
    val wakeMacAddress: String?,
    val wakeBroadcastAddress: String?,
)

/**
 * Client for the remote-control server built into the Android TV app.
 *
 * Plain JSON over HTTP on the local network, with the token as a query
 * parameter so a request can also be tried from a browser.
 */
class RemoteApi(host: String, private val token: String) {

    private val base: String = run {
        var value = host.trim().trimEnd('/')
        if (!value.contains("://")) value = "http://$value"
        if (!value.substringAfter("://").contains(':')) value = "$value:8766"
        value
    }

    private val client = OkHttpClient.Builder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .callTimeout(20, TimeUnit.SECONDS)
        .build()

    class RemoteException(message: String) : Exception(message)

    private fun url(path: String, query: Map<String, String> = emptyMap()): String {
        val params = (query + ("token" to token)).entries
            .joinToString("&") { (k, v) ->
                "$k=" + java.net.URLEncoder.encode(v, "UTF-8")
            }
        return "$base/$path?$params"
    }

    private suspend fun get(path: String, query: Map<String, String> = emptyMap()): JSONObject =
        withContext(Dispatchers.IO) {
            val request = Request.Builder().url(url(path, query)).build()
            client.newCall(request).execute().use { response ->
                val body = response.body?.string().orEmpty()
                if (response.code == 401) throw RemoteException("Wrong token — check it on the TV")
                if (!response.isSuccessful) throw RemoteException("HTTP ${response.code} from the TV")
                runCatching { JSONObject(body) }
                    .getOrElse { throw RemoteException("The TV returned an unreadable response") }
            }
        }

    private suspend fun post(path: String, payload: JSONObject): JSONObject =
        withContext(Dispatchers.IO) {
            val request = Request.Builder()
                .url(url(path))
                .post(payload.toString().toRequestBody(JSON))
                .build()
            client.newCall(request).execute().use { response ->
                val body = response.body?.string().orEmpty()
                if (response.code == 401) throw RemoteException("Wrong token — check it on the TV")
                if (!response.isSuccessful) throw RemoteException("HTTP ${response.code} from the TV")
                runCatching { JSONObject(body) }.getOrElse { JSONObject() }
            }
        }

    suspend fun status(): NowPlaying {
        val json = get("remote/status")
        val now = json.optJSONObject("nowPlaying") ?: JSONObject()
        return NowPlaying(
            id = now.optString("id").takeIf { it.isNotBlank() && it != "null" },
            name = now.optString("name").takeIf { it.isNotBlank() && it != "null" },
            logo = now.optString("logo").takeIf { it.isNotBlank() && it != "null" },
            state = now.optString("state").ifBlank { "IDLE" },
        )
    }

    suspend fun channels(query: String = "", limit: Int = 80): List<RemoteChannel> {
        val json = get("remote/channels", mapOf("q" to query, "limit" to limit.toString()))
        val array = json.optJSONArray("channels") ?: return emptyList()
        return (0 until array.length()).mapNotNull { i ->
            val obj = array.optJSONObject(i) ?: return@mapNotNull null
            RemoteChannel(
                id = obj.optString("id"),
                name = obj.optString("name"),
                logo = obj.optString("logo").takeIf { it.startsWith("http", true) },
                group = obj.optString("group").takeIf { it.isNotBlank() && it != "null" },
                number = obj.optInt("number").takeIf { it > 0 },
                isHd = obj.optBoolean("isHd"),
            )
        }
    }

    suspend fun favorites(): List<RemoteChannel> {
        val json = get("remote/favorites")
        val array = json.optJSONArray("channels") ?: return emptyList()
        return (0 until array.length()).mapNotNull { i ->
            val obj = array.optJSONObject(i) ?: return@mapNotNull null
            RemoteChannel(
                id = obj.optString("id"),
                name = obj.optString("name"),
                logo = obj.optString("logo").takeIf { it.startsWith("http", true) },
                group = obj.optString("group").takeIf { it.isNotBlank() && it != "null" },
                number = null,
                isHd = false,
            )
        }
    }

    /** Sends a DPAD / media key to the TV. Returns false when the TV rejected it. */
    suspend fun key(name: String): Boolean =
        post("remote/key", JSONObject().put("key", name)).optBoolean("ok")

    /** Reads the TV's current settings. */
    suspend fun settings(): JSONObject = get("remote/settings")

    /** The add-ons configured on the TV and how many channels they have imported. */
    suspend fun addons(): Pair<List<String>, Int> {
        val json = get("remote/addons")
        val urls = json.optJSONArray("addons")?.let { array ->
            (0 until array.length()).map { array.optString(it) }
        }.orEmpty()
        return urls to json.optInt("importedChannels")
    }

    /** Searches every add-on channel the TV has imported. */
    suspend fun addonSearch(query: String, limit: Int = 40): List<AddonResult> {
        val json = get(
            "remote/addons/search",
            mapOf("q" to query, "limit" to limit.toString()),
        )
        val array = json.optJSONArray("channels") ?: return emptyList()
        return (0 until array.length()).mapNotNull { i ->
            val obj = array.optJSONObject(i) ?: return@mapNotNull null
            AddonResult(
                type = obj.optString("type").ifBlank { "tv" },
                id = obj.optString("id"),
                name = obj.optString("name"),
                poster = obj.optString("logo").takeIf { it.startsWith("http", true) },
                group = obj.optString("group").takeIf { it.isNotBlank() && it != "null" },
                addonBase = obj.optString("addon"),
            )
        }
    }

    /** A title's episode list, used to offer a picker for series. */
    suspend fun addonMeta(type: String, id: String, addonBase: String): AddonMeta {
        val json = get(
            "remote/addons/meta",
            mapOf("type" to type, "id" to id, "addon" to addonBase),
        )
        return parseAddonMetaJson(json, type, id, addonBase)
    }

    /** Plays an add-on title on the TV, resolving its stream there. */
    suspend fun addonPlay(
        type: String,
        id: String,
        addonBase: String,
        name: String,
        url: String? = null,
        headers: Map<String, String> = emptyMap(),
    ): Boolean {
        val payload = JSONObject()
            .put("type", type)
            .put("id", id)
            .put("addon", addonBase)
            .put("name", name)
        if (!url.isNullOrBlank()) {
            payload.put("url", url)
            if (headers.isNotEmpty()) payload.put("headers", JSONObject(headers as Map<*, *>))
        }
        val response = post("remote/addons/play", payload)
        if (!response.optBoolean("ok")) {
            throw RemoteException(response.optString("error").ifBlank { "Couldn't play that title" })
        }
        return true
    }

    /** Applies a partial settings update; returns the TV's acknowledgement. */
    suspend fun updateSettings(payload: JSONObject): JSONObject = post("remote/settings", payload)

    suspend fun play(id: String, name: String): Boolean =
        post("remote/play", JSONObject().put("id", id).put("name", name)).optBoolean("ok")

    suspend fun favorite(id: String, favorite: Boolean): Boolean =
        post("remote/favorite", JSONObject().put("id", id).put("favorite", favorite))
            .optBoolean("ok")

    /** Moves a favourite up (-1) or down (+1) in the TV's favourites order. */
    suspend fun moveFavorite(id: String, delta: Int): Boolean =
        post("remote/favorites/move", JSONObject().put("id", id).put("delta", delta))
            .optBoolean("ok")

    suspend fun volume(direction: String): Boolean =
        post("remote/volume", JSONObject().put("direction", direction)).optBoolean("ok")

    suspend fun home(): Boolean = post("remote/home", JSONObject()).optBoolean("ok")

    /** Installed launchable apps on the TV. */
    suspend fun apps(): List<RemoteApp> {
        val json = get("remote/apps")
        val array = json.optJSONArray("apps") ?: return emptyList()
        return (0 until array.length()).mapNotNull { i ->
            val obj = array.optJSONObject(i) ?: return@mapNotNull null
            val packageName = obj.optString("packageName").trim()
            val activityName = obj.optString("activityName").trim()
            if (packageName.isEmpty() || activityName.isEmpty()) return@mapNotNull null
            RemoteApp(
                packageName = packageName,
                activityName = activityName,
                label = obj.optString("label").trim().ifEmpty { packageName },
            )
        }
    }

    suspend fun launchApp(packageName: String): Boolean =
        post("remote/apps/launch", JSONObject().put("packageName", packageName)).optBoolean("ok")

    suspend fun powerInfo(): PowerInfo {
        val json = get("remote/power")
        return PowerInfo(
            adminActive = json.optBoolean("adminActive"),
            wakeMacAddress = json.optString("wakeMacAddress")
                .takeIf { it.isNotBlank() && it != "null" },
            wakeBroadcastAddress = json.optString("wakeBroadcastAddress")
                .takeIf { it.isNotBlank() && it != "null" },
        )
    }

    suspend fun requestDeviceAdmin(): Boolean = post("remote/power/admin", JSONObject()).optBoolean("ok")

    suspend fun screenOff(): Boolean = post("remote/power/off", JSONObject()).optBoolean("ok")

    private companion object {
        val JSON = "application/json; charset=utf-8".toMediaType()
    }
}

/** Kept separate from the network client so the TV response contract is unit-testable. */
internal fun parseAddonMetaJson(
    json: JSONObject,
    type: String,
    id: String,
    addonBase: String,
): AddonMeta {
    val array = json.optJSONArray("episodes")
    val episodes = if (array == null) {
        emptyList()
    } else {
        (0 until array.length()).mapNotNull { i ->
            val obj = array.optJSONObject(i) ?: return@mapNotNull null
            AddonEpisode(
                id = obj.optString("id"),
                title = obj.optString("title"),
                season = obj.optInt("season"),
                episode = obj.optInt("episode"),
                released = obj.optString("released").takeIf { it.isNotBlank() && it != "null" },
                thumbnail = obj.optString("thumbnail").takeIf { it.startsWith("http", true) },
                overview = obj.optString("overview").takeIf { it.isNotBlank() && it != "null" },
            )
        }
    }
    val sourcesArray = json.optJSONArray("sources")
    val sources = if (sourcesArray == null) {
        emptyList()
    } else {
        (0 until sourcesArray.length()).mapNotNull { i ->
            val obj = sourcesArray.optJSONObject(i) ?: return@mapNotNull null
            val headers = obj.optJSONObject("headers")?.let { h ->
                h.keys().asSequence().associateWith { h.optString(it) }
            } ?: emptyMap()
            AddonSource(
                url = obj.optString("url"),
                label = obj.optString("label").ifBlank { "Play" },
                isDrm = obj.optBoolean("isDrm"),
                headers = headers,
            )
        }
    }
    return AddonMeta(type, id, addonBase, episodes, sources)
}
