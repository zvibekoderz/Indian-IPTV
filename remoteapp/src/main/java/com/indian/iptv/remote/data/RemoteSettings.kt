package com.indian.iptv.remote.data

import android.content.Context

/** Where the TV is, and the token it expects. Kept across restarts. */
class RemoteSettings(context: Context) {

    private val prefs = context.getSharedPreferences("iptv_remote", Context.MODE_PRIVATE)

    /** `192.168.1.19` or `192.168.1.19:8766` — scheme and trailing slash are optional. */
    var host: String
        get() = prefs.getString(KEY_HOST, "").orEmpty()
        set(value) {
            prefs.edit().putString(KEY_HOST, value.trim()).apply()
        }

    /** The token shown in Settings → Remote control on the TV. */
    var token: String
        get() = prefs.getString(KEY_TOKEN, "").orEmpty()
        set(value) {
            prefs.edit().putString(KEY_TOKEN, value.trim()).apply()
        }

    /** Cached while the TV is online so Wake-on-LAN can work when its server is asleep. */
    var wakeMacAddress: String
        get() = prefs.getString(KEY_WAKE_MAC, "").orEmpty()
        set(value) {
            prefs.edit().putString(KEY_WAKE_MAC, value.trim().uppercase()).apply()
        }

    var wakeBroadcastAddress: String
        get() = prefs.getString(KEY_WAKE_BROADCAST, "").orEmpty()
        set(value) {
            prefs.edit().putString(KEY_WAKE_BROADCAST, value.trim()).apply()
        }

    val isConfigured: Boolean get() = host.isNotBlank() && token.isNotBlank()

    companion object {
        private const val KEY_HOST = "tv_host"
        private const val KEY_TOKEN = "tv_token"
        private const val KEY_WAKE_MAC = "tv_wake_mac"
        private const val KEY_WAKE_BROADCAST = "tv_wake_broadcast"
    }
}
