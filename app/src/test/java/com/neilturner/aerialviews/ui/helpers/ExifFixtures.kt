package com.neilturner.aerialviews.ui.helpers

import com.neilturner.aerialviews.ui.core.RangedSource
import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * Builders for small synthetic images, so the metadata paths can be tested without real photos.
 */
internal object ExifFixtures {
    private const val TYPE_ASCII = 2
    private const val TYPE_LONG = 4
    private const val TYPE_RATIONAL = 5

    private const val TAG_IMAGE_DESCRIPTION = 0x010E
    private const val TAG_EXIF_IFD = 0x8769
    private const val TAG_GPS_IFD = 0x8825
    private const val TAG_DATETIME_ORIGINAL = 0x9003
    private const val TAG_TIME_ZONE_ORIGINAL = 0x9011
    private const val TAG_GPS_LATITUDE_REF = 1
    private const val TAG_GPS_LATITUDE = 2
    private const val TAG_GPS_LONGITUDE_REF = 3
    private const val TAG_GPS_LONGITUDE = 4

    private const val TIFF_HEADER_BYTES = 8

    private class Entry(
        val tag: Int,
        val type: Int,
        val count: Int,
        val payload: ByteArray,
    )

    /** A big-endian TIFF block, as it appears in a JPEG APP1 segment, a PNG `eXIf` chunk or a HEIF item. */
    fun tiff(
        dateTimeOriginal: String? = null,
        timeZoneOriginal: String? = null,
        description: String? = null,
        latitude: Double? = null,
        longitude: Double? = null,
    ): ByteArray {
        val subIfd = mutableListOf<Entry>()
        dateTimeOriginal?.let { subIfd += ascii(TAG_DATETIME_ORIGINAL, it) }
        timeZoneOriginal?.let { subIfd += ascii(TAG_TIME_ZONE_ORIGINAL, it) }

        val gpsIfd = mutableListOf<Entry>()
        if (latitude != null && longitude != null) {
            gpsIfd += ascii(TAG_GPS_LATITUDE_REF, if (latitude < 0) "S" else "N")
            gpsIfd += rational(TAG_GPS_LATITUDE, abs(latitude))
            gpsIfd += ascii(TAG_GPS_LONGITUDE_REF, if (longitude < 0) "W" else "E")
            gpsIfd += rational(TAG_GPS_LONGITUDE, abs(longitude))
        }

        val ifd0 = mutableListOf<Entry>()
        description?.let { ifd0 += ascii(TAG_IMAGE_DESCRIPTION, it) }
        if (subIfd.isNotEmpty()) ifd0 += Entry(TAG_EXIF_IFD, TYPE_LONG, 1, ByteArray(4))
        if (gpsIfd.isNotEmpty()) ifd0 += Entry(TAG_GPS_IFD, TYPE_LONG, 1, ByteArray(4))

        val ifd0Entries = ifd0.sortedBy { it.tag }
        val subIfdEntries = subIfd.sortedBy { it.tag }
        val gpsIfdEntries = gpsIfd.sortedBy { it.tag }

        val ifd0Offset = TIFF_HEADER_BYTES
        val subIfdOffset = ifd0Offset + ifdSize(ifd0Entries)
        val gpsIfdOffset = subIfdOffset + ifdSize(subIfdEntries)
        val dataStart = gpsIfdOffset + ifdSize(gpsIfdEntries)

        ifd0Entries.forEach { entry ->
            when (entry.tag) {
                TAG_EXIF_IFD -> putUInt32(entry.payload, 0, subIfdOffset)
                TAG_GPS_IFD -> putUInt32(entry.payload, 0, gpsIfdOffset)
            }
        }

        // Values of more than four bytes live after the IFDs, each on an even offset.
        val dataOffsets = mutableMapOf<Entry, Int>()
        var nextOffset = dataStart
        for (entry in ifd0Entries + subIfdEntries + gpsIfdEntries) {
            if (entry.payload.size <= 4) continue
            dataOffsets[entry] = nextOffset
            nextOffset += entry.payload.size + entry.payload.size % 2
        }

        val bytes = ByteArray(nextOffset)
        val writer = Writer(bytes)
        writer.raw(byteArrayOf(0x4D, 0x4D, 0x00, 0x2A))
        writer.uint32(ifd0Offset)
        writer.position = ifd0Offset
        writeIfd(writer, ifd0Entries, dataOffsets)
        writer.position = subIfdOffset
        writeIfd(writer, subIfdEntries, dataOffsets)
        writer.position = gpsIfdOffset
        writeIfd(writer, gpsIfdEntries, dataOffsets)
        dataOffsets.forEach { (entry, offset) -> entry.payload.copyInto(bytes, offset) }
        return bytes
    }

