package com.renamekk.convertor.doc

import com.renamekk.convertor.core.DocError
import java.io.File

/**
 * Reader for the Compound File Binary format (OLE2), the container used by Word 97-2003
 * .doc files.
 *
 * Written defensively: sector chains in a malformed or hostile file can loop or point out
 * of bounds, so every hop is bounds-checked and chain length is capped.
 */
class Cfb private constructor(
    private val data: ByteArray,
    private val sectorSize: Int,
    private val miniSectorSize: Int,
    private val miniStreamCutoff: Int,
    private val fat: IntArray,
    private val miniFat: IntArray,
    private val directory: List<DirEntry>,
) {

    data class DirEntry(
        val name: String,
        val type: Int,
        val startSector: Int,
        val size: Long,
    ) {
        val isStream: Boolean get() = type == TYPE_STREAM
        val isRoot: Boolean get() = type == TYPE_ROOT
    }

    val entryNames: List<String> get() = directory.map { it.name }

    fun hasStream(name: String): Boolean = directory.any { it.isStream && it.name == name }

    /** Returns the full contents of a named stream, or null when it does not exist. */
    fun stream(name: String): ByteArray? {
        val entry = directory.firstOrNull { it.isStream && it.name == name } ?: return null
        return readStream(entry)
    }

    fun readStream(entry: DirEntry): ByteArray {
        val size = entry.size.coerceAtMost(MAX_STREAM_BYTES).toInt()
        if (size <= 0) return ByteArray(0)
        return if (entry.size < miniStreamCutoff) {
            val root = directory.firstOrNull { it.isRoot }
                ?: throw DocError.Corrupted("compound file has no root entry")
            val miniStream = readChain(root.startSector, fat, sectorSize, root.size)
            readFromMini(miniStream, entry.startSector, size)
        } else {
            readChain(entry.startSector, fat, sectorSize, size.toLong())
        }
    }

    private fun readFromMini(miniStream: ByteArray, start: Int, size: Int): ByteArray {
        val out = ByteArray(size)
        var written = 0
        var sector = start
        var hops = 0
        while (sector >= 0 && written < size && hops++ < MAX_CHAIN) {
            val offset = sector * miniSectorSize
            if (offset < 0 || offset >= miniStream.size) break
            val n = minOf(miniSectorSize, size - written, miniStream.size - offset)
            System.arraycopy(miniStream, offset, out, written, n)
            written += n
            sector = miniFat.getOrElse(sector) { END_OF_CHAIN }
        }
        return out
    }

    private fun readChain(start: Int, table: IntArray, unitSize: Int, size: Long): ByteArray {
        val limit = size.coerceAtMost(MAX_STREAM_BYTES).toInt()
        val out = ByteArray(limit)
        var written = 0
        var sector = start
        var hops = 0
        while (sector >= 0 && written < limit && hops++ < MAX_CHAIN) {
            val offset = (sector + 1) * unitSize
            if (offset < 0 || offset >= data.size) break
            val n = minOf(unitSize, limit - written, data.size - offset)
            System.arraycopy(data, offset, out, written, n)
            written += n
            sector = table.getOrElse(sector) { END_OF_CHAIN }
        }
        return out
    }

    companion object {
        const val TYPE_STORAGE = 1
        const val TYPE_STREAM = 2
        const val TYPE_ROOT = 5

        const val END_OF_CHAIN = -2
        const val FREE_SECTOR = -1

        private const val MAX_CHAIN = 1_000_000
        private const val MAX_STREAM_BYTES = 256L * 1024 * 1024

        private val SIGNATURE = byteArrayOf(
            0xD0.toByte(), 0xCF.toByte(), 0x11, 0xE0.toByte(),
            0xA1.toByte(), 0xB1.toByte(), 0x1A, 0xE1.toByte(),
        )

        @Throws(DocError::class)
        fun read(file: File): Cfb = read(file.readBytes())

        @Throws(DocError::class)
        fun read(data: ByteArray): Cfb {
            if (data.size < 512) throw DocError.Corrupted("file is too small to be a Word 97-2003 document")
            for (i in SIGNATURE.indices) {
                if (data[i] != SIGNATURE[i]) {
                    throw DocError.Corrupted("not an OLE2 compound file")
                }
            }

            val sectorShift = u16(data, 30)
            val miniSectorShift = u16(data, 32)
            if (sectorShift !in 7..20 || miniSectorShift !in 4..20) {
                throw DocError.Corrupted("unsupported sector size")
            }
            val sectorSize = 1 shl sectorShift
            val miniSectorSize = 1 shl miniSectorShift
            val numFatSectors = i32(data, 44)
            val firstDirSector = i32(data, 48)
            val miniStreamCutoff = i32(data, 56).takeIf { it > 0 } ?: 4096
            val firstMiniFatSector = i32(data, 60)
            val numMiniFatSectors = i32(data, 64)
            val firstDifatSector = i32(data, 68)
            val numDifatSectors = i32(data, 72)

            // DIFAT: 109 entries in the header, then continuation sectors.
            val fatSectors = ArrayList<Int>(numFatSectors.coerceIn(0, 1 shl 20))
            for (i in 0 until 109) {
                val sector = i32(data, 76 + i * 4)
                if (sector < 0) break
                fatSectors.add(sector)
            }
            var difatSector = firstDifatSector
            var difatHops = 0
            while (difatSector >= 0 && difatHops++ < numDifatSectors.coerceAtMost(1 shl 16) + 1) {
                val base = (difatSector + 1) * sectorSize
                if (base < 0 || base + sectorSize > data.size) break
                val entries = sectorSize / 4 - 1
                for (i in 0 until entries) {
                    val sector = i32(data, base + i * 4)
                    if (sector >= 0) fatSectors.add(sector)
                }
                difatSector = i32(data, base + entries * 4)
            }

            val fat = readTable(data, fatSectors, sectorSize)
            val miniFatSectors = chainSectors(fat, firstMiniFatSector, numMiniFatSectors)
            val miniFat = readTable(data, miniFatSectors, sectorSize)

            val directory = readDirectory(data, fat, sectorSize, firstDirSector)
            if (directory.none { it.isRoot }) throw DocError.Corrupted("compound file has no root entry")

            return Cfb(data, sectorSize, miniSectorSize, miniStreamCutoff, fat, miniFat, directory)
        }

        private fun chainSectors(fat: IntArray, start: Int, max: Int): List<Int> {
            val out = ArrayList<Int>()
            var sector = start
            var hops = 0
            while (sector >= 0 && hops++ < max.coerceAtMost(1 shl 20) + 1) {
                out.add(sector)
                sector = fat.getOrElse(sector) { END_OF_CHAIN }
            }
            return out
        }

        private fun readTable(data: ByteArray, sectors: List<Int>, sectorSize: Int): IntArray {
            val perSector = sectorSize / 4
            val table = IntArray(sectors.size * perSector) { END_OF_CHAIN }
            sectors.forEachIndexed { index, sector ->
                val base = (sector + 1) * sectorSize
                if (base < 0 || base + sectorSize > data.size) return@forEachIndexed
                for (i in 0 until perSector) {
                    table[index * perSector + i] = i32(data, base + i * 4)
                }
            }
            return table
        }

        private fun readDirectory(data: ByteArray, fat: IntArray, sectorSize: Int, firstDirSector: Int): List<DirEntry> {
            val entries = ArrayList<DirEntry>()
            var sector = firstDirSector
            var hops = 0
            while (sector >= 0 && hops++ < 1 shl 16) {
                val base = (sector + 1) * sectorSize
                if (base < 0 || base + sectorSize > data.size) break
                var offset = base
                while (offset + 128 <= base + sectorSize) {
                    val nameLen = u16(data, offset + 64)
                    val type = data[offset + 66].toInt() and 0xFF
                    if (type == TYPE_STREAM || type == TYPE_ROOT || type == TYPE_STORAGE) {
                        val chars = ((nameLen - 2).coerceAtLeast(0)) / 2
                        val name = StringBuilder(chars)
                        for (i in 0 until chars.coerceAtMost(31)) {
                            name.append(u16(data, offset + i * 2).toChar())
                        }
                        entries.add(
                            DirEntry(
                                name = name.toString(),
                                type = type,
                                startSector = i32(data, offset + 116),
                                size = u32(data, offset + 120),
                            ),
                        )
                    }
                    offset += 128
                }
                sector = fat.getOrElse(sector) { END_OF_CHAIN }
            }
            return entries
        }

        fun u16(data: ByteArray, offset: Int): Int {
            if (offset < 0 || offset + 1 >= data.size) return 0
            return (data[offset].toInt() and 0xFF) or ((data[offset + 1].toInt() and 0xFF) shl 8)
        }

        fun i32(data: ByteArray, offset: Int): Int {
            if (offset < 0 || offset + 3 >= data.size) return END_OF_CHAIN
            return (data[offset].toInt() and 0xFF) or
                ((data[offset + 1].toInt() and 0xFF) shl 8) or
                ((data[offset + 2].toInt() and 0xFF) shl 16) or
                ((data[offset + 3].toInt() and 0xFF) shl 24)
        }

        fun u32(data: ByteArray, offset: Int): Long = i32(data, offset).toLong() and 0xFFFFFFFFL
    }
}
