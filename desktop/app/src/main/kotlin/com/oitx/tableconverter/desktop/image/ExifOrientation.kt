package com.oitx.tableconverter.desktop.image

/**
 * JPEG EXIF 方向读取（纯字节解析，不引入额外依赖）。
 * 只解析 APP1 段中 Exif 的 Orientation 标签（0x0112）；PNG / GIF / BMP 或无标签时返回 1（正常）。
 * 返回值与 Android ExifInterface 的 ORIENTATION_* 常量语义一致，交给 ImageAlgorithms.orientationAction 映射。
 */
object ExifOrientation {
    private const val SOI: Int = 0xFFD8
    private const val APP1: Int = 0xE1
    private const val SOS: Int = 0xDA
    private const val TAG_ORIENTATION: Int = 0x0112

    fun read(bytes: ByteArray): Int {
        if (bytes.size < 4) return 1
        if (u16be(bytes, 0) != SOI) return 1
        var i = 2
        while (i + 4 <= bytes.size) {
            if (bytes[i].toInt() and 0xFF != 0xFF) return 1
            val marker = bytes[i + 1].toInt() and 0xFF
            if (marker == 0xD8 || marker == 0x01 || marker in 0xD0..0xD7) {
                i += 2
                continue
            }
            if (marker == SOS) return 1
            val len = u16be(bytes, i + 2)
            if (len < 2) return 1
            val segStart = i + 4
            if (marker == APP1 && segStart + 6 <= bytes.size && isExifHeader(bytes, segStart)) {
                return readOrientation(bytes, segStart + 6)
            }
            i += 2 + len
        }
        return 1
    }

    private fun isExifHeader(b: ByteArray, off: Int): Boolean {
        val e = "Exif".toByteArray(Charsets.US_ASCII)
        return b[off] == e[0] && b[off + 1] == e[1] && b[off + 2] == e[2] && b[off + 3] == e[3] &&
            b[off + 4].toInt() == 0 && b[off + 5].toInt() == 0
    }

    /** tiff 为 TIFF 头起始偏移（"II"/"MM" 之后为 42 与 IFD0 偏移） */
    private fun readOrientation(b: ByteArray, tiff: Int): Int {
        if (tiff + 8 > b.size) return 1
        val little = b[tiff].toInt() == 'I'.code && b[tiff + 1].toInt() == 'I'.code
        val big = b[tiff].toInt() == 'M'.code && b[tiff + 1].toInt() == 'M'.code
        if (!little && !big) return 1
        fun u16(off: Int): Int {
            if (off + 2 > b.size) return -1
            val a = b[off].toInt() and 0xFF
            val c = b[off + 1].toInt() and 0xFF
            return if (little) a or (c shl 8) else (a shl 8) or c
        }
        fun u32(off: Int): Long {
            if (off + 4 > b.size) return -1
            val v = IntArray(4) { b[off + it].toInt() and 0xFF }
            return if (little) {
                (v[0].toLong()) or (v[1].toLong() shl 8) or (v[2].toLong() shl 16) or (v[3].toLong() shl 24)
            } else {
                (v[3].toLong()) or (v[2].toLong() shl 8) or (v[1].toLong() shl 16) or (v[0].toLong() shl 24)
            }
        }
        if (u16(tiff + 2) != 42) return 1
        val ifdOffset = u32(tiff + 4)
        if (ifdOffset < 0 || ifdOffset > Int.MAX_VALUE) return 1
        val ifd = tiff + ifdOffset.toInt()
        val count = u16(ifd)
        if (count <= 0 || count > 256) return 1
        for (k in 0 until count) {
            val entry = ifd + 2 + k * 12
            if (entry + 12 > b.size) return 1
            if (u16(entry) == TAG_ORIENTATION) {
                val v = u16(entry + 8)
                return if (v in 1..8) v else 1
            }
        }
        return 1
    }

    private fun u16be(b: ByteArray, off: Int): Int {
        if (off + 2 > b.size) return -1
        return ((b[off].toInt() and 0xFF) shl 8) or (b[off + 1].toInt() and 0xFF)
    }
}
