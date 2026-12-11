package com.neilturner.aerialviews.ui.core

import com.neilturner.aerialviews.models.videos.AerialExifMetadata
import com.neilturner.aerialviews.ui.helpers.ExifMetadata
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

internal class ApplyExifTest {
    @Test
    fun `keeps provider metadata when the file has none`() {
        val exif = AerialExifMetadata(description = "Provider title", city = "London")

        exif.applyExif(ExifMetadata())

        assertEquals("Provider title", exif.description)
        assertEquals("London", exif.city)
        assertNull(exif.date)
    }

    @Test
    fun `replaces provider metadata with values read from the file`() {
        val exif = AerialExifMetadata(description = "Provider title", date = "2020:01:01 00:00:00")

        exif.applyExif(
            ExifMetadata(
                date = "2025:01:15 13:45:30",
                offset = "+01:00",
                latitude = 51.5,
                longitude = -0.125,
                description = "Birthday at the beach",
            ),
        )

        assertEquals("2025:01:15 13:45:30", exif.date)
        assertEquals("+01:00", exif.offset)
        assertEquals(51.5, exif.latitude)
        assertEquals(-0.125, exif.longitude)
        assertEquals("Birthday at the beach", exif.description)
    }

    @Test
    fun `keeps a provider description when the file only has a date`() {
        val exif = AerialExifMetadata(description = "Provider title")

        exif.applyExif(ExifMetadata(date = "2025:01:15 13:45:30"))

        assertEquals("Provider title", exif.description)
        assertEquals("2025:01:15 13:45:30", exif.date)
    }
}
