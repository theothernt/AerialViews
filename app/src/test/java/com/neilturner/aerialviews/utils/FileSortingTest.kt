package com.neilturner.aerialviews.utils

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.nio.file.Files
import java.nio.file.Path

internal class FileSortingTest {
    @TempDir
    lateinit var tempDir: Path

    private fun file(
        name: String,
        lastModified: Long,
    ): File = Files.writeString(tempDir.resolve(name), "x").toFile().also { it.setLastModified(lastModified) }

    @Test
    fun `files are sorted newest first`() {
        val oldest = file("oldest.mp4", 1_000L)
        val middle = file("middle.mp4", 2_000L)
        val newest = file("newest.mp4", 3_000L)

        assertEquals(
            listOf(newest, middle, oldest),
            listOf(oldest, newest, middle).sortedByLastModifiedDescending(),
        )
    }

    @Test
    fun `files with the same timestamp keep their original order`() {
        val first = file("first.mp4", 5_000L)
        val second = file("second.mp4", 5_000L)
        val third = file("third.mp4", 5_000L)

        assertEquals(
            listOf(first, second, third),
            listOf(first, second, third).sortedByLastModifiedDescending(),
        )
    }

    @Test
    fun `empty and single item lists are handled`() {
        val only = file("only.mp4", 1_000L)

        assertEquals(emptyList<File>(), emptyList<File>().sortedByLastModifiedDescending())
        assertEquals(listOf(only), listOf(only).sortedByLastModifiedDescending())
    }

    @Test
    fun `each key is read once so a changing value cannot break the sort`() {
        // Reproduces storage where a reported timestamp is not stable between reads (a file
        // being written while its folder is scanned, or FUSE / SMB backed storage returning a
        // transient value). A comparator that re-reads the timestamp becomes inconsistent and
        // TimSort throws "Comparison method violates its general contract!".
        val items = List(20) { index -> ChangingTimestamp((index + 1).toLong()) }

        val sorted = items.sortedByCapturedKeyDescending { item -> item.read() }

        assertEquals(items.reversed(), sorted)
        assertTrue(items.all { it.reads == 1 }, "keys were read more than once: ${items.map { it.reads }}")
    }

    /** Returns its timestamp on the first read, then a transient value on every later read. */
    private class ChangingTimestamp(
        private var timestamp: Long,
    ) {
        var reads: Int = 0
            private set

        fun read(): Long {
            reads++
            val value = timestamp
            timestamp = 0L
            return value
        }
    }
}
