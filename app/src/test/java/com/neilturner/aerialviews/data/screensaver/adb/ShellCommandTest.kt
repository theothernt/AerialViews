package com.neilturner.aerialviews.data.screensaver.adb

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test

internal class ShellCommandTest {
    @Nested
    @DisplayName("shellCommand")
    inner class Command {
        @Test
        fun `returns the command alone when there are no arguments`() {
            assertEquals("settings", shellCommand("settings"))
        }

        @Test
        fun `quotes every argument`() {
            assertEquals(
                "settings put secure 'screensaver_components' 'com.example/.Dream'",
                shellCommand("settings put secure", "screensaver_components", "com.example/.Dream"),
            )
        }

        @Test
        fun `quotes a value containing a space so it cannot become two arguments`() {
            assertEquals(
                "settings put secure 'key' 'a b'",
                shellCommand("settings put secure", "key", "a b"),
            )
        }
    }

    @Nested
    @DisplayName("shellQuote")
    inner class Quote {
        @Test
        fun `wraps a plain value in single quotes`() {
            assertEquals("'value'", shellQuote("value"))
        }

        @Test
        fun `closes and reopens the quotes around an embedded single quote`() {
            assertEquals("'it'\\''s'", shellQuote("it's"))
        }

        @Test
        fun `keeps a semicolon inside the quotes so it cannot start a second command`() {
            assertEquals("'a; rm -rf /'", shellQuote("a; rm -rf /"))
        }

        @Test
        fun `rejects a newline, which has no safe representation`() {
            assertThrows(IllegalArgumentException::class.java) { shellQuote("a\nb") }
        }

        @Test
        fun `rejects a null byte`() {
            assertThrows(IllegalArgumentException::class.java) { shellQuote("a\u0000b") }
        }

        @Test
        fun `rejects a delete character`() {
            assertThrows(IllegalArgumentException::class.java) { shellQuote("a\u007Fb") }
        }
    }
}
