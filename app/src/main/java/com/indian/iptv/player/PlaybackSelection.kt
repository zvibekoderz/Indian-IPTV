package com.indian.iptv.player

import com.indian.iptv.data.Channel

/**
 * Returns the requested channel's index, or -1 when it is unavailable.
 * Never coerce a missing id to zero: that plays an unrelated first channel.
 */
internal fun requestedChannelIndex(channels: List<Channel>, startId: String): Int =
    channels.indexOfFirst { it.id == startId }
