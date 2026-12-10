package com.neilturner.aerialviews.data.screensaver

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test

internal class DreamComponentTest {
    @Nested
    @DisplayName("flatten")
    inner class Flatten {
        @Test
        fun `keeps a fully qualified class name`() {
            val component = DreamComponent("com.example", "com.example.Dream")

            assertEquals("com.example/com.example.Dream", component.flatten())
        }

        @Test
        fun `expands a relative class name against the package`() {
            val component = DreamComponent("com.example", ".Dream")

            assertEquals("com.example/com.example.Dream", component.flatten())
        }
    }

    @Nested
    @DisplayName("parse")
    inner class Parse {
        @Test
        fun `reads a fully qualified component`() {
            val parsed = DreamComponent.parse("com.example/com.example.Dream")

            assertEquals(DreamComponent("com.example", "com.example.Dream"), parsed)
        }

        @Test
        fun `expands a relative class name, as the platform does when it reads the setting back`() {
            val parsed = DreamComponent.parse("com.example/.Dream")

            assertEquals(DreamComponent("com.example", "com.example.Dream"), parsed)
        }

        @Test
        fun `rejects a value with no separator`() {
            assertNull(DreamComponent.parse("com.example.Dream"))
        }

        @Test
        fun `rejects a value with an empty package`() {
            assertNull(DreamComponent.parse("/com.example.Dream"))
        }

        @Test
        fun `rejects a value with an empty class`() {
            assertNull(DreamComponent.parse("com.example/"))
        }

        @Test
        fun `round trips through flatten`() {
            val original = DreamComponent("com.example", "com.example.Dream")

            assertEquals(original, DreamComponent.parse(original.flatten()))
        }
    }
}
