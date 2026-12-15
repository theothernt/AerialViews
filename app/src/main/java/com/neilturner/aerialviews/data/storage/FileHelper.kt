package com.neilturner.aerialviews.data.storage

import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import com.neilturner.aerialviews.ui.helpers.DeviceHelper
import com.neilturner.aerialviews.utils.filenameWithoutExtension
import com.neilturner.aerialviews.utils.toStringOrEmpty
import timber.log.Timber
import kotlin.text.lastIndexOf
import kotlin.text.take

object FileHelper {
    fun findLocalVideos(context: Context): List<String> = findLocalMedia(context, MediaStore.Video.Media.EXTERNAL_CONTENT_URI, "videos")

    fun findLocalImages(context: Context): List<String> = findLocalMedia(context, MediaStore.Images.Media.EXTERNAL_CONTENT_URI, "photos")

    /**
     * Queries MediaStore for media file paths.
     *
     * Note: MediaStore.MediaColumns.DATA is deprecated on Android 10+ (API 29) due to
     * scoped storage, but it remains the only way to get actual file paths (not content:// URIs).
     * This still works on Android TV devices which typically have relaxed storage restrictions.
     */
    private fun findLocalMedia(
        context: Context,
        contentUri: Uri,
        mediaType: String,
    ): List<String> {
        val results = mutableListOf<String>()

        @Suppress("DEPRECATION")
        val column = MediaStore.MediaColumns.DATA
        val projection = arrayOf(column)
        try {
            context.contentResolver
                .query(contentUri, projection, null, null, null)
                ?.use { cursor ->
                    val columnIndex = cursor.getColumnIndexOrThrow(column)
                    while (cursor.moveToNext()) {
                        results.add(cursor.getString(columnIndex))
                    }
                }
        } catch (ex: Exception) {
            Timber.e(ex, "Exception querying MediaStore for $mediaType: ${ex.message}")
        }
        Timber.i("ContentResolver found ${results.size} $mediaType")
        return results
    }

    fun isDotOrHiddenFile(filename: String): Boolean = filename.startsWith(".")

    /**
     * Parses a comma-separated list of filename exclusion terms (as entered in settings).
     * Terms are trimmed and lowercased; blank entries (e.g. from a trailing comma) are dropped.
     * An empty result means filename exclusion is inactive.
     */
    fun parseExcludedFilenameTerms(raw: String): List<String> =
        raw
            .split(',')
            .map { it.trim().lowercase() }
            .filter { it.isNotEmpty() }
            .distinct()

    /**
     * True if the leaf filename of [pathOrFilename] contains any of [terms] (case-insensitive).
     * Only the filename is matched, never folder/path segments, so a folder named e.g.
     * "poster" does not exclude every file inside it. [terms] should come from
     * [parseExcludedFilenameTerms] (already lowercased) so they are parsed once per fetch.
     */
    fun isExcludedFilename(
        pathOrFilename: String,
        terms: List<String>,
    ): Boolean {
        if (terms.isEmpty()) {
            return false
        }
        val filename = pathOrFilename.substringAfterLast('/').substringAfterLast('\\')
        return terms.any { filename.contains(it, ignoreCase = true) }
    }

    fun isSupportedVideoType(filename: String): Boolean =
        filename.endsWith(".mov", true) ||
            filename.endsWith(".mp4", true) ||
            filename.endsWith(".m4v", true) ||
            filename.endsWith(".webm", true) ||
            filename.endsWith(".mkv", true) ||
            filename.endsWith(".ts", true)

    fun isSupportedAudioType(filename: String): Boolean =
        filename.endsWith(".mp3", true) ||
            filename.endsWith(".flac", true) ||
            filename.endsWith(".ogg", true) ||
            filename.endsWith(".wav", true) ||
            filename.endsWith(".m4a", true) ||
            filename.endsWith(".aac", true) ||
            filename.endsWith(".wma", true) ||
            filename.endsWith(".opus", true)

    fun isSupportedImageType(filename: String): Boolean {
        if (filename.endsWith(".avif", true) &&
            DeviceHelper.hasAvifSupport()
        ) { // AVIF - AV1 image format
            return true
        }

        return filename.endsWith(".jpg", true) ||
            filename.endsWith(".jpeg", true) ||
            filename.endsWith(".gif", true) ||
            filename.endsWith(".webp", true) ||
            filename.endsWith(".heic", true) ||
            // HEIF format
            filename.endsWith(".heif", true) ||
            filename.endsWith(".png", true) ||
            // TIFF - Immich re-encodes these to JPEG for the preview/fullsize image types
            filename.endsWith(".tif", true) ||
            filename.endsWith(".tiff", true)
    }

    fun shouldFilter(
        uri: Uri,
        folder: String,
    ): Boolean {
        if (folder.isBlank()) {
            return false
        }

        var newFolder = if (folder.first() != '/') "/$folder" else folder
        newFolder = if (newFolder.last() != '/') "$newFolder/" else newFolder

        Timber.i("Looking for $newFolder in ${uri.path}")
        return !uri.path.toStringOrEmpty().contains(newFolder, true)
    }

    fun formatFolderAndFilenameFromUri(
        uri: Uri,
        includeFilename: Boolean = false,
        pathDepth: Int = 1,
    ): String {
        val segments = uri.pathSegments.toMutableList()
        segments.removeAt(segments.lastIndex) // Remove filename at the end of the list
        val segmentCount = segments.size
        val filename = uri.filenameWithoutExtension
        var path = ""

        if (segmentCount > 0) {
            val effectiveDepth = pathDepth.coerceIn(1, minOf(5, segmentCount))
            val relevantSegments = segments.takeLast(effectiveDepth)
            path = relevantSegments.joinToString(" / ")
        }

        return if (includeFilename && path.isNotBlank()) {
            "$path / $filename"
        } else if (includeFilename && path.isBlank()) {
            filename
        } else {
            path
        }
    }

    fun formatFolderAndFilenameFromPath(
        path: String,
        includeFilename: Boolean = false,
        pathDepth: Int = 1,
    ): String {
        val filename = extractFilenameFromPath(path)

        val segments = path.split("/").toMutableList()
        segments.removeAt(segments.lastIndex) // Remove filename at the end of the list
        val segmentCount = segments.size
        var path = ""

        if (segmentCount > 0) {
            val effectiveDepth = pathDepth.coerceIn(1, minOf(5, segmentCount))
            val relevantSegments = segments.takeLast(effectiveDepth)
            path = relevantSegments.joinToString(" / ")
        }

        return if (includeFilename && path.isNotBlank()) {
            "$path / $filename"
        } else if (includeFilename && path.isBlank()) {
            filename
        } else {
            path
        }
    }

    fun extractFilenameFromPath(path: String): String {
        val segments = path.split("/").toMutableList()
        val filename = segments[segments.lastIndex].toStringOrEmpty()
        val index = filename.lastIndexOf(".")
        return if (index > 0) {
            filename.take(index)
        } else {
            filename
        }
    }

    fun fixLegacyFolder(folder: String): String {
        if (folder.isEmpty()) {
            return ""
        }

        var result = folder

        if (result.first() != '/') {
            result = "/$result"
            Timber.i("Fixing folder - adding leading slash")
        }

        if (result.last() == '/') {
            result = result.dropLast(1)
            Timber.i("Fixing folder - removing trailing slash")
        }

        return result
    }
}
