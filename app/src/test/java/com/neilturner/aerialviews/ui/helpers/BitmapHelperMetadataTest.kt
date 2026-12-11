package com.neilturner.aerialviews.ui.helpers

import com.neilturner.aerialviews.models.enums.DateType
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

internal class BitmapHelperMetadataTest {
    private val tiff =
        ExifFixtures.tiff(
            dateTimeOriginal = "2025:01:15 13:45:30",
            timeZoneOriginal = "+01:00",
            description = "Birthday at the beach",
            latitude = 51.5,
            longitude = -0.125,
        )

    @Test
    fun `reads date offset location and description from a jpeg`() {
        val metadata = BitmapHelper.extractMetadata(ExifFixtures.jpeg(tiff))

        assertEquals("2025:01:15 13:45:30", metadata.date)
        assertEquals("+01:00", metadata.offset)
        assertEquals(51.5, metadata.latitude!!, 0.0001)
        assertEquals(-0.125, metadata.longitude!!, 0.0001)
        assertEquals("Birthday at the beach", metadata.description)
    }

    @Test
    fun `reads the same metadata from a bare tiff payload`() {
        val metadata = BitmapHelper.extractMetadataFromTiffPayload(tiff)

        assertEquals("2025:01:15 13:45:30", metadata.date)
        assertEquals("+01:00", metadata.offset)
        assertEquals(51.5, metadata.latitude!!, 0.0001)
        assertEquals(-0.125, metadata.longitude!!, 0.0001)
        assertEquals("Birthday at the beach", metadata.description)
    }

    @Test
    fun `date and offset stay usable by DateHelper`() {
        val metadata = BitmapHelper.extractMetadata(ExifFixtures.jpeg(tiff))

        val formatted =
            DateHelper.formatExifDate(
                date = metadata.date!!,
                offset = metadata.offset,
                type = DateType.CUSTOM,
                custom = "yyyy-MM-dd HH:mm",
            )

        assertEquals("2025-01-15 13:45", formatted)
    }

    @Test
    fun `a prefix shorter than the exif block yields no metadata`() {
        val jpeg = ExifFixtures.jpeg(tiff)

        val metadata = BitmapHelper.extractMetadata(jpeg, jpeg.size / 2)

        assertEquals(ExifMetadata(), metadata)
    }

    @Test
    fun `garbage input yields empty metadata`() {
        val metadata = BitmapHelper.extractMetadata(ByteArray(64) { it.toByte() })

        assertEquals(ExifMetadata(), metadata)
    }

    @Test
    fun `empty input yields empty metadata`() {
        assertEquals(ExifMetadata(), BitmapHelper.extractMetadata(ByteArray(0)))
        assertEquals(ExifMetadata(), BitmapHelper.extractMetadataFromTiffPayload(ByteArray(0)))
    }

    @Test
    fun `detects the containers that need ranged reads`() {
        assertEquals(ImageFormat.HEIF, BitmapHelper.detectImageFormat(ExifFixtures.heic(tiff)))
        assertEquals(ImageFormat.PNG, BitmapHelper.detectImageFormat(ExifFixtures.png(tiff)))
        assertEquals(ImageFormat.OTHER, BitmapHelper.detectImageFormat(ExifFixtures.jpeg(tiff)))
    }
}
