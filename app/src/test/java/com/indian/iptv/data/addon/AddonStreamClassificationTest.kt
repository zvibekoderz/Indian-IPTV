package com.indian.iptv.data.addon

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

/**
 * Regression tests for the two add-on playback bugs:
 *
 * 1. The request headers an add-on publishes in `behaviorHints.proxyHeaders.request`
 *    were ignored, so hotlink-protected CDNs answered 404 and perfectly good streams
 *    were blacklisted as dead ("no streams found").
 * 2. The ClearKey an add-on publishes for its *own* decrypting proxy was read as
 *    "this title is DRM protected", while the raw encrypted source behind that proxy
 *    was read as clear. The result was the opposite of the truth in both directions:
 *    playable channels were refused and encrypted ones were opened.
 */
class AddonStreamClassificationTest {

    private val addonRoot = "http://192.168.1.19:8080"

    private fun payload(vararg pairs: String): String {
        require(pairs.size % 2 == 0)
        val body = pairs.asList().chunked(2).joinToString(",", "{", "}") { (k, v) ->
            "\"$k\":\"$v\""
        }
        return "cnc:" + Base64.getEncoder().encodeToString(body.toByteArray())
    }

    @Test
    fun proxyHeadersRequestAreForwarded() {
        val json = JSONObject(
            """{"streams":[{
                "url":"https://net52.cc/mobile/hls/81442523.m3u8?in=abc",
                "name":"720p",
                "behaviorHints":{"proxyHeaders":{"request":{
                    "Referer":"https://net52.cc/mobile/home?app=1",
                    "Cookie":"hd=on",
                    "User-Agent":"Mozilla/5.0 TestAgent",
                    "X-Requested-With":"app.netmirror.netmirrornew"
                }}}
            }]}""".trimIndent(),
        )
        val stream = StremioAddon.parseStreams(json).single()
        assertEquals("https://net52.cc/mobile/home?app=1", stream.headers["Referer"])
        assertEquals("hd=on", stream.headers["Cookie"])
        assertEquals("Mozilla/5.0 TestAgent", stream.headers["User-Agent"])
        assertEquals("app.netmirror.netmirrornew", stream.headers["X-Requested-With"])
    }

    @Test
    fun hopByHopAndContentHeadersAreDropped() {
        val json = JSONObject(
            """{"streams":[{
                "url":"https://cdn.example/a.m3u8",
                "behaviorHints":{"proxyHeaders":{"request":{
                    "Connection":"keep-alive",
                    "Content-Length":"1234",
                    "Accept-Encoding":"gzip",
                    "Host":"cdn.example",
                    "Sec-Fetch-Mode":"cors",
                    "Referer":"https://site"
                }}}
            }]}""".trimIndent(),
        )
        val headers = StremioAddon.parseStreams(json).single().headers
        assertEquals(mapOf("Referer" to "https://site"), headers)
    }

    @Test
    fun headerValuesCannotSmuggleNewlines() {
        val json = JSONObject(
            """{"streams":[{
                "url":"https://cdn.example/a.m3u8",
                "behaviorHints":{"proxyHeaders":{"request":{"User-Agent":"evil\nX-Injected: 1"}}}
            }]}""".trimIndent(),
        )
        val value = StremioAddon.parseStreams(json).single().headers["User-Agent"].orEmpty()
        assertFalse(value.contains('\n'))
        assertFalse(value.contains('\r'))
    }

