package com.neilturner.aerialviews.ui.helpers

import com.drew.imaging.FileType
import com.drew.imaging.FileTypeDetector
import com.drew.imaging.ImageMetadataReader
import com.drew.imaging.heif.HeifMetadataReader
import com.drew.imaging.jpeg.JpegMetadataReader
import com.drew.imaging.png.PngMetadataReader
import com.drew.imaging.webp.WebpMetadataReader
import com.drew.lang.ByteArrayReader
import com.drew.metadata.Directory
import com.drew.metadata.Metadata
import com.drew.metadata.exif.ExifDirectoryBase
import com.drew.metadata.exif.ExifIFD0Directory
import com.drew.metadata.exif.ExifReader
import com.drew.metadata.exif.ExifSubIFDDirectory
import com.drew.metadata.exif.GpsDirectory
import io.ktor.utils.io.charsets.forName
import timber.log.Timber
import java.io.ByteArrayInputStream
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.util.Locale

data class ExifMetadata(
    val date: String? = null,
    val offset: String? = null,
    val latitude: Double? = null,
    val longitude: Double? = null,
    val description: String? = null,
)

internal enum class ImageFormat { HEIF, PNG, OTHER }

object BitmapHelper {
    internal const val HEADER_BUFFER_SIZE = 512 * 1024 // 512KB - enough for EXIF and image header

    /** Sniffs the container from the start of a file, to pick between the prefix and ranged reads. */
    internal fun detectImageFormat(
        bytes: ByteArray,
        length: Int = bytes.size,
    ): ImageFormat =
        when (detectFileType(bytes, length)) {
            FileType.Heif, FileType.Avif -> ImageFormat.HEIF
            FileType.Png -> ImageFormat.PNG
            else -> ImageFormat.OTHER
        }

    private fun detectFileType(
        bytes: ByteArray,
        length: Int,
    ): FileType? =
        try {
            FileTypeDetector.detectFileType(ByteArrayInputStream(bytes, 0, length))
        } catch (ex: Exception) {
            Timber.w(ex, "BitmapHelper: could not detect file type: ${ex.message}")
            null
        }

    /**
     * Reads metadata from an image file held in memory. [length] may be shorter than the array when
     * only a prefix of the file was buffered; formats whose metadata sits at the end of the file
     * (HEIC/AVIF) need the whole file and are normally handled by the ranged readers instead.
     */
    fun extractMetadata(
        bytes: ByteArray,
        length: Int = bytes.size,
    ): ExifMetadata {
        if (length <= 0) return ExifMetadata()
        return guarded("image") { readMetadata(bytes, length) }
    }

    /** Reads metadata from a raw TIFF/EXIF payload, such as an Exif item lifted out of a HEIF file. */
    fun extractMetadataFromTiffPayload(payload: ByteArray): ExifMetadata {
        if (payload.isEmpty()) return ExifMetadata()
        return guarded("exif payload") {
            Metadata().also { ExifReader().extract(ByteArrayReader(payload), it) }
        }
    }

    private fun readMetadata(
        bytes: ByteArray,
        length: Int,
    ): Metadata {
        // A fresh stream per reader: detection and every reader below mark and reset.
        val stream = { ByteArrayInputStream(bytes, 0, length) }
        return when (detectFileType(bytes, length)) {
            FileType.Jpeg -> JpegMetadataReader.readMetadata(stream())
            FileType.Png -> PngMetadataReader.readMetadata(stream())
            FileType.WebP -> WebpMetadataReader.readMetadata(stream())
            FileType.Heif, FileType.Avif -> HeifMetadataReader.readMetadata(stream())
            FileType.Gif -> Metadata()
            else -> ImageMetadataReader.readMetadata(stream(), length.toLong())
        }
    }

