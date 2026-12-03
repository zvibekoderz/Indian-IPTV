package com.indian.iptv.data.addon

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The manifest is the last word on whether a title is DRM protected.
 *
 * The add-on's answer is only a hint: it may mention a ClearKey because its own
 * proxy is the one decrypting the stream (playable), while the raw source behind
 * that proxy carries a `<ContentProtection>` element and really is encrypted.
 */
class StreamProbeDrmTest {

    @Test
    fun dashManifestWithContentProtectionIsDrm() {
        val mpd = """
            <?xml version="1.0" encoding="utf-8"?>
            <MPD xmlns="urn:mpeg:dash:schema:mpd:2011" type="dynamic">
              <Period>
                <AdaptationSet>
                  <ContentProtection schemeIdUri="urn:mpeg:dash:mp4protection:2011" value="cenc"/>
                </AdaptationSet>
              </Period>
            </MPD>
        """.trimIndent()
        assertTrue(StreamProbe.isDrmManifest(mpd))
    }

    @Test
    fun clearHlsManifestIsNotDrm() {
        val m3u8 = """
            #EXTM3U
            #EXT-X-VERSION:6
            #EXT-X-INDEPENDENT-SEGMENTS
            #EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="audio",URI="audio.m3u8"
            #EXT-X-STREAM-INF:BANDWIDTH=600000,RESOLUTION=1280x720
            video/index.m3u8
        """.trimIndent()
        assertFalse(StreamProbe.isDrmManifest(m3u8))
    }

    @Test
    fun sampleAesKeyMeansDrm() {
        val m3u8 = """
            #EXTM3U
            #EXT-X-KEY:METHOD=SAMPLE-AES,URI="skd://key",KEYFORMAT="com.apple.streamingkeydelivery"
            #EXTINF:6,
            seg1.ts
        """.trimIndent()
        assertTrue(StreamProbe.isDrmManifest(m3u8))
    }

    @Test
    fun plainAes128IsNotDrm() {
        val m3u8 = """
            #EXTM3U
            #EXT-X-KEY:METHOD=AES-128,URI="key.bin"
            #EXTINF:6,
            seg1.ts
        """.trimIndent()
        assertFalse(StreamProbe.isDrmManifest(m3u8))
    }

    @Test
    fun identityKeyFormatIsNotDrm() {
        val m3u8 = """
            #EXTM3U
            #EXT-X-KEY:METHOD=SAMPLE-AES,URI="key.bin",KEYFORMAT="identity"
            #EXTINF:6,
            seg1.ts
        """.trimIndent()
        assertFalse(StreamProbe.isDrmManifest(m3u8))
    }
}
