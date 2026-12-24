package com.neilturner.aerialviews.providers.custom

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.chibatching.kotpref.Kotpref
import com.neilturner.aerialviews.models.prefs.CustomFeedPrefs
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The settings screen runs fetchTest() to validate a comma separated URL list. Validation must
 * keep every URL that loads media, report the counts, and clear the cache when nothing is valid.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class CustomFeedValidationTest {
    private lateinit var context: Context
    private lateinit var server: MockWebServer
    private val responses = mutableMapOf<String, MockResponse>()

    private val oneVideoAndPhoto =
        """
        {
          "assets": [
            { "url-1080-SDR": "https://example.com/video.mp4" }
          ],
          "photos": [
            { "url-1080": "https://example.com/photo.jpg", "title": "Photo" }
          ]
        }
        """.trimIndent()

    private val oneVideo =
        """
        {
          "assets": [
            { "url-1080-SDR": "https://example.com/feed-video.mp4" }
          ]
        }
        """.trimIndent()

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        Kotpref.init(context)
        CustomFeedPrefs.enabled = true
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
    fun `mixed URL list validates every type and caches the resolved URLs`() {
        val csvUrl =
            serve(
                "/feed.csv",
                "https://example.com/video.mp4,Video\nhttps://example.com/live.m3u8,Live\n",
            )
        val entriesUrl = serve("/entries.json", oneVideoAndPhoto)
        val feedEntriesUrl = serve("/feed-entries.json", oneVideo)
        serve("/feed/manifest.json", """{ "name": "Feed", "manifestUrl": "$feedEntriesUrl" }""")
        val manifestUrl = server.url("/feed").toString()
        val rtspUrl = "rtsp://example.com/live"
        val hlsUrl = "https://example.com/live/playlist.m3u8?x=y"

        val message =
            validate(listOf(rtspUrl, hlsUrl, csvUrl, entriesUrl, manifestUrl).joinToString(", "))

        assertTrue(message, message.startsWith("✅ Validation successful!"))
        assertEquals(
            "$entriesUrl,$feedEntriesUrl,$rtspUrl,$hlsUrl,$csvUrl",
            CustomFeedPrefs.urlsCache,
        )
        assertEquals(
            "5 URLs: 4 videos, 1 RTSP stream, 1 HLS stream, 1 photo",
            CustomFeedPrefs.urlsSummary,
        )
        assertTrue(message, message.contains("• 4 videos found"))
        assertTrue(message, message.contains("• 2 feeds"))
        assertTrue(message, message.contains("• 1 RTSP streams"))
        assertTrue(message, message.contains("• 1 HLS streams"))
        assertTrue(message, message.contains("• 1 CSV media lists"))
        assertTrue(message, message.contains("• 1 photos found"))
    }

    @Test
    fun `HLS and RTSP urls validate without any HTTP request`() {
        val rtspUrl = "rtsp://example.com/live"
        val hlsUrl = "https://example.com/live/playlist.m3u8?x=y"

        val message = validate("$rtspUrl, $hlsUrl")

        assertTrue(message, message.startsWith("✅ Validation successful!"))
        assertEquals("$rtspUrl,$hlsUrl", CustomFeedPrefs.urlsCache)
        assertEquals("2 URLs: 1 RTSP stream, 1 HLS stream", CustomFeedPrefs.urlsSummary)
        assertEquals("streams must not be fetched", 0, server.requestCount)
    }

    @Test
    fun `blank URL list fails validation and clears the cache`() {
        CustomFeedPrefs.urlsCache = "stale-url"

        val message = validate("   ")

        assertEquals("❌ No URLs configured", message)
        assertEquals("", CustomFeedPrefs.urlsCache)
        assertEquals("No URLs", CustomFeedPrefs.urlsSummary)
        assertEquals(0, server.requestCount)
    }

    @Test
    fun `invalid URL format fails validation before any fetch`() {
        CustomFeedPrefs.urlsCache = "stale-url"

        val message = validate("not a url")

        assertTrue(message, message.startsWith("Invalid URL format detected:"))
        assertTrue(message, message.contains("❌ not a url"))
        assertEquals("", CustomFeedPrefs.urlsCache)
        assertEquals("1 invalid, 0 valid", CustomFeedPrefs.urlsSummary)
        assertEquals(0, server.requestCount)
    }

    @Test
    fun `CSV with no supported media fails validation`() {
        val csvUrl = serve("/feed.csv", "url,description\nhttps://example.com/page.html,Unsupported\n")
        CustomFeedPrefs.urlsCache = "stale-url"

        val message = validate(csvUrl)

        assertTrue(message, message.startsWith("❌ No valid URLs found"))
        assertTrue(message, message.contains("❌ CSV contains no supported media items"))
        assertTrue(message, message.contains("   $csvUrl"))
        assertEquals("", CustomFeedPrefs.urlsCache)
        assertEquals("No valid URLs", CustomFeedPrefs.urlsSummary)
    }

    @Test
    fun `entries JSON with no media fails validation`() {
        val entriesUrl = serve("/entries.json", """{ "assets": [], "photos": [] }""")
        CustomFeedPrefs.urlsCache = "stale-url"

        val message = validate(entriesUrl)

        assertTrue(message, message.startsWith("❌ No valid URLs found"))
        assertTrue(message, message.contains("❌ entries.json contains no media"))
        assertEquals("", CustomFeedPrefs.urlsCache)
        assertEquals("No valid URLs", CustomFeedPrefs.urlsSummary)
    }

    private fun validate(urls: String): String {
        CustomFeedPrefs.urls = urls
        return runBlocking { CustomFeedProvider(context, CustomFeedPrefs).fetchTest() }
    }

    private fun serve(
        path: String,
        body: String,
    ): String {
        responses[path] = MockResponse().setResponseCode(200).setBody(body)
        return server.url(path).toString()
    }
}
