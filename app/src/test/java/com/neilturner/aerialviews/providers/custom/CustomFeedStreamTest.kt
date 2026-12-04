package com.neilturner.aerialviews.providers.custom

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.chibatching.kotpref.Kotpref
import com.neilturner.aerialviews.models.enums.AerialMediaSource
import com.neilturner.aerialviews.models.prefs.CustomFeedPrefs
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * A stream has no end, so the players must know not to treat it as a clip that finishes.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class CustomFeedStreamTest {
    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        Kotpref.init(context)
        CustomFeedPrefs.enabled = true
    }

    @After
    fun tearDown() {
        CustomFeedPrefs.enabled = false
        CustomFeedPrefs.urls = ""
        CustomFeedPrefs.urlsCache = ""
    }

    @Test
    fun `an HLS stream is live`() {
        CustomFeedPrefs.urlsCache = HLS_URL

        val media = CustomFeedProvider(context, CustomFeedPrefs).fetchMedia()

        assertEquals(AerialMediaSource.HLS, media.single().source)
        assertTrue("the HLS stream was not marked live", media.single().isLive)
    }

    @Test
    fun `an RTSP stream is live`() {
        CustomFeedPrefs.urlsCache = RTSP_URL

        val media = CustomFeedProvider(context, CustomFeedPrefs).fetchMedia()

        assertEquals(AerialMediaSource.RTSP, media.single().source)
        assertTrue("the RTSP stream was not marked live", media.single().isLive)
    }

    private fun CustomFeedProvider.fetchMedia() =
        runBlocking {
            (fetch() as com.neilturner.aerialviews.providers.ProviderFetchResult.Success).media
        }

    private companion object {
        const val HLS_URL = "https://example.com/live/playlist.m3u8"
        const val RTSP_URL = "rtsp://example.com/live"
    }
}
