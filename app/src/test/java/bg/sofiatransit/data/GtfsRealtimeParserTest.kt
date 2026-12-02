package bg.sofiatransit.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream

/** Minimal protobuf writer used to build test feeds. */
private class PB {
    private val out = ByteArrayOutputStream()
    private fun varint(v: Long) {
        var x = v
        while (true) {
            if (x and 0x7FL.inv() == 0L) { out.write(x.toInt()); return }
            out.write(((x and 0x7F) or 0x80).toInt())
            x = x ushr 7
        }
    }
    fun int(field: Int, v: Long) = apply { varint((field shl 3 or 0).toLong()); varint(v) }
    fun str(field: Int, s: String) = bytes(field, s.toByteArray(Charsets.UTF_8))
    fun msg(field: Int, m: PB) = bytes(field, m.build())
    fun float(field: Int, f: Float) = apply {
        varint((field shl 3 or 5).toLong())
        val b = f.toRawBits()
        for (i in 0 until 4) out.write((b ushr (8 * i)) and 0xff)
    }
    fun fixed64(field: Int, v: Long) = apply {
        varint((field shl 3 or 1).toLong())
        for (i in 0 until 8) out.write(((v ushr (8 * i)) and 0xff).toInt())
    }
    private fun bytes(field: Int, b: ByteArray) = apply { varint((field shl 3 or 2).toLong()); varint(b.size.toLong()); out.write(b) }
    fun build(): ByteArray = out.toByteArray()
}

class GtfsRealtimeParserTest {

    private fun header() = PB().str(1, "2.0").int(2, 0).int(3, 1796224072)

    @Test
    fun parsesTripUpdatesLikeSofiaFeed() {
        // Structure observed in https://gtfs.sofiatraffic.bg/api/v1/trip-updates
        val stu1 = PB().msg(2, PB().int(2, 1796224278).int(3, 0)).msg(3, PB().int(2, 1796224278).int(3, 0)).str(4, "A0344").int(5, 0)
        val stu2 = PB().msg(2, PB().int(2, 1796224423)).str(4, "A0206")
        val delayOnly = PB().msg(3, PB().int(1, -90)).str(4, "A1605").int(1, 7)
        val skipped = PB().str(4, "A2869").int(5, 1)
        val tu = PB().msg(1, PB().str(1, "A82-A2375-1-11-30798839191").int(4, 0).str(5, "A82"))
            .msg(2, stu1).msg(2, stu2).msg(2, delayOnly).msg(2, skipped)
            .msg(3, PB().str(1, "A3126"))
            .int(4, 1796224000)
        val feed = PB().msg(1, header()).msg(2, PB().str(1, "A82-A2375-1-11-30798839191").int(2, 0).msg(3, tu)).build()

        val parsed = GtfsRealtimeParser.parse(feed)
        assertEquals(1796224072L, parsed.timestamp)
        assertEquals(1, parsed.tripUpdates.size)
        val t = parsed.tripUpdates[0]
        assertEquals("A82-A2375-1-11-30798839191", t.tripId)
        assertEquals("A82", t.routeId)
        assertEquals("A3126", t.vehicleId)
        assertFalse(t.canceled)
        assertEquals(4, t.stopUpdates.size)
        assertEquals("A0344", t.stopUpdates[0].stopId)
        assertEquals(1796224278L, t.stopUpdates[0].time)
        assertEquals(1796224423L, t.stopUpdates[1].time) // arrival only
        assertEquals(-90, t.stopUpdates[2].delay) // negative int32 encoded as 10-byte varint
        assertEquals(7, t.stopUpdates[2].stopSequence)
        assertEquals(0L, t.stopUpdates[2].time)
        assertTrue(t.stopUpdates[3].skipped)
    }

