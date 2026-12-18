package com.indian.iptv.player

import androidx.media3.common.PlaybackException
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackRecoveryTest {

    @Test
    fun runtimeDecoderFailuresCanUseSoftwareRecovery() {
        val decoderErrors = listOf(
            PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED,
            PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
            PlaybackException.ERROR_CODE_DECODING_FAILED,
            PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
            PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES,
        )
        decoderErrors.forEach { code ->
            assertTrue("Expected decoder recovery for $code", PlaybackRecovery.isDecoderFailure(code))
        }
    }

    @Test
    fun serverAndNetworkFailuresDoNotUseSoftwareRecovery() {
        assertFalse(PlaybackRecovery.isDecoderFailure(PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS))
        assertFalse(PlaybackRecovery.isDecoderFailure(PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED))
        assertFalse(PlaybackRecovery.isDecoderFailure(PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED))
    }
}
