package bg.sofiatransit.data

import java.io.BufferedReader
import java.io.Closeable
import java.io.InputStream
import java.io.InputStreamReader

/**
 * Minimal streaming RFC 4180 CSV reader (quoted fields, escaped quotes, CRLF/LF).
 * The list returned by [next] is reused between calls - copy values you want to keep.
 */
class CsvReader(input: InputStream) : Closeable {
    private val reader = BufferedReader(InputStreamReader(input, Charsets.UTF_8), 1 shl 16)
    private val fields = ArrayList<String>(16)
    private val sb = StringBuilder(64)

    val header: Map<String, Int>

    init {
        val h = readRecord()?.toList() ?: emptyList()
        header = h.mapIndexed { i, s -> s.trim().removePrefix("﻿") to i }.toMap()
    }

    fun col(name: String): Int = header[name] ?: -1

    /** Next non-empty record, or null at end of file. */
    fun next(): List<String>? {
        while (true) {
            val r = readRecord() ?: return null
            if (r.size == 1 && r[0].isEmpty()) continue
            return r
        }
    }

    private fun readRecord(): List<String>? {
        fields.clear()
        sb.setLength(0)
        var c = reader.read()
        if (c == -1) return null
        var inQuotes = false
        while (true) {
            if (c == -1) {
                fields.add(sb.toString())
                return fields
            }
            val ch = c.toChar()
            if (inQuotes) {
                if (ch == '"') {
                    val n = reader.read()
                    if (n == '"'.code) {
                        sb.append('"')
                    } else {
                        inQuotes = false
                        c = n
                        continue
                    }
                } else {
                    sb.append(ch)
                }
            } else {
                when (ch) {
                    '"' -> inQuotes = true
                    ',' -> {
                        fields.add(sb.toString()); sb.setLength(0)
                    }
                    '\r' -> {}
                    '\n' -> {
                        fields.add(sb.toString())
                        return fields
                    }
                    else -> sb.append(ch)
                }
            }
            c = reader.read()
        }
    }

    override fun close() = reader.close()
}

/** Safe column access: returns "" for missing column (-1) or short rows. */
fun List<String>.at(i: Int): String = if (i >= 0 && i < size) this[i] else ""
