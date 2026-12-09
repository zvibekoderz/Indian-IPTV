package com.indian.iptv.mobile.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

/**
 * Re-reads a workers.dev mirror when its signed cookie has expired.
 *
 * The stream URL and ClearKeys stay the same; only the short-lived signature has
 * to be replaced, which is one small JSON download.
 */
object StreamXRefresher {

    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .build()

    /** Returns true when a fresh cookie for [streamUrl] was stored. */
    suspend fun refresh(streamUrl: String, mirrorUrls: List<String>): Boolean =
        withContext(Dispatchers.IO) {
            for (mirror in mirrorUrls) {
                val text = runCatching {
                    val request = Request.Builder().url(mirror).build()
                    client.newCall(request).execute().use { response ->
                        if (!response.isSuccessful) return@use null
                        response.body?.string()
                    }
                }.getOrNull() ?: continue
                if (!StreamX.looksLike(text)) continue
                val entries = StreamX.parse(text)
                if (entries.none { it.url == streamUrl }) continue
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
