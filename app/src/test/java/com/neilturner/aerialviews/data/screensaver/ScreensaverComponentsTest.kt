package com.neilturner.aerialviews.data.screensaver

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test

internal class ScreensaverComponentsTest {
    private val dream = DreamComponent("com.example", "com.example.Dream")
    private val other = DreamComponent("com.other", "com.other.Dream")

    @Nested
    @DisplayName("parseDreamComponents")
    inner class Parse {
        @Test
        fun `returns nothing for an unset setting`() {
            assertTrue(parseDreamComponents(null).isEmpty())
        }

        @Test
        fun `returns nothing for an empty setting`() {
            assertTrue(parseDreamComponents("").isEmpty())
        }

        @Test
        fun `keeps the order, because only the first entry is started`() {
            val parsed = parseDreamComponents("${other.flatten()},${dream.flatten()}")

            assertEquals(listOf(other, dream), parsed)
        }

        @Test
        fun `trims whitespace around entries`() {
            val parsed = parseDreamComponents(" ${other.flatten()} , ${dream.flatten()} ")

            assertEquals(listOf(other, dream), parsed)
        }

        @Test
        fun `drops duplicates but keeps the first position`() {
            val parsed = parseDreamComponents("${dream.flatten()},${other.flatten()},${dream.flatten()}")

            assertEquals(listOf(dream, other), parsed)
        }

        @Test
        fun `skips malformed entries rather than failing the whole setting`() {
            val parsed = parseDreamComponents("nonsense,${dream.flatten()}")

            assertEquals(listOf(dream), parsed)
        }

        @Test
        fun `expands a relative class name`() {
            val parsed = parseDreamComponents("com.example/.Dream")

            assertEquals(listOf(dream), parsed)
        }
    }

    @Nested
    @DisplayName("formatDreamComponents")
    inner class Format {
        @Test
        fun `joins components in priority order`() {
            assertEquals(
                "${dream.flatten()},${other.flatten()}",
                formatDreamComponents(listOf(dream, other)),
            )
        }

        @Test
        fun `returns an empty value for no components`() {
            assertEquals("", formatDreamComponents(emptyList()))
        }

        @Test
        fun `round trips through parseDreamComponents`() {
            val components = listOf(dream, other)

            assertEquals(components, parseDreamComponents(formatDreamComponents(components)))
        }
    }
}
