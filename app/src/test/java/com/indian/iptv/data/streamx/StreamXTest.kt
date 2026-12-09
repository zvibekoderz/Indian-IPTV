package com.indian.iptv.data.streamx

import com.indian.iptv.data.ContentType
import com.indian.iptv.data.streamx.StreamX.toDomain
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StreamXTest {

    private val sample = """
        [
          {"id":"1132","url":"https://cdn.example.com/a/index.mpd","logo":"https://img.example.com/a.png",
           "name":"Star Plus HD","all_keys":"67ec591936265328adf3c8aaa5a31e7d:f5d980dc94e4a933f320119491954fee",
           "cookie":"hdnea=abc","category":"Entertainment"},
          {"id":"140","url":"https://cdn.example.com/b/index.m3u8","logo":"https://img.example.com/b.png",
           "name":"Clear Channel","category":"News"},
          {"id":"1","url":"","name":"no url"}
        ]
    """.trimIndent()

    @Test
    fun detectsTheJsonListButNotAnM3uPlaylist() {
        assertTrue(StreamX.looksLike(sample))
        assertFalse(StreamX.looksLike("#EXTM3U\n#EXTINF:-1,Channel\nhttp://x/a.m3u8"))
        assertFalse(StreamX.looksLike("""{"result":[]}"""))
    }

    @Test
    fun parsesEntriesAndSkipsUnplayableOnes() {
        val entries = StreamX.parse(sample)
        assertEquals(2, entries.size)
        val first = entries[0]
        assertEquals("1132", first.id)
        assertEquals("Star Plus HD", first.name)
        assertEquals("Entertainment", first.category)
        assertEquals("hdnea=abc", first.cookie)
        assertEquals(1, first.clearKeys.size)
        assertEquals(0, entries[1].clearKeys.size)
    }

    @Test
    fun entriesBecomeTvChannelsWithTheirCookie() {
        val channel = StreamX.parse(sample).first().toDomain()
        assertEquals("streamx:1132", channel.id)
        assertEquals(ContentType.TV, channel.type)
        assertEquals("StreamX · Entertainment", channel.groupTitle)
        assertEquals("https://cdn.example.com/a/index.mpd", channel.streamUrl)
        assertEquals(mapOf("Cookie" to "hdnea=abc"), channel.headers)
    }

    @Test
    fun invalidKeysAreDropped() {
        assertEquals(0, StreamX.parseKeys("nothex:alsobad").size)
        assertEquals(0, StreamX.parseKeys("").size)
        assertEquals(1, StreamX.parseKeys("67ec591936265328adf3c8aaa5a31e7d:f5d980dc94e4a933f320119491954fee").size)
    }

    @Test
    fun licenseJsonUsesBase64UrlKeys() {
        val json = StreamX.licenseJson(
            mapOf("000102030405060708090a0b0c0d0e0f" to "0f0e0d0c0b0a09080706050403020100"),
        )
        val keys = JSONObject(json).getJSONArray("keys").getJSONObject(0)
        assertEquals("oct", keys.getString("kty"))
        assertEquals("AAECAwQFBgcICQoLDA0ODw", keys.getString("kid"))
        assertEquals("Dw4NDAsKCQgHBgUEAwIBAA", keys.getString("k"))
        // base64url: no +, / or padding
        assertFalse(keys.getString("kid").contains('+'))
        assertFalse(keys.getString("kid").contains('/'))
        assertFalse(keys.getString("kid").endsWith("="))
    }
}
