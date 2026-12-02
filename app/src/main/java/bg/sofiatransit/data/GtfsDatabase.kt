package bg.sofiatransit.data

import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import java.io.File
import java.time.LocalDate
import kotlin.math.cos
import kotlin.math.sqrt

/** Read-only access to the imported timetable. */
class GtfsDatabase private constructor(private val db: SQLiteDatabase) {

    companion object {
        const val SCHEMA_VERSION = 2 // 2 = English names

        val SCHEMA = listOf(
            "CREATE TABLE meta(key TEXT PRIMARY KEY, value TEXT)",
            "CREATE TABLE routes(id INTEGER PRIMARY KEY, gtfs_id TEXT NOT NULL, short TEXT, long TEXT, type INTEGER, color TEXT, text_color TEXT)",
            "CREATE TABLE stops(id INTEGER PRIMARY KEY, gtfs_id TEXT NOT NULL, grp TEXT NOT NULL, lat REAL, lon REAL)",
            "CREATE TABLE stop_groups(grp TEXT PRIMARY KEY, code TEXT, name TEXT, search TEXT, lat REAL, lon REAL, modes INTEGER)",
            "CREATE TABLE trips(id INTEGER PRIMARY KEY, gtfs_id TEXT NOT NULL, route INTEGER, service INTEGER, headsign TEXT)",
            "CREATE TABLE service_dates(date INTEGER, service INTEGER, PRIMARY KEY(date, service)) WITHOUT ROWID",
            "CREATE TABLE stop_times(trip INTEGER, seq INTEGER, stop INTEGER, dep INTEGER, PRIMARY KEY(trip, seq)) WITHOUT ROWID",
        )

        val INDEXES = listOf(
            "CREATE UNIQUE INDEX routes_gtfs ON routes(gtfs_id)",
            "CREATE UNIQUE INDEX stops_gtfs ON stops(gtfs_id)",
            "CREATE INDEX stops_grp ON stops(grp)",
            "CREATE UNIQUE INDEX trips_gtfs ON trips(gtfs_id)",
            "CREATE INDEX trips_route ON trips(route)",
            "CREATE INDEX st_stop_dep ON stop_times(stop, dep)",
        )

        fun open(file: File): GtfsDatabase? {
            if (!file.exists()) return null
            return try {
                val db = SQLiteDatabase.openDatabase(
                    file.path, null,
                    SQLiteDatabase.OPEN_READONLY or SQLiteDatabase.NO_LOCALIZED_COLLATORS,
                )
                val g = GtfsDatabase(db)
                if (g.meta("schema")?.toIntOrNull() != SCHEMA_VERSION || g.meta("complete") != "1") {
                    db.close(); null
                } else g
            } catch (e: Exception) {
                null
            }
        }
    }

    private val routeCache: Map<Int, RouteInfo> by lazy { loadRoutes().associateBy { it.id } }
    private val routeByGtfs: Map<String, RouteInfo> by lazy { routeCache.values.associateBy { it.gtfsId } }

    fun close() = db.close()

    fun meta(key: String): String? =
        db.rawQuery("SELECT value FROM meta WHERE key=?", arrayOf(key)).use { if (it.moveToFirst()) it.getString(0) else null }

    fun info(): DataInfo = DataInfo(
        importedAt = meta("imported_at")?.toLongOrNull() ?: 0,
        windowStart = meta("window_start")?.toIntOrNull() ?: 0,
        windowEnd = meta("window_end")?.toIntOrNull() ?: 0,
        feedVersion = meta("feed_version") ?: "",
    )

    // ---------- routes ----------

    private fun parseColor(hex: String?, fallback: Long): Long {
        val h = hex?.trim()?.removePrefix("#") ?: return fallback
        if (h.length != 6) return fallback
        return h.toLongOrNull(16)?.let { 0xFF000000 or it } ?: fallback
    }

    private fun loadRoutes(): List<RouteInfo> =
        db.rawQuery("SELECT id, gtfs_id, short, long, type, color, text_color FROM routes", null).use { c ->
            val out = ArrayList<RouteInfo>()
            while (c.moveToNext()) {
                val gtfs = c.getString(1)
                val mode = Mode.fromRouteType(c.getInt(4), gtfs)
                out.add(
                    RouteInfo(
                        id = c.getInt(0),
                        gtfsId = gtfs,
                        shortName = c.getString(2) ?: "",
                        longName = c.getString(3) ?: "",
                        mode = mode,
                        color = parseColor(c.getString(5), defaultColor(mode)),
                        textColor = parseColor(c.getString(6), 0xFFFFFFFF),
                    ),
                )
            }
            out
        }

