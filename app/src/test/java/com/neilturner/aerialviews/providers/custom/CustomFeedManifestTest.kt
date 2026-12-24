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
 * A manifest URL is how most community feeds are shared. The provider accepts both manifest
 * response shapes, and falls back to the other shape when one does not parse.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class CustomFeedManifestTest {
    private lateinit var context: Context
    private lateinit var server: MockWebServer
    private val responses = mutableMapOf<String, MockResponse>()
    private val requestedPaths = mutableListOf<String>()

    private val videoAndPhotoEntries =
        """
        {
          "assets": [
            { "url-1080-SDR": "https://example.com/video.mp4", "accessibilityLabel": "Video" }
          ],
          "photos": [
            { "url-1080": "https://example.com/photo.jpg", "title": "Photo" }
          ]
        }
        """.trimIndent()

    private val videoEntries =
        """
        {
          "assets": [
            { "url-1080-SDR": "https://example.com/video.mp4" }
          ]
        }
        """.trimIndent()

    private val twoVideoEntries =
        """
        {
          "assets": [
            { "url-1080-SDR": "https://example.com/video-a.mp4" },
            { "url-1080-SDR": "https://example.com/video-b.mp4" }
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
                    requestedPaths.add(path)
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
    fun `single manifest shape resolves the manifest url`() {
        val entriesUrl = serveJson("/feed-entries.json", videoAndPhotoEntries)
        serveJson("/feed/manifest.json", """{ "name": "Feed", "manifestUrl": "$entriesUrl" }""")

        val message = validate(server.url("/feed").toString())

        assertTrue(message, message.startsWith("✅ Validation successful!"))
        assertEquals(entriesUrl, CustomFeedPrefs.urlsCache)
        assertEquals("1 URL: 1 video, 1 photo", CustomFeedPrefs.urlsSummary)
        assertTrue(message, message.contains("• 1 videos found"))
        assertTrue(message, message.contains("• 1 feeds"))
        assertTrue(message, message.contains("• 1 photos found"))
    }

    @Test
    fun `source list shape resolves every manifest url and skips blank ones`() {
        val firstUrl = serveJson("/feed-a/entries.json", videoEntries)
        val secondUrl = serveJson("/feed-b/entries.json", twoVideoEntries)
        serveJson(
            "/feed/manifest.json",
            """
            {
              "sources": [
                { "name": "A", "manifestUrl": "$firstUrl" },
                { "name": "B", "manifestUrl": "$secondUrl" },
                { "name": "Blank", "manifestUrl": "  " }
              ]
            }
            """.trimIndent(),
        )

        val message = validate(server.url("/feed").toString())

        assertTrue(message, message.startsWith("✅ Validation successful!"))
        assertEquals("$firstUrl,$secondUrl", CustomFeedPrefs.urlsCache)
        assertEquals("2 URLs: 3 videos", CustomFeedPrefs.urlsSummary)
        assertTrue(message, message.contains("• 3 videos found"))
        assertTrue(message, message.contains("• 2 feeds"))
    }

    @Test
    fun `url ending in manifest json is used without appending the name again`() {
        val entriesUrl = serveJson("/entries.json", videoEntries)
        serveJson("/feed/manifest.json", """{ "name": "Feed", "manifestUrl": "$entriesUrl" }""")

        val message = validate(server.url("/feed/manifest.json").toString())

        assertTrue(message, message.startsWith("✅ Validation successful!"))
        assertEquals(entriesUrl, CustomFeedPrefs.urlsCache)
        assertTrue("manifest not requested: $requestedPaths", "/feed/manifest.json" in requestedPaths)
        assertTrue(
            "manifest name was appended twice: $requestedPaths",
            requestedPaths.none { it.startsWith("/feed/manifest.json/") },
        )
    }

    @Test
    fun `missing manifest fails validation`() {
        val message = validate(server.url("/feed").toString())

        assertFailedValidation(message, "URL does not contain a valid manifest.json")
    }

    @Test
    fun `invalid manifest JSON fails validation`() {
        serveJson("/feed/manifest.json", "not json at all")

        val message = validate(server.url("/feed").toString())

        assertFailedValidation(message, "URL does not contain a valid manifest.json")
    }

    private fun validate(urls: String): String {
        CustomFeedPrefs.urls = urls
        return runBlocking { CustomFeedProvider(context, CustomFeedPrefs).fetchTest() }
    }

    private fun assertFailedValidation(
        message: String,
        error: String,
    ) {
        assertTrue(message, message.startsWith("❌ No valid URLs found"))
        assertTrue("missing error '$error' in: $message", message.contains("❌ $error"))
        assertEquals("", CustomFeedPrefs.urlsCache)
        assertEquals("No valid URLs", CustomFeedPrefs.urlsSummary)
    }

    private fun serveJson(
        path: String,
        body: String,
    ): String {
        responses[path] =
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "application/json")
                .setBody(body)
        return server.url(path).toString()
    }
}
