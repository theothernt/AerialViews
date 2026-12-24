package com.neilturner.aerialviews.providers.custom

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.chibatching.kotpref.Kotpref
import com.neilturner.aerialviews.models.enums.AerialMediaSource
import com.neilturner.aerialviews.models.enums.AerialMediaType
import com.neilturner.aerialviews.models.enums.VideoQuality
import com.neilturner.aerialviews.models.prefs.CustomFeedPrefs
import com.neilturner.aerialviews.models.videos.AerialMedia
import com.neilturner.aerialviews.providers.ProviderFetchResult
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * A CSV feed is fetched over HTTP, and each row must become the same kind of media item as a
 * direct URL, with its description kept for the overlay.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class CustomFeedCsvFetchTest {
    private lateinit var context: Context
    private lateinit var server: MockWebServer
    private val responses = mutableMapOf<String, MockResponse>()

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        Kotpref.init(context)
        CustomFeedPrefs.enabled = true
        CustomFeedPrefs.quality = VideoQuality.VIDEO_1080_SDR
        server = MockWebServer()
        server.start()
        server.dispatcher =
            object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val path = request.path.orEmpty()
                    return responses[path] ?: MockResponse().setResponseCode(404).setBody("Not found")
                }
            }
    }

    @After
    fun tearDown() {
        server.shutdown()
        CustomFeedPrefs.enabled = false
        CustomFeedPrefs.urls = ""
        CustomFeedPrefs.urlsCache = ""
        CustomFeedPrefs.urlsSummary = ""
    }

    @Test
    fun `CSV rows become the same media types as direct URLs`() {
        serveCsv(
            """
            https://example.com/video.mp4,Progressive video
            https://example.com/live/mystream.m3u8?x=y,Live camera
            https://example.com/live/other.M3U8?token=abc#frag,Second live camera
            https://example.com/photo.jpg,A lovely view
            https://example.com/photo-no-description.webp
            """.trimIndent(),
        )

        val media = fetchCsv()

        assertEquals(5, media.size)

        assertEquals("https://example.com/video.mp4", media[0].uri.toString())
        assertEquals(AerialMediaType.VIDEO, media[0].type)
        assertEquals(AerialMediaSource.CUSTOM, media[0].source)
        assertFalse("a progressive video was marked live", media[0].isLive)
        assertEquals("Progressive video", media[0].metadata.shortDescription)

        assertEquals("https://example.com/live/mystream.m3u8?x=y", media[1].uri.toString())
        assertEquals(AerialMediaType.VIDEO, media[1].type)
        assertEquals(AerialMediaSource.HLS, media[1].source)
        assertTrue("the HLS stream with query string was not marked live", media[1].isLive)
        assertEquals("Live camera", media[1].metadata.shortDescription)

        assertEquals("https://example.com/live/other.M3U8?token=abc#frag", media[2].uri.toString())
        assertEquals(AerialMediaType.VIDEO, media[2].type)
        assertEquals(AerialMediaSource.HLS, media[2].source)
        assertTrue("the uppercase HLS stream was not marked live", media[2].isLive)
        assertEquals("Second live camera", media[2].metadata.shortDescription)

        assertEquals("https://example.com/photo.jpg", media[3].uri.toString())
        assertEquals(AerialMediaType.IMAGE, media[3].type)
        assertEquals(AerialMediaSource.CUSTOM, media[3].source)
        assertFalse("a photo was marked live", media[3].isLive)
        assertEquals("A lovely view", media[3].metadata.shortDescription)

        assertEquals(AerialMediaType.IMAGE, media[4].type)
        assertEquals("", media[4].metadata.shortDescription)
    }

    @Test
    fun `CSV url with a query string is detected and fetched`() {
        serveCsv("https://example.com/video.mp4,Video", path = "/feed.csv?token=abc")

        val media = fetchCsv("/feed.csv?token=abc")

        assertEquals(1, media.size)
        assertEquals("https://example.com/video.mp4", media.single().uri.toString())
    }

    @Test
    fun `CSV that returns HTTP 404 gives no media`() {
        val media = fetchCsv("/missing.csv")

        assertTrue("a failed CSV fetch returned media", media.isEmpty())
    }

    @Test
    fun `CSV with no supported rows gives no media`() {
        serveCsv(
            """
            url,description
            https://example.com/page.html,Unsupported
            """.trimIndent(),
        )

        val media = fetchCsv()

        assertTrue("an empty CSV returned media", media.isEmpty())
    }

    private fun serveCsv(
        csv: String,
        path: String = "/feed.csv",
    ) {
        responses[path] = MockResponse().setResponseCode(200).setBody(csv)
    }

    private fun fetchCsv(pathAndQuery: String = "/feed.csv"): List<AerialMedia> {
        CustomFeedPrefs.urlsCache = server.url(pathAndQuery).toString()
        val result = runBlocking { CustomFeedProvider(context, CustomFeedPrefs).fetch() }
        return (result as ProviderFetchResult.Success).media
    }
}