    // Throwable rather than Exception: a malformed item location box asks for an allocation that
    // throws OutOfMemoryError, which would otherwise take the screensaver down with it.
    private inline fun guarded(
        source: String,
        read: () -> Metadata,
    ): ExifMetadata =
        try {
            val metadata = read()
            logDirectoryErrors(source, metadata)
            metadata.toExifMetadata()
        } catch (t: Throwable) {
            Timber.e(t, "BitmapHelper: metadata extraction failed for $source: ${t.message}")
            ExifMetadata()
        }

    private fun logDirectoryErrors(
        source: String,
        metadata: Metadata,
    ) {
        if (!metadata.hasErrors()) return
        val errors = metadata.directories.flatMap { it.errors.toList() }
        if (errors.isNotEmpty()) {
            Timber.w("BitmapHelper: metadata errors for $source: ${errors.joinToString("; ")}")
        }
    }

    private fun Metadata.toExifMetadata(): ExifMetadata {
        val ifd0 = getFirstDirectoryOfType(ExifIFD0Directory::class.java)
        val subIfd = getFirstDirectoryOfType(ExifSubIFDDirectory::class.java)
        val location = getFirstDirectoryOfType(GpsDirectory::class.java)?.geoLocation

        return ExifMetadata(
            date = rawString(subIfd, ExifDirectoryBase.TAG_DATETIME_ORIGINAL) ?: rawString(ifd0, ExifDirectoryBase.TAG_DATETIME),
            offset = rawString(subIfd, ExifDirectoryBase.TAG_TIME_ZONE_ORIGINAL) ?: rawString(subIfd, ExifDirectoryBase.TAG_TIME_ZONE),
            latitude = location?.latitude,
            longitude = location?.longitude,
            description = extractExifDescription(ifd0, subIfd),
        )
    }

    // getString returns the raw tag value, which is what DateHelper.parseExifDate expects:
    // "yyyy:MM:dd HH:mm:ss" for a date and "+01:00" for an offset.
    private fun rawString(
        directory: Directory?,
        tag: Int,
    ): String? = directory?.getString(tag)?.trim()?.takeIf { it.isNotEmpty() }

    private fun extractExifDescription(
        ifd0: ExifIFD0Directory?,
        subIfd: ExifSubIFDDirectory?,
    ): String? {
        val imageDescription =
            decodeExifText(
                directory = ifd0,
                tag = ExifDirectoryBase.TAG_IMAGE_DESCRIPTION,
                hasUserCommentPrefix = false,
            )
        sanitizeExifDescription(imageDescription)?.let { return it }

        if (!PARSE_USER_COMMENT) return null

        val userComment =
            decodeExifText(
                directory = subIfd ?: ifd0,
                tag = ExifDirectoryBase.TAG_USER_COMMENT,
                hasUserCommentPrefix = true,
            )
        return sanitizeExifDescription(userComment)
    }

    internal fun sanitizeExifDescription(description: String?): String? {
        val trimmed = description?.trim()?.trimEnd('\u0000') ?: return null
        if (trimmed.isBlank()) return null
        if (trimmed.length > MAX_HUMAN_DESCRIPTION_LENGTH && looksStructured(trimmed)) return null

        val lower = trimmed.lowercase(Locale.ROOT)
        if (VENDOR_METADATA_MARKERS.any { lower.contains(it) }) return null
        if (structuredFragmentCount(trimmed) >= MAX_STRUCTURED_FRAGMENT_COUNT) return null
        if (isCameraDefaultDescription(trimmed)) return null

        return trimmed
    }

    /**
     * True for the text some cameras write into every photo instead of leaving the description empty,
     * such as "OLYMPUS DIGITAL CAMERA" or the file path "DCIM\100GOPRO\GOPR0001.JPG".
     */
    internal fun isCameraDefaultDescription(description: String): Boolean {
        val lower = description.trim { it.isWhitespace() || it == '\u0000' }.lowercase(Locale.ROOT)
        return lower in CAMERA_DEFAULT_DESCRIPTIONS || CAMERA_FILE_PATH_PREFIXES.any { lower.startsWith(it) }
    }

