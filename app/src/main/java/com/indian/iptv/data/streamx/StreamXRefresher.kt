package com.indian.iptv.data.streamx

import com.indian.iptv.data.remote.HttpClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request

/**
 * Re-reads a workers.dev mirror when its signed cookie has expired.
 *
 * These mirrors sign their streams with a short-lived `__hdnea__` cookie, so a
 * channel that played in the morning can answer 403 in the afternoon. The stream
 * URL and the ClearKeys stay the same — only the signature has to be refreshed,
 * which is one small JSON download.
 */
object StreamXRefresher {

    /**
     * Refreshes the credentials for [channelId] (`streamx:<entry id>`).
     *
     * Returns true when the mirror entry was found and its new cookie stored, so
     * playback can be retried immediately.
     */
    suspend fun refresh(
        channelId: String,
        currentUrl: String,
        mirrorUrls: List<String>,
    ): Boolean = withContext(Dispatchers.IO) {
        for (mirror in mirrorUrls) {
            val text = runCatching {
                val request = Request.Builder().url(mirror).build()
                HttpClient.okHttp.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) return@use null
                    response.body?.string()
                }
            }.getOrNull() ?: continue
            if (!StreamX.looksLike(text)) continue
            val entries = StreamX.parse(text)
            if (entries.isEmpty()) continue
            val match = entries.firstOrNull { entry ->
                "streamx:${entry.id}" == channelId || entry.url == currentUrl
            } ?: continue
            // Store every entry's fresh credentials, not just this channel's: they all
            // share the same short-lived signature.
            StreamKeyStore.putAll(
                entries.associate {
                    it.url to StreamCredentials(clearKeys = it.clearKeys, cookie = it.cookie)
                },
            )
            return@withContext true
        }
        false
    }
}
