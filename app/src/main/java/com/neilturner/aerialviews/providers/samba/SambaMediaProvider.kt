package com.neilturner.aerialviews.providers.samba

import android.content.Context
import androidx.core.net.toUri
import com.hierynomus.msfscc.FileAttributes
import com.hierynomus.protocol.commons.EnumWithValue
import com.hierynomus.smbj.SMBClient
import com.hierynomus.smbj.SmbConfig
import com.hierynomus.smbj.connection.Connection
import com.hierynomus.smbj.session.Session
import com.hierynomus.smbj.share.DiskShare
import com.neilturner.aerialviews.R
import com.neilturner.aerialviews.data.network.NetworkHelper
import com.neilturner.aerialviews.data.network.SambaHelper
import com.neilturner.aerialviews.data.storage.FileHelper
import com.neilturner.aerialviews.models.enums.AerialMediaSource
import com.neilturner.aerialviews.models.enums.ProviderSourceType
import com.neilturner.aerialviews.models.music.MusicTrack
import com.neilturner.aerialviews.models.prefs.SambaProviderPreferences
import com.neilturner.aerialviews.models.videos.AerialMedia
import com.neilturner.aerialviews.providers.MediaProvider
import com.neilturner.aerialviews.providers.ProviderFetchResult
import com.neilturner.aerialviews.utils.aerialMediaTypeFor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.net.URLEncoder
import kotlin.time.Duration.Companion.milliseconds

