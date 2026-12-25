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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * An entries.json feed is the original custom feed format. Each asset must keep its audio and
 * description for the overlay, and the selected quality decides which URL is played.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class CustomFeedEntriesFetchTest {
    private lateinit var context: Context
    private lateinit var server: MockWebServer
    private val responses = mutableMapOf<String, MockResponse>()

    private val entriesJson =
        """
        {
          "assets": [
            {
              "id": "sunset-clip",
              "accessibilityLabel": "A beautiful clip",
              "pointsOfInterest": { "1": "Sunrise", "5": "Sunset" },
              "url-1080-H264": "https://example.com/clip-1080-h264.mp4",
              "url-1080-SDR": "https://example.com/clip-1080-sdr.webm",
              "url-1080-HDR": "https://example.com/clip-1080-hdr.webm",
              "url-4K-SDR": "https://example.com/clip-4k-sdr.webm",
              "url-4K-HDR": "https://example.com/clip-4k-hdr.webm",
              "url-audio": "https://example.com/clip-audio.m4a"
            }
          ],
          "photos": [
            {
              "url-1080": "https://example.com/photo-1080.jpg",
              "url-4K": "https://example.com/photo-4k.jpg",
              "title": "A lovely photo"
            }
          ]
        }
        """.trimIndent()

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
        CustomFeedPrefs.quality = VideoQuality.VIDEO_1080_SDR
        CustomFeedPrefs.urls = ""
        CustomFeedPrefs.urlsCache = ""
        CustomFeedPrefs.urlsSummary = ""
    }

    @Test
    fun `entries JSON assets and photos become custom media`() {
        serveJson("/entries.json", entriesJson)

        val media = fetchEntries()

        assertEquals(2, media.size)
        val video = media[0]
        assertEquals("https://example.com/clip-1080-sdr.webm", video.uri.toString())
        assertEquals(AerialMediaType.VIDEO, video.type)
        assertEquals(AerialMediaSource.CUSTOM, video.source)
        assertFalse("an entries video was marked live", video.isLive)
        assertEquals("https://example.com/clip-audio.m4a", video.audioUri.toString())
        assertEquals("", video.metadata.shortDescription)

        val photo = media[1]
        assertEquals("https://example.com/photo-1080.jpg", photo.uri.toString())
        assertEquals(AerialMediaType.IMAGE, photo.type)
        assertEquals(AerialMediaSource.CUSTOM, photo.source)
        assertFalse("an entries photo was marked live", photo.isLive)
        assertNull(photo.audioUri)
        assertEquals("A lovely photo", photo.metadata.exif.description)
    }

    @Test
    fun `quality preference selects the 4K url for assets and photos`() {
        CustomFeedPrefs.quality = VideoQuality.VIDEO_4K_SDR
        serveJson("/entries.json", entriesJson)

        val media = fetchEntries()

        assertEquals("https://example.com/clip-4k-sdr.webm", media[0].uri.toString())
        assertEquals("https://example.com/photo-4k.jpg", media[1].uri.toString())
        assertEquals("https://example.com/clip-audio.m4a", media[0].audioUri.toString())
    }

    @Test
    fun `fetchMetadata adds the video description and points of interest`() {
        serveJson("/entries.json", entriesJson)
        val provider = CustomFeedProvider(context, CustomFeedPrefs)
        val media = fetchEntries(provider = provider)

        runBlocking { provider.fetchMetadata(media) }

        val video = media[0]
        assertEquals("A beautiful clip", video.metadata.shortDescription)
        assertEquals(mapOf(1 to "Sunrise", 5 to "Sunset"), video.metadata.pointsOfInterest)
    }

    @Test
    fun `entries JSON that returns HTTP 404 gives no media`() {
        val media = fetchEntries("/missing.json")

        assertTrue("a failed entries fetch returned media", media.isEmpty())
    }

    private fun serveJson(
        path: String,
        body: String,
    ) {
        responses[path] =
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "application/json")
                .setBody(body)
    }

    private fun fetchEntries(
        path: String = "/entries.json",
        provider: CustomFeedProvider = CustomFeedProvider(context, CustomFeedPrefs),
    ): List<AerialMedia> {
        CustomFeedPrefs.urlsCache = server.url(path).toString()
        val result = runBlocking { provider.fetch() }
        return (result as ProviderFetchResult.Success).media
    }
}