    @Test
    fun clearKeyOnTheAddonsOwnProxyIsNotDrm() {
        // This is the CNCVerse Bridge shape: the proxy decrypts the source with the
        // key it is given and serves a clear playlist.
        val json = JSONObject(
            """{"streams":[{
                "url":"$addonRoot/proxy/mpd/manifest.m3u8?d=https%3A%2F%2Fsxcce.dpdns.org%2Fjtv%2Fsun%2F304156.mpd&clearkey=f7719798cecb5c23a4302473906d9877:acb294baf27b5501709bd6d3d8fb29c909227435a998c5ad2941aaff59f3b195bd216824b72a1cb649e598dfafe4debe23433897f435b66e709227523dea3f1fcc1552ac2ad4e2732ba4a4424b72a1cb64566f1bb74e368c9b9789d84b9da010be092275469df12dc7f5609accacf9614035159824b72a1cb648ae58fc043522ec8f0887fd0f5518ec109227575b0da33af5148f615b05dffb4e87a6024b72a1cb6483a76dcf0ba24bed7d77cc00932436b2&h_User-Agent=OTT%20Navigator%2F1.7.1.4",
                "name":"1080p Jio Tv +",
                "clearkey":"f7719798cecb5c23a4302473906d9877:acb294baf27b5501709bd6d3d8fb29c909227435a998c5ad2941aaff59f3b195bd216824b72a1cb649e598dfafe4debe23433897f435b66e709227523dea3f1fcc1552ac2ad4e2732ba4a4424b72a1cb64566f1bb74e368c9b9789d84b9da010be092275469df12dc7f5609accacf9614035159824b72a1cb648ae58fc043522ec8f0887fd0f5518ec109227575b0da33af5148f615b05dffb4e87a6024b72a1cb6483a76dcf0ba24bed7d77cc00932436b2"
            }]}""".trimIndent(),
        )
        val stream = StremioAddon.parseStreams(json, addonRoot).single()
        assertFalse("the add-on's own proxy decrypts for us", stream.isDrm)
        assertEquals(1, stream.clearKeys.size)
        assertEquals("OTT Navigator/1.7.1.4", stream.headers["User-Agent"])
    }

    @Test
    fun clearKeyOnARawUpstreamUrlIsDrm() {
        // The same key on a link that is not served by the add-on's proxy means the
        // player itself would have to decrypt it — which it cannot.
        val json = JSONObject(
            """{"streams":[{
                "url":"https://sxcce.dpdns.org/jtv/sun/304156.mpd?clearkey=f7719798cecb5c23a4302473906d9877:acb294baf27b5501709bd6d3d8fb29c909227435a998c5ad2941aaff59f3b195bd216824b72a1cb649e598dfafe4debe23433897f435b66e709227523dea3f1fcc1552ac2ad4e2732ba4a4424b72a1cb64566f1bb74e368c9b9789d84b9da010be092275469df12dc7f5609accacf9614035159824b72a1cb648ae58fc043522ec8f0887fd0f5518ec109227575b0da33af5148f615b05dffb4e87a6024b72a1cb6483a76dcf0ba24bed7d77cc00932436b2",
                "name":"1080p"
            }]}""".trimIndent(),
        )
        assertTrue(StremioAddon.parseStreams(json, addonRoot).single().isDrm)
    }

    @Test
    fun aLicenseUrlStillCountsAsDrm() {
        val json = JSONObject(
            """{"streams":[{
                "url":"$addonRoot/proxy/mpd/manifest.m3u8?d=x",
                "defaultVideoId":"${payload("url", "https://cdn.example/enc.mpd", "licenseUrl", "https://lic.example/widevine")}"
            }]}""".trimIndent(),
        )
        assertTrue(StremioAddon.parseStreams(json, addonRoot).single().isDrm)
    }

    @Test
    fun isAddonProxyOnlyMatchesTheAddonsOwnHost() {
        assertTrue(
            StremioAddon.isAddonProxy(
                "$addonRoot/proxy/mpd/manifest.m3u8?d=x",
                addonRoot,
            ),
        )
        assertFalse(
            StremioAddon.isAddonProxy(
                "http://192.168.1.19:9999/proxy/mpd/manifest.m3u8?d=x",
                addonRoot,
            ),
        )
        assertFalse(
            StremioAddon.isAddonProxy(
                "https://cdn.example/proxy/manifest.m3u8?d=x",
                addonRoot,
            ),
        )
        assertFalse(
            StremioAddon.isAddonProxy(
                "https://sxcce.dpdns.org/jtv/sun/304156.mpd",
                addonRoot,
            ),
        )
    }

    @Test
    fun proxySourceExtractsTheEncryptedUpstream() {
        assertEquals(
            "https://sxcce.dpdns.org/jtv/sun/304156.mpd",
            StremioAddon.proxySource(
                "$addonRoot/proxy/mpd/manifest.m3u8?d=https%3A%2F%2Fsxcce.dpdns.org%2Fjtv%2Fsun%2F304156.mpd&clearkey=ab",
            ),
        )
        assertNull(StremioAddon.proxySource("https://cdn.example/a.m3u8"))
    }
}
