package com.indian.iptv.player

/**
 * Turns stream failures into something the user can act on.
 *
 * A JioTV-Go server answers a channel the account is not entitled to with an
 * HTTP 500 whose body wraps the provider's own 403 ("No eligible plans found").
 * Showing "IO bad http status" for that sends the user hunting for a decoder
 * problem that does not exist, so the response body is read for the real reason.
 */
object PlaybackErrors {

    /** An account/subscription refusal — no amount of retrying will fix it. */
    fun isEntitlement(status: Int?, body: String?): Boolean {
        val text = body.orEmpty().lowercase()
        if (text.contains("no eligible plans found")) return true
        if (text.contains("3012") && text.contains("plan")) return true
        // The provider's own 401/403 is an entitlement refusal when it comes from
        // the JioTV-Go endpoints; a CDN's 403 on a signed link is something else.
        return (status == 401 || status == 403) && text.contains("plan")
    }

    /** True for JioTV-Go's own stream endpoints, where a 403 means "no plan". */
    fun isJioTvGoUrl(url: String): Boolean {
        val path = url.substringBefore('?')
        return path.contains("/live/") ||
            path.contains("/render.m3u8") ||
            path.contains("/render.mpd") ||
            path.contains("/render.ts") ||
            path.contains("/render.key")
    }

    /** The message to show for an HTTP error response. */
    fun httpMessage(status: Int, body: String?, url: String): String = when {
        isEntitlement(status, body) -> ENTITLEMENT_MESSAGE
        status == 401 || status == 403 ->
            if (isJioTvGoUrl(url)) {
                ENTITLEMENT_MESSAGE
            } else {
                "HTTP $status · the source rejected the request " +
                    "(its link has expired or the channel is unavailable)."
            }
        status == 404 -> "Channel unavailable (HTTP 404)."
        status in 500..599 -> "The server could not provide this channel (HTTP $status)."
        else -> "HTTP $status"
    }

    /** The message to show when the container itself cannot be played. */
    fun formatMessage(kind: StreamKind): String = when (kind) {
        StreamKind.DASH -> "This DASH/DRM stream is not supported by this player."
        else -> "This format is not supported by this player."
    }

    const val ENTITLEMENT_MESSAGE = "Requires an eligible Jio plan"
    const val TIMEOUT_MESSAGE = "Connection problem — check your network and try again."
}
