package com.indian.iptv.data.remotecontrol

import android.app.Activity
import android.media.AudioManager
import android.view.KeyEvent
import com.indian.iptv.player.PlayerActivity

/**
 * State the remote-control server needs from the app itself.
 *
 * Kept in one small object so the server never has to reach into Compose:
 * the current activity (for key dispatch) and whatever is playing right now.
 */
object RemoteControl {

    /** The foreground activity, tracked by IptvApp's lifecycle callbacks. */
    @Volatile var activity: Activity? = null

    @Volatile var channelId: String? = null
    @Volatile var channelName: String? = null
    @Volatile var channelLogo: String? = null
    @Volatile var playbackState: String = "IDLE"

    /** The keys the phone remote is allowed to send. */
    val allowedKeys: Map<String, Int> = mapOf(
        "DPAD_UP" to KeyEvent.KEYCODE_DPAD_UP,
        "DPAD_DOWN" to KeyEvent.KEYCODE_DPAD_DOWN,
        "DPAD_LEFT" to KeyEvent.KEYCODE_DPAD_LEFT,
        "DPAD_RIGHT" to KeyEvent.KEYCODE_DPAD_RIGHT,
        "OK" to KeyEvent.KEYCODE_DPAD_CENTER,
        "BACK" to KeyEvent.KEYCODE_BACK,
        "MENU" to KeyEvent.KEYCODE_MENU,
        "GUIDE" to KeyEvent.KEYCODE_GUIDE,
        "PLAY_PAUSE" to KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
        "PLAY" to KeyEvent.KEYCODE_MEDIA_PLAY,
        "PAUSE" to KeyEvent.KEYCODE_MEDIA_PAUSE,
        "STOP" to KeyEvent.KEYCODE_MEDIA_STOP,
        "FAST_FORWARD" to KeyEvent.KEYCODE_MEDIA_FAST_FORWARD,
        "REWIND" to KeyEvent.KEYCODE_MEDIA_REWIND,
        "CHANNEL_UP" to KeyEvent.KEYCODE_CHANNEL_UP,
        "CHANNEL_DOWN" to KeyEvent.KEYCODE_CHANNEL_DOWN,
        "NUMBER_0" to KeyEvent.KEYCODE_0,
        "NUMBER_1" to KeyEvent.KEYCODE_1,
        "NUMBER_2" to KeyEvent.KEYCODE_2,
        "NUMBER_3" to KeyEvent.KEYCODE_3,
        "NUMBER_4" to KeyEvent.KEYCODE_4,
        "NUMBER_5" to KeyEvent.KEYCODE_5,
        "NUMBER_6" to KeyEvent.KEYCODE_6,
        "NUMBER_7" to KeyEvent.KEYCODE_7,
        "NUMBER_8" to KeyEvent.KEYCODE_8,
        "NUMBER_9" to KeyEvent.KEYCODE_9,
    )

    /** Sends a key to whatever screen the user is looking at. */
    fun dispatchKey(name: String): Boolean {
        val code = allowedKeys[name] ?: return false
        val target = activity ?: return false
        target.runOnUiThread {
            val down = KeyEvent(KeyEvent.ACTION_DOWN, code)
            val up = KeyEvent(KeyEvent.ACTION_UP, code)
            target.dispatchKeyEvent(down)
            target.dispatchKeyEvent(up)
        }
        return true
    }

    /** Goes back to the TV launcher. */
    fun goHome() {
        val target = activity ?: return
        target.runOnUiThread {
            runCatching {
                val intent = android.content.Intent(android.content.Intent.ACTION_MAIN)
                    .addCategory(android.content.Intent.CATEGORY_HOME)
                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                target.startActivity(intent)
            }
        }
    }

    /** System volume, with the TV's own volume bar shown. */
    fun volume(direction: String, audioManager: AudioManager?) {
        val manager = audioManager ?: return
        when (direction) {
            "up" -> manager.adjustStreamVolume(
                AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI,
            )
            "down" -> manager.adjustStreamVolume(
                AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI,
            )
            "mute" -> manager.adjustStreamVolume(
                AudioManager.STREAM_MUSIC, AudioManager.ADJUST_TOGGLE_MUTE, AudioManager.FLAG_SHOW_UI,
            )
        }
    }

    /** What the phone shows in its "Now playing" card. */
    fun nowPlayingJson(): org.json.JSONObject = org.json.JSONObject()
        .put("id", channelId)
        .put("name", channelName)
        .put("logo", channelLogo)
        .put("state", playbackState)

    /**
     * Starts playback of a title that is not necessarily in the TV's database.
     *
     * Add-on search results are often only known to the add-on, so the player is
     * given an ad-hoc entry (id, resolved URL, name) instead of a database id.
     */
    fun playAdhoc(
        id: String,
        url: String,
        name: String,
        headers: Map<String, String>,
        contentType: String = "TV",
    ): Boolean {
        val target = activity ?: return false
        target.runOnUiThread {
            runCatching {
                val intent = android.content.Intent(target, PlayerActivity::class.java)
                    .putExtra(PlayerActivity.EXTRA_CHANNEL_ID, id)
                    .putExtra(PlayerActivity.EXTRA_ADHOC_IDS, arrayOf(id))
                    .putExtra(PlayerActivity.EXTRA_ADHOC_URLS, arrayOf(url))
                    .putExtra(PlayerActivity.EXTRA_ADHOC_NAMES, arrayOf(name))
                    .putExtra(PlayerActivity.EXTRA_ADHOC_TYPE, contentType)
                    .putExtra(
                        PlayerActivity.EXTRA_ADHOC_HEADER_NAMES,
                        headers.keys.toTypedArray(),
                    )
                    .putExtra(
                        PlayerActivity.EXTRA_ADHOC_HEADER_VALUES,
                        headers.values.toTypedArray(),
                    )
                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                target.startActivity(intent)
            }
        }
        return true
    }

    /** This TV's address on the local network, for the Settings screen. */
    fun lanAddress(): String? = runCatching {
        java.net.NetworkInterface.getNetworkInterfaces().toList()
            .filter { it.isUp && !it.isLoopback }
            .flatMap { it.inetAddresses.toList() }
            .filterIsInstance<java.net.Inet4Address>()
            .firstOrNull { it.isSiteLocalAddress }
            ?.hostAddress
    }.getOrNull()

    /** Called by PlayerActivity whenever a new channel starts. */
    fun onChannelStarted(id: String, name: String, logo: String?) {
        channelId = id
        channelName = name
        channelLogo = logo
        playbackState = "PLAYING"
    }

    fun onPlaybackState(state: String) {
        playbackState = state
    }

    fun onPlaybackStopped() {
        playbackState = "IDLE"
        channelId = null
        channelName = null
        channelLogo = null
    }

    /** Starts playback of a channel the TV already has in its catalogue. */
    fun play(channelId: String, name: String): Boolean {
        val target = activity ?: return false
        target.runOnUiThread {
            runCatching {
                val intent = android.content.Intent(target, PlayerActivity::class.java)
                    .putExtra(PlayerActivity.EXTRA_CHANNEL_ID, channelId)
                    // Keep the full TV zap list. PlayerActivity validates the requested id
                    // and only loads this exact row separately if the list does not contain it.
                    .putExtra(PlayerActivity.EXTRA_SCOPE_TYPE, "TV")
                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                target.startActivity(intent)
            }
        }
        return true
    }
}
