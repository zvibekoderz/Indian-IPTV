package com.indian.iptv.data.remotecontrol

import android.content.Context
import android.media.AudioManager
import android.util.Log
import com.indian.iptv.IptvApp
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
                method == "GET" && path == "remote/channels" ->
                    channelsJson(dao, query["q"].orEmpty(), query["limit"]?.toIntOrNull() ?: 60)
                method == "GET" && path == "remote/favorites" -> favoritesJson(dao, app)
                method == "POST" && path == "remote/key" -> keyJson(json)
                method == "POST" && path == "remote/play" -> playJson(json)
                method == "POST" && path == "remote/favorite" -> favoriteJson(dao, app, json)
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

    private fun keyJson(json: JSONObject): JSONObject {
        val key = json.optString("key").uppercase()
        val ok = RemoteControl.dispatchKey(key)
        return JSONObject().put("ok", ok).put("key", key)
    }

    private fun playJson(json: JSONObject): JSONObject {
        val id = json.optString("id").trim()
        if (id.isEmpty()) return JSONObject().put("ok", false).put("error", "missing id")
        val ok = RemoteControl.play(id, json.optString("name"))
        return JSONObject().put("ok", ok).put("id", id)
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
