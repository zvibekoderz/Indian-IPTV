package com.indian.iptv.mobile

import com.indian.iptv.mobile.data.JioTvGo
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
        assertEquals("http://192.168.1.10:5001", JioTvGo.normalize("http://192.168.1.10:5001/play/123"))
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
            "http://192.168.1.10:5001/live/high/123.m3u8",
            JioTvGo.streamUrl("http://192.168.1.10:5001/", "123", "high"),
        )
        // An unknown quality must not produce a URL the server cannot route.
        assertEquals(
            "http://192.168.1.10:5001/live/123.m3u8",
            JioTvGo.streamUrl("http://192.168.1.10:5001", "123", "AUTO"),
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
        val channels = JioTvGo.parseChannels(json, "http://192.168.1.10:5001", "auto")
        assertEquals(2, channels.size)

        val first = channels[0]
        assertEquals("Star Plus HD", first.name)
        assertEquals("http://192.168.1.10:5001/live/123.m3u8", first.url)
        assertEquals("http://192.168.1.10:5001/jtvimage/Star_Plus_HD.png", first.logo)
        assertEquals("JioTV Go · Entertainment", first.category)
        assertEquals("123", first.tvgId)

        // A numeric channel id and a string one must both work.
        assertEquals("http://192.168.1.10:5001/live/456.m3u8", channels[1].url)
    }

    @Test
    fun qualityIsAppliedToEveryChannel() {
        val json = JSONObject(
            """{"result":[{"channel_id":123,"channel_name":"News","logoUrl":"n.png",
                "channelCategoryId":12,"channelLanguageId":6}]}""".trimIndent(),
        )
        val channels = JioTvGo.parseChannels(json, "http://192.168.1.10:5001", "low")
        assertEquals("http://192.168.1.10:5001/live/low/123.m3u8", channels.single().url)
        assertEquals("JioTV Go · News", channels.single().category)
    }

    @Test
    fun aMissingResultArrayYieldsNoChannels() {
        assertTrue(JioTvGo.parseChannels(JSONObject("{}"), "http://x").isEmpty())
    }

    @Test
    fun guideUrlPointsAtTheServer() {
        assertEquals("http://192.168.1.10:5001/epg.xml.gz", JioTvGo.epgUrl("http://192.168.1.10:5001/"))
    }
}
