package com.neilturner.aerialviews.providers

import android.content.Context
import androidx.core.net.toUri
import com.neilturner.aerialviews.R
import com.neilturner.aerialviews.data.storage.FileHelper
import com.neilturner.aerialviews.data.storage.StorageHelper
import com.neilturner.aerialviews.models.enums.AerialMediaSource
import com.neilturner.aerialviews.models.enums.ProviderSourceType
import com.neilturner.aerialviews.models.enums.SearchType
import com.neilturner.aerialviews.models.music.MusicTrack
import com.neilturner.aerialviews.models.prefs.LocalProviderPreferences
import com.neilturner.aerialviews.models.videos.AerialMedia
import com.neilturner.aerialviews.utils.aerialMediaTypeFor
import com.neilturner.aerialviews.utils.filename
import com.neilturner.aerialviews.utils.sortedByLastModifiedDescending
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.io.File

class LocalMediaProvider(
    context: Context,
    private val prefs: LocalProviderPreferences,
) : MediaProvider(context) {
    override val type = ProviderSourceType.LOCAL

    override val enabled: Boolean
        get() = prefs.enabled

    override fun settingsHash(): String = prefs.settingsHash()

    override suspend fun fetch(): ProviderFetchResult {
        val result =
            if (prefs.searchType == SearchType.MEDIA_STORE) {
                mediaStoreFetch()
            } else {
                folderAccessFetch()
            }
        return ProviderFetchResult.Success(media = result.first, summary = result.second)
    }

    override suspend fun fetchMusic(): List<MusicTrack> {
        if (!prefs.musicEnabled) {
            return emptyList()
        }

        return if (prefs.searchType == SearchType.FOLDER_ACCESS) {
            folderAccessMusic()
        } else {
            mediaStoreMusic()
        }
    }

    override suspend fun fetchMetadata(media: List<AerialMedia>): List<AerialMedia> = media

    private suspend fun folderAccessFetch(): Pair<List<AerialMedia>, String> {
        val res = context.resources
        val candidates = mutableListOf<String>()
        val media = mutableListOf<AerialMedia>()

        if (prefs.legacyVolume.isEmpty()) {
            return Pair(media, res.getString(R.string.local_videos_legacy_no_volume))
        }

        if (prefs.legacyFolder.isEmpty()) {
            return Pair(media, res.getString(R.string.local_videos_legacy_no_folder))
        }

        val files = folderAccessVideosAndImages()

        if (files.isEmpty()) {
            return Pair(media, res.getString(R.string.local_videos_legacy_no_files_found))
        }

        val excludedTerms = FileHelper.parseExcludedFilenameTerms(prefs.excludeFilenameTerms)

        // Only pick videos
        if (prefs.includeVideos) {
            candidates.addAll(files.filter { file -> FileHelper.isSupportedVideoType(file) })
        }

        // Only pick images
        if (prefs.includePhotos) {
            candidates.addAll(files.filter { file -> FileHelper.isSupportedImageType(file) })
        }

        val (selected, excluded) = candidates.partition { file -> !FileHelper.isExcludedFilename(file, excludedTerms) }
        val videos = selected.count { file -> FileHelper.isSupportedVideoType(file) }
        val images = selected.size - videos
        val unsupported = files.size - selected.size - excluded.size

        // Create media list, adding media type
        for (file in selected) {
            val type = aerialMediaTypeFor(file) ?: continue
            val item = AerialMedia(file.toUri(), type = type)
            item.source = AerialMediaSource.LOCAL
            media.add(item)
        }

        var message = String.format(res.getString(R.string.local_media_test_summary1), files.size.toString()) + "\n"
        message += String.format(res.getString(R.string.local_media_test_summary2), unsupported.toString()) + "\n"
        if (prefs.includeVideos) {
            message += String.format(res.getString(R.string.local_media_test_summary3), videos.toString()) + "\n"
        }
        if (prefs.includePhotos) {
            message += String.format(res.getString(R.string.local_media_test_summary4), images.toString()) + "\n"
        }
        if (excludedTerms.isNotEmpty()) {
            message += String.format(res.getString(R.string.local_media_test_summary7), excluded.size.toString()) + "\n"
        }
        message += String.format(res.getString(R.string.local_media_test_summary6), media.size.toString())
        return Pair(media, message)
    }

    private suspend fun folderAccessVideosAndImages(): List<String> =
        withContext(Dispatchers.IO) {
            val folders = mutableListOf<String>()
            val found = mutableListOf<File>()

            if (prefs.legacyVolume.contains("/all", false)) {
                val vols = StorageHelper.getStoragePaths(context)
                val values = vols.map { it.key }.toTypedArray()
                for (entry in values) {
                    folders.add("$entry${prefs.legacyFolder}")
                }
            } else {
                folders.add("${prefs.legacyVolume}${prefs.legacyFolder}")
            }

            for (folder in folders) {
                val directory = File(folder)
                if (!directory.exists() || !directory.isDirectory) {
                    continue
                }

                if (prefs.legacySearchSubfolders) {
                    found.addAll(listFilesAndFoldersRecursively(directory))
                } else {
                    val files = directory.listFiles()
                    if (!files.isNullOrEmpty()) {
                        found.addAll(
                            files.filter { file ->
                                val filename = file.name.split("/").last()
                                !FileHelper.isDotOrHiddenFile(filename)
                            },
                        )
                    }
                }
            }
            return@withContext found
                .sortedByLastModifiedDescending()
                .map { item -> item.absolutePath }
        }

    private fun listFilesAndFoldersRecursively(directory: File): List<File> {
        val files = mutableListOf<File>()
        directory.listFiles()?.forEach { file ->
            if (FileHelper.isDotOrHiddenFile(file.name)) {
                return@forEach
            }

            if (file.isDirectory) {
                files.addAll(listFilesAndFoldersRecursively(file))
            } else {
                files.add(file)
            }
        }
        return files
    }

    private suspend fun mediaStoreFetch(): Pair<List<AerialMedia>, String> {
        val res = context.resources!!
        val candidates = mutableListOf<String>()
        val media = mutableListOf<AerialMedia>()

        if (prefs.filterFolder.isEmpty() &&
            prefs.filterEnabled
        ) {
            return Pair(media, res.getString(R.string.local_videos_media_store_no_folder))
        }

        val files = mediaStoreVideosAndImages()

        val excludedTerms = FileHelper.parseExcludedFilenameTerms(prefs.excludeFilenameTerms)

        // Add video
        if (prefs.includeVideos) {
            candidates.addAll(files.filter { file -> FileHelper.isSupportedVideoType(file) })
        }

        // Add images
        if (prefs.includePhotos) {
            candidates.addAll(files.filter { file -> FileHelper.isSupportedImageType(file) })
        }

        val (selected, excluded) = candidates.partition { file -> !FileHelper.isExcludedFilename(file, excludedTerms) }
        val videos = selected.count { file -> FileHelper.isSupportedVideoType(file) }
        val images = selected.size - videos
        val unsupported = files.size - selected.size - excluded.size

        // Apply folder filter
        for (file in selected) {
            val uri = file.toUri()
            if (prefs.filterEnabled && FileHelper.shouldFilter(uri, prefs.filterFolder)) {
                continue
            }
            val type = aerialMediaTypeFor(uri.filename) ?: continue
            val item = AerialMedia(uri, type = type)
            item.source = AerialMediaSource.LOCAL
            media.add(item)
        }
        val filtered = selected.size - media.size

        var message = String.format(res.getString(R.string.local_media_test_summary1), files.size.toString()) + "\n"
        message += String.format(res.getString(R.string.local_media_test_summary2), unsupported.toString()) + "\n"
        if (prefs.includeVideos) {
            message += String.format(res.getString(R.string.local_media_test_summary3), videos.toString()) + "\n"
        }
        if (prefs.includePhotos) {
            message += String.format(res.getString(R.string.local_media_test_summary4), images.toString()) + "\n"
        }
        message += String.format(res.getString(R.string.local_media_test_summary5), filtered.toString()) + "\n"
        if (excludedTerms.isNotEmpty()) {
            message += String.format(res.getString(R.string.local_media_test_summary7), excluded.size.toString()) + "\n"
        }
        message += String.format(res.getString(R.string.local_media_test_summary6), media.size.toString())
        return Pair(media, message)
    }

    private suspend fun mediaStoreVideosAndImages(): List<String> =
        withContext(Dispatchers.IO) {
            val files =
                FileHelper.findLocalVideos(context) +
                    FileHelper.findLocalImages(context)

            return@withContext files
                .filter { item -> !FileHelper.isDotOrHiddenFile(item) }
                .map { File(it) }
                .sortedByLastModifiedDescending()
                .map { it.absolutePath }
        }

    private suspend fun mediaStoreMusic(): List<MusicTrack> =
        withContext(Dispatchers.IO) {
            val tracks = mutableListOf<MusicTrack>()

            val projection =
                arrayOf(
                    android.provider.MediaStore.Audio.Media.DATA,
                )

            try {
                context.contentResolver
                    .query(android.provider.MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, projection, null, null, null)
                    ?.use { cursor ->
                        val dataIndex = cursor.getColumnIndexOrThrow(android.provider.MediaStore.Audio.Media.DATA)

                        while (cursor.moveToNext()) {
                            val filePath = cursor.getString(dataIndex)
                            if (!FileHelper.isSupportedAudioType(filePath)) {
                                continue
                            }

                            val uri = filePath.toUri()
                            if (prefs.filterEnabled && FileHelper.shouldFilter(uri, prefs.filterFolder)) {
                                continue
                            }

                            tracks.add(
                                MusicTrack(
                                    uri = uri,
                                    source = AerialMediaSource.LOCAL,
                                ),
                            )
                        }
                    }
            } catch (ex: Exception) {
                Timber.e(ex, "Exception querying MediaStore for audio files: ${ex.message}")
            }

            return@withContext tracks
        }

    private suspend fun folderAccessMusic(): List<MusicTrack> =
        withContext(Dispatchers.IO) {
            val folders = mutableListOf<String>()
            val found = mutableListOf<File>()

            if (prefs.legacyVolume.isEmpty() || prefs.legacyFolder.isEmpty()) {
                return@withContext emptyList()
            }

            if (prefs.legacyVolume.contains("/all", false)) {
                val vols = StorageHelper.getStoragePaths(context)
                vols.keys.forEach { entry ->
                    folders.add("$entry${prefs.legacyFolder}")
                }
            } else {
                folders.add("${prefs.legacyVolume}${prefs.legacyFolder}")
            }

            for (folder in folders) {
                val directory = File(folder)
                if (!directory.exists() || !directory.isDirectory) {
                    continue
                }

                if (prefs.legacySearchSubfolders) {
                    found.addAll(listAudioFilesRecursively(directory))
                } else {
                    directory.listFiles()?.forEach { file ->
                        if (!file.isDirectory && !FileHelper.isDotOrHiddenFile(file.name)) {
                            found.add(file)
                        }
                    }
                }
            }

            return@withContext found
                .filter { FileHelper.isSupportedAudioType(it.name) }
                .sortedByLastModifiedDescending()
                .map { file ->
                    MusicTrack(
                        uri = file.toUri(),
                        source = AerialMediaSource.LOCAL,
                    )
                }
        }

    private fun listAudioFilesRecursively(directory: File): List<File> {
        val files = mutableListOf<File>()
        directory.listFiles()?.forEach { file ->
            if (FileHelper.isDotOrHiddenFile(file.name)) {
                return@forEach
            }

            if (file.isDirectory) {
                files.addAll(listAudioFilesRecursively(file))
            } else {
                files.add(file)
            }
        }
        return files
    }
}
