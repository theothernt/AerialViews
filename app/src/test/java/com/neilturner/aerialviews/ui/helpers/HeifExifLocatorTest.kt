package com.neilturner.aerialviews.ui.helpers

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

internal class HeifExifLocatorTest {
    private val tiff =
        ExifFixtures.tiff(
            dateTimeOriginal = "2025:01:15 13:45:30",
            timeZoneOriginal = "+01:00",
            description = "Birthday at the beach",
            latitude = 51.5,
            longitude = -0.125,
        )

    @Test
    fun `finds exif when the meta box follows the media data`() {
        val source = FakeRangedSource(ExifFixtures.heic(tiff, metaBeforeMediaData = false))

        val payload = HeifExifLocator.findExifPayload(source)

        assertNotNull(payload)
        assertEquals("2025:01:15 13:45:30", BitmapHelper.extractMetadataFromTiffPayload(payload!!).date)
    }

    @Test
    fun `finds exif when the meta box comes first`() {
        val source = FakeRangedSource(ExifFixtures.heic(tiff, metaBeforeMediaData = true))

        val payload = HeifExifLocator.findExifPayload(source)

        assertNotNull(payload)
        assertEquals("Birthday at the beach", BitmapHelper.extractMetadataFromTiffPayload(payload!!).description)
    }

    @Test
    fun `finds exif when the meta box sits past the buffered prefix`() {
        val file = ExifFixtures.heic(tiff, metaBeforeMediaData = false, paddingBeforeExif = 700_000)
        val source = FakeRangedSource(file)

        val payload = HeifExifLocator.findExifPayload(source)

        assertNotNull(payload)
        val metadata = BitmapHelper.extractMetadataFromTiffPayload(payload!!)
        assertEquals("2025:01:15 13:45:30", metadata.date)
        assertEquals(51.5, metadata.latitude!!, 0.0001)
        // The point of the ranged walk: the media data between the prefix and the meta box is never read.
        assertTrue(source.largestRead <= 64 * 1024, "largest read was ${source.largestRead} bytes")
    }

    @Test
    fun `returns null when there is no meta box`() {
        val source = FakeRangedSource(ExifFixtures.heic(tiff, includeMeta = false))

        assertNull(HeifExifLocator.findExifPayload(source))
    }

    @Test
    fun `returns null for a file that is not heif`() {
        val source = FakeRangedSource(ByteArray(128))

        assertNull(HeifExifLocator.findExifPayload(source))
    }
}
