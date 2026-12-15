package com.neilturner.aerialviews.data.storage

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

internal class FileHelperExcludedFilenameTest {
    @Test
    fun `parse splits on commas, trims, lowercases and dedupes`() {
        assertEquals(
            listOf("clearlogo", "poster"),
            FileHelper.parseExcludedFilenameTerms(" ClearLogo , poster,POSTER ,"),
        )
    }

    @Test
    fun `parse of blank input yields no terms`() {
        assertTrue(FileHelper.parseExcludedFilenameTerms("").isEmpty())
        assertTrue(FileHelper.parseExcludedFilenameTerms("  , ,").isEmpty())
    }

    @Test
    fun `matches term anywhere in filename, case-insensitively`() {
        val terms = FileHelper.parseExcludedFilenameTerms("clearlogo, poster")

        assertTrue(FileHelper.isExcludedFilename("Movie.clearlogo.png", terms))
        assertTrue(FileHelper.isExcludedFilename("my-Poster.jpg", terms))
        assertTrue(FileHelper.isExcludedFilename("POSTER.JPG", terms))
        assertTrue(FileHelper.isExcludedFilename("/media/Movie (2024)/folder-poster.jpg", terms))
        assertTrue(FileHelper.isExcludedFilename("poster-trailer.mp4", terms))
    }

    @Test
    fun `does not match terms that only appear in folder segments`() {
        val terms = FileHelper.parseExcludedFilenameTerms("clearlogo, poster")

        assertFalse(FileHelper.isExcludedFilename("/media/poster/movie.jpg", terms))
        assertFalse(FileHelper.isExcludedFilename("C:\\media\\clearlogo\\photo.jpg", terms))
    }

    @Test
    fun `no terms means nothing is excluded`() {
        assertFalse(FileHelper.isExcludedFilename("poster.jpg", emptyList()))
        assertFalse(FileHelper.isExcludedFilename("photo.jpg", FileHelper.parseExcludedFilenameTerms("clearlogo")))
    }
}
