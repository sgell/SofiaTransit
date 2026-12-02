package bg.sofiatransit.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class DepartureMergerTest {
    private val r82 = RouteInfo(1, "A82", "82", "", Mode.BUS, 0xFFBE1E2D, 0xFFFFFFFF)
    private val r5 = RouteInfo(2, "TM5", "5", "", Mode.TRAM, 0xFFF7941D, 0xFFFFFFFF)
    private val now = 1_800_000_000L
    private val stops = setOf("A0344", "TM0344")

    private fun sched(trip: String, route: RouteInfo, stop: String, minutes: Long, head: String = "Център") =
        ScheduledDeparture(TripInfo(trip, route, head), stop, now + minutes * 60)

    private fun stu(stop: String, time: Long = 0, delay: Int? = null, skipped: Boolean = false) =
        StopTimeUpdate(stop, -1, 0, time, null, delay, skipped)

    private fun tu(trip: String, vararg u: StopTimeUpdate, canceled: Boolean = false, delay: Int? = null) =
        TripUpdate(trip, "", "", canceled, delay, now, u.toList())

    @Test
    fun scheduledOnlyWhenNoRealtime() {
        val res = DepartureMerger.merge(listOf(sched("t1", r82, "A0344", 5)), null, stops, emptyMap(), now, 3600)
        assertEquals(1, res.size)
        assertNull(res[0].predicted)
        assertFalse(res[0].isLive)
    }

    @Test
    fun usesPredictedAbsoluteTime() {
        val rt = mapOf("t1" to tu("t1", stu("A0344", time = now + 9 * 60)))
        val res = DepartureMerger.merge(listOf(sched("t1", r82, "A0344", 5)), rt, stops, emptyMap(), now, 3600)
        assertEquals(now + 9 * 60, res.single().time)
        assertTrue(res.single().isLive)
    }

    @Test
    fun usesDelayWhenNoAbsoluteTime() {
        val rt = mapOf("t1" to tu("t1", stu("A0344", delay = 120)))
        val res = DepartureMerger.merge(listOf(sched("t1", r82, "A0344", 5)), rt, stops, emptyMap(), now, 3600)
        assertEquals(now + 7 * 60, res.single().time)
    }

    @Test
    fun dropsTripsThatAlreadyPassedTheStop() {
        // realtime trip only lists later stops -> vehicle has passed A0344
        val rt = mapOf("t1" to tu("t1", stu("A0999", time = now + 60)))
        val res = DepartureMerger.merge(listOf(sched("t1", r82, "A0344", 1)), rt, stops, emptyMap(), now, 3600)
        assertTrue(res.isEmpty())
    }

    @Test
    fun dropsSkippedStopsAndFlagsCanceled() {
        val rt = mapOf(
            "t1" to tu("t1", stu("A0344", time = now + 60, skipped = true)),
            "t2" to tu("t2", canceled = true),
        )
        val res = DepartureMerger.merge(
            listOf(sched("t1", r82, "A0344", 1), sched("t2", r82, "A0344", 10)), rt, stops, emptyMap(), now, 3600,
        )
        assertEquals(1, res.size)
        assertTrue(res[0].canceled)
        assertTrue(DepartureMerger.groupByLine(res).isEmpty())
    }

    @Test
    fun addsDelayedTripsMissingFromScheduleWindow() {
        val rt = mapOf("late" to tu("late", stu("TM0344", time = now + 4 * 60)))
        val ids = DepartureMerger.rtOnlyTripIds(rt, stops, emptySet())
        assertEquals(setOf("late"), ids)
        val res = DepartureMerger.merge(emptyList(), rt, stops, mapOf("late" to TripInfo("late", r5, "Княжево")), now, 3600)
        assertEquals("late", res.single().trip.tripId)
        assertTrue(res.single().isLive)
    }

    @Test
    fun filtersPastAndBeyondHorizonAndSorts() {
        val s = listOf(
            sched("a", r82, "A0344", -5),
            sched("b", r82, "A0344", 30),
            sched("c", r5, "TM0344", 2),
            sched("d", r5, "TM0344", 200),
        )
        val res = DepartureMerger.merge(s, emptyMap(), stops, emptyMap(), now, 3600)
        assertEquals(listOf("c", "b"), res.map { it.trip.tripId })
    }

    @Test
    fun groupsByLineAndHeadsign() {
        val s = listOf(
            sched("a", r82, "A0344", 3, "Център"),
            sched("b", r82, "A0344", 13, "Център"),
            sched("c", r82, "A0344", 8, "Младост"),
            sched("d", r5, "TM0344", 1, "Княжево"),
        )
        val groups = DepartureMerger.groupByLine(DepartureMerger.merge(s, null, stops, emptyMap(), now, 3600))
        assertEquals(listOf("5", "82", "82"), groups.map { it.route.shortName })
        assertEquals(listOf("Княжево", "Център", "Младост"), groups.map { it.headsign })
        assertEquals(2, groups[1].departures.size)
    }

    @Test
    fun gtfsTimeParsing() {
        assertEquals(12 * 3600 + 36 * 60, TimeUtil.parseGtfsTime("12:36:00"))
        assertEquals(28 * 3600 + 54 * 60, TimeUtil.parseGtfsTime("28:54:00"))
        assertEquals(5 * 3600 + 7, TimeUtil.parseGtfsTime(" 5:00:07"))
        assertEquals(-1, TimeUtil.parseGtfsTime(""))
        assertEquals(-1, TimeUtil.parseGtfsTime("ab:cd:ef"))
    }

    @Test
    fun serviceDayStartHandlesDst() {
        // 29 March 2026: clocks go forward in Sofia; service day start is noon - 12h = 23:00 previous day local
        val d = LocalDate.of(2026, 3, 29)
        val noon = d.atTime(12, 0).atZone(SOFIA_ZONE).toEpochSecond()
        assertEquals(noon - 12 * 3600, TimeUtil.serviceDayStart(d))
        assertEquals(20261202, TimeUtil.dateInt(LocalDate.of(2026, 12, 2)))
        assertEquals(LocalDate.of(2027, 1, 5), TimeUtil.parseDateInt(20270105))
    }

    @Test
    fun transliteratesBulgarian() {
        assertEquals("serdika", Translit.toLatin("СЕРДИКА"))
        assertEquals("zh.k. mladost-1", Translit.toLatin("Ж.К. МЛАДОСТ-1"))
        assertEquals("lyulin shtastie", Translit.toLatin("Люлин Щастие"))
    }

    @Test
    fun routeSortKeyOrdersModesAndNumbers() {
        val list = listOf(
            RouteInfo(1, "A", "260", "", Mode.BUS, 0, 0),
            RouteInfo(2, "B", "9", "", Mode.BUS, 0, 0),
            RouteInfo(3, "C", "M1", "", Mode.METRO, 0, 0),
            RouteInfo(4, "D", "6A", "", Mode.TRAM, 0, 0),
        )
        assertEquals(listOf("M1", "6A", "9", "260"), list.sortedBy { it.sortKey }.map { it.shortName })
    }
}