    private fun decodeExifText(
        directory: Directory?,
        tag: Int,
        hasUserCommentPrefix: Boolean,
    ): String? {
        val rawBytes = directory?.getByteArray(tag)
        val decoded =
            if (rawBytes != null) {
                if (hasUserCommentPrefix) decodeUserComment(rawBytes) else decodeBestEffort(rawBytes)
            } else {
                directory?.getString(tag)
            }
        return decoded?.trim()?.trimEnd('\u0000')?.takeIf { it.isNotBlank() }
    }

    private fun decodeUserComment(bytes: ByteArray): String? {
        if (bytes.size < 8) return decodeBestEffort(bytes)
        val prefix = String(bytes, 0, 8, Charsets.US_ASCII)
        val payload = bytes.copyOfRange(8, bytes.size)
        return when (prefix) {
            "ASCII\u0000\u0000\u0000" -> String(payload, Charsets.US_ASCII)
            "JIS\u0000\u0000\u0000\u0000\u0000" -> String(payload, Charsets.forName("Shift_JIS"))
            "UNICODE\u0000" -> String(payload, Charsets.UTF_16)
            "UNDEFINED" -> decodeBestEffort(payload)
            else -> decodeBestEffort(bytes)
        }
    }

    private fun decodeBestEffort(bytes: ByteArray): String {
        val utf8 = decodeUtf8IfValid(bytes)
        if (!utf8.isNullOrEmpty()) return utf8
        return String(bytes, Charsets.ISO_8859_1)
    }

    private fun decodeUtf8IfValid(bytes: ByteArray): String? =
        try {
            val decoder =
                Charsets.UTF_8
                    .newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
            decoder.decode(ByteBuffer.wrap(bytes)).toString()
        } catch (_: CharacterCodingException) {
            null
        }

    private fun looksStructured(value: String): Boolean =
        value.count { it == ';' || it == ',' } >= STRUCTURED_SEPARATOR_COUNT ||
            structuredFragmentCount(value) >= MAX_STRUCTURED_FRAGMENT_COUNT

    private fun structuredFragmentCount(value: String): Int =
        value
            .split(';', ',')
            .count { fragment ->
                val normalized = fragment.trim()
                normalized.indexOf(':') in 1 until normalized.lastIndex ||
                    normalized.indexOf('=') in 1 until normalized.lastIndex
            }

    private const val MAX_HUMAN_DESCRIPTION_LENGTH = 180
    private const val STRUCTURED_SEPARATOR_COUNT = 5
    private const val MAX_STRUCTURED_FRAGMENT_COUNT = 4
    private const val PARSE_USER_COMMENT = false

    private val VENDOR_METADATA_MARKERS =
        listOf(
            "sceneMode".lowercase(Locale.ROOT),
            "cct_value",
            "ai scene",
            "weatherInfo".lowercase(Locale.ROOT),
            "portrait-hw-remosaic",
            "aec_lux",
            "albedo",
            "filterIntensity".lowercase(Locale.ROOT),
        )

    // GoPro, DJI and Garmin cameras store the path the photo had on the memory card
    private val CAMERA_FILE_PATH_PREFIXES = listOf("dcim\\", "dcim/")

    // Compared as a whole, so a caption that only mentions a camera is kept
    private val CAMERA_DEFAULT_DESCRIPTIONS =
        setOf(
            "default",
            "dcf 1.0",
            "digital camera",
            "epson dsc picture",
            "exif_jpeg_picture",
            "kodak action cam",
            "kodak digital still camera",
            "medion digital camera",
            "minolta digital camera",
            "minolta dsc",
            "olympus digital camera",
            "samsung",
            "samsung camera pictures",
            "samsung csc",
            "samsung digital camera",
            "sanyo digital camera",
            "sony dsc",
            "traveler digital camera",
            // Scene codes of Huawei and Honor phones
            "btf",
            "btfhdr",
            "btfmdn",
            "cof",
            "edf",
            "hdrpl",
            "mde",
            "oznor",
            "oznorwo",
            "rhdr",
            "sdr_hdrb",
        )
}
