package com.neilturner.aerialviews.models.videos

import android.net.Uri
import com.neilturner.aerialviews.models.enums.VideoQuality
import io.mockk.CapturingSlot
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.slot
import io.mockk.unmockkStatic
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

internal class Apple2018VideoTest {
    private val json =
        Json {
            ignoreUnknownKeys = true
            isLenient = true
        }

    private lateinit var urlSlot: CapturingSlot<String>

    @BeforeEach
    fun mockUri() {
        mockkStatic(Uri::class)
        urlSlot = slot()
        every { Uri.parse(capture(urlSlot)) } returns mockk(relaxed = true)
    }

    @AfterEach
    fun unmockUri() {
        unmockkStatic(Uri::class)
    }

    private fun assetFrom(body: String): Apple2018Video = json.decodeFromString<Apple2018Videos>(body).assets!!.single()

    @Test
    fun `1080p H264 falls back to 1080p SDR when asset has no H264 rendition`() {
        // Newer Apple assets (Peru/Cinematic) only ship HEVC renditions.
        val body =
            """
            {
              "assets": [
                {
                  "url-1080-SDR": "https://example.com/1080-sdr.mov",
                  "url-1080-HDR": "https://example.com/1080-hdr.mov",
                  "url-4K-SDR": "https://example.com/4k-sdr.mov",
                  "url-4K-HDR": "https://example.com/4k-hdr.mov"
                }
              ]
            }
            """.trimIndent()

        assetFrom(body).uriAtQuality(VideoQuality.VIDEO_1080_H264)

        assertEquals("https://example.com/1080-sdr.mov", urlSlot.captured)
    }

    @Test
    fun `1080p H264 is unchanged when asset has an H264 rendition`() {
        val body =
            """
            {
              "assets": [
                {
                  "url-1080-H264": "https://example.com/1080-h264.mov",
                  "url-1080-SDR": "https://example.com/1080-sdr.mov"
                }
              ]
            }
            """.trimIndent()

        assetFrom(body).uriAtQuality(VideoQuality.VIDEO_1080_H264)

        assertEquals("https://example.com/1080-h264.mov", urlSlot.captured)
    }
}
