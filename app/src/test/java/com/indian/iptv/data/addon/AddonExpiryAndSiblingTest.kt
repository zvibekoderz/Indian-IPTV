package com.indian.iptv.data.addon

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

/**
 * Tests for the "HTTP 403" bug: add-on links are signed and expire.
 *
 * Two things had to change:
 *
 * 1. The app replayed the URL it had stored the last time it played a channel. A
 *    signed CDN link stops working when its signature expires, so the stored URL has
 *    to be recognised as stale and replaced by a fresh one from the add-on.
 * 2. The add-on publishes the same channel under several providers, and each
 *    provider is a separate title ("… Cinema" vs "… Cinema Digital"). When the title
 *    the user picked has no working provider, a sibling usually does.
 */
class AddonExpiryAndSiblingTest {

    // 2026-12-03T00:00:14Z — a Hotstar-style expiry that is in the past.
    private val past = 1_796_256_014L
    // 2027-01-01T00:00:00Z — comfortably in the future.
    private val future = 1_798_000_000L

    @Test
    fun anExpiredSignatureIsRecognised() {
        val url = "https://livetv.hotstar.com/mp1/gec/index.mpd" +
            "?hdntl=exp=$past~acl=%2f*~id=abc~data=hdntl~hmac=deadbeef"
        assertTrue(StremioAddon.isExpiredUrl(url, nowSeconds = past + 60))
        assertFalse(StremioAddon.isExpiredUrl(url, nowSeconds = past - 60))
    }

    @Test
    fun aFreshSignatureIsNotExpired() {
        val url = "https://livetv.hotstar.com/mp1/gec/index.mpd" +
            "?hdntl=exp=$future~acl=%2f*~id=abc"
        assertFalse(StremioAddon.isExpiredUrl(url, nowSeconds = past))
    }

    @Test
    fun anExpiryInsideAProxyParameterIsRecognised() {
        // The proxy link wraps the upstream URL, so the upstream's own signature is
        // percent-encoded into the `d=` parameter.
        val upstream = "https://livetv.hotstar.com/mp1/gec/index.mpd?hdntl=exp=$past~acl=x"
        val encoded = java.net.URLEncoder.encode(upstream, "UTF-8")
        val proxy = "http://192.168.1.19:8080/proxy/mpd/manifest.m3u8?d=$encoded"
        assertTrue(StremioAddon.isExpiredUrl(proxy, nowSeconds = past + 60))
    }

    @Test
    fun urlsWithoutASignatureAreNeverExpired() {
        assertFalse(StremioAddon.isExpiredUrl("https://cdn.example/live.m3u8", nowSeconds = past))
        assertFalse(StremioAddon.isExpiredUrl(null, nowSeconds = past))
        assertFalse(StremioAddon.isExpiredUrl("", nowSeconds = past))
        // A random id that merely contains the digits "exp" is not a timestamp.
        assertFalse(
            StremioAddon.isExpiredUrl("https://cdn.example/exp1234567890/x.m3u8", nowSeconds = past),
        )
    }

    @Test
    fun baseNameStripsOnlyTrailingQualifiers() {
        assertEquals(
            "colors kannada cinema",
            AddonStreamResolver.baseName("Colors Kannada Cinema Digital"),
        )
        assertEquals(
            "colors kannada cinema",
            AddonStreamResolver.baseName("Colors Kannada Cinema"),
        )
        assertEquals("zee kannada", AddonStreamResolver.baseName("Zee Kannada HD"))
        assertEquals("zee kannada", AddonStreamResolver.baseName("Zee Kannada"))
        // A qualifier in the middle is part of the name, not a suffix.
        assertEquals(
            "digital cinema",
            AddonStreamResolver.baseName("Digital Cinema HD"),
        )
    }

    @Test
    fun baseNameKeepsSingleWordNames() {
        assertEquals("hd", AddonStreamResolver.baseName("HD"))
        assertEquals("sports", AddonStreamResolver.baseName("Sports"))
    }

    @Test
    fun payloadsInTheUrlSafeBase64AlphabetAreDecoded() {
        // The CNCVerse Bridge publishes its payloads with `-`/`_` instead of `+`/`/`.
        // The strict decoder rejects those and the MIME decoder silently drops them,
        // which used to leave the app without the direct URL inside the payload.
        //
        // The title carries U+10FFFF so that the payload's base64 really does contain
        // the two characters the alphabets disagree on.
        val body = "{\"url\":\"https://cdn.example/live.m3u8?a=1\",\"t\":\"\uDBFF\uDFFF\"}"
        val standard = Base64.getEncoder().encodeToString(body.toByteArray())
        val urlSafe = Base64.getUrlEncoder().encodeToString(body.toByteArray())
        assertFalse("the two alphabets have to differ for this test to mean anything", standard == urlSafe)

        val json = JSONObject(
            """{"id":"cnc:$urlSafe","type":"tv","name":"A channel"}""".trimIndent(),
        )
        val meta = StremioAddon.parseMeta(json, "tv")
        assertEquals("https://cdn.example/live.m3u8?a=1", meta?.directUrl)
        assertFalse(meta?.isDrm == true)
    }

    @Test
    fun onlyAnHttpRejectionCountsAsDead() {
        // A timeout says nothing about the link — blacklisting it would hide a
        // healthy channel after one hiccup on the network.
        assertFalse(StreamProbe.Result(playable = false, status = null).rejected)
        assertFalse(StreamProbe.Result(playable = false, status = 0).rejected)
        assertTrue(StreamProbe.Result(playable = false, status = 403).rejected)
        assertTrue(StreamProbe.Result(playable = false, status = 404).rejected)
    }
}
