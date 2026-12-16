package com.indian.iptv.mobile

import com.indian.iptv.mobile.data.StremioAddon
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StremioAddonTest {

    @Test
    fun normalizeHandlesBridgeStyleUrls() {
        assertEquals("http://127.0.0.1:8080", StremioAddon.normalize("127.0.0.1:8080/manifest.json"))
        assertEquals("https://bridge.example.com", StremioAddon.normalize("https://bridge.example.com/"))
        assertEquals("https://bridge.example.com", StremioAddon.normalize("https://bridge.example.com/configure"))
        assertNull(StremioAddon.normalize("ftp://example.com"))
        assertNull(StremioAddon.normalize(""))
    }

    @Test
    fun parseStreamsFiltersUnplayableEntries() {
        val json = JSONObject(
            """{"streams":[
                {"url":"http://192.168.1.5:8080/stream/1.m3u8","title":"720p",
                 "headers":{"Referer":"http://192.168.1.5"}},
                {"infoHash":"1234"},
                {"ytId":"abc"},
                {"url":"http://192.168.1.5:8080/stream/1.m3u8"}
            ]}""".trimIndent(),
        )
        val streams = StremioAddon.parseStreams(json)
        assertEquals(1, streams.size)
        assertEquals("720p", streams[0].label)
        assertEquals("http://192.168.1.5", streams[0].headers["Referer"])
    }

    @Test
    fun parseManifestAndCatalog() {
        val manifest = StremioAddon.parseManifest(
            JSONObject("""{"name":"Bridge","catalogs":[{"type":"movie","id":"all"}]}"""),
        )
        assertEquals("Bridge", manifest.name)
        assertEquals("all", manifest.catalogs.single().id)

        val metas = StremioAddon.parseCatalog(
            JSONObject("""{"metas":[{"id":"x1","name":"Title"}]}"""),
            "movie",
        )
        assertEquals("Title", metas.single().name)
        assertEquals("movie", metas.single().type)
        assertNull(metas.single().poster)
    }

    @Test
    fun manifestReadsTheExtrasOfEachCatalogue() {
        val manifest = StremioAddon.parseManifest(
            JSONObject(
                """{"name":"Bridge","catalogs":[
                    {"type":"movie","id":"all","extra":[{"name":"search"},{"name":"skip"}]},
                    {"type":"tv","id":"live"}
                ]}""".trimIndent(),
            ),
        )
        assertTrue(manifest.catalogs[0].supportsSearch)
        assertFalse(manifest.catalogs[1].supportsSearch)
    }

    @Test
    fun proxyHeadersAreForwarded() {
        // The Bridge publishes the headers its CDN needs under
        // behaviorHints.proxyHeaders.request — missing them means a 404.
        val json = JSONObject(
            """{"streams":[{
                "url":"http://192.168.1.19:8080/proxy/mpd/manifest.m3u8?d=x",
                "behaviorHints":{"proxyHeaders":{"request":{
                    "Referer":"https://example.com",
                    "User-Agent":"Mozilla/5.0"
                }}}
            }]}""".trimIndent(),
        )
        val stream = StremioAddon.parseStreams(json, "http://192.168.1.19:8080").single()
        assertEquals("https://example.com", stream.headers["Referer"])
        assertEquals("Mozilla/5.0", stream.headers["User-Agent"])
    }

    @Test
    fun headerQueryParametersAreForwarded() {
        val json = JSONObject(
            """{"streams":[{
                "url":"https://cdn.example.com/live.m3u8?h_User-Agent=VLC%2F3.0&h_Referer=https%3A%2F%2Fx.tld"
            }]}""".trimIndent(),
        )
        val stream = StremioAddon.parseStreams(json).single()
        assertEquals("VLC/3.0", stream.headers["User-Agent"])
        assertEquals("https://x.tld", stream.headers["Referer"])
    }

    @Test
    fun hopByHopAndContentHeadersAreDropped() {
        val json = JSONObject(
            """{"streams":[{
                "url":"https://cdn.example.com/live.m3u8",
                "headers":{
                    "Host":"evil.example.com",
                    "Content-Length":"0",
                    "Transfer-Encoding":"chunked",
                    "Referer":"https://good.example.com"
                }
            }]}""".trimIndent(),
        )
        val stream = StremioAddon.parseStreams(json).single()
        assertEquals(setOf("Referer"), stream.headers.keys)
    }

    @Test
    fun headerValuesAreSanitised() {
        val json = JSONObject(
            """{"streams":[{
                "url":"https://cdn.example.com/live.m3u8",
                "headers":{"X-Test":"a\\r\\nInjected: yes"}
            }]}""".trimIndent(),
        )
        val stream = StremioAddon.parseStreams(json).single()
        val value = stream.headers.getValue("X-Test")
        assertFalse(value.contains('\n'))
        assertFalse(value.contains('\r'))
    }

    @Test
    fun clearKeyOnTheAddonsProxyIsNotDrm() {
        // The proxy decrypts the source itself and serves a clear playlist, so the
        // key it carries must not make the stream look DRM-protected.
        val key = "0123456789abcdef0123456789abcdef"
        val json = JSONObject(
            """{"streams":[{
                "url":"http://192.168.1.19:8080/proxy/mpd/manifest.m3u8?clearkey=$key:$key"
            }]}""".trimIndent(),
        )
        val stream = StremioAddon.parseStreams(json, "http://192.168.1.19:8080").single()
        assertFalse(stream.isDrm)
        assertEquals(1, stream.clearKeys.size)
    }

    @Test
    fun clearKeyOnARawUpstreamIsDrm() {
        val key = "0123456789abcdef0123456789abcdef"
        val json = JSONObject(
            """{"streams":[{
                "url":"https://upstream.example.com/live.mpd?clearkey=$key:$key"
            }]}""".trimIndent(),
        )
        val stream = StremioAddon.parseStreams(json, "http://192.168.1.19:8080").single()
        assertTrue(stream.isDrm)
    }

    @Test
    fun base64UrlPayloadIsDecoded() {
        // The Bridge publishes its payloads in the URL-safe alphabet.
        val payload = """{"url":"https://cdn.example.com/live.m3u8","drmKeys":{}}"""
        val encoded = java.util.Base64.getUrlEncoder().withoutPadding()
            .encodeToString(payload.toByteArray())
        val json = JSONObject("""{"streams":[{"url":"https://cdn.example.com/x","defaultVideoId":"cnc:$encoded"}]}""")
        val stream = StremioAddon.parseStreams(json).single()
        assertFalse(stream.isDrm)
        val meta = StremioAddon.parseCatalog(
            JSONObject("""{"metas":[{"id":"cnc:$encoded","name":"Title"}]}"""),
            "tv",
        ).single()
        assertEquals("https://cdn.example.com/live.m3u8", meta.directUrl)
    }

    @Test
    fun payloadWithALicenseServerIsDrm() {
        val payload = """{"url":"https://cdn.example.com/live.mpd","licenseUrl":"https://license.example.com"}"""
        val encoded = java.util.Base64.getUrlEncoder().withoutPadding()
            .encodeToString(payload.toByteArray())
        val json = JSONObject("""{"streams":[{"url":"https://cdn.example.com/x","defaultVideoId":"cnc:$encoded"}]}""")
        assertTrue(StremioAddon.parseStreams(json).single().isDrm)
    }

    @Test
    fun expiredSignedLinksAreDetected() {
        // Hotstar's hdntl token carries the expiry inside the signature.
        val expired = "https://livetv.hotstar.com/live.m3u8?hdntl=exp%3D1796256014~acl%3D%2f*~hmac%3Dx"
        assertTrue(StremioAddon.isExpiredUrl(expired, nowSeconds = 1_800_000_000L))
        assertFalse(
            StremioAddon.isExpiredUrl(
                "https://livetv.hotstar.com/live.m3u8?hdntl=exp%3D1900000000~acl%3D%2f",
                nowSeconds = 1_800_000_000L,
            ),
        )
        assertFalse(StremioAddon.isExpiredUrl("https://example.com/live.m3u8"))
    }

    @Test
    fun metaReadsStremioAndCinemetaEpisodeFields() {
        val meta = StremioAddon.parseMeta(
            JSONObject(
                """{
                    "id":"tt0386676",
                    "type":"series",
                    "name":"The Office",
                    "year":"2005–2013",
                    "genres":["Comedy"],
                    "videos":[
                        {
                            "id":"tt0386676:1:1",
                            "name":"Pilot",
                            "season":1,
                            "episode":1,
                            "overview":"The documentary crew arrives.",
                            "thumbnail":"https://images.example.com/pilot.jpg",
                            "firstAired":"2005-03-24T00:00:00.000Z"
                        },
                        {
                            "id":"tt0386676:1:2",
                            "title":"Diversity Day",
                            "season":1,
                            "number":2,
                            "released":"2005-03-29T00:00:00.000Z"
                        }
                    ]
                }""".trimIndent(),
            ),
            "series",
        )!!

        assertEquals("2005–2013", meta.releaseInfo)
        assertEquals(listOf("Comedy"), meta.genres)
        assertEquals(2, meta.videos.size)
        val pilot = meta.videos[0]
        assertEquals("tt0386676:1:1", pilot.id)
        assertEquals("Pilot", pilot.title)
        assertEquals(1, pilot.season)
        assertEquals(1, pilot.episode)
        assertEquals("The documentary crew arrives.", pilot.overview)
        assertEquals("https://images.example.com/pilot.jpg", pilot.thumbnail)
        assertEquals("2005-03-24T00:00:00.000Z", pilot.released)
        assertEquals(2, meta.videos[1].episode)
        assertEquals("Diversity Day", meta.videos[1].title)
    }

    @Test
    fun episodeListSkipsInvalidEntriesAndKeepsSpecials() {
        val episodes = StremioAddon.parseEpisodes(
            org.json.JSONArray(
                """[
                    {"name":"Missing id","season":1,"episode":1},
                    {"id":"show:0:1","season":0,"number":1},
                    {"id":"show:1:1","season":1,"episode":1}
                ]""".trimIndent(),
            ),
        )
        assertEquals(listOf("show:0:1", "show:1:1"), episodes.map { it.id })
        assertEquals(0, episodes.first().season)
        assertEquals(1, episodes.first().episode)
        assertEquals("Episode 1", episodes.first().title)
    }

    @Test
    fun cncOtherTypeStillExposesEpisodes() {
        // CNCVerse Bridge maps every non-live CloudStream type to "other".
        // Filtering the UI on type == "series" therefore hid a valid videos array.
        val meta = StremioAddon.parseMeta(
            JSONObject(
                """{
                    "id":"cnc:series",
                    "type":"other",
                    "name":"A series",
                    "videos":[
                        {"id":"cnc:episode-1","title":"Episode 1","season":1,"episode":1},
                        {"id":"cnc:episode-2","title":"Episode 2","season":1,"episode":2}
                    ]
                }""".trimIndent(),
            ),
            "other",
        )!!

        assertEquals("other", meta.type)
        assertEquals(2, meta.videos.size)
        assertEquals(listOf("cnc:episode-1", "cnc:episode-2"), meta.browsableVideos.map { it.id })
    }

    @Test
    fun scheduledLiveTvVideosAreNotShownAsEpisodes() {
        val meta = StremioAddon.parseMeta(
            JSONObject(
                """{
                    "id":"channel-1",
                    "type":"tv",
                    "name":"Live channel",
                    "behaviorHints":{"hasScheduledVideos":true},
                    "videos":[{"id":"programme-1","title":"News","startTime":"2026-12-16T10:00:00Z"}]
                }""".trimIndent(),
            ),
            "tv",
        )!!

        assertEquals(1, meta.videos.size)
        assertTrue(meta.hasScheduledVideos)
        assertTrue(meta.browsableVideos.isEmpty())
    }

    @Test
    fun addonProxyIsRecognised() {
        assertTrue(
            StremioAddon.isAddonProxy(
                "http://192.168.1.19:8080/proxy/mpd/manifest.m3u8?d=x",
                "http://192.168.1.19:8080",
            ),
        )
        assertFalse(
            StremioAddon.isAddonProxy(
                "http://192.168.1.19:8081/proxy/mpd/manifest.m3u8?d=x",
                "http://192.168.1.19:8080",
            ),
        )
        assertFalse(
            StremioAddon.isAddonProxy(
                "https://cdn.example.com/proxy/mpd/manifest.m3u8",
                "http://192.168.1.19:8080",
            ),
        )
    }
}
