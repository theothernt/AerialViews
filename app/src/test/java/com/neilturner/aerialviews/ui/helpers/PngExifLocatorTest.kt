package com.neilturner.aerialviews.ui.helpers

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

internal class PngExifLocatorTest {
    private val tiff =
        ExifFixtures.tiff(
            dateTimeOriginal = "2025:01:15 13:45:30",
            description = "Birthday at the beach",
        )

    @Test
    fun `finds the exif chunk`() {
        val source = FakeRangedSource(ExifFixtures.png(tiff))

        val payload = PngExifLocator.findExifPayload(source)

        assertNotNull(payload)
        val metadata = BitmapHelper.extractMetadataFromTiffPayload(payload!!)
        assertEquals("2025:01:15 13:45:30", metadata.date)
        assertEquals("Birthday at the beach", metadata.description)
    }

    @Test
    fun `returns null when the exif chunk comes after the image data`() {
        val source = FakeRangedSource(ExifFixtures.png(tiff, exifBeforeImageData = false))

        assertNull(PngExifLocator.findExifPayload(source))
    }

    @Test
    fun `returns null for a file that is not png`() {
        val source = FakeRangedSource(ByteArray(128))

        assertNull(PngExifLocator.findExifPayload(source))
    }
}
