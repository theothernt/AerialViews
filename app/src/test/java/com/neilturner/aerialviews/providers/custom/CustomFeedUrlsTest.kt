package com.neilturner.aerialviews.providers.custom

import com.neilturner.aerialviews.models.enums.AerialMediaSource
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

internal class CustomFeedUrlsTest {
    @Test
    fun `plain HLS url is HLS and live`() {
        val url = "https://example.com/live/playlist.m3u8"

        assertTrue(CustomFeedUrls.isHls(url))
        assertTrue(CustomFeedUrls.isLive(url))
        assertEquals(AerialMediaSource.HLS, CustomFeedUrls.sourceFor(url))
    }

    @Test
    fun `HLS url with query string is HLS and live`() {
        val url = "https://example.com/live/mystream.m3u8?x=y"

        assertTrue(CustomFeedUrls.isHls(url))
        assertTrue(CustomFeedUrls.isLive(url))
        assertEquals(AerialMediaSource.HLS, CustomFeedUrls.sourceFor(url))
    }

    @Test
    fun `HLS url with fragment is HLS and live`() {
        val url = "https://example.com/live/mystream.m3u8#frag"

        assertTrue(CustomFeedUrls.isHls(url))
        assertTrue(CustomFeedUrls.isLive(url))
        assertEquals(AerialMediaSource.HLS, CustomFeedUrls.sourceFor(url))
    }

    @Test
    fun `HLS url with query string and fragment is HLS and live`() {
        val url = "https://example.com/live/mystream.m3u8?x=y#frag"

        assertTrue(CustomFeedUrls.isHls(url))
        assertTrue(CustomFeedUrls.isLive(url))
        assertEquals(AerialMediaSource.HLS, CustomFeedUrls.sourceFor(url))
    }

    @Test
    fun `uppercase HLS extension is HLS and live`() {
        val url = "https://example.com/live/MYSTREAM.M3U8?x=y"

        assertTrue(CustomFeedUrls.isHls(url))
        assertTrue(CustomFeedUrls.isLive(url))
        assertEquals(AerialMediaSource.HLS, CustomFeedUrls.sourceFor(url))
    }

    @Test
    fun `HLS name after the query string is not HLS`() {
        val url = "https://example.com/stream?file=mystream.m3u8"

        assertFalse(CustomFeedUrls.isHls(url))
        assertFalse(CustomFeedUrls.isLive(url))
        assertEquals(AerialMediaSource.CUSTOM, CustomFeedUrls.sourceFor(url))
    }

    @Test
    fun `RTSP url is RTSP and live`() {
        val url = "rtsp://example.com/live"

        assertTrue(CustomFeedUrls.isRtsp(url))
        assertTrue(CustomFeedUrls.isLive(url))
        assertEquals(AerialMediaSource.RTSP, CustomFeedUrls.sourceFor(url))
    }

    @Test
    fun `uppercase RTSP scheme is RTSP and live`() {
        val url = "RTSP://example.com/live"

        assertTrue(CustomFeedUrls.isRtsp(url))
        assertTrue(CustomFeedUrls.isLive(url))
        assertEquals(AerialMediaSource.RTSP, CustomFeedUrls.sourceFor(url))
    }

    @Test
    fun `RTSP in the path is not RTSP`() {
        val url = "https://example.com/rtsp://clip.mp4"

        assertFalse(CustomFeedUrls.isRtsp(url))
        assertFalse(CustomFeedUrls.isLive(url))
        assertEquals(AerialMediaSource.CUSTOM, CustomFeedUrls.sourceFor(url))
    }

    @Test
    fun `mp4 url is a regular custom video`() {
        val url = "https://example.com/video.mp4?token=abc"

        assertFalse(CustomFeedUrls.isHls(url))
        assertFalse(CustomFeedUrls.isRtsp(url))
        assertFalse(CustomFeedUrls.isLive(url))
        assertEquals(AerialMediaSource.CUSTOM, CustomFeedUrls.sourceFor(url))
    }
}
