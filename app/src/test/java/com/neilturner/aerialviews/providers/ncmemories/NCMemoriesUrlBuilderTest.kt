package com.neilturner.aerialviews.providers.ncmemories

import android.net.Uri
import com.neilturner.aerialviews.models.enums.NCMemoriesImageType
import com.neilturner.aerialviews.models.enums.NCMemoriesVideoType
import com.neilturner.aerialviews.models.prefs.NCMemoriesUrlPrefs
import io.mockk.every
import io.mockk.mockk
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

internal class NCMemoriesUrlBuilderTest {
    private val server = "http://192.0.2.10:8080"

    private fun createBuilder(
        imageType: NCMemoriesImageType? = NCMemoriesImageType.PREVIEW,
        videoType: NCMemoriesVideoType? = NCMemoriesVideoType.TRANSCODED,
        screenWidth: Int = 1920,
        screenHeight: Int = 1080,
    ): NCMemoriesUrlBuilder {
        val prefs = mockk<NCMemoriesUrlPrefs>()
        every { prefs.imageType } returns imageType
        every { prefs.videoType } returns videoType

        // The builder only needs the string form of the URI it was handed
        val uriFactory: (String) -> Uri = { urlString ->
            val mockUri = mockk<Uri>()
            every { mockUri.toString() } returns urlString
            mockUri
        }

        return NCMemoriesUrlBuilder(server, prefs, screenWidth, screenHeight, uriFactory)
    }

    @Test
    fun `preview photo asks the server to preserve the aspect ratio`() {
        val result = createBuilder().getImageUri(143, isVideo = false, etag = "e1")

        assertEquals("$server/apps/memories/api/image/preview/143?x=1920&y=1080&a=1", result.toString())
    }

    @Test
    fun `preview photo uses the display size`() {
        val result = createBuilder(screenWidth = 3840, screenHeight = 2160).getImageUri(143, isVideo = false, etag = "e1")

        assertEquals("$server/apps/memories/api/image/preview/143?x=3840&y=2160&a=1", result.toString())
    }

    @Test
    fun `original photo requests the decodable image`() {
        val result = createBuilder(imageType = NCMemoriesImageType.ORIGINAL).getImageUri(143, isVideo = false, etag = "e1")

        assertEquals("$server/apps/memories/api/image/decodable/143?etag=e1", result.toString())
    }

    @Test
    fun `transcoded video requests the hls playlist`() {
        val result = createBuilder().getImageUri(99, isVideo = true, etag = "e1")

        assertEquals("$server/apps/memories/api/video/transcode/aerialviews/99/index.m3u8", result.toString())
    }

    @Test
    fun `original video requests the stream`() {
        val result = createBuilder(videoType = NCMemoriesVideoType.ORIGINAL).getImageUri(99, isVideo = true, etag = "e1")

        assertEquals("$server/apps/memories/api/stream/99", result.toString())
    }
}
