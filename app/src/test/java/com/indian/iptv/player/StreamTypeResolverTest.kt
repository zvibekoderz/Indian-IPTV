package com.indian.iptv.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class StreamTypeResolverTest {

    @Test
    fun urlExtensionsAreRecognised() {
        assertEquals(StreamKind.HLS, StreamTypeResolver.fromUrl("http://x/live.m3u8?auth=abc"))
        assertEquals(StreamKind.DASH, StreamTypeResolver.fromUrl("http://x/live.mpd?auth=abc"))
        assertEquals(StreamKind.PROGRESSIVE, StreamTypeResolver.fromUrl("http://x/movie.mkv"))
        assertEquals(StreamKind.PROGRESSIVE, StreamTypeResolver.fromUrl("http://x/render.ts?auth=abc"))
    }

    @Test
    fun aJioTvGoUrlSaysNothingAboutItsType() {
        // This is exactly why the response has to be inspected.
        assertNull(StreamTypeResolver.fromUrl("http://192.168.1.19:8080/live/143"))
        assertNull(StreamTypeResolver.fromUrl("http://192.168.1.19:8080/live/mpd/3372"))
    }

    @Test
    fun contentTypeIsUsedWhenItNamesAContainer() {
        assertEquals(StreamKind.HLS, StreamTypeResolver.fromContentType("application/vnd.apple.mpegurl"))
        assertEquals(StreamKind.HLS, StreamTypeResolver.fromContentType("application/x-mpegURL"))
        assertEquals(StreamKind.DASH, StreamTypeResolver.fromContentType("application/dash+xml"))
        assertEquals(StreamKind.PROGRESSIVE, StreamTypeResolver.fromContentType("video/MP2T"))
        // JioTV-Go serves playlists as text/plain, which says nothing.
        assertNull(StreamTypeResolver.fromContentType("text/plain; charset=utf-8"))
    }

    @Test
    fun theBodyDecidesWhenNothingElseDoes() {
        assertEquals(StreamKind.HLS, StreamTypeResolver.sniff("#EXTM3U\n#EXT-X-VERSION:7"))
        assertEquals(StreamKind.DASH, StreamTypeResolver.sniff("<?xml version=\"1.0\"?><MPD xmlns=\"…\">"))
        assertNull(StreamTypeResolver.sniff("{\"message\":\"No eligible plans found\"}"))
    }

    @Test
    fun theFinalUrlAfterRedirectsIdentifiesHls() {
        // /live/143 -> /render.m3u8?auth=… — only the redirected URL has the extension.
        assertEquals(
            StreamKind.HLS,
            StreamTypeResolver.fromUrl("http://192.168.1.19:8080/render.m3u8?auth=abc&channel_key_id=143"),
        )
    }
}
