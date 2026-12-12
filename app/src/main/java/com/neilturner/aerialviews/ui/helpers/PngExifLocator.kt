package com.neilturner.aerialviews.ui.helpers

import com.neilturner.aerialviews.ui.core.RangedSource
import timber.log.Timber

/**
 * Finds the `eXIf` chunk of a PNG with ranged reads. Chunks are walked by their declared length,
 * so the Exif chunk is reached without buffering the image data that follows it.
 *
 * Returns the raw TIFF payload, or null when the file has no Exif chunk before its image data.
 */
internal object PngExifLocator {
    private const val SIGNATURE_BYTES = 8
    private const val CHUNK_HEADER_BYTES = 8 // length + type
    private const val CHUNK_TYPE_OFFSET = 4
    private const val CRC_BYTES = 4
    private const val MAX_CHUNKS = 64
    private const val MAX_EXIF_CHUNK_BYTES = 32 * 1024 * 1024

    private const val CHUNK_EXIF = "eXIf"
    private const val CHUNK_IMAGE_DATA = "IDAT"
    private const val CHUNK_END = "IEND"

    fun findExifPayload(source: RangedSource): ByteArray? =
        try {
            findExifChunk(source)
        } catch (t: Throwable) {
            Timber.e(t, "PngExifLocator: could not locate Exif chunk: ${t.message}")
            null
        }

    private fun findExifChunk(source: RangedSource): ByteArray? {
        var offset = SIGNATURE_BYTES.toLong()
        repeat(MAX_CHUNKS) {
            val header = source.readAt(offset, CHUNK_HEADER_BYTES)
            if (header.size < CHUNK_HEADER_BYTES) return null

            val length = readUInt32(header, 0)
            val type = String(header, CHUNK_TYPE_OFFSET, 4, Charsets.US_ASCII)
            val dataOffset = offset + CHUNK_HEADER_BYTES

            if (type == CHUNK_EXIF) {
                if (length <= 0 || length > MAX_EXIF_CHUNK_BYTES) {
                    Timber.w("PngExifLocator: ignoring Exif chunk of $length bytes")
                    return null
                }
                val payload = source.readAt(dataOffset, length.toInt())
                if (payload.size < length) {
                    Timber.w("PngExifLocator: Exif chunk is truncated (${payload.size} of $length bytes)")
                    return null
                }
                return payload
            }

            // The Exif chunk has to come before the image data, which is where a walk stops paying off.
            if (type == CHUNK_IMAGE_DATA || type == CHUNK_END) return null
            offset = dataOffset + length + CRC_BYTES
        }
        Timber.w("PngExifLocator: no Exif chunk in the first $MAX_CHUNKS chunks")
        return null
    }

    private fun readUInt32(
        bytes: ByteArray,
        index: Int,
    ): Long =
        ((bytes[index].toLong() and 0xFF) shl 24) or
            ((bytes[index + 1].toLong() and 0xFF) shl 16) or
            ((bytes[index + 2].toLong() and 0xFF) shl 8) or
            (bytes[index + 3].toLong() and 0xFF)
}
