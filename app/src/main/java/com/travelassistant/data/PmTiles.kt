package com.travelassistant.data

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/**
 * The parts of the PMTiles version 3 format needed to cut one area out of a large map file.
 * See https://github.com/protomaps/PMTiles/blob/main/spec/v3/spec.md
 */
internal object PmTiles {
    const val HEADER_BYTES = 127

    /** The header and root directory must fit in this many bytes. */
    const val FIRST_READ_BYTES = 16_384

    private const val GZIP = 2
    private const val LEAF_ENTRIES = 4096

    class Header(
        val rootOffset: Long,
        val rootLength: Long,
        val metadataOffset: Long,
        val metadataLength: Long,
        val leavesOffset: Long,
        val dataOffset: Long,
        val internalCompression: Int,
        val tileCompression: Int,
        val tileType: Int,
        val minZoom: Int,
        val maxZoom: Int,
    )

    /** [runLength] 0 means [offset] points to a further directory instead of a tile. */
    class Entry(val tileId: Long, val offset: Long, val length: Int, val runLength: Int)

    fun header(bytes: ByteArray): Header {
        require(bytes.size >= HEADER_BYTES && String(bytes, 0, 7) == "PMTiles" && bytes[7].toInt() == 3) {
            "Not a PMTiles file"
        }
        val data = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        fun long(at: Int) = data.getLong(at)
        fun byte(at: Int) = bytes[at].toInt() and 0xff
        return Header(
            rootOffset = long(8), rootLength = long(16),
            metadataOffset = long(24), metadataLength = long(32),
            leavesOffset = long(40), dataOffset = long(56),
            internalCompression = byte(97), tileCompression = byte(98), tileType = byte(99),
            minZoom = byte(100), maxZoom = byte(101),
        )
    }

    /** Tiles are numbered zoom by zoom, along a Hilbert curve within each zoom. */
    fun tileId(z: Int, x: Int, y: Int): Long {
        var id = 0L
        for (level in 0 until z) id += 1L shl (2 * level)
        var px = x.toLong()
        var py = y.toLong()
        var s = (1L shl z) / 2
        while (s > 0) {
            val rx = if (px and s > 0) 1L else 0L
            val ry = if (py and s > 0) 1L else 0L
            id += s * s * ((3 * rx) xor ry)
            if (ry == 0L) {
                if (rx == 1L) {
                    px = s - 1 - px
                    py = s - 1 - py
                }
                px = py.also { py = px }
            }
            s /= 2
        }
        return id
    }

    fun decompress(bytes: ByteArray, compression: Int): ByteArray =
        if (compression == GZIP) GZIPInputStream(ByteArrayInputStream(bytes)).use { it.readBytes() } else bytes

    private fun gzip(bytes: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        GZIPOutputStream(out).use { it.write(bytes) }
        return out.toByteArray()
    }

    /** [bytes] must already be decompressed. */
    fun directory(bytes: ByteArray): List<Entry> {
        var at = 0
        fun varint(): Long {
            var result = 0L
            var shift = 0
            while (true) {
                val b = bytes[at++].toInt()
                result = result or ((b and 0x7f).toLong() shl shift)
                if (b and 0x80 == 0) return result
                shift += 7
            }
        }
        val count = varint().toInt()
        val ids = LongArray(count)
        var id = 0L
        for (i in 0 until count) {
            id += varint()
            ids[i] = id
        }
        val runs = IntArray(count) { varint().toInt() }
        val lengths = IntArray(count) { varint().toInt() }
        val offsets = LongArray(count)
        for (i in 0 until count) {
            val value = varint()
            offsets[i] = if (value == 0L && i > 0) offsets[i - 1] + lengths[i - 1] else value - 1
        }
        return List(count) { Entry(ids[it], offsets[it], lengths[it], runs[it]) }
    }

    private fun encode(entries: List<Entry>): ByteArray {
        val out = ByteArrayOutputStream()
        fun varint(value: Long) {
            var rest = value
            while (rest >= 0x80) {
                out.write((rest and 0x7f).toInt() or 0x80)
                rest = rest ushr 7
            }
            out.write(rest.toInt())
        }
        varint(entries.size.toLong())
        var last = 0L
        for (entry in entries) {
            varint(entry.tileId - last)
            last = entry.tileId
        }
        entries.forEach { varint(it.runLength.toLong()) }
        entries.forEach { varint(it.length.toLong()) }
        entries.forEach { varint(it.offset + 1) }
        return gzip(out.toByteArray())
    }

    /** The entry that covers [id], or a pointer to the directory that may, or null. */
    fun find(entries: List<Entry>, id: Long): Entry? {
        var low = 0
        var high = entries.size - 1
        while (low <= high) {
            val middle = (low + high) / 2
            val entry = entries[middle]
            when {
                entry.tileId < id -> low = middle + 1
                entry.tileId > id -> high = middle - 1
                else -> return entry
            }
        }
        val before = entries.getOrNull(high) ?: return null
        return if (before.runLength == 0 || id - before.tileId < before.runLength) before else null
    }

    class Bounds(val west: Double, val south: Double, val east: Double, val north: Double)

    /**
     * Everything that goes before the tile data in a new file. [entries] are sorted by tile id, with
     * offsets into the tile data that will follow.
     */
    fun prefix(source: Header, metadata: ByteArray, entries: List<Entry>, dataLength: Long, bounds: Bounds): ByteArray {
        var root = encode(entries)
        val leaves = ByteArrayOutputStream()
        if (root.size > FIRST_READ_BYTES - HEADER_BYTES) {
            val pointers = entries.chunked(LEAF_ENTRIES).map { chunk ->
                val leaf = encode(chunk)
                Entry(chunk.first().tileId, leaves.size().toLong(), leaf.size, 0).also { leaves.write(leaf) }
            }
            root = encode(pointers)
        }
        val metadataOffset = HEADER_BYTES + root.size.toLong()
        val leavesOffset = metadataOffset + metadata.size
        val dataOffset = leavesOffset + leaves.size()

        val header = ByteBuffer.allocate(HEADER_BYTES).order(ByteOrder.LITTLE_ENDIAN)
        header.put("PMTiles".toByteArray()).put(3)
        listOf(
            HEADER_BYTES.toLong(), root.size.toLong(), metadataOffset, metadata.size.toLong(),
            leavesOffset, leaves.size().toLong(), dataOffset, dataLength,
            entries.size.toLong(), entries.size.toLong(), entries.size.toLong(),
        ).forEach { header.putLong(it) }
        header.put(0) // Tile data is not guaranteed to be in tile order.
        header.put(GZIP.toByte()).put(source.tileCompression.toByte()).put(source.tileType.toByte())
        header.put(source.minZoom.toByte()).put(source.maxZoom.toByte())
        fun e7(value: Double) = (value * 1e7).toInt()
        header.putInt(e7(bounds.west)).putInt(e7(bounds.south)).putInt(e7(bounds.east)).putInt(e7(bounds.north))
        header.put(10).putInt(e7((bounds.west + bounds.east) / 2)).putInt(e7((bounds.south + bounds.north) / 2))

        return ByteArrayOutputStream().apply {
            write(header.array())
            write(root)
            write(metadata)
            write(leaves.toByteArray())
        }.toByteArray()
    }
}