class SambaMediaProvider(
    context: Context,
    private val prefs: SambaProviderPreferences,
) : MediaProvider(context) {
    override val type = ProviderSourceType.LOCAL

    override val enabled: Boolean
        get() = prefs.enabled

    override fun settingsHash(): String = prefs.settingsHash()

    override suspend fun prepare() {
        if (prefs.wakeOnLanEnabled && prefs.hostName.isNotEmpty()) {
            val maxWaitSeconds = (prefs.wakeOnLanTimeout.toLongOrNull() ?: 120L).coerceAtLeast(0L)
            val pollIntervalSeconds = 5L
            var waitedSeconds = 0L

            var reachable = NetworkHelper.isHostReachable(prefs.hostName, 445)
            if (!reachable) {
                NetworkHelper.sendWakeOnLan(prefs.wakeOnLanMacAddress)
                Timber.i(
                    "Samba WOL: Server not reachable, sent WOL packet. Checking every $pollIntervalSeconds s for up to $maxWaitSeconds s",
                )

                while (waitedSeconds < maxWaitSeconds) {
                    val sleepSeconds = minOf(pollIntervalSeconds, maxWaitSeconds - waitedSeconds)
                    delay((sleepSeconds * 1000).milliseconds)
                    waitedSeconds += sleepSeconds

                    reachable = NetworkHelper.isHostReachable(prefs.hostName, 445)
                    if (reachable) {
                        Timber.i("Samba WOL: Host ${prefs.hostName} is reachable after $waitedSeconds s")
                        break
                    }
                }

                if (!reachable) {
                    Timber.w("Samba WOL: Host ${prefs.hostName} still unreachable after $maxWaitSeconds s, giving up")
                }
            } else {
                Timber.i("Samba WOL: Host ${prefs.hostName} is already reachable, skipping WOL")
            }
        }
    }

    override suspend fun fetch(): ProviderFetchResult {
        val result = fetchSambaMedia()
        return ProviderFetchResult.Success(media = result.first, summary = result.second)
    }

    override suspend fun fetchMusic(): List<MusicTrack> {
        if (!prefs.musicEnabled || prefs.hostName.isEmpty() || prefs.shareName.isEmpty()) {
            return emptyList()
        }

        return withContext(Dispatchers.IO) {
            val shareNameAndPath =
                try {
                    SambaHelper.parseShareAndPathName(prefs.shareName.toUri())
                } catch (ex: Exception) {
                    Timber.e(ex, "SambaMediaProvider: failed to parse share name for music")
                    return@withContext emptyList<MusicTrack>()
                }

            val (shareName, path) = shareNameAndPath
            val allFiles = findAllSambaFiles(shareName, path)

            allFiles
                .filter { FileHelper.isSupportedAudioType(it.first) }
                .sortedByDescending { it.second }
                .map { fileInfo ->
                    val filename = fileInfo.first
                    val usernamePassword = buildCredentials()
                    val domain = URLEncoder.encode(prefs.domainName, "utf-8")
                    val dialectsEncoded = URLEncoder.encode(prefs.smbDialects.joinToString(","), "utf-8")
                    val uri =
                        "smb://$usernamePassword${prefs.hostName}/$shareName/$filename?domain=$domain&enc=${prefs.enableEncryption}&dialects=$dialectsEncoded"
                            .toUri()

                    MusicTrack(
                        uri = uri,
                        source = AerialMediaSource.SAMBA,
                    )
                }
        }
    }

    /**
     * Returns ALL files from the SMB share (not filtered by type).
     * Used by fetchMusic() to get all files for audio filtering.
     */
    private suspend fun findAllSambaFiles(
        shareName: String,
        path: String,
    ): List<Pair<String, Long>> =
        withContext(Dispatchers.IO) {
            val config: SmbConfig
            try {
                config = SambaHelper.buildSmbConfig(prefs)
            } catch (ex: Exception) {
                Timber.e(ex, "SambaMediaProvider.findAllSambaFiles: failed to create SMB config")
                return@withContext emptyList()
            }

            val smbClient = SMBClient(config)
            val connection: Connection
            val session: Session?
            try {
                val (conn, sess) =
                    SambaHelper.connectAndAuthenticate(
                        smbClient = smbClient,
                        hostName = prefs.hostName,
                        userName = prefs.userName,
                        password = prefs.password,
                        domainName = prefs.domainName,
                    )
                connection = conn
                session = sess
            } catch (ex: Exception) {
                Timber.e(ex, "SambaMediaProvider.findAllSambaFiles: failed to connect or authenticate")
                return@withContext emptyList()
            }

            val share: DiskShare
            try {
                share = session.connectShare(shareName) as DiskShare
            } catch (ex: Exception) {
                Timber.e(ex, "SambaMediaProvider.findAllSambaFiles: unable to connect to share")
                connection.close()
                smbClient.close()
                return@withContext emptyList()
            }

            val files = listFilesAndFoldersRecursively(share, path)
            connection.close()
            smbClient.close()

            return@withContext files
        }

    override suspend fun fetchMetadata(media: List<AerialMedia>): List<AerialMedia> = media

    private suspend fun fetchSambaMedia(): Pair<List<AerialMedia>, String> {
        val media = mutableListOf<AerialMedia>()

        // TODO
        // Break into a) validate b) get list of files c) create/sort media objects

        // Check hostname
        // Validate IP address or hostname?
        if (prefs.hostName.isEmpty()) {
            return Pair(media, "Hostname not specified")
        }

        // Check domain name - can be empty?
        // prefs.domainName.isEmpty()

        // Check share name
        if (prefs.shareName.isEmpty()) {
            return Pair(media, "Share name not specified")
        }

        //  Check share name
        val shareName: String
        val path: String
        try {
            // /Videos/Aerial/Community -> Videos + /Aerial/Community
            val shareNameAndPath = SambaHelper.parseShareAndPathName(prefs.shareName.toUri())
            shareName = shareNameAndPath.first
            path = shareNameAndPath.second
        } catch (ex: Exception) {
            Timber.e(ex)
            return Pair(media, "Failed to parse share name")
        }

        val sambaMedia =
            try {
                findSambaFiles(
                    shareName,
                    path,
                )
            } catch (ex: Exception) {
                Timber.e(ex)
                return Pair(emptyList(), ex.message.toString())
            }

        // Create samba URL, add to media list, adding media type
        val sortedFiles = sambaMedia.first.sortedByDescending { it.second }

        sortedFiles.forEach { fileInfo ->
            val filename = fileInfo.first
            var usernamePassword = ""
            if (prefs.userName.isNotEmpty()) {
                usernamePassword = URLEncoder.encode(prefs.userName, "utf-8")

                if (prefs.password.isNotEmpty()) {
                    usernamePassword += ":" + URLEncoder.encode(prefs.password, "utf-8")
                }

                usernamePassword += "@"
            }
            // smb://username@host/sharename/path?domain=WORKGROUP&enc=false&dialects=SMB_3_1_1,SMB_3_0_2
            val domain = URLEncoder.encode(prefs.domainName, "utf-8")
            val dialects = prefs.smbDialects.joinToString(",")
            val dialectsEncoded = URLEncoder.encode(dialects, "utf-8")
            val uri =
                "smb://$usernamePassword${prefs.hostName}/$shareName/$filename?domain=$domain&enc=${prefs.enableEncryption}&dialects=$dialectsEncoded"
                    .toUri()
            val type =
                aerialMediaTypeFor(filename)
                    ?: run {
                        // Never add untyped media - AerialMedia defaults to VIDEO, so an audio or
                        // otherwise unrecognised file would be queued as a black-screen video.
                        Timber.w("SambaMediaProvider: skipping unsupported file: $filename")
                        return@forEach
                    }

            val item = AerialMedia(uri, type = type)
            item.source = AerialMediaSource.SAMBA
            media.add(item)
        }

        Timber.i("Videos found: ${media.size}")
        return Pair(media, sambaMedia.second)
    }

    private suspend fun findSambaFiles(
        shareName: String,
        path: String,
    ): Pair<List<Pair<String, Long>>, String> =
        withContext(Dispatchers.IO) {
            val res = context.resources
            val selected = mutableListOf<Pair<String, Long>>()
            val excluded: Int

            // SMB Config
            val config: SmbConfig
            try {
                config = SambaHelper.buildSmbConfig(prefs)
            } catch (ex: Exception) {
                Timber.e(ex)
                return@withContext Pair(selected, "Failed to create SMB config")
            }

            // SMB Client
            val smbClient = SMBClient(config)
            val connection: Connection
            try {
                connection = smbClient.connect(prefs.hostName)
            } catch (ex: Exception) {
                Timber.e(ex)
                return@withContext Pair(selected, "Failed to connect, hostname error")
            }

            // SMB Auth + session
            val activeConnection: Connection
            val session: Session?
            try {
                val (conn, sess) =
                    SambaHelper.authenticate(
                        smbClient = smbClient,
                        connection = connection,
                        hostName = prefs.hostName,
                        userName = prefs.userName,
                        password = prefs.password,
                        domainName = prefs.domainName,
                    )
                activeConnection = conn
                session = sess
            } catch (ex: Exception) {
                Timber.e(ex)
                return@withContext Pair(
                    selected,
                    "Authentication failed. Please check the username and password, or server settings if using anonymous login",
                )
            }

            val share: DiskShare
            try {
                share = session.connectShare(shareName) as DiskShare
            } catch (ex: Exception) {
                Timber.e(ex)
                activeConnection.close()
                smbClient.close()
                return@withContext Pair(
                    selected,
                    "Unable to connect to share: $shareName. Please check the spelling of the share name or the server permissions",
                )
            }
            val files = listFilesAndFoldersRecursively(share, path)
            activeConnection.close()
            smbClient.close()

            val selection =
                selectSambaFiles(
                    files = files,
                    includeVideos = prefs.includeVideos,
                    includePhotos = prefs.includePhotos,
                    musicEnabled = prefs.musicEnabled,
                    excludedTerms = FileHelper.parseExcludedFilenameTerms(prefs.excludeFilenameTerms),
                )
            selected.addAll(selection.selected)
            val videos = selection.videos
            val images = selection.images
            val music = selection.music
            excluded = selection.unsupported

            var message =
                String.format(
                    res.getString(R.string.samba_media_test_summary1),
                    files.size.toString(),
                ) + "\n"
            message += String.format(
                res.getString(R.string.samba_media_test_summary2),
                excluded.toString(),
            ) + "\n"
            if (prefs.includeVideos) {
                message += String.format(
                    res.getString(R.string.samba_media_test_summary3),
                    videos.toString(),
                ) + "\n"
            }
            if (prefs.includePhotos) {
                message += String.format(
                    res.getString(R.string.samba_media_test_summary4),
                    images.toString(),
                ) + "\n"
            }
            if (prefs.musicEnabled) {
                message += String.format(
                    res.getString(R.string.samba_media_test_summary5),
                    music.toString(),
                ) + "\n"
            }
            if (selection.excludedByFilenameTerms.isNotEmpty()) {
                message += String.format(
                    res.getString(R.string.samba_media_test_summary7),
                    selection.excludedByFilename.toString(),
                ) + "\n"
            }
            message +=
                String.format(
                    res.getString(R.string.samba_media_test_summary6),
                    selected.size.toString(),
                )
            return@withContext Pair(selected, message)
        }

    private fun buildCredentials(): String {
        if (prefs.userName.isEmpty()) {
            return ""
        }

        var creds = URLEncoder.encode(prefs.userName, "utf-8")
        if (prefs.password.isNotEmpty()) {
            creds += ":" + URLEncoder.encode(prefs.password, "utf-8")
        }
        return "$creds@"
    }

    private fun listFilesAndFoldersRecursively(
        share: DiskShare,
        path: String,
    ): List<Pair<String, Long>> {
        val files = mutableListOf<Pair<String, Long>>()
        share.list(path).forEach { item ->
            val isFolder =
                EnumWithValue.EnumUtils.isSet(
                    item.fileAttributes,
                    FileAttributes.FILE_ATTRIBUTE_DIRECTORY,
                )

            if (FileHelper.isDotOrHiddenFile(item.fileName)) {
                return@forEach
            }

            if (isFolder && prefs.searchSubfolders) {
                files.addAll(listFilesAndFoldersRecursively(share, "$path/${item.fileName}"))
            } else if (!isFolder) {
                val creationTime = item.creationTime.toEpochMillis()
                files.add(Pair("$path/${item.fileName}", creationTime))
            }
        }
        return files
    }
}

