package com.indian.iptv.player

import androidx.media3.common.PlaybackException
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.mediacodec.MediaCodecUtil

/** Playback failures for which a software-decoder retry is meaningful. */
object PlaybackRecovery {

    /** Media3's supported way to restrict recovery playback to software-only codecs. */
    val softwareMediaCodecSelector = MediaCodecSelector { mimeType, secure, requiresTunneling ->
        MediaCodecUtil.getDecoderInfos(mimeType, secure, requiresTunneling)
            .filter { it.softwareOnly }
    }

    fun isDecoderFailure(errorCode: Int): Boolean = when (errorCode) {
        PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED,
        PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
        PlaybackException.ERROR_CODE_DECODING_FAILED,
        PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
        PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES
        -> true
        else -> false
    }
}
