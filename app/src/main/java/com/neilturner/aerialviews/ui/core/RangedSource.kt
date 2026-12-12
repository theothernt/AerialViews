package com.neilturner.aerialviews.ui.core

import android.content.Context
import android.net.Uri
import android.os.Build.VERSION.SDK_INT
import android.provider.MediaStore
import com.hierynomus.msdtyp.AccessMask
import com.hierynomus.mssmb2.SMB2CreateDisposition
import com.hierynomus.mssmb2.SMB2ShareAccess
import com.hierynomus.smbj.SMBClient
import com.hierynomus.smbj.session.Session
import com.hierynomus.smbj.share.DiskShare
import com.neilturner.aerialviews.data.network.SambaHelper
import com.neilturner.aerialviews.models.enums.AerialMediaSource
import com.neilturner.aerialviews.models.videos.AerialMedia
import okhttp3.Credentials
import okhttp3.Request
import timber.log.Timber
import java.io.Closeable
import java.io.FileInputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.util.EnumSet

/**
 * Random access to a media file, used to read metadata that is not at the start of the file.
 * One instance holds one connection open for as many [readAt] calls as the caller needs.
 */
internal interface RangedSource : Closeable {
    /**
     * Reads up to [length] bytes starting at [offset]. Returns fewer bytes at the end of the file,
     * and an empty array when [offset] is at or past the end.
     */
    fun readAt(
        offset: Long,
        length: Int,
    ): ByteArray
}

internal object RangedSources {
    fun open(
        context: Context,
        media: AerialMedia,
    ): RangedSource? =
        try {
            when (media.source) {
                AerialMediaSource.SAMBA -> openSamba(media.uri)

                AerialMediaSource.WEBDAV -> openWebDav(media.uri)

                // Metadata for these comes from their APIs, not from the file.
                AerialMediaSource.IMMICH, AerialMediaSource.NCMEMORIES -> null

                else -> openLocal(context, media.uri)
            }
        } catch (ex: Exception) {
            Timber.e(ex, "RangedSources: could not open ${media.source} for metadata: ${ex.message}")
            null
        }

    private fun openLocal(
        context: Context,
        uri: Uri,
    ): RangedSource? =
        when (uri.scheme) {
            null, "file" -> {
                val path = uri.path ?: return null
                RandomAccessFileSource(RandomAccessFile(path, "r"))
            }

            "content" -> {
                val finalUri = if (SDK_INT >= 29) MediaStore.setRequireOriginal(uri) else uri
                val descriptor = context.contentResolver.openFileDescriptor(finalUri, "r")
                descriptor?.let { DescriptorSource(it) }
            }

            else -> {
                null
            }
        }

    private fun openWebDav(uri: Uri): RangedSource {
        val (userName, password) = SambaHelper.parseUserInfo(uri)
        return WebDavSource(
            url = ImagePlayerHelper.stripUserinfoFromUri(uri).toString(),
            userName = userName,
            password = password,
            validateSsl = ImagePlayerHelper.getWebDavValidateSslFromUri(uri),
        )
    }

    private fun openSamba(uri: Uri): RangedSource {
        val params = ImagePlayerHelper.parseSambaParams(uri)
        val client = SMBClient(params.config)
        try {
            val (session, share) =
                ImagePlayerHelper.connectSamba(
                    smbClient = client,
                    hostName = params.hostName,
                    shareName = params.shareName,
                    userName = params.userName,
                    password = params.password,
                    domainName = params.domainName,
                )
            val file =
                share.openFile(
                    params.path,
                    EnumSet.of(AccessMask.GENERIC_READ),
                    null,
                    EnumSet.of(SMB2ShareAccess.FILE_SHARE_READ),
                    SMB2CreateDisposition.FILE_OPEN,
                    null,
                )
            return SambaSource(client, session, share, file)
        } catch (ex: Exception) {
            client.closeQuietly()
            throw ex
        }
    }
}

private class RandomAccessFileSource(
    private val file: RandomAccessFile,
) : RangedSource {
    override fun readAt(
        offset: Long,
        length: Int,
    ): ByteArray {
        if (length <= 0) return ByteArray(0)
        file.seek(offset)
        val buffer = ByteArray(length)
        var total = 0
        while (total < length) {
            val read = file.read(buffer, total, length - total)
            if (read <= 0) break
            total += read
        }
        return buffer.trimmedTo(total)
    }

    override fun close() = file.closeQuietly()
}

private class DescriptorSource(
    private val descriptor: android.os.ParcelFileDescriptor,
) : RangedSource {
    private val channel = FileInputStream(descriptor.fileDescriptor).channel

    override fun readAt(
        offset: Long,
        length: Int,
    ): ByteArray {
        if (length <= 0) return ByteArray(0)
        val buffer = ByteBuffer.allocate(length)
        var position = offset
        while (buffer.hasRemaining()) {
            val read = channel.read(buffer, position)
            if (read < 0) break
            position += read
        }
        buffer.flip()
        return ByteArray(buffer.remaining()).also { buffer.get(it) }
    }

    override fun close() {
        channel.closeQuietly()
        descriptor.closeQuietly()
    }
}

private class WebDavSource(
    private val url: String,
    private val userName: String,
    private val password: String,
    private val validateSsl: Boolean,
) : RangedSource {
    private val client = ImagePlayerHelper.buildOkHttpClient(validateSsl = validateSsl, source = AerialMediaSource.WEBDAV)

    override fun readAt(
        offset: Long,
        length: Int,
    ): ByteArray {
        if (length <= 0) return ByteArray(0)
        val request =
            Request
                .Builder()
                .url(url)
                .header("Range", "bytes=$offset-${offset + length - 1}")
                .apply {
                    if (userName.isNotEmpty()) {
                        header("Authorization", Credentials.basic(userName, password))
                    }
                }.build()

        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw IOException("Could not read $url at $offset: ${response.code} ${response.message}")
            }
            // A server that ignores Range answers 200 with the whole file, which cannot be sliced
            // into a ranged read, so treat it as unsupported rather than returning wrong bytes.
            if (offset > 0 && response.code != 206) {
                throw IOException("$url does not support ranged reads")
            }
            val stream = response.body.byteStream()
            val buffer = ByteArray(length)
            var total = 0
            while (total < length) {
                val read = stream.read(buffer, total, length - total)
                if (read <= 0) break
                total += read
            }
            return buffer.trimmedTo(total)
        }
    }

    override fun close() = Unit
}

private class SambaSource(
    private val client: SMBClient,
    private val session: Session,
    private val share: DiskShare,
    private val file: com.hierynomus.smbj.share.File,
) : RangedSource {
    override fun readAt(
        offset: Long,
        length: Int,
    ): ByteArray {
        if (length <= 0) return ByteArray(0)
        val buffer = ByteArray(length)
        var total = 0
        while (total < length) {
            val read = file.read(buffer, offset + total, total, length - total)
            if (read <= 0) break
            total += read
        }
        return buffer.trimmedTo(total)
    }

    override fun close() {
        file.closeQuietly()
        share.closeQuietly()
        session.closeQuietly()
        client.closeQuietly()
    }
}

private fun ByteArray.trimmedTo(size: Int): ByteArray = if (size == this.size) this else copyOf(size)

private fun AutoCloseable.closeQuietly() {
    try {
        close()
    } catch (ex: Exception) {
        Timber.w(ex, "RangedSources: ignoring error while closing: ${ex.message}")
    }
}
