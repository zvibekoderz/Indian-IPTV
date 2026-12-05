package com.indian.iptv.data.remote

import org.junit.Assert.assertEquals
import org.junit.Test

class HttpClientTest {

    @Test
    fun `redacts credentials in query strings and stream paths`() {
        assertEquals(
            "--> GET http://h/player_api.php?username=***&password=***&action=get_live_streams",
            HttpClient.redact("--> GET http://h/player_api.php?username=jan&password=geheim&action=get_live_streams"),
        )
        assertEquals(
            "--> GET http://h/live/***/***/1.ts",
            HttpClient.redact("--> GET http://h/live/jan/geheim/1.ts"),
        )
    }

    @Test
    fun `redacts signed stream tokens`() {
        // JioTV-Go signs every playlist, key and segment URL with an auth token.
        assertEquals(
            "--> GET http://h/render.m3u8?auth=***&channel_key_id=143",
            HttpClient.redact("--> GET http://h/render.m3u8?auth=secretToken&channel_key_id=143"),
        )
        assertEquals(
            "--> GET http://h/render.key?auth=***&channel_key_id=143",
            HttpClient.redact("--> GET http://h/render.key?auth=secretToken&channel_key_id=143"),
        )
    }
}
