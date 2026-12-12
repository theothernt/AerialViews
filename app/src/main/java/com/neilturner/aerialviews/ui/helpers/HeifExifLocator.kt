package com.neilturner.aerialviews.ui.helpers

import com.drew.lang.SequentialByteArrayReader
import com.drew.metadata.heif.HeifBoxTypes
import com.drew.metadata.heif.HeifContainerTypes
import com.drew.metadata.heif.HeifItemTypes
import com.drew.metadata.heif.boxes.Box
import com.drew.metadata.heif.boxes.FullBox
import com.drew.metadata.heif.boxes.ItemInfoBox
import com.drew.metadata.heif.boxes.ItemLocationBox
import com.neilturner.aerialviews.ui.core.RangedSource
import timber.log.Timber

/**
 * Finds the Exif item of a HEIF/AVIF file with ranged reads. The `meta` box is not always near the
 * start of the file - Samsung writes it after `mdat` - so a prefix of the file can never reach it.
 *
 * Returns the raw TIFF payload, or null when the file has no Exif item.
 */
internal object HeifExifLocator {
    private const val MIN_BOX_HEADER_BYTES = 8
    private const val BOX_HEADER_READ_BYTES = 32 // size + type + extended size + uuid
    private const val MAX_TOP_LEVEL_BOXES = 64
    private const val MAX_META_BOX_BYTES = 4 * 1024 * 1024
    private const val MAX_EXIF_ITEM_BYTES = 32 * 1024 * 1024
    private const val TIFF_HEADER_OFFSET_BYTES = 4

    fun findExifPayload(source: RangedSource): ByteArray? =
        try {
            findMetaBox(source)?.let { (offset, header) -> readExifItem(source, offset, header) }
        } catch (t: Throwable) {
            Timber.e(t, "HeifExifLocator: could not locate Exif item: ${t.message}")
            null
        }

    private class BoxHeader(
        val box: Box,
        val headerSize: Int,
    )

    private fun findMetaBox(source: RangedSource): Pair<Long, BoxHeader>? {
        var offset = 0L
        repeat(MAX_TOP_LEVEL_BOXES) {
            val header = source.readAt(offset, BOX_HEADER_READ_BYTES)
            if (header.size < MIN_BOX_HEADER_BYTES) return null

            val parsed = parseBox(header) ?: return null
            if (parsed.box.type.equals(HeifContainerTypes.BOX_METADATA, ignoreCase = true)) {
                return Pair(offset, parsed)
            }
            // A size of zero means the box runs to the end of the file, so no meta box follows it.
            if (parsed.box.size <= parsed.headerSize) return null
            offset += parsed.box.size
        }
        Timber.w("HeifExifLocator: no meta box in the first $MAX_TOP_LEVEL_BOXES boxes")
        return null
    }

    private fun readExifItem(
        source: RangedSource,
        metaOffset: Long,
        header: BoxHeader,
    ): ByteArray? {
        val metaSize = header.box.size
        if (metaSize < header.headerSize || metaSize > MAX_META_BOX_BYTES) {
            Timber.w("HeifExifLocator: ignoring meta box of $metaSize bytes")
            return null
        }
        val metaBytes = source.readAt(metaOffset, metaSize.toInt())
        if (metaBytes.size < metaSize) {
            Timber.w("HeifExifLocator: meta box is truncated (${metaBytes.size} of $metaSize bytes)")
            return null
        }

        val reader = SequentialByteArrayReader(metaBytes, header.headerSize).apply { setMotorolaByteOrder(true) }
        FullBox(reader, header.box) // version and flags of the meta box

        var itemInfo: ItemInfoBox? = null
        var itemLocation: ItemLocationBox? = null
        while (reader.available() >= MIN_BOX_HEADER_BYTES) {
            val childStart = reader.position
            val child =
                try {
                    Box(reader)
                } catch (ex: Exception) {
                    break
                }
            val payloadLength = child.size - (reader.position - childStart)
            if (payloadLength < 0 || payloadLength > reader.available()) break

            when (child.type) {
                HeifBoxTypes.BOX_ITEM_INFO -> itemInfo = ItemInfoBox(payloadReader(reader, payloadLength), child)
                HeifBoxTypes.BOX_ITEM_LOCATION -> itemLocation = ItemLocationBox(payloadReader(reader, payloadLength), child)
                else -> reader.skip(payloadLength)
            }
        }

        val info = itemInfo
        val location = itemLocation
        if (info == null || location == null) {
            Timber.w("HeifExifLocator: meta box has no item info or item location box")
            return null
        }

        val extents = location.extents.filter { info.getEntry(it.itemId)?.itemType == HeifItemTypes.ITEM_EXIF }
        if (extents.isEmpty()) return null
        return readExifItemBytes(source, extents)
    }

    private fun readExifItemBytes(
        source: RangedSource,
        extents: List<ItemLocationBox.Extent>,
    ): ByteArray? {
        val totalLength = extents.sumOf { it.length }
        if (totalLength <= TIFF_HEADER_OFFSET_BYTES || totalLength > MAX_EXIF_ITEM_BYTES) {
            Timber.w("HeifExifLocator: ignoring Exif item of $totalLength bytes")
            return null
        }

        val item = ByteArray(totalLength.toInt())
        var written = 0
        for (extent in extents) {
            val length = extent.length.toInt()
            val chunk = source.readAt(extent.offset, length)
            if (chunk.size < length) {
                Timber.w("HeifExifLocator: Exif item is truncated (${chunk.size} of $length bytes)")
                return null
            }
            chunk.copyInto(item, written)
            written += chunk.size
        }

        // ISO/IEC 23008-12 Annex A: the item starts with an offset to the TIFF header.
        val reader = SequentialByteArrayReader(item).apply { setMotorolaByteOrder(true) }
        val tiffHeaderOffset = reader.getUInt32()
        if (tiffHeaderOffset > reader.available()) {
            Timber.w("HeifExifLocator: Exif item is not laid out according to spec")
            return null
        }
        reader.skip(tiffHeaderOffset)
        return reader.getBytes(reader.available())
    }

    // Each child box is parsed from its own reader so a malformed child cannot shift the position
    // of the ones that follow it.
    private fun payloadReader(
        reader: SequentialByteArrayReader,
        payloadLength: Long,
    ): SequentialByteArrayReader = SequentialByteArrayReader(reader.getBytes(payloadLength.toInt())).apply { setMotorolaByteOrder(true) }

    private fun parseBox(bytes: ByteArray): BoxHeader? {
        val reader = SequentialByteArrayReader(bytes).apply { setMotorolaByteOrder(true) }
        val start = reader.position
        return try {
            BoxHeader(Box(reader), (reader.position - start).toInt())
        } catch (ex: Exception) {
            Timber.w("HeifExifLocator: could not read box header: ${ex.message}")
            null
        }
    }
}
