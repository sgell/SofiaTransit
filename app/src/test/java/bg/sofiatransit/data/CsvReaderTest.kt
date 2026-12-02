package bg.sofiatransit.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CsvReaderTest {
    private fun reader(s: String) = CsvReader(s.byteInputStream(Charsets.UTF_8))

    @Test
    fun parsesHeaderWithBomAndRows() {
        val r = reader("﻿stop_id,stop_code,stop_name\nA0328,0328,БУЛ. К. ВЕЛИЧКОВ\n")
        assertEquals(0, r.col("stop_id"))
        assertEquals(2, r.col("stop_name"))
        val row = r.next()!!
        assertEquals("A0328", row.at(0))
        assertEquals("БУЛ. К. ВЕЛИЧКОВ", row.at(2))
        assertNull(r.next())
    }

    @Test
    fun handlesQuotedCommasEscapedQuotesAndCrlf() {
        val r = reader("a,b,c\r\n\"x, y\",\"he said \"\"hi\"\"\",3\r\n")
        val row = r.next()!!
        assertEquals(listOf("x, y", "he said \"hi\"", "3"), row.toList())
    }

    @Test
    fun handlesEmptyFieldsMissingColumnsAndBlankLines() {
        val r = reader("a,b,c,d\n1,,3,\n\n5,6\n")
        assertEquals(listOf("1", "", "3", ""), r.next()!!.toList())
        val row = r.next()!!
        assertEquals("5", row.at(0))
        assertEquals("", row.at(3))
        assertEquals("", row.at(-1))
        assertNull(r.next())
    }

    @Test
    fun lastLineWithoutNewline() {
        val r = reader("a,b\n1,2")
        assertEquals(listOf("1", "2"), r.next()!!.toList())
        assertNull(r.next())
    }

    @Test
    fun quotedNewlineInsideField() {
        val r = reader("a,b\n\"line1\nline2\",x\n")
        assertEquals(listOf("line1\nline2", "x"), r.next()!!.toList())
    }
}