    @Test
    fun parsesVehiclePositions() {
        val vp = PB().msg(1, PB().str(1, "A264-A4357-4-18-27828017521").int(4, 0).str(5, "A264"))
            .msg(2, PB().float(1, 42.66306f).float(2, 23.35703f).float(3, 90f).float(5, 0f))
            .int(4, 1).int(5, 1796224069).int(6, 1).str(7, "A0627")
            .msg(8, PB().str(1, "A3126").str(2, "3126"))
            .int(9, 1)
        val feed = PB().msg(1, header()).msg(2, PB().str(1, "x").msg(4, vp)).build()
        val v = GtfsRealtimeParser.parse(feed).vehicles.single()
        assertEquals("A264-A4357-4-18-27828017521", v.tripId)
        assertEquals("A264", v.routeId)
        assertEquals(42.66306, v.lat, 1e-4)
        assertEquals(23.35703, v.lon, 1e-4)
        assertEquals(90f, v.bearing, 0.001f)
        assertEquals(1, v.status)
        assertEquals("A0627", v.stopId)
        assertEquals("A3126", v.vehicleId)
        assertEquals("3126", v.label)
        assertEquals(1796224069L, v.timestamp)
    }

    @Test
    fun parsesAlertsWithLanguagePreference() {
        fun tr(vararg pairs: Pair<String, String>) = PB().apply { pairs.forEach { (t, l) -> msg(1, PB().str(1, t).str(2, l)) } }
        val alert = PB()
            .msg(1, PB().int(1, 1795996800).int(2, 1805839200))
            .msg(5, PB().str(1, "A").str(2, "A1000"))
            .msg(5, PB().str(5, "A0328"))
            .msg(5, PB().msg(4, PB().str(1, "trip").str(5, "TM5")))
            .int(6, 1).int(7, 4)
            .msg(8, tr("https://sofiatraffic.bg/bg" to "bg", "https://sofiatraffic.bg/en" to "en"))
            .msg(10, tr("Temporary change" to "en", "Временна промяна" to "bg"))
            .msg(11, tr("" to "en", "<p>От 00:00 часа</p>" to "bg"))
        val feed = PB().msg(1, header()).msg(2, PB().str(1, "93176741").msg(5, alert)).build()
        val en = GtfsRealtimeParser.parse(feed).alerts.single()
        assertEquals("Temporary change", en.header) // English is the default
        assertEquals("<p>От 00:00 часа</p>", en.description) // falls back when no English text
        val a = GtfsRealtimeParser.parse(feed, "bg").alerts.single()
        assertEquals("93176741", a.id)
        assertEquals("Временна промяна", a.header)
        assertEquals("<p>От 00:00 часа</p>", a.description)
        assertEquals("https://sofiatraffic.bg/bg", a.url)
        assertEquals(setOf("A1000", "TM5"), a.routeIds)
        assertEquals(setOf("A0328"), a.stopIds)
        assertTrue(a.isActive(1800000000))
        assertFalse(a.isActive(1900000000))
    }

    @Test
    fun skipsUnknownFieldsAndDeletedEntities() {
        val tu = PB().msg(1, PB().str(1, "T1").int(4, 3)) // CANCELED
        val feed = PB()
            .msg(1, header())
            .fixed64(99, 123456789L)
            .msg(2, PB().str(1, "e1").msg(3, tu).float(77, 1f))
            .msg(2, PB().str(1, "e2").int(2, 1).msg(3, PB().msg(1, PB().str(1, "T2"))))
            .build()
        val parsed = GtfsRealtimeParser.parse(feed)
        assertEquals(1, parsed.tripUpdates.size)
        assertTrue(parsed.tripUpdates[0].canceled)
    }

    @Test
    fun emptyFeed() {
        val parsed = GtfsRealtimeParser.parse(ByteArray(0))
        assertTrue(parsed.tripUpdates.isEmpty() && parsed.vehicles.isEmpty() && parsed.alerts.isEmpty())
    }

    @Test(expected = java.io.IOException::class)
    fun truncatedFeedThrows() {
        val feed = PB().msg(1, header()).msg(2, PB().str(1, "abc")).build()
        GtfsRealtimeParser.parse(feed.copyOf(feed.size - 2))
    }
}
