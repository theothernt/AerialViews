package com.neilturner.aerialviews.services.projectivy.proxy

import com.neilturner.aerialviews.BuildConfig
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File

internal class AppleProxyUriTest {
    private val validUrl =
        "https://sylvan.apple.com/itunes-assets/Aerials116/v4/5f/8d/d7/" +
            "5f8dd7a6-37aa-cf2f-8b06-931ea6a4054f/video_4K_HEVC.mov"
    private val expectedProxyUri =
        "content://${BuildConfig.APPLICATION_ID}.appleproxy/itunes-assets/Aerials116/v4/5f/8d/d7/" +
            "5f8dd7a6-37aa-cf2f-8b06-931ea6a4054f/video_4K_HEVC.mov"

    @Test
    fun `authority uses application id`() {
        assertEquals("${BuildConfig.APPLICATION_ID}.appleproxy", AppleProxyUri.AUTHORITY)
    }

    @Test
    fun `round trip valid apple video url`() {
        val proxyUri = AppleProxyUri.toProxyUri(validUrl)
        assertEquals(expectedProxyUri, proxyUri)

        val upstream = AppleProxyUri.toUpstreamUrl(proxyUri!!)
        assertNotNull(upstream)
        assertEquals(validUrl, upstream.toString())
    }

    @Test
    fun `explicit default port 443 is accepted and normalized`() {
        val urlWithPort443 =
            "https://sylvan.apple.com:443/itunes-assets/Aerials116/v4/clip.mov"
        val proxyUri = AppleProxyUri.toProxyUri(urlWithPort443)
        assertEquals(
            "content://${BuildConfig.APPLICATION_ID}.appleproxy/itunes-assets/Aerials116/v4/clip.mov",
            proxyUri,
        )
        assertEquals(
            "https://sylvan.apple.com/itunes-assets/Aerials116/v4/clip.mov",
            AppleProxyUri.toUpstreamUrl(proxyUri!!)?.toString(),
        )
    }

    @Test
    fun `rejects wrong scheme`() {
        assertNull(AppleProxyUri.toProxyUri("http://sylvan.apple.com/itunes-assets/clip.mov"))
        assertNull(AppleProxyUri.toProxyUri("ftp://sylvan.apple.com/itunes-assets/clip.mov"))
        assertNull(AppleProxyUri.toUpstreamUrl("https://${AppleProxyUri.AUTHORITY}/itunes-assets/clip.mov"))
        assertNull(AppleProxyUri.toUpstreamUrl("file://${AppleProxyUri.AUTHORITY}/itunes-assets/clip.mov"))
    }

    @Test
    fun `rejects wrong host and look-alike host`() {
        assertNull(AppleProxyUri.toProxyUri("https://example.com/itunes-assets/clip.mov"))
        assertNull(AppleProxyUri.toProxyUri("https://cdn.sylvan.apple.com/itunes-assets/clip.mov"))
        assertNull(AppleProxyUri.toProxyUri("https://sylvan.apple.com.example.org/itunes-assets/clip.mov"))
        assertNull(AppleProxyUri.toProxyUri("https://sylvan.apple.com./itunes-assets/clip.mov"))
    }

    @Test
    fun `rejects non-default port`() {
        assertNull(AppleProxyUri.toProxyUri("https://sylvan.apple.com:8443/itunes-assets/clip.mov"))
        assertNull(AppleProxyUri.toProxyUri("https://sylvan.apple.com:80/itunes-assets/clip.mov"))
        assertNull(AppleProxyUri.toProxyUri("https://sylvan.apple.com:/itunes-assets/clip.mov"))
        assertNull(AppleProxyUri.toUpstreamUrl("content://${AppleProxyUri.AUTHORITY}:443/itunes-assets/clip.mov"))
        assertNull(AppleProxyUri.toUpstreamUrl("content://${AppleProxyUri.AUTHORITY}:8080/itunes-assets/clip.mov"))
    }

    @Test
    fun `rejects wrong authority`() {
        assertNull(AppleProxyUri.toUpstreamUrl("content://com.other.app.appleproxy/itunes-assets/clip.mov"))
        assertNull(AppleProxyUri.toUpstreamUrl("content://sylvan.apple.com/itunes-assets/clip.mov"))
        assertNull(AppleProxyUri.toUpstreamUrl("content:///itunes-assets/clip.mov"))
        assertNull(AppleProxyUri.toUpstreamUrl("content://user@${AppleProxyUri.AUTHORITY}/itunes-assets/clip.mov"))
    }

    @Test
    fun `rejects user info`() {
        assertNull(AppleProxyUri.toProxyUri("https://user:pass@sylvan.apple.com/itunes-assets/clip.mov"))
        assertNull(AppleProxyUri.toProxyUri("https://user@sylvan.apple.com/itunes-assets/clip.mov"))
        assertNull(AppleProxyUri.toProxyUri("https://@sylvan.apple.com/itunes-assets/clip.mov"))
    }

