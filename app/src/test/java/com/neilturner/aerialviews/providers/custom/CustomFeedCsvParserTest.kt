package com.neilturner.aerialviews.providers.custom

import com.neilturner.aerialviews.models.enums.AerialMediaType
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class CustomFeedCsvParserTest {
    @Test
    fun `parses video and image rows with optional descriptions`() {
        val csv =
            """
            https://example.com/video.mp4,A city timelapse
            https://example.com/image.jpg,A lovely city view
            https://example.com/no-description.webp
            """.trimIndent()

        val result = CustomFeedCsvParser.parse(csv)

        assertEquals(3, result.size)
        assertEquals("https://example.com/video.mp4", result[0].url)
        assertEquals("A city timelapse", result[0].description)
        assertEquals(AerialMediaType.VIDEO, result[0].type)
        assertEquals("https://example.com/image.jpg", result[1].url)
        assertEquals("A lovely city view", result[1].description)
        assertEquals(AerialMediaType.IMAGE, result[1].type)
        assertEquals("", result[2].description)
        assertEquals(AerialMediaType.IMAGE, result[2].type)
    }

    @Test
    fun `keeps commas after the first comma in the description`() {
        val result = CustomFeedCsvParser.parse("https://example.com/image.jpg,A city, at sunset, with lights")

        assertEquals(1, result.size)
        assertEquals("A city, at sunset, with lights", result.single().description)
    }

    @Test
    fun `supports quoted whole rows`() {
        val result = CustomFeedCsvParser.parse("\"https://example.com/image.jpg,A lovely city view\"")

        assertEquals(1, result.size)
        assertEquals("https://example.com/image.jpg", result.single().url)
        assertEquals("A lovely city view", result.single().description)
    }

    @Test
    fun `parses quoted fields with commas and escaped quotes`() {
        val csv =
            "\"https://example.com/video.mp4\",\"A city, at sunset\"\n" +
                "\"https://example.com/image.jpg\",\"He said \"\"hello\"\"\""

        val result = CustomFeedCsvParser.parse(csv)

        assertEquals(2, result.size)
        assertEquals("https://example.com/video.mp4", result[0].url)
        assertEquals("A city, at sunset", result[0].description)
        assertEquals(AerialMediaType.VIDEO, result[0].type)
        assertEquals("https://example.com/image.jpg", result[1].url)
        assertEquals("He said \"hello\"", result[1].description)
        assertEquals(AerialMediaType.IMAGE, result[1].type)
    }

    @Test
    fun `supports quoted description with surrounding spaces`() {
        val result = CustomFeedCsvParser.parse("https://example.com/image.jpg, \"A, b\"")

        assertEquals(1, result.size)
        assertEquals("https://example.com/image.jpg", result.single().url)
        assertEquals("A, b", result.single().description)
    }

    @Test
    fun `skips quoted header rows`() {
        val result =
            CustomFeedCsvParser.parse(
                "\"url\",\"description\"\n\"https://example.com/photo.png\",\"Photo\"",
            )

        assertEquals(1, result.size)
        assertEquals("https://example.com/photo.png", result.single().url)
        assertEquals("Photo", result.single().description)
    }

    @Test
    fun `detects extensions before query strings`() {
        val result =
            CustomFeedCsvParser.parse(
                "https://example.com/video.m3u8?token=abc,Live stream\n" +
                    "https://example.com/photo.png?token=abc,Photo",
            )

        assertEquals(2, result.size)
        assertEquals(AerialMediaType.VIDEO, result[0].type)
        assertEquals(AerialMediaType.IMAGE, result[1].type)
    }

    @Test
    fun `parses single uppercase image url row`() {
        val result = CustomFeedCsvParser.parse("https://eol.jsc.nasa.gov/DatabaseImages/ESC/large/ART002/ART002-E-30001.JPG")

        assertEquals(1, result.size)
        assertEquals(
            "https://eol.jsc.nasa.gov/DatabaseImages/ESC/large/ART002/ART002-E-30001.JPG",
            result.single().url,
        )
        assertEquals(AerialMediaType.IMAGE, result.single().type)
    }

    @Test
    fun `accepts every supported video extension with a query string`() {
        val extensions = listOf(".mov", ".mp4", ".m4v", ".webm", ".mkv", ".ts", ".m3u8")

        extensions.forEach { extension ->
            val url = "https://example.com/video$extension?token=abc"
            val result = CustomFeedCsvParser.parse("$url,Video")

            assertEquals(1, result.size, "missing video row for $extension")
            assertEquals(url, result.single().url, "url changed for $extension")
            assertEquals(AerialMediaType.VIDEO, result.single().type, "wrong type for $extension")
            assertEquals("Video", result.single().description, "description lost for $extension")
        }
    }

    @Test
    fun `accepts every supported image extension with a query string`() {
        val extensions = listOf(".jpg", ".jpeg", ".gif", ".webp", ".heic", ".png", ".avif")

        extensions.forEach { extension ->
            val url = "https://example.com/photo$extension?token=abc"
            val result = CustomFeedCsvParser.parse("$url,Photo")

            assertEquals(1, result.size, "missing image row for $extension")
            assertEquals(url, result.single().url, "url changed for $extension")
            assertEquals(AerialMediaType.IMAGE, result.single().type, "wrong type for $extension")
            assertEquals("Photo", result.single().description, "description lost for $extension")
        }
    }

    @Test
    fun `accepts uppercase video and image extensions`() {
        val csv =
            "https://example.com/video.MP4,Video\n" +
                "https://example.com/photo.JPEG,Photo"

        val result = CustomFeedCsvParser.parse(csv)

        assertEquals(2, result.size)
        assertEquals(AerialMediaType.VIDEO, result[0].type)
        assertEquals(AerialMediaType.IMAGE, result[1].type)
    }

    @Test
    fun `ignores headers blank lines and unsupported media rows`() {
        val result =
            CustomFeedCsvParser.parse(
                """
                url,description

                https://example.com/page.html,Unsupported
                https://example.com/photo.jpeg,Supported
                """.trimIndent(),
            )

        assertEquals(1, result.size)
        assertEquals("https://example.com/photo.jpeg", result.single().url)
    }
}
