package com.neilturner.aerialviews.models.videos

import android.net.Uri
import androidx.core.net.toUri
import com.neilturner.aerialviews.models.enums.VideoQuality
import com.neilturner.aerialviews.utils.filenameWithoutExtension
import kotlinx.serialization.Serializable
import kotlin.enums.enumEntries

@Serializable
class Apple2018Video : AbstractVideo() {
    override fun uriAtQuality(quality: VideoQuality?): Uri {
        val selected =
            when (quality) {
                VideoQuality.VIDEO_1080_SDR -> video1080sdr
                VideoQuality.VIDEO_1080_HDR -> video1080hdr
                VideoQuality.VIDEO_4K_SDR -> video4ksdr
                VideoQuality.VIDEO_4K_HDR -> video4khdr
                else -> video1080h264
            }
        // Newer Apple assets (e.g. the Peru/Cinematic entries) have no H.264 rendition, so a
        // 1080p H.264 selection (forced on devices without HEVC support) falls back to 1080p SDR.
        val url = (selected?.takeIf { it.isNotBlank() } ?: video1080sdr).toString()
        // Apple's CDN chain is anchored at Apple Root CA, which is not publicly trusted, so the
        // app trusts it for this one domain in res/xml/network_security_config.xml.
        return url.toUri()
    }

    override fun allUrls(): List<String> {
        val urls = mutableSetOf<String>()
        enumEntries<VideoQuality>().forEach { quality ->
            uriAtQuality(quality).let { uri -> urls.add(uri.filenameWithoutExtension.lowercase()) }
        }
        return urls.toList()
    }
}

@Serializable
class Apple2018Videos {
    val assets: List<Apple2018Video>? = null
}
