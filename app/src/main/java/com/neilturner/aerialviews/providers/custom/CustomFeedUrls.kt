package com.neilturner.aerialviews.providers.custom

import com.neilturner.aerialviews.models.enums.AerialMediaSource

/**
 * Classifies stream URLs so direct URLs and CSV rows resolve to the same media source.
 */
internal object CustomFeedUrls {
    fun isRtsp(url: String): Boolean = url.startsWith("rtsp://", ignoreCase = true)

    fun isHls(url: String): Boolean {
        val path = url.substringBefore('?').substringBefore('#')
        return path.endsWith(".m3u8", ignoreCase = true)
    }

    fun sourceFor(url: String): AerialMediaSource =
        when {
            isHls(url) -> AerialMediaSource.HLS
            isRtsp(url) -> AerialMediaSource.RTSP
            else -> AerialMediaSource.CUSTOM
        }

    fun isLive(url: String): Boolean = isHls(url) || isRtsp(url)
}
