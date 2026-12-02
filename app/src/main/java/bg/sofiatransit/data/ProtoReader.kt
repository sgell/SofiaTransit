package bg.sofiatransit.data

import java.io.IOException

/**
 * Tiny Protocol Buffers wire-format reader - just enough to decode GTFS Realtime
 * without code generation or extra dependencies.
 */
class ProtoReader(private val buf: ByteArray, start: Int = 0, private val limit: Int = buf.size) {
    private var pos = start
    private var tag = 0

    val field: Int get() = tag ushr 3
    val wireType: Int get() = tag and 7

    /** Advance to the next field; false at end of message. */
    fun next(): Boolean {
        if (pos >= limit) return false
        tag = readVarint().toInt()
        if (tag == 0) throw IOException("Invalid tag 0")
        return true
    }

    fun readVarint(): Long {
        var result = 0L
        var shift = 0
        while (true) {
            if (pos >= limit) throw IOException("Truncated varint")
            val b = buf[pos++].toInt()
            result = result or ((b and 0x7f).toLong() shl shift)
            if (b and 0x80 == 0) return result
            shift += 7
            if (shift >= 70) throw IOException("Malformed varint")
        }
    }

    fun readInt(): Int = readVarint().toInt()
    fun readLong(): Long = readVarint()
    fun readBool(): Boolean = readVarint() != 0L

    fun readFixed32(): Int {
        need(4)
        val v = (buf[pos].toInt() and 0xff) or
            ((buf[pos + 1].toInt() and 0xff) shl 8) or
            ((buf[pos + 2].toInt() and 0xff) shl 16) or
            ((buf[pos + 3].toInt() and 0xff) shl 24)
        pos += 4
        return v
    }

    fun readFixed64(): Long {
        val lo = readFixed32().toLong() and 0xffffffffL
        val hi = readFixed32().toLong() and 0xffffffffL
        return lo or (hi shl 32)
    }

    fun readFloat(): Float = Float.fromBits(readFixed32())
    fun readDouble(): Double = Double.fromBits(readFixed64())

    fun readString(): String {
        val len = readLength()
        val s = String(buf, pos, len, Charsets.UTF_8)
        pos += len
        return s
    }

    fun readMessage(): ProtoReader {
        val len = readLength()
        val r = ProtoReader(buf, pos, pos + len)
        pos += len
        return r
    }

    fun skip() {
        when (wireType) {
            0 -> readVarint()
            1 -> { need(8); pos += 8 }
            2 -> { val len = readLength(); pos += len }
            5 -> { need(4); pos += 4 }
            else -> throw IOException("Unsupported wire type $wireType")
        }
    }

    private fun readLength(): Int {
        val len = readVarint()
        if (len < 0 || len > limit - pos) throw IOException("Bad length $len")
        return len.toInt()
    }

    private fun need(n: Int) {
        if (limit - pos < n) throw IOException("Truncated field")
    }
}
