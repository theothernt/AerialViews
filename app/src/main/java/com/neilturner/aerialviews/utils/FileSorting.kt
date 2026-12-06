package com.neilturner.aerialviews.utils

import java.io.File

/** Sorts the files newest first, reading each file's timestamp exactly once. See [sortedByCapturedKeyDescending]. */
fun List<File>.sortedByLastModifiedDescending(): List<File> = sortedByCapturedKeyDescending { file -> file.lastModified() }

/**
 * Sorts descending by [key], evaluating [key] exactly once per item before the sort starts.
 *
 * Prefer this over `sortedByDescending { it.lastModified() }`: that form re-reads the sort key
 * for every comparison the sort makes. If a key changes while the sort is running (a file being
 * written while its folder is scanned, MediaStore indexing, or FUSE / SMB backed storage
 * returning transient values such as 0 for a moment), the comparator stops being transitive and
 * TimSort throws
 * `IllegalArgumentException: Comparison method violates its general contract!`.
 *
 * Capturing the keys up front turns every comparison into a plain `Long` comparison, which
 * cannot violate the contract. Ties keep their original order, as before.
 */
internal fun <T> List<T>.sortedByCapturedKeyDescending(key: (T) -> Long): List<T> {
    if (size < 2) return toList()

    return map { item -> item to key(item) }
        .sortedByDescending { (_, value) -> value }
        .map { (item, _) -> item }
}