/** Counts produced by [selectSambaFiles] for the connection-test summary. */
internal data class SambaSelection(
    /** Files queued as slideshow media, in listing order. Never contains audio. */
    val selected: List<Pair<String, Long>>,
    val videos: Int,
    val images: Int,
    val music: Int,
    val unsupported: Int,
    /** Videos/photos that would have been selected but matched a filename exclusion term. */
    val excludedByFilename: Int = 0,
    /** The terms in effect, echoed so the summary line is only shown when exclusion is active. */
    val excludedByFilenameTerms: List<String> = emptyList(),
)

/**
 * Classifies a share listing into slideshow media and the counts shown in the connection test.
 *
 * Audio is deliberately never added to [SambaSelection.selected]. Tracks are fetched separately by
 * [SambaMediaProvider.fetchMusic] and played as background music. Adding them here previously left
 * each one with the default `AerialMediaType.VIDEO`, so every track was also queued as a
 * black-screen video - the exact bug this function exists to prevent. Kept free of I/O so the
 * selection can be unit tested.
 *
 * [SambaSelection.unsupported] subtracts [SambaSelection.music] because tracks are reported on their
 * own row; otherwise every audio file would be counted as unsupported too. When `musicEnabled` is
 * false, `music` is 0 and tracks correctly fall through to unsupported.
 *
 * [excludedTerms] (from `FileHelper.parseExcludedFilenameTerms`) drops videos/photos whose filename
 * matches a term. It deliberately does not affect the music count: music is fetched separately by
 * `fetchMusic()` and is out of scope for filename exclusion, so the summary must not under-report it.
 * Exclusion is applied once, to the files whose type is enabled, so only those count towards
 * [SambaSelection.excludedByFilename]; the rest stay in unsupported.
 */
internal fun selectSambaFiles(
    files: List<Pair<String, Long>>,
    includeVideos: Boolean,
    includePhotos: Boolean,
    musicEnabled: Boolean,
    excludedTerms: List<String> = emptyList(),
): SambaSelection {
    val candidates = mutableListOf<Pair<String, Long>>()

    if (includeVideos) {
        candidates.addAll(files.filter { FileHelper.isSupportedVideoType(it.first) })
    }

    if (includePhotos) {
        candidates.addAll(files.filter { FileHelper.isSupportedImageType(it.first) })
    }

    val (selected, excluded) = candidates.partition { !FileHelper.isExcludedFilename(it.first, excludedTerms) }
    val videos = selected.count { FileHelper.isSupportedVideoType(it.first) }
    val images = selected.size - videos

    val music =
        if (musicEnabled) {
            files.count { FileHelper.isSupportedAudioType(it.first) }
        } else {
            0
        }

    return SambaSelection(
        selected = selected,
        videos = videos,
        images = images,
        music = music,
        unsupported = files.size - selected.size - music - excluded.size,
        excludedByFilename = excluded.size,
        excludedByFilenameTerms = excludedTerms,
    )
}
