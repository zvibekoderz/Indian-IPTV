package com.indian.iptv.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackErrorsTest {

    private val jio500Body =
        "{\"message\":\"Request failed with status code: 403\\nresponse: {\\\"code\\\":3012,\\\"message\\\":\\\"No eligible plans found\\\"}\"}"

    @Test
    fun aWrappedEntitlementErrorIsReportedAsAPlanProblem() {
        // The real response for channel 3372: HTTP 500 wrapping Jio's 403/3012.
        assertTrue(PlaybackErrors.isEntitlement(500, jio500Body))
        assertEquals(
            PlaybackErrors.ENTITLEMENT_MESSAGE,
            PlaybackErrors.httpMessage(500, jio500Body, "http://192.168.1.19:8080/live/3372"),
        )
    }

    @Test
    fun aDirect401Or403FromJioTvGoIsAlsoAPlanProblem() {
        assertEquals(
            PlaybackErrors.ENTITLEMENT_MESSAGE,
            PlaybackErrors.httpMessage(403, null, "http://192.168.1.19:8080/live/3372"),
        )
    }

    @Test
    fun aCdn403KeepsItsOwnExplanation() {
        val message = PlaybackErrors.httpMessage(403, null, "https://cdn.example.com/abc/xyz.m3u8")
        assertTrue(message.contains("rejected"))
        assertFalse(message.contains("Jio plan"))
    }

    @Test
    fun aMissingChannelIsReportedAsUnavailable() {
        assertEquals(
            "Channel unavailable (HTTP 404).",
            PlaybackErrors.httpMessage(404, null, "http://192.168.1.19:8080/live/99999"),
        )
    }

    @Test
    fun anOrdinaryServerErrorIsNotCalledAnEntitlementProblem() {
        assertFalse(PlaybackErrors.isEntitlement(500, "{\"message\":\"boom\"}"))
    }

    @Test
    fun dashGetsAFormatMessage() {
        assertTrue(PlaybackErrors.formatMessage(StreamKind.DASH).contains("not supported"))
    }
}
