package com.indian.iptv.data.remotecontrol

import android.content.Context
import android.media.AudioManager
import android.util.Log
import com.indian.iptv.IptvApp
import com.indian.iptv.data.addon.AddonEpisodeResolver
import com.indian.iptv.data.addon.AddonStreamResolver
import com.indian.iptv.data.addon.StremioAddon
import com.indian.iptv.data.db.ChannelDao
import com.indian.iptv.data.db.toDomain
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder

/**
 * A tiny HTTP server that lets a phone on the same Wi-Fi drive the TV.
 *
 * Everything is JSON over plain HTTP on the LAN, protected by a token that is
 * shown in Settings → Remote control. There is no pairing protocol to reverse
 * engineer and no third-party dependency: the phone app simply POSTs keys and
 * reads the channel list.
 *
 * The server only ever runs inside the app process, so it is reachable exactly
 * when the app (or its player) is alive.
 */
class RemoteControlServer(
    private val context: Context,
    private val token: String,
) {

    private var socket: ServerSocket? = null
    private var thread: Thread? = null

    val port: Int get() = socket?.localPort ?: PORT

    @Synchronized
    fun start() {
        if (socket != null) return
        val server = runCatching { ServerSocket(PORT) }.getOrElse {
            Log.w(TAG, "could not open the remote-control socket", it)
            return
        }
        socket = server
        thread = Thread({ acceptLoop(server) }, "remote-control").apply {
            isDaemon = true
            start()
        }
        Log.i(TAG, "Remote control listening on port $PORT")
    }

    @Synchronized
    fun stop() {
        runCatching { socket?.close() }
        socket = null
        thread = null
    }

    private fun acceptLoop(server: ServerSocket) {
        while (!server.isClosed) {
            val client = runCatching { server.accept() }.getOrNull() ?: break
            Thread({ runCatching { kotlinx.coroutines.runBlocking { handle(client) } } }, "remote-client").apply {
                isDaemon = true
                start()
            }
        }
    }

    private suspend fun handle(client: Socket) {
        client.use { socket ->
            val reader = BufferedReader(InputStreamReader(socket.getInputStream()))
            val requestLine = reader.readLine() ?: return
            val parts = requestLine.split(" ")
            val method = parts.getOrNull(0).orEmpty()
            val target = parts.getOrNull(1).orEmpty()
            val path = target.substringBefore('?').trim('/')
            val query = parseQuery(target.substringAfter('?', ""))
            val headers = mutableMapOf<String, String>()
            var contentLength = 0
            while (true) {
                val line = reader.readLine() ?: break
                if (line.isEmpty()) break
                if (line.startsWith("Content-Length:", true)) {
                    contentLength = line.substringAfter(':').trim().toIntOrNull() ?: 0
                }
                val name = line.substringBefore(':', "")
                if (name.isNotBlank()) headers[name.lowercase()] = line.substringAfter(':').trim()
            }
            val body = CharArray(contentLength.coerceIn(0, 32_768))
            var read = 0
            while (read < body.size) {
                val n = reader.read(body, read, body.size - read)
                if (n < 0) break
                read += n
            }
            val json = runCatching { JSONObject(String(body, 0, read).ifBlank { "{}" }) }
                .getOrElse { JSONObject() }

            val out = socket.getOutputStream()
            // The token is required for everything, including the read-only calls:
            // a channel list is not secret, but playback control must not be open.
            val supplied = query["token"] ?: headers["x-remote-token"]
            if (supplied != token) {
                out.respond(401, JSONObject().put("error", "invalid token"))
                return
            }
            val app = IptvApp.get()
            val dao = app.database.channelDao()
            val response = when {
                method == "GET" && path == "remote/status" -> statusJson(app)
                method == "GET" && path == "remote/apps" -> appsJson()
                method == "POST" && path == "remote/apps/launch" -> launchAppJson(json)
                method == "GET" && path == "remote/power" -> powerJson()
                method == "POST" && path == "remote/power/admin" -> powerAdminJson()
                method == "POST" && path == "remote/power/off" -> powerOffJson()
                method == "GET" && path == "remote/channels" ->
                    channelsJson(dao, query["q"].orEmpty(), query["limit"]?.toIntOrNull() ?: 60)
                method == "GET" && path == "remote/favorites" -> favoritesJson(dao, app)
                method == "GET" && path == "remote/addons" -> addonsJson(app)
                method == "GET" && path == "remote/addons/search" ->
                    addonSearchJson(dao, query["q"].orEmpty(), query["limit"]?.toIntOrNull() ?: 40)
                method == "POST" && path == "remote/addons/play" -> addonPlayJson(json)
                method == "GET" && path == "remote/addons/meta" -> addonMetaJson(query)
                method == "GET" && path == "remote/settings" -> settingsJson(app)
                method == "POST" && path == "remote/settings" -> updateSettingsJson(app, json)
                method == "POST" && path == "remote/key" -> keyJson(json)
                method == "POST" && path == "remote/play" -> playJson(json)
                method == "POST" && path == "remote/favorite" -> favoriteJson(dao, app, json)
                method == "POST" && path == "remote/favorites/move" -> moveFavoriteJson(dao, app, json)
                method == "POST" && path == "remote/volume" -> volumeJson(json)
                method == "POST" && path == "remote/home" -> {
                    RemoteControl.goHome()
                    JSONObject().put("ok", true)
                }
                else -> JSONObject().put("error", "unknown endpoint").put("path", path)
            }
            out.respond(200, response)
        }
    }

    private fun appsJson(): JSONObject {
        val apps = installedApps(context)
        val array = JSONArray()
        apps.forEach { app ->
            array.put(JSONObject()
                .put("packageName", app.packageName)
                .put("activityName", app.activityName)
                .put("label", app.label),
            )
        }
        return JSONObject().put("count", apps.size).put("apps", array)
    }

    private fun launchAppJson(json: JSONObject): JSONObject {
        val packageName = json.optString("packageName").trim()
        if (packageName.isEmpty()) {
            return JSONObject().put("ok", false).put("error", "missing packageName")
        }
        val ok = launchInstalledApp(RemoteControl.activity ?: context, packageName)
        return JSONObject()
            .put("ok", ok)
            .put("packageName", packageName)
            .put("error", if (ok) JSONObject.NULL else "App is not installed or cannot be launched")
    }

    private fun powerJson(): JSONObject {
        val wake = RemotePower.wakeDetails()
        return JSONObject()
            .put("adminActive", RemotePower.isAdminActive(context))
            .put("wakeMacAddress", wake.macAddress)
            .put("wakeBroadcastAddress", wake.broadcastAddress)
    }

    private fun powerAdminJson(): JSONObject {
        if (RemotePower.isAdminActive(context)) {
            return JSONObject().put("ok", true).put("alreadyActive", true)
        }
        val ok = RemotePower.requestAdmin(RemoteControl.activity ?: context)
        return JSONObject()
            .put("ok", ok)
            .put("error", if (ok) JSONObject.NULL else "Device-admin setup is not supported on this TV")
    }

    private fun powerOffJson(): JSONObject {
        if (!RemotePower.isAdminActive(context)) {
            return JSONObject()
                .put("ok", false)
                .put("adminRequired", true)
                .put("error", "Activate screen-off permission on the TV first")
        }
        return JSONObject().put("ok", RemotePower.lockNow(context))
    }

    private fun statusJson(app: IptvApp): JSONObject = JSONObject()
        .put("app", "Indian IPTV")
        .put("version", com.indian.iptv.BuildConfig.VERSION_NAME)
        .put("nowPlaying", RemoteControl.nowPlayingJson())

    private suspend fun channelsJson(dao: ChannelDao, query: String, limit: Int): JSONObject {
        val rows = withContext(Dispatchers.IO) {
            dao.searchChannels("TV", query, limit.coerceIn(1, 200)).first()
        }
        val array = JSONArray()
        rows.forEach { entity ->
            val channel = entity.toDomain()
            array.put(JSONObject()
                .put("id", channel.id)
                .put("name", channel.name)
                .put("logo", channel.logoUrl)
                .put("group", channel.groupTitle)
                .put("number", channel.number)
                .put("isHd", channel.isHd),
            )
        }
        return JSONObject().put("count", rows.size).put("channels", array)
    }

    private suspend fun favoritesJson(dao: ChannelDao, app: IptvApp): JSONObject {
        val profileId = app.activeProfileId.value
        val rows = withContext(Dispatchers.IO) {
            dao.observeFavoriteChannels(profileId, "TV").first()
        }
        val array = JSONArray()
        rows.forEach { entity ->
            val channel = entity.toDomain()
            array.put(JSONObject()
                .put("id", channel.id)
                .put("name", channel.name)
                .put("logo", channel.logoUrl)
                .put("group", channel.groupTitle),
            )
        }
        return JSONObject().put("count", rows.size).put("channels", array)
    }

    /** Every setting the phone is allowed to read and change. */
    private suspend fun settingsJson(app: IptvApp): JSONObject {
        val s = app.settings
        return JSONObject()
            .put("themeAccent", s.themeAccent.first())
            .put("glassEnabled", s.glassEnabled.first())
            .put("recentlyPlayedEnabled", s.recentlyPlayedEnabled.first())
            .put("playerAspect", s.playerAspect.first())
            .put("audioLanguage", s.preferredAudioLanguage.first())
            .put("subtitleLanguage", s.preferredSubtitleLanguage.first())
            .put("jioTvGoEnabled", s.jioTvGoEnabled.first())
            .put("jioTvGoQuality", s.jioTvGoQuality.first())
            .put("addonsEnabled", s.addonsEnabled.first())
            .put("remoteControlEnabled", s.remoteControlEnabled.first())
            .put("m3uUrls", JSONArray(s.m3uUrls.first()))
            .put("addonUrls", JSONArray(s.addonUrls.first()))
    }

    /**
     * Applies a partial settings update from the phone.
     *
     * Only the keys present in the payload are touched, and a change to the
     * playlist or add-on lists kicks off a catalogue refresh so the new sources
     * actually show up on the TV.
     */
    private suspend fun updateSettingsJson(app: IptvApp, json: JSONObject): JSONObject {
        val s = app.settings
        val changed = mutableListOf<String>()
        if (json.has("themeAccent")) {
            val argb = json.optInt("themeAccent")
            s.setThemeAccent(argb)
            // Apply it straight away too: the Settings screen's own observer is only
            // alive while that screen is open.
            com.indian.iptv.ui.theme.IptvPalette.setAccent(androidx.compose.ui.graphics.Color(argb))
            changed += "themeAccent"
        }
        if (json.has("glassEnabled")) {
            val enabled = json.optBoolean("glassEnabled")
            s.setGlassEnabled(enabled)
            com.indian.iptv.ui.theme.IptvPalette.setGlassEnabled(enabled)
            changed += "glassEnabled"
        }
        if (json.has("recentlyPlayedEnabled")) {
            s.setRecentlyPlayedEnabled(json.optBoolean("recentlyPlayedEnabled"))
            changed += "recentlyPlayedEnabled"
        }
        if (json.has("playerAspect")) {
            s.setPlayerAspect(json.optString("playerAspect"))
            changed += "playerAspect"
        }
        if (json.has("audioLanguage")) {
            s.setPreferredAudioLanguage(json.optString("audioLanguage"))
            changed += "audioLanguage"
        }
        if (json.has("subtitleLanguage")) {
            s.setPreferredSubtitleLanguage(json.optString("subtitleLanguage"))
            changed += "subtitleLanguage"
        }
        if (json.has("jioTvGoQuality")) {
            s.setJioTvGoQuality(json.optString("jioTvGoQuality"))
            changed += "jioTvGoQuality"
        }
        if (json.has("jioTvGoEnabled")) {
            s.setJioTvGoEnabled(json.optBoolean("jioTvGoEnabled"))
            changed += "jioTvGoEnabled"
        }
        if (json.has("addonsEnabled")) {
            s.setAddonsEnabled(json.optBoolean("addonsEnabled"))
            changed += "addonsEnabled"
        }
        var sourceChanged = false
        json.optJSONArray("m3uUrls")?.let { array ->
            val urls = (0 until array.length())
                .map { array.optString(it).trim() }
                .filter { it.isNotBlank() }
            s.saveM3uUrls(urls)
            sourceChanged = true
            changed += "m3uUrls"
        }
        json.optJSONArray("addonUrls")?.let { array ->
            val urls = (0 until array.length())
                .map { array.optString(it).trim() }
                .filter { it.isNotBlank() }
            s.setAddonUrls(urls)
            sourceChanged = true
            changed += "addonUrls"
        }
        if (sourceChanged) {
            app.appScope.launch { app.refreshUseCase(force = true) }
        }
        // Deliberately last: switching the server off drops this very connection.
        if (json.has("remoteControlEnabled")) {
            app.setRemoteControlEnabled(json.optBoolean("remoteControlEnabled"))
            changed += "remoteControlEnabled"
        }
        return JSONObject()
            .put("ok", true)
            .put("changed", JSONArray(changed))
            .put("sourceRefresh", sourceChanged)
    }

    /** The add-ons configured on the TV, so the phone can browse their catalogues. */
    private suspend fun addonsJson(app: IptvApp): JSONObject {
        val urls = app.settings.addonUrls.first()
        val count = runCatching { app.database.channelDao().addonChannels().size }.getOrDefault(0)
        return JSONObject()
            .put("addons", JSONArray(urls))
            .put("importedChannels", count)
    }

    /**
     * Searches every add-on channel the TV has imported.
     *
     * This is the same database search the TV's own Add-ons tab uses for its local
     * hits, so the phone sees the same results the TV would show — posters, titles
     * and catalogue names included. Tapping one plays it through /remote/play.
     */
    private suspend fun addonSearchJson(dao: ChannelDao, query: String, limit: Int): JSONObject {
        val trimmed = query.trim()
        val app = IptvApp.get()
        // Local hits: the add-on channels already imported into Room.
        val rows = withContext(Dispatchers.IO) {
            dao.searchAddonChannels(trimmed, limit.coerceIn(1, 100)).first()
        }
        // Server-side hits: the add-ons' full catalogues via the Stremio ?search= extra,
        // which is what makes a search find titles that were never imported.
        val remote = if (trimmed.isEmpty()) {
            emptyList()
        } else {
            runCatching {
                AddonSearch.search(app.settings.addonUrls.first(), trimmed, limit.coerceIn(1, 100))
            }.getOrDefault(emptyList())
        }
        val seen = HashSet<String>()
        val array = JSONArray()
        fun add(id: String, type: String, name: String, poster: String?, group: String?, addon: String) {
            if (!seen.add("$type|$id")) return
            array.put(JSONObject()
                .put("id", id)
                .put("name", name)
                .put("logo", poster)
                .put("group", group)
                .put("type", type)
                .put("addon", addon),
            )
        }
        remote.forEach { add(it.id, it.type, it.name, it.poster, it.group, it.addonBase) }
        rows.forEach { entity ->
            val channel = entity.toDomain()
            add(channel.id, channel.type.name, channel.name, channel.logoUrl, channel.groupTitle, "")
        }
        return JSONObject()
            .put("query", trimmed)
            .put("count", array.length())
            .put("local", rows.size)
            .put("remote", remote.size)
            .put("channels", array)
    }

    /**
     * Plays an add-on title by resolving its stream on the fly.
     *
     * A search result is often not in the TV's database at all, so the normal
     * play-by-id path would open the wrong channel. The stream is resolved here
     * and the player is started with an ad-hoc entry instead.
     */
    private suspend fun addonPlayJson(json: JSONObject): JSONObject {
        val app = IptvApp.get()
        val rawId = json.optString("id").trim()
        val type = json.optString("type").ifBlank { "tv" }
        val name = json.optString("name").ifBlank { rawId }
        val addonBase = json.optString("addon")
        if (rawId.isEmpty()) return JSONObject().put("ok", false).put("error", "missing id")
        // A database id looks like addon:0:TV:cnc:…; the stream endpoint wants the
        // bare meta id after the last type prefix.
        val metaId = rawId.replace(Regex("^addon:\\d+:[A-Za-z]+:"), "")
        // A source the phone picked explicitly is played as-is; otherwise the best
        // stream is resolved on the add-on.
        val directUrl = json.optString("url").trim()
        if (directUrl.startsWith("http", true)) {
            val headers = json.optJSONObject("headers")?.let { obj ->
                obj.keys().asSequence().associateWith { obj.optString(it) }
            } ?: emptyMap()
            val ok = RemoteControl.playAdhoc(
                id = rawId,
                url = directUrl,
                name = name,
                headers = headers,
                contentType = when (type.lowercase()) {
                    "movie", "other" -> "MOVIE"
                    "series" -> "SERIES"
                    else -> "TV"
                },
            )
            return JSONObject().put("ok", ok).put("id", rawId).put("name", name)
        }
        val stream = AddonSearch.resolvePlayable(
            addonBase,
            type,
            metaId,
            app.settings.addonUrls.first(),
        ) ?: return JSONObject()
            .put("ok", false)
            .put("error", "No playable stream for this title")
        val ok = RemoteControl.playAdhoc(
            id = rawId,
            url = stream.url,
            name = name,
            headers = stream.headers,
            // Films, series and anime are VOD, not live TV: the player shows its
            // progress and continue-watching behaviour for them.
            contentType = when (type.lowercase()) {
                "movie", "other" -> "MOVIE"
                "series" -> "SERIES"
                else -> "TV"
            },
        )
        return JSONObject().put("ok", ok).put("id", rawId).put("name", name)
    }

    /**
     * A title's episode list, so the phone can offer a picker instead of playing
     * whatever the add-on happens to return first.
     */
    private suspend fun addonMetaJson(query: Map<String, String>): JSONObject {
        val type = query["type"].orEmpty().ifBlank { "other" }
        val id = query["id"].orEmpty()
        val addonBase = query["addon"].orEmpty()
        if (id.isEmpty()) return JSONObject().put("error", "missing id")
        val metaId = id.replace(Regex("^addon:\\d+:[A-Za-z]+:"), "")
        val app = IptvApp.get()
        val configured = app.settings.addonUrls.first().mapNotNull { StremioAddon.create(it) }
        val addon = StremioAddon.create(addonBase) ?: configured.firstOrNull()
            ?: return JSONObject().put("error", "no add-on configured")
        val episodes = AddonEpisodeResolver.resolve(configured, addon, type, metaId)
        val array = JSONArray()
        episodes.forEach { ep ->
            array.put(JSONObject()
                .put("id", ep.id)
                .put("title", ep.title)
                .put("season", ep.season)
                .put("episode", ep.episode)
                .put("released", ep.released)
                .put("thumbnail", ep.thumbnail)
                .put("overview", ep.overview),
            )
        }
        // Not every add-on publishes episode metadata. When there is none, the
        // title's sources are returned instead, so the phone can still offer a
        // picker (quality / provider) rather than playing the first one blindly.
        val sourcesArray = JSONArray()
        if (episodes.isEmpty()) {
            val streams = runCatching { addon.streams(type, metaId) }.getOrDefault(emptyList())
            streams.forEach { stream ->
                sourcesArray.put(JSONObject()
                    .put("url", stream.url)
                    .put("label", stream.label)
                    .put("isDrm", stream.isDrm)
                    .put("headers", JSONObject(stream.headers as Map<*, *>)),
                )
            }
        }
        return JSONObject()
            .put("id", id)
            .put("type", type)
            .put("addon", addonBase)
            .put("count", episodes.size)
            .put("episodes", array)
            .put("sources", sourcesArray)
    }

    private fun keyJson(json: JSONObject): JSONObject {
        val key = json.optString("key").uppercase()
        val ok = RemoteControl.dispatchKey(key)
        return JSONObject().put("ok", ok).put("key", key)
    }

    private suspend fun playJson(json: JSONObject): JSONObject {
        val id = json.optString("id").trim()
        if (id.isEmpty()) return JSONObject().put("ok", false).put("error", "missing id")
        val requestedName = json.optString("name")
        val channel = withContext(Dispatchers.IO) {
            IptvApp.get().database.channelDao().getChannelsByIds(listOf(id)).firstOrNull()?.toDomain()
        }
        if (channel?.streamUrl != null) {
            val ok = RemoteControl.play(id, channel.name)
            return JSONObject().put("ok", ok).put("id", id)
        }

        // Add-on search/list rows can be metadata-only. Resolve that exact add-on id
        // instead of asking the player to find a non-playable row in the full TV list.
        val ref = AddonStreamResolver.parseChannelId(id)
        if (ref != null) {
            val app = IptvApp.get()
            val urls = app.settings.addonUrls.first()
            val addonBase = urls.getOrNull(ref.sourceIndex).orEmpty()
            val stream = AddonSearch.resolvePlayable(
                addonBase = addonBase,
                type = ref.type.lowercase(),
                id = ref.metaId,
                allAddonUrls = urls,
            )
            if (stream != null) {
                val ok = RemoteControl.playAdhoc(
                    id = id,
                    url = stream.url,
                    name = channel?.name ?: requestedName,
                    headers = stream.headers,
                    contentType = channel?.type?.name ?: "TV",
                )
                return JSONObject().put("ok", ok).put("id", id)
            }
        }
        return JSONObject()
            .put("ok", false)
            .put("id", id)
            .put("error", "The selected channel has no playable stream")
    }

    private suspend fun favoriteJson(dao: ChannelDao, app: IptvApp, json: JSONObject): JSONObject {
        val id = json.optString("id").trim()
        if (id.isEmpty()) return JSONObject().put("ok", false).put("error", "missing id")
        val profileId = app.activeProfileId.value
        val favorite = json.optBoolean("favorite", true)
        withContext(Dispatchers.IO) {
            if (favorite) dao.addFavorite(profileId, id) else dao.removeFavorite(profileId, id)
        }
        return JSONObject().put("ok", true).put("id", id).put("favorite", favorite)
    }

    /**
     * Moves a favourite up (delta -1) or down (delta +1) within its own list.
     *
     * The heavy lifting is the same `moveFavorite` the TV's Manage-channels screen
     * uses, so the order is identical everywhere: home rail, Manage-channels and
     * the in-player favourites group.
     */
    private suspend fun moveFavoriteJson(dao: ChannelDao, app: IptvApp, json: JSONObject): JSONObject {
        val id = json.optString("id").trim()
        if (id.isEmpty()) return JSONObject().put("ok", false).put("error", "missing id")
        val delta = json.optInt("delta", 0).coerceIn(-1, 1)
        if (delta == 0) return JSONObject().put("ok", false).put("error", "delta must be -1 or 1")
        val profileId = app.activeProfileId.value
        withContext(Dispatchers.IO) { dao.moveFavorite(profileId, id, delta) }
        // Return the new order so the phone can repaint without a second request.
        val ordered = withContext(Dispatchers.IO) {
            dao.observeFavoriteChannels(profileId, "TV").first().map { it.toDomain() }
        }
        return JSONObject()
            .put("ok", true)
            .put("id", id)
            .put("delta", delta)
            .put("order", JSONArray(ordered.map { it.id }))
    }

    private fun volumeJson(json: JSONObject): JSONObject {
        val direction = json.optString("direction")
        val audio = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        RemoteControl.volume(direction, audio)
        return JSONObject().put("ok", true).put("direction", direction)
    }

    private fun java.io.OutputStream.respond(status: Int, json: JSONObject) {
        val bytes = json.toString().toByteArray(Charsets.UTF_8)
        val reason = if (status == 200) "OK" else "Error"
        write(
            ("HTTP/1.1 $status $reason\r\n" +
                "Content-Type: application/json; charset=utf-8\r\n" +
                "Content-Length: ${bytes.size}\r\n" +
                "Cache-Control: no-store\r\n" +
                "Connection: close\r\n\r\n").toByteArray(),
        )
        write(bytes)
        flush()
    }

    private fun parseQuery(raw: String): Map<String, String> = raw.split('&')
        .filter { it.isNotBlank() }
        .mapNotNull { pair ->
            val key = pair.substringBefore('=', "")
            if (key.isEmpty()) return@mapNotNull null
            val value = pair.substringAfter('=', "")
            runCatching { URLDecoder.decode(key, "UTF-8") }.getOrDefault(key) to
                runCatching { URLDecoder.decode(value, "UTF-8") }.getOrDefault(value)
        }
        .toMap()

    companion object {
        const val PORT = 8766
        private const val TAG = "RemoteControl"
    }
}
