package bg.sofiatransit.data

import java.time.LocalDate
import java.time.ZoneId

val SOFIA_ZONE: ZoneId = ZoneId.of("Europe/Sofia")

enum class Mode(val bit: Int, val title: String, val sortOrder: Int) {
    METRO(8, "Metro", 0),
    TRAM(4, "Tram", 1),
    TROLLEY(2, "Trolleybus", 2),
    BUS(1, "Bus", 3);

    companion object {
        fun fromRouteType(type: Int, routeId: String): Mode = when (type) {
            1 -> METRO
            0 -> TRAM
            11 -> TROLLEY
            else -> if (routeId.startsWith("TB")) TROLLEY else BUS
        }

        /** Stop ids in the Sofia feed are prefixed by mode: A=bus, TB=trolley, TM=tram, M=metro. */
        fun fromStopId(stopId: String): Mode = when {
            stopId.startsWith("TB") -> TROLLEY
            stopId.startsWith("TM") -> TRAM
            stopId.startsWith("M") -> METRO
            else -> BUS
        }

        fun fromMask(mask: Int): List<Mode> = entries.filter { mask and it.bit != 0 }.sortedBy { it.sortOrder }
    }
}

data class RouteInfo(
    val id: Int,
    val gtfsId: String,
    val shortName: String,
    val longName: String,
    val mode: Mode,
    val color: Long,
    val textColor: Long,
) {
    /** Sort: mode, then numeric part of the line number, then text. */
    val sortKey: String
        get() {
            val num = shortName.takeWhile { it.isDigit() }.toIntOrNull() ?: 9999
            return "%d%05d%s".format(mode.sortOrder, num, shortName)
        }
}

data class StopGroup(
    val key: String,
    val code: String,
    val name: String,
    val lat: Double,
    val lon: Double,
    val modes: Int,
    val distanceMeters: Double? = null,
) {
    val isMetro: Boolean get() = modes == Mode.METRO.bit
}

data class StopRef(val gtfsId: String, val group: String, val name: String, val code: String, val lat: Double, val lon: Double)

data class RoutePattern(val headsign: String, val tripCount: Int, val stops: List<StopRef>)

data class TripInfo(val tripId: String, val route: RouteInfo, val headsign: String)

data class ScheduledDeparture(
    val trip: TripInfo,
    val stopId: String,
    /** epoch seconds */
    val scheduled: Long,
)

data class Departure(
    val trip: TripInfo,
    val scheduled: Long,
    /** realtime prediction (epoch seconds) or null when only the timetable is known */
    val predicted: Long?,
    val canceled: Boolean,
) {
    val time: Long get() = predicted ?: scheduled
    val isLive: Boolean get() = predicted != null
}

data class LineDepartures(val route: RouteInfo, val headsign: String, val departures: List<Departure>)

data class VehicleOnMap(
    val position: VehiclePosition,
    val route: RouteInfo?,
    val headsign: String,
)

data class DataInfo(val importedAt: Long, val windowStart: Int, val windowEnd: Int, val feedVersion: String)

/** Official Bulgarian streamlined transliteration (used so stops can be searched in Latin). */
object Translit {
    private val map = mapOf(
        'а' to "a", 'б' to "b", 'в' to "v", 'г' to "g", 'д' to "d", 'е' to "e", 'ж' to "zh", 'з' to "z",
        'и' to "i", 'й' to "y", 'к' to "k", 'л' to "l", 'м' to "m", 'н' to "n", 'о' to "o", 'п' to "p",
        'р' to "r", 'с' to "s", 'т' to "t", 'у' to "u", 'ф' to "f", 'х' to "h", 'ц' to "ts", 'ч' to "ch",
        'ш' to "sh", 'щ' to "sht", 'ъ' to "a", 'ь' to "y", 'ю' to "yu", 'я' to "ya",
    )

    fun toLatin(s: String): String = buildString(s.length + 8) {
        for (c in s.lowercase()) append(map[c] ?: c.toString())
    }
}

object TimeUtil {
    /** "HH:MM:SS" (hours may exceed 24) -> seconds, or -1 when malformed. */
    fun parseGtfsTime(s: String): Int {
        val a = s.trim()
        val c1 = a.indexOf(':')
        val c2 = a.indexOf(':', c1 + 1)
        if (c1 <= 0 || c2 <= c1) return -1
        val h = a.substring(0, c1).toIntOrNull() ?: return -1
        val m = a.substring(c1 + 1, c2).toIntOrNull() ?: return -1
        val sec = a.substring(c2 + 1).toIntOrNull() ?: return -1
        return h * 3600 + m * 60 + sec
    }

    fun dateInt(d: LocalDate): Int = d.year * 10000 + d.monthValue * 100 + d.dayOfMonth

    fun parseDateInt(v: Int): LocalDate = LocalDate.of(v / 10000, (v / 100) % 100, v % 100)

    /** GTFS service day reference: noon minus 12h (correct across DST changes). */
    fun serviceDayStart(d: LocalDate): Long = d.atTime(12, 0).atZone(SOFIA_ZONE).toEpochSecond() - 12 * 3600

    fun today(nowEpoch: Long): LocalDate =
        java.time.Instant.ofEpochSecond(nowEpoch).atZone(SOFIA_ZONE).toLocalDate()
}
