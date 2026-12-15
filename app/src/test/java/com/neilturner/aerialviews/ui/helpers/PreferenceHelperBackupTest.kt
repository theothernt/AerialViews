package com.neilturner.aerialviews.ui.helpers

import com.neilturner.aerialviews.ui.helpers.PreferenceHelper.PrefType
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import java.io.ByteArrayInputStream

class PreferenceHelperBackupTest {
    @Test
    fun `a backup parses into typed entries`() {
        val entries = PreferenceHelper.parseBackup("bool_a=true\nint_b=7\nstring_c=hello\nstringset_d=x|||y")

        assertEquals(
            mapOf(
                "a" to PrefType.BOOLEAN,
                "b" to PrefType.INT,
                "c" to PrefType.STRING,
                "d" to PrefType.STRING_SET,
            ),
            entries?.associate { it.key to it.type },
        )
        assertEquals("hello", entries?.first { it.key == "c" }?.value)
    }

    @Test
    fun `unicode escapes written by the export are read back`() {
        val entries = PreferenceHelper.parseBackup("string_a=caf\\u00e9")

        assertEquals("café", entries?.single()?.value)
    }

    @Test
    fun `a file that is not a backup is refused`() {
        assertNull(PreferenceHelper.parseBackup(""))
        assertNull(PreferenceHelper.parseBackup("# just a comment"))
        assertNull(PreferenceHelper.parseBackup("{\"a\": 1}\n{\"b\": 2}"))
        assertNull(PreferenceHelper.parseBackup("bool_a=true\n12-14 18:04:20 something happened"))
    }

    @Test
    fun `a read stops at the size cap`() {
        val text = "string_a=" + "x".repeat(1_000)
        val bytes = text.toByteArray(Charsets.ISO_8859_1)

        with(PreferenceHelper) {
            assertEquals(text, ByteArrayInputStream(bytes).readUpTo(2_000))
            assertNull(ByteArrayInputStream(bytes).readUpTo(100))
        }
    }
}
