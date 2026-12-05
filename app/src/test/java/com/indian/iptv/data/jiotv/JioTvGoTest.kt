package com.indian.iptv.data.jiotv

import com.indian.iptv.data.ContentType
import com.indian.iptv.data.jiotv.JioTvGo.toDomain
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class JioTvGoTest {

    @Test
    fun normalizeAcceptsServerAndPageUrls() {
        assertEquals("http://192.168.1.10:5001", JioTvGo.normalize("192.168.1.10:5001"))
        assertEquals("http://192.168.1.10:5001", JioTvGo.normalize("http://192.168.1.10:5001/"))
        assertEquals(
            "http://192.168.1.10:5001",
            JioTvGo.normalize("http://192.168.1.10:5001/playlist.m3u"),
        )
        assertEquals("http://192.168.1.10:5001", JioTvGo.normalize("http://192.168.1.10:5001/channels"))
        assertNull(JioTvGo.normalize(""))
        assertNull(JioTvGo.normalize("ftp://example.com"))
    }

    @Test
    fun streamUrlsFollowTheQualitySetting() {
        assertEquals(
            "http://192.168.1.10:5001/live/123.m3u8",
            JioTvGo.streamUrl("http://192.168.1.10:5001", "123"),
        )
        assertEquals(
            "http://192.168.1.10:5001/live/medium/123.m3u8",
            JioTvGo.streamUrl("http://192.168.1.10:5001/", "123", "medium"),
        )
    }

    @Test
    fun channelsAreParsedFromTheServerPayload() {
        val json = JSONObject(
            """{"code":200,"message":"success","result":[
                {"channel_id":123,"channel_name":"Star Plus HD","logoUrl":"Star_Plus_HD.png",
                 "channelCategoryId":5,"channelLanguageId":1,"isHD":true},
                {"channel_id":"456","channel_name":"Colors Kannada","logoUrl":"Colors_Kannada.png",
                 "channelCategoryId":5,"channelLanguageId":13,"isHD":false},
                {"channel_id":789,"channel_name":"","logoUrl":"x.png"}
            ]}""".trimIndent(),
        )
        val channels = JioTvGo.parseChannels(json, "http://192.168.1.10:5001")
        assertEquals(2, channels.size)

        val first = channels[0]
        assertEquals("Star Plus HD", first.name)
        assertEquals("http://192.168.1.10:5001/live/123.m3u8", first.streamUrl)
        assertEquals("http://192.168.1.10:5001/jtvimage/Star_Plus_HD.png", first.logoUrl)
        assertEquals("Entertainment", first.category)
        assertEquals("Hindi", first.language)
        assertEquals("hi", first.languageCode)
        assertTrue(first.isHd)

        assertEquals("Kannada", channels[1].language)
        assertEquals("kn", channels[1].languageCode)
    }

    @Test
    fun aServerChannelBecomesANormalTvChannel() {
        val json = JSONObject(
            """{"result":[{"channel_id":123,"channel_name":"Colors Kannada","logoUrl":"c.png",
                "channelCategoryId":5,"channelLanguageId":13,"isHD":false}]}""".trimIndent(),
        )
        val channel = JioTvGo.parseChannels(json, "http://192.168.1.10:5001").single().toDomain()
        // The id is namespaced so it cannot collide with an M3U or add-on channel,
        // and it is stable across refreshes so favourites survive them.
        assertEquals("jiotv:123", channel.id)
        assertEquals(ContentType.TV, channel.type)
        assertEquals("JioTV Go · Entertainment", channel.groupTitle)
        assertEquals("http://192.168.1.10:5001/live/123.m3u8", channel.streamUrl)
        // The server's own guide is keyed by the JioTV channel id.
        assertEquals("123", channel.epgChannelId)
        assertEquals(listOf("kn"), channel.languages)
        assertEquals(listOf("Entertainment"), channel.genres)
    }

    @Test
    fun anUnknownCategoryFallsBackToTheSourceName() {
        val json = JSONObject(
            """{"result":[{"channel_id":1,"channel_name":"X","logoUrl":"x.png",
                "channelCategoryId":0,"channelLanguageId":0}]}""".trimIndent(),
        )
        val channel = JioTvGo.parseChannels(json, "http://192.168.1.10:5001").single().toDomain()
        assertEquals("JioTV Go", channel.groupTitle)
        assertNull(channel.languages.firstOrNull())
    }

    @Test
    fun guideUrlPointsAtTheServer() {
        assertEquals("http://192.168.1.10:5001/epg.xml.gz", JioTvGo.epgUrl("http://192.168.1.10:5001/"))
    }

    @Test
    fun dashEntriesFallBackToTheirHlsEquivalent() {
        // /live/mpd/{id} is Widevine-protected; /live/{id} is the same channel in HLS.
        assertEquals(
            "http://192.168.1.19:8080/live/3372",
            JioTvGo.hlsFallback("http://192.168.1.19:8080/live/mpd/3372"),
        )
        assertEquals(
            "http://192.168.1.19:8080/live/3372?auth=abc",
            JioTvGo.hlsFallback("http://192.168.1.19:8080/live/mpd/3372?auth=abc"),
        )
        assertTrue(JioTvGo.needsHlsFallback("http://192.168.1.19:8080/live/mpd/3372"))
    }

    @Test
    fun otherUrlsAreNotRewritten() {
        assertEquals(
            "http://192.168.1.19:8080/live/143",
            JioTvGo.hlsFallback("http://192.168.1.19:8080/live/143"),
        )
        assertEquals(
            "https://cdn.example.com/movie.mpd",
            JioTvGo.hlsFallback("https://cdn.example.com/movie.mpd"),
        )
    }

    @Test
    fun anErrorPayloadHasNoChannels() {
        // A signed-out server answers with an error object; the caller turns the
        // missing result array into a helpful message instead of an empty import.
        val json = JSONObject("""{"message":"not logged in"}""")
        assertTrue(JioTvGo.parseChannels(json, "http://x").isEmpty())
        assertNull(json.optJSONArray("result"))
    }
}