    fun jpeg(tiff: ByteArray): ByteArray {
        val segment = "Exif".toByteArray(Charsets.US_ASCII) + byteArrayOf(0, 0) + tiff
        val bytes = ByteArray(8 + segment.size)
        val writer = Writer(bytes)
        writer.raw(byteArrayOf(0xFF.toByte(), 0xD8.toByte()))
        writer.raw(byteArrayOf(0xFF.toByte(), 0xE1.toByte()))
        writer.uint16(segment.size + 2)
        writer.raw(segment)
        writer.raw(byteArrayOf(0xFF.toByte(), 0xD9.toByte()))
        return bytes
    }

    /**
     * A HEIC file whose Exif item sits in `mdat`, with the `meta` box either before or after it.
     * [paddingBeforeExif] pushes the item - and, when `metaBeforeMediaData` is false, the `meta`
     * box - past the start of the file, as Samsung's HEIC files do.
     */
    fun heic(
        tiff: ByteArray,
        metaBeforeMediaData: Boolean = false,
        paddingBeforeExif: Int = 0,
        includeMeta: Boolean = true,
    ): ByteArray {
        val exifItem = ByteArray(4 + tiff.size).also { putUInt32(it, 0, 0) }.also { tiff.copyInto(it, 4) }
        val ftyp = box("ftyp", "heic".toByteArray(Charsets.US_ASCII) + byteArrayOf(0, 0, 0, 0) + "mif1".toByteArray(Charsets.US_ASCII))
        val mediaDataSize = 8 + paddingBeforeExif + exifItem.size
        val itemInfo = box("iinf", itemInfoPayload())
        val metaSize = 8 + 4 + itemInfo.size + ITEM_LOCATION_SIZE

        val mediaDataOffset = if (metaBeforeMediaData) ftyp.size + metaSize else ftyp.size
        val metaOffset = if (metaBeforeMediaData) ftyp.size else ftyp.size + mediaDataSize
        val exifOffset = mediaDataOffset + 8 + paddingBeforeExif

        val bytes = ByteArray(if (includeMeta) ftyp.size + mediaDataSize + metaSize else ftyp.size + mediaDataSize)
        val writer = Writer(bytes)
        writer.raw(ftyp)
        if (metaBeforeMediaData && includeMeta) writer.raw(metaBox(itemInfo, exifOffset, exifItem.size))
        writer.position = mediaDataOffset
        writer.raw(uint32Bytes(mediaDataSize) + "mdat".toByteArray(Charsets.US_ASCII))
        writer.position = exifOffset
        writer.raw(exifItem)
        if (!metaBeforeMediaData && includeMeta) {
            writer.position = metaOffset
            writer.raw(metaBox(itemInfo, exifOffset, exifItem.size))
        }
        return bytes
    }

    fun png(
        tiff: ByteArray,
        exifBeforeImageData: Boolean = true,
    ): ByteArray {
        val signature = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
        val header = chunk("IHDR", ByteArray(13))
        val exif = chunk("eXIf", tiff)
        val imageData = chunk("IDAT", ByteArray(64))
        val end = chunk("IEND", ByteArray(0))
        return if (exifBeforeImageData) {
            signature + header + exif + imageData + end
        } else {
            signature + header + imageData + exif + end
        }
    }

    private const val ITEM_LOCATION_SIZE = 30

    private fun metaBox(
        itemInfo: ByteArray,
        exifOffset: Int,
        exifLength: Int,
    ): ByteArray = box("meta", byteArrayOf(0, 0, 0, 0) + itemInfo + box("iloc", itemLocationPayload(exifOffset, exifLength)))