    private fun defaultColor(mode: Mode): Long = when (mode) {
        Mode.BUS -> 0xFFBE1E2D
        Mode.TROLLEY -> 0xFF27AAE1
        Mode.TRAM -> 0xFFF7941D
        Mode.METRO -> 0xFF0B6E4F
    }

    fun routes(): List<RouteInfo> = routeCache.values.sortedBy { it.sortKey }
    fun route(id: Int): RouteInfo? = routeCache[id]
    fun routeByGtfsId(gtfsId: String): RouteInfo? = routeByGtfs[gtfsId]

    // ---------- stops ----------

    private fun Cursor.toGroup(distance: Double? = null) = StopGroup(
        key = getString(0), code = getString(1) ?: "", name = getString(2) ?: "",
        lat = getDouble(3), lon = getDouble(4), modes = getInt(5), distanceMeters = distance,
    )

    fun searchStops(query: String, limit: Int = 60): List<StopGroup> {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return emptyList()
        val like = "%" + q.replace("%", "").replace("_", "") + "%"
        // exact code match first, then name prefix, then contains
        return db.rawQuery(
            """SELECT grp, code, name, lat, lon, modes FROM stop_groups
               WHERE search LIKE ? OR code = ?
               ORDER BY (code = ?) DESC, (search LIKE ?) DESC, name LIMIT ?""",
            arrayOf(like, q, q, "$q%", limit.toString()),
        ).use { c -> buildList { while (c.moveToNext()) add(c.toGroup()) } }
    }

    fun stopGroup(key: String): StopGroup? =
        db.rawQuery("SELECT grp, code, name, lat, lon, modes FROM stop_groups WHERE grp=?", arrayOf(key))
            .use { if (it.moveToFirst()) it.toGroup() else null }

    fun stopGroups(keys: Collection<String>): List<StopGroup> = keys.mapNotNull { stopGroup(it) }

    fun nearbyStops(lat: Double, lon: Double, radiusMeters: Double = 800.0, limit: Int = 30): List<StopGroup> {
        val dLat = radiusMeters / 111_320.0
        val dLon = radiusMeters / (111_320.0 * cos(Math.toRadians(lat)))
        return db.rawQuery(
            "SELECT grp, code, name, lat, lon, modes FROM stop_groups WHERE lat BETWEEN ? AND ? AND lon BETWEEN ? AND ?",
            arrayOf((lat - dLat).toString(), (lat + dLat).toString(), (lon - dLon).toString(), (lon + dLon).toString()),
        ).use { c ->
            buildList {
                while (c.moveToNext()) {
                    val d = distanceMeters(lat, lon, c.getDouble(3), c.getDouble(4))
                    if (d <= radiusMeters) add(c.toGroup(d))
                }
            }
        }.sortedBy { it.distanceMeters }.take(limit)
    }

    fun stopsInBounds(south: Double, west: Double, north: Double, east: Double, limit: Int = 400): List<StopGroup> =
        db.rawQuery(
            "SELECT grp, code, name, lat, lon, modes FROM stop_groups WHERE lat BETWEEN ? AND ? AND lon BETWEEN ? AND ? LIMIT ?",
            arrayOf(south.toString(), north.toString(), west.toString(), east.toString(), limit.toString()),
        ).use { c -> buildList { while (c.moveToNext()) add(c.toGroup()) } }

    /** gtfs stop id -> internal id for all stops in a group */
    fun stopIdsInGroup(group: String): Map<String, Int> =
        db.rawQuery("SELECT gtfs_id, id FROM stops WHERE grp=?", arrayOf(group)).use { c ->
            buildMap { while (c.moveToNext()) put(c.getString(0), c.getInt(1)) }
        }

    /** Lines that serve the stop group (for the stop header). */
    fun routesAtGroup(group: String): List<RouteInfo> =
        db.rawQuery(
            """SELECT DISTINCT t.route FROM stops s
               JOIN stop_times st ON st.stop = s.id
               JOIN trips t ON t.id = st.trip
               WHERE s.grp = ?""",
            arrayOf(group),
        ).use { c -> buildList { while (c.moveToNext()) routeCache[c.getInt(0)]?.let { add(it) } } }
            .sortedBy { it.sortKey }

    // ---------- departures ----------