    @Test
    fun `rejects query string and fragment`() {
        assertNull(AppleProxyUri.toProxyUri("$validUrl?token=abc"))
        assertNull(AppleProxyUri.toProxyUri("$validUrl?"))
        assertNull(AppleProxyUri.toProxyUri("$validUrl#section"))
        assertNull(AppleProxyUri.toProxyUri("$validUrl#"))

        assertNull(AppleProxyUri.toUpstreamUrl("$expectedProxyUri?token=abc"))
        assertNull(AppleProxyUri.toUpstreamUrl("$expectedProxyUri?"))
        assertNull(AppleProxyUri.toUpstreamUrl("$expectedProxyUri#section"))
        assertNull(AppleProxyUri.toUpstreamUrl("$expectedProxyUri#"))
    }

    @Test
    fun `rejects wrong first segment and non-mov extensions`() {
        assertNull(AppleProxyUri.toProxyUri("https://sylvan.apple.com/other/clip.mov"))
        assertNull(AppleProxyUri.toProxyUri("https://sylvan.apple.com/itunes-assets.mov"))
        assertNull(AppleProxyUri.toProxyUri("https://sylvan.apple.com/itunes-assets/clip.png"))
        assertNull(AppleProxyUri.toProxyUri("https://sylvan.apple.com/itunes-assets/clip.mp4"))
        assertNull(AppleProxyUri.toProxyUri("https://sylvan.apple.com/itunes-assets/.mov"))
        assertNull(AppleProxyUri.toProxyUri("https://sylvan.apple.com/itunes-assets/mov"))

        assertNull(AppleProxyUri.toUpstreamUrl("content://${AppleProxyUri.AUTHORITY}/other/clip.mov"))
        assertNull(AppleProxyUri.toUpstreamUrl("content://${AppleProxyUri.AUTHORITY}/itunes-assets/clip.png"))
        assertNull(AppleProxyUri.toUpstreamUrl("content://${AppleProxyUri.AUTHORITY}/itunes-assets/.mov"))
    }

    @Test
    fun `rejects path traversal and invalid segments including encoded forms`() {
        val badPaths =
            listOf(
                "/itunes-assets//clip.mov",
                "/itunes-assets/clip.mov/",
                "/itunes-assets/./clip.mov",
                "/itunes-assets/../clip.mov",
                "/itunes-assets/%2e/clip.mov",
                "/itunes-assets/%2E/clip.mov",
                "/itunes-assets/%2e%2e/clip.mov",
                "/itunes-assets/%2E%2E/clip.mov",
                "/itunes-assets/.%2e/clip.mov",
                "/itunes-assets/%2e./clip.mov",
                "/itunes-assets/sub%2fdir/clip.mov",
                "/itunes-assets/sub%2Fdir/clip.mov",
                "/itunes-assets/sub%5cdir/clip.mov",
                "/itunes-assets/sub%5Cdir/clip.mov",
                "/itunes-assets/sub\\dir/clip.mov",
                "/itunes-assets/%zz/clip.mov",
                "/itunes-assets/%00/clip.mov",
            )

        for (badPath in badPaths) {
            assertNull(AppleProxyUri.toProxyUri("https://sylvan.apple.com$badPath"), "Expected null for URL path: $badPath")
            assertNull(
                AppleProxyUri.toUpstreamUrl("content://${AppleProxyUri.AUTHORITY}$badPath"),
                "Expected null for URI path: $badPath",
            )
        }
    }

    @Test
    fun `tvos26 json video urls pass and preview png urls are rejected`() {
        val jsonFile =
            File("src/main/res/raw/tvos26.json").takeIf { it.exists() }
                ?: File("app/src/main/res/raw/tvos26.json")
        assertTrue(jsonFile.exists(), "Could not locate tvos26.json at ${jsonFile.absolutePath}")

        val root = Json.parseToJsonElement(jsonFile.readText()).jsonObject
        val assets = root.getValue("assets").jsonArray
        assertTrue(assets.isNotEmpty())

        var videoUrlCount = 0
        var pngUrlCount = 0

        for (assetElement in assets) {
            val asset = assetElement.jsonObject
            for ((key, value) in asset) {
                val url = (value as? JsonPrimitive)?.takeIf { it.isString }?.content ?: continue
                if (key.startsWith("url-")) {
                    videoUrlCount++
                    val proxyUri = AppleProxyUri.toProxyUri(url)
                    assertNotNull(proxyUri, "Expected valid proxy URI for $key: $url")
                    val roundTrip = AppleProxyUri.toUpstreamUrl(proxyUri!!)
                    assertEquals(url, roundTrip?.toString(), "Round trip mismatch for $key")
                } else if (url.endsWith(".png", ignoreCase = true)) {
                    pngUrlCount++
                    assertNull(AppleProxyUri.toProxyUri(url), "Expected .png URL to be rejected ($key): $url")
                }
            }
        }

        assertTrue(videoUrlCount > 0, "Expected url-* entries in tvos26.json")
        assertTrue(pngUrlCount > 0, "Expected .png entries in tvos26.json")
    }
}
