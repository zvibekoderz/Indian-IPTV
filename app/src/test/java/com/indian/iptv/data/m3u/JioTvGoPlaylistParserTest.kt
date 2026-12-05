package com.indian.iptv.data.m3u

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Parser behaviour for the playlists a JioTV-Go server publishes through the
 * CNCVerse Bridge on the TV.
 */
class JioTvGoPlaylistParserTest {

    private val bridge = "http://192.168.1.19:8080"

    @Test
    fun hlsPlaylistKeepsNamesGroupsAndLogos() {
        val playlist = """
            #EXTM3U x-tvg-url="$bridge/epg.xml.gz"
            #EXTINF:-1 tvg-id="143" tvg-name="CNBC TV18 Prime" tvg-logo="$bridge/jtvimage/CNBCTV18Prime1.png" tvg-language="English" tvg-type="Business" group-title="Business", CNBC TV18 Prime
            $bridge/live/143
            #EXTINF:-1 tvg-id="3241" tvg-name="Star Sports" tvg-logo="$bridge/jtvimage/Star.png" tvg-language="Hindi" tvg-type="Sports" group-title="Sports", Star Sports
            $bridge/live/3241
        """.trimIndent()

        val channels = M3uParser.parse(playlist, baseUrl = "$bridge/jiotv-hls.m3u")
        assertEquals(2, channels.size)
        val first = channels[0]
        assertEquals("143", first.id)
        assertEquals("CNBC TV18 Prime", first.name)
        assertEquals("Business", first.groupTitle)
        assertEquals("$bridge/jtvimage/CNBCTV18Prime1.png", first.logoUrl)
        assertEquals("$bridge/live/143", first.streamUrl)
        assertEquals("143", first.epgChannelId)
    }

    @Test
    fun kodiPropLinesAreNeverTreatedAsStreamUrls() {
        val playlist = """
            #EXTM3U
            #EXTINF:-1 tvg-id="3372" tvg-name="Subscription" group-title="Movies", Subscription
            #KODIPROP:inputstream.adaptive.manifest_type="mpd"
            #KODIPROP:inputstream.adaptive.license_type="com.widevine.alpha"
            #KODIPROP:inputstream.adaptive.license_key=$bridge/live/key/3372
            $bridge/live/mpd/3372
        """.trimIndent()

        val channels = M3uParser.parse(playlist, baseUrl = "$bridge/playlist.m3u")
        // Exactly one channel, and its URL is the stream — not a #KODIPROP line.
        assertEquals(1, channels.size)
        assertEquals("$bridge/live/mpd/3372", channels[0].streamUrl)
    }

    @Test
    fun relativeStreamUrlsAreResolvedAgainstTheBridge() {
        val playlist = """
            #EXTM3U
            #EXTINF:-1 tvg-id="143" group-title="News", CNBC
            /render.m3u8?auth=abc123&channel_key_id=143
        """.trimIndent()
        val channels = M3uParser.parse(playlist, baseUrl = "$bridge/jiotv-hls.m3u")
        assertEquals(
            "$bridge/render.m3u8?auth=abc123&channel_key_id=143",
            channels[0].streamUrl,
        )
    }

    @Test
    fun unquotedAttributesAreAccepted() {
        // JioTV-Go writes tvg-id without quotes in its own M3U output.
        val playlist = """
            #EXTM3U
            #EXTINF:-1 tvg-id=143 tvg-name="CNBC" tvg-type="Business" group-title="Business", CNBC
            $bridge/live/143
        """.trimIndent()
        val channels = M3uParser.parse(playlist)
        assertEquals("143", channels[0].id)
        assertEquals("CNBC", channels[0].name)
        assertEquals("Business", channels[0].groupTitle)
    }

    @Test
    fun tvgNameAndTypeAreUsedWhenTheEntryHasNoDisplayNameOrGroup() {
        val playlist = """
            #EXTM3U
            #EXTINF:-1 tvg-id="9" tvg-name="Fallback Name" tvg-type="News",
            $bridge/live/9
        """.trimIndent()
        val channels = M3uParser.parse(playlist)
        assertEquals("Fallback Name", channels[0].name)
        assertEquals("News", channels[0].groupTitle)
    }

    @Test
    fun absoluteStreamUrlsAreLeftAlone() {
        assertEquals(
            "http://example.com/a.m3u8?x=1",
            M3uParser.resolveUrl("http://example.com/a.m3u8?x=1", bridge),
        )
        assertTrue(M3uParser.resolveUrl("udp://239.0.0.1:1234", bridge).startsWith("udp://"))
    }

    @Test
    fun withoutABaseUrlTheLineIsKeptVerbatim() {
        assertEquals("/render.ts?auth=x", M3uParser.resolveUrl("/render.ts?auth=x", null))
    }
}