    fun scheduledDepartures(group: String, now: Long, horizonSeconds: Long): Pair<List<ScheduledDeparture>, Set<String>> {
        val stops = stopIdsInGroup(group)
        if (stops.isEmpty()) return emptyList<ScheduledDeparture>() to emptySet()
        val gtfsById = stops.entries.associate { (k, v) -> v to k }
        val placeholders = stops.values.joinToString(",")
        val today = TimeUtil.today(now)
        val out = ArrayList<ScheduledDeparture>()
        for (offset in 0L downTo -1L) {
            val day: LocalDate = today.plusDays(offset)
            val dayStart = TimeUtil.serviceDayStart(day)
            val from = now - dayStart - 120
            val to = now - dayStart + horizonSeconds
            if (to < 0) continue
            db.rawQuery(
                """SELECT st.dep, st.stop, t.gtfs_id, t.headsign, t.route
                   FROM stop_times st
                   JOIN trips t ON t.id = st.trip
                   WHERE st.stop IN ($placeholders) AND st.dep BETWEEN ? AND ?
                     AND t.service IN (SELECT service FROM service_dates WHERE date = ?)
                     AND EXISTS (SELECT 1 FROM stop_times n WHERE n.trip = st.trip AND n.seq > st.seq)
                   ORDER BY st.dep LIMIT 500""",
                arrayOf(from.toString(), to.toString(), TimeUtil.dateInt(day).toString()),
            ).use { c ->
                while (c.moveToNext()) {
                    val route = routeCache[c.getInt(4)] ?: continue
                    out.add(
                        ScheduledDeparture(
                            trip = TripInfo(c.getString(2), route, c.getString(3) ?: ""),
                            stopId = gtfsById[c.getInt(1)] ?: continue,
                            scheduled = dayStart + c.getLong(0),
                        ),
                    )
                }
            }
        }
        return out to stops.keys
    }

    /** Trip info for gtfs trip ids (batched). */
    fun tripInfos(tripIds: Collection<String>): Map<String, TripInfo> {
        val res = HashMap<String, TripInfo>()
        tripIds.chunked(400).forEach { chunk ->
            val ph = chunk.joinToString(",") { "?" }
            db.rawQuery("SELECT gtfs_id, headsign, route FROM trips WHERE gtfs_id IN ($ph)", chunk.toTypedArray()).use { c ->
                while (c.moveToNext()) {
                    val r = routeCache[c.getInt(2)] ?: continue
                    res[c.getString(0)] = TripInfo(c.getString(0), r, c.getString(1) ?: "")
                }
            }
        }
        return res
    }

    // ---------- route patterns ----------

    fun routePatterns(routeId: Int): List<RoutePattern> {
        class T(val id: Int, val headsign: String, val n: Int)
        val trips = db.rawQuery(
            "SELECT t.id, t.headsign, (SELECT COUNT(*) FROM stop_times s WHERE s.trip = t.id) FROM trips t WHERE t.route = ?",
            arrayOf(routeId.toString()),
        ).use { c -> buildList { while (c.moveToNext()) add(T(c.getInt(0), c.getString(1) ?: "", c.getInt(2))) } }
            .filter { it.n > 1 }

        return trips.groupBy { it.headsign }
            .map { (headsign, list) ->
                // most common stop count = the "regular" variant; ties -> longer one
                val bestN = list.groupingBy { it.n }.eachCount()
                    .maxWith(compareBy<Map.Entry<Int, Int>> { it.value }.thenBy { it.key }).key
                val rep = list.first { it.n == bestN }
                RoutePattern(headsign, list.size, patternStops(rep.id))
            }
            .sortedByDescending { it.tripCount }
    }

    private fun patternStops(tripId: Int): List<StopRef> =
        db.rawQuery(
            """SELECT s.gtfs_id, s.grp, g.name, g.code, s.lat, s.lon FROM stop_times st
               JOIN stops s ON s.id = st.stop
               LEFT JOIN stop_groups g ON g.grp = s.grp
               WHERE st.trip = ? ORDER BY st.seq""",
            arrayOf(tripId.toString()),
        ).use { c ->
            buildList {
                while (c.moveToNext()) {
                    add(StopRef(c.getString(0), c.getString(1), c.getString(2) ?: c.getString(0), c.getString(3) ?: "", c.getDouble(4), c.getDouble(5)))
                }
            }
        }
}

fun distanceMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
    val x = Math.toRadians(lon2 - lon1) * cos(Math.toRadians((lat1 + lat2) / 2))
    val y = Math.toRadians(lat2 - lat1)
    return sqrt(x * x + y * y) * 6_371_000.0
}