    private fun itemInfoPayload(): ByteArray {
        val entryPayload =
            byteArrayOf(2, 0, 0, 0) + // version 2, so the item type is present
                uint16Bytes(1) + // item id
                uint16Bytes(0) + // item protection index
                "Exif".toByteArray(Charsets.US_ASCII) +
                byteArrayOf(0) // empty item name
        val entry = box("infe", entryPayload)
        return byteArrayOf(0, 0, 0, 0) + uint16Bytes(1) + entry
    }

    private fun itemLocationPayload(
        offset: Int,
        length: Int,
    ): ByteArray =
        byteArrayOf(0, 0, 0, 0) + // version and flags
            byteArrayOf(0x44, 0x00) + // four byte offsets and lengths, no base offset
            uint16Bytes(1) + // item count
            uint16Bytes(1) + // item id
            uint16Bytes(0) + // data reference index
            uint16Bytes(1) + // extent count
            uint32Bytes(offset) +
            uint32Bytes(length)

    private fun box(
        type: String,
        payload: ByteArray,
    ): ByteArray = uint32Bytes(payload.size + 8) + type.toByteArray(Charsets.US_ASCII) + payload

    private fun chunk(
        type: String,
        data: ByteArray,
    ): ByteArray = uint32Bytes(data.size) + type.toByteArray(Charsets.US_ASCII) + data + ByteArray(4)

    private fun ascii(
        tag: Int,
        value: String,
    ): Entry {
        val payload = value.toByteArray(Charsets.US_ASCII) + byteArrayOf(0)
        return Entry(tag, TYPE_ASCII, payload.size, payload)
    }

    private fun rational(
        tag: Int,
        value: Double,
    ): Entry {
        val degrees = value.toInt()
        val minutes = ((value - degrees) * 60).toInt()
        val seconds = ((value - degrees - minutes / 60.0) * 3600 * 1000).roundToLong().toInt()
        val payload =
            uint32Bytes(degrees) + uint32Bytes(1) + uint32Bytes(minutes) + uint32Bytes(1) + uint32Bytes(seconds) + uint32Bytes(1000)
        return Entry(tag, TYPE_RATIONAL, 3, payload)
    }

    private fun ifdSize(entries: List<Entry>): Int = 2 + 12 * entries.size + 4

    private fun writeIfd(
        writer: Writer,
        entries: List<Entry>,
        dataOffsets: Map<Entry, Int>,
    ) {
        writer.uint16(entries.size)
        entries.forEach { entry ->
            writer.uint16(entry.tag)
            writer.uint16(entry.type)
            writer.uint32(entry.count)
            val offset = dataOffsets[entry]
            if (offset != null) writer.uint32(offset) else writer.raw(entry.payload.copyOf(4))
        }
        writer.uint32(0) // no next IFD
    }

    private fun uint16Bytes(value: Int) = byteArrayOf((value ushr 8).toByte(), value.toByte())

    private fun uint32Bytes(value: Int) =
        byteArrayOf(
            (value ushr 24).toByte(),
            (value ushr 16).toByte(),
            (value ushr 8).toByte(),
            value.toByte(),
        )

    private fun putUInt32(
        bytes: ByteArray,
        index: Int,
        value: Int,
    ) {
        uint32Bytes(value).copyInto(bytes, index)
    }

    private class Writer(
        private val bytes: ByteArray,
    ) {
        var position = 0

        fun raw(source: ByteArray) {
            source.copyInto(bytes, position)
            position += source.size
        }

        fun uint16(value: Int) = raw(uint16Bytes(value))

        fun uint32(value: Int) = raw(uint32Bytes(value))
    }
}

/** Serves ranged reads from an in-memory file and records how large each read was. */
internal class FakeRangedSource(
    private val bytes: ByteArray,
) : RangedSource {
    private val _reads = mutableListOf<Pair<Long, Int>>()

    val reads: List<Pair<Long, Int>> get() = _reads

    val largestRead: Int get() = _reads.maxOfOrNull { it.second } ?: 0

    override fun readAt(
        offset: Long,
        length: Int,
    ): ByteArray {
        _reads.add(offset to length)
        if (offset >= bytes.size || length <= 0) return ByteArray(0)
        val from = offset.toInt()
        return bytes.copyOfRange(from, minOf(from + length, bytes.size))
    }

    override fun close() = Unit
}
