package bg.sofiatransit.data

import android.database.sqlite.SQLiteDatabase
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.ZipFile

data class ImportProgress(val stage: String, val fraction: Float?)

/**
 * Downloads the static GTFS zip and builds a compact SQLite database in [target].
 * Builds into a temp file first; [target] is only replaced on success.
 */
class GtfsImporter(private val cacheDir: File) {

    companion object {
        const val STATIC_URL = "https://gtfs.sofiatraffic.bg/api/v1/static"
        const val DAYS_BACK = 2L
        const val DAYS_AHEAD = 45L
    }

    suspend fun run(target: File, onProgress: (ImportProgress) -> Unit) {
        val zip = File(cacheDir, "gtfs.zip")
        download(zip, onProgress)
        currentCoroutineContext().ensureActive()
        val tmp = File(target.parentFile, target.name + ".tmp")
        deleteDb(tmp)
        try {
            build(zip, tmp, onProgress)
            deleteDb(target)
            if (!tmp.renameTo(target)) throw IOException("Could not save the database")
        } catch (e: Throwable) {
            deleteDb(tmp)
            throw e
        } finally {
            zip.delete()
        }
    }

    private fun deleteDb(f: File) {
        f.delete()
        File(f.path + "-journal").delete()
        File(f.path + "-wal").delete()
        File(f.path + "-shm").delete()
    }

    private suspend fun download(dest: File, onProgress: (ImportProgress) -> Unit) {
        val part = File(dest.path + ".part")
        val conn = URL(STATIC_URL).openConnection() as HttpURLConnection
        conn.connectTimeout = 20_000
        conn.readTimeout = 60_000
        conn.setRequestProperty("User-Agent", "SofiaTransit-Android/1.0")
        try {
            if (conn.responseCode != 200) throw IOException("Server returned code ${conn.responseCode}")
            val total = conn.contentLengthLong.takeIf { it > 0 } ?: 20_000_000L
            conn.inputStream.use { input ->
                part.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    var done = 0L
                    var lastReport = 0L
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        done += n
                        if (done - lastReport > 256 * 1024) {
                            lastReport = done
                            currentCoroutineContext().ensureActive()
                            onProgress(ImportProgress("Downloading timetables (${done / 1_000_000} MB)", (done.toFloat() / total).coerceAtMost(1f) * 0.35f))
                        }
                    }
                }
            }
        } finally {
            conn.disconnect()
        }
        dest.delete()
        if (!part.renameTo(dest)) throw IOException("Could not write the file")
    }

    private class CountingStream(input: InputStream) : FilterInputStream(input) {
        var count = 0L
        override fun read(): Int = super.read().also { if (it >= 0) count++ }
        override fun read(b: ByteArray, off: Int, len: Int): Int = super.read(b, off, len).also { if (it > 0) count += it }
    }

    private suspend fun build(zipFile: File, dbFile: File, onProgress: (ImportProgress) -> Unit) {
        dbFile.parentFile?.mkdirs()
        val db = SQLiteDatabase.openDatabase(
            dbFile.path, null,
            SQLiteDatabase.CREATE_IF_NECESSARY or SQLiteDatabase.OPEN_READWRITE or SQLiteDatabase.NO_LOCALIZED_COLLATORS,
        )
        try {
            db.rawQuery("PRAGMA journal_mode=OFF", null).use { it.moveToFirst() }
            db.execSQL("PRAGMA synchronous=OFF")
            GtfsDatabase.SCHEMA.forEach { db.execSQL(it) }

            ZipFile(zipFile).use { zip ->
                fun open(name: String): CountingStream {
                    val e = zip.getEntry(name) ?: throw IOException("$name is missing from the GTFS archive")
                    return CountingStream(zip.getInputStream(e))
                }
                fun size(name: String) = zip.getEntry(name)?.size?.takeIf { it > 0 } ?: 1L

                val tr = zip.getEntry("translations.txt")?.let { readTranslations(CountingStream(zip.getInputStream(it))) } ?: Translations()

                onProgress(ImportProgress("Processing lines", 0.36f))
                val routeIds = importRoutes(db, open("routes.txt"), tr.routeLongNames)

                onProgress(ImportProgress("Processing stops", 0.38f))
                val stopIds = importStops(db, open("stops.txt"), tr.stopNames)

                onProgress(ImportProgress("Processing trips", 0.40f))
                val (tripIds, serviceIds) = importTrips(db, open("trips.txt"), routeIds, tr.headsigns)

                onProgress(ImportProgress("Processing calendar", 0.44f))
                val window = importCalendar(db, zip.getEntry("calendar_dates.txt")?.let { CountingStream(zip.getInputStream(it)) }, serviceIds)

                val stSize = size("stop_times.txt")
                importStopTimes(db, open("stop_times.txt"), tripIds, stopIds) { read ->
                    onProgress(ImportProgress("Processing timetables", 0.48f + 0.40f * (read.toFloat() / stSize).coerceAtMost(1f)))
                }

                onProgress(ImportProgress("Indexing", 0.90f))
                GtfsDatabase.INDEXES.forEach { db.execSQL(it) }
                currentCoroutineContext().ensureActive()

                // hide stop groups no trip serves
                db.execSQL(
                    """DELETE FROM stop_groups WHERE grp NOT IN (
                         SELECT DISTINCT s.grp FROM stops s WHERE EXISTS (SELECT 1 FROM stop_times st WHERE st.stop = s.id))""",
                )
                db.execSQL("ANALYZE")

                val feedVersion = zip.getEntry("feed_info.txt")?.let { e ->
                    CsvReader(zip.getInputStream(e)).use { r -> r.next()?.at(r.col("feed_version")) }
                } ?: ""

                fun meta(k: String, v: String) = db.execSQL("INSERT OR REPLACE INTO meta(key, value) VALUES(?, ?)", arrayOf<Any?>(k, v))
                meta("schema", GtfsDatabase.SCHEMA_VERSION.toString())
                meta("imported_at", (System.currentTimeMillis() / 1000).toString())
                meta("window_start", window.first.toString())
                meta("window_end", window.second.toString())
                meta("feed_version", feedVersion)
                meta("complete", "1")
            }
        } finally {
            db.close()
        }
        onProgress(ImportProgress("Done", 1f))
    }

    private fun importRoutes(db: SQLiteDatabase, input: InputStream, longEn: Map<String, String>): Map<String, Int> {
        val ids = HashMap<String, Int>()
        CsvReader(input).use { r ->
            val cId = r.col("route_id"); val cShort = r.col("route_short_name"); val cLong = r.col("route_long_name")
            val cType = r.col("route_type"); val cColor = r.col("route_color"); val cText = r.col("route_text_color")
            db.beginTransaction()
            try {
                val st = db.compileStatement("INSERT INTO routes(id, gtfs_id, short, long, type, color, text_color) VALUES(?,?,?,?,?,?,?)")
                while (true) {
                    val row = r.next() ?: break
                    val gid = row.at(cId)
                    if (gid.isEmpty() || gid in ids) continue
                    val id = ids.size + 1
                    ids[gid] = id
                    st.clearBindings()
                    st.bindLong(1, id.toLong()); st.bindString(2, gid)
                    st.bindString(3, row.at(cShort)); st.bindString(4, english(row.at(cLong), longEn))
                    st.bindLong(5, row.at(cType).toLongOrNull() ?: 3)
                    st.bindString(6, row.at(cColor)); st.bindString(7, row.at(cText))
                    st.executeInsert()
                }
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        }
        return ids
    }

    private class Translations(
        val stopNames: Map<String, String> = emptyMap(),
        val headsigns: Map<String, String> = emptyMap(),
        val routeLongNames: Map<String, String> = emptyMap(),
    )

    /** English translations keyed by the original (Bulgarian) value. */
    private fun readTranslations(input: InputStream): Translations {
        val stops = HashMap<String, String>()
        val heads = HashMap<String, String>()
        val routes = HashMap<String, String>()
        CsvReader(input).use { r ->
            val cTable = r.col("table_name"); val cField = r.col("field_name"); val cLang = r.col("language")
            val cTr = r.col("translation"); val cValue = r.col("field_value")
            while (true) {
                val row = r.next() ?: break
                if (row.at(cLang) != "en" || row.at(cValue).isEmpty() || row.at(cTr).isBlank()) continue
                val target = when (row.at(cTable) to row.at(cField)) {
                    "stops" to "stop_name" -> stops
                    "trips" to "trip_headsign" -> heads
                    "routes" to "route_long_name" -> routes
                    else -> null
                }
                target?.put(row.at(cValue), row.at(cTr))
            }
        }
        return Translations(stops, heads, routes)
    }

    /** English name: official translation, otherwise Bulgarian transliteration. */
    private fun english(bg: String, map: Map<String, String>): String =
        if (bg.isEmpty()) bg else map[bg] ?: Translit.toLatin(bg).uppercase()

    private class GroupAcc(val code: String, var name: String, var lat: Double = 0.0, var lon: Double = 0.0, var n: Int = 0, var modes: Int = 0)

    private fun importStops(db: SQLiteDatabase, input: InputStream, enNames: Map<String, String>): Map<String, Int> {
        val ids = HashMap<String, Int>()
        val stationNames = HashMap<String, String>()
        val groups = LinkedHashMap<String, GroupAcc>()
        CsvReader(input).use { r ->
            val cId = r.col("stop_id"); val cCode = r.col("stop_code"); val cName = r.col("stop_name")
            val cLat = r.col("stop_lat"); val cLon = r.col("stop_lon"); val cType = r.col("location_type"); val cParent = r.col("parent_station")
            db.beginTransaction()
            try {
                val st = db.compileStatement("INSERT INTO stops(id, gtfs_id, grp, lat, lon) VALUES(?,?,?,?,?)")
                while (true) {
                    val row = r.next() ?: break
                    val gid = row.at(cId)
                    val type = row.at(cType).ifEmpty { "0" }
                    if (type == "1") { stationNames[gid] = row.at(cName); continue }
                    if (type != "0" || gid.isEmpty() || gid in ids) continue
                    val lat = row.at(cLat).toDoubleOrNull() ?: continue
                    val lon = row.at(cLon).toDoubleOrNull() ?: continue
                    val code = row.at(cCode)
                    val parent = row.at(cParent)
                    val grp = when {
                        parent.isNotEmpty() -> parent
                        code.isNotEmpty() -> code
                        else -> gid
                    }
                    val id = ids.size + 1
                    ids[gid] = id
                    st.clearBindings()
                    st.bindLong(1, id.toLong()); st.bindString(2, gid); st.bindString(3, grp)
                    st.bindDouble(4, lat); st.bindDouble(5, lon)
                    st.executeInsert()
                    val acc = groups.getOrPut(grp) { GroupAcc(if (parent.isNotEmpty()) "" else code, row.at(cName)) }
                    acc.lat += lat; acc.lon += lon; acc.n++
                    acc.modes = acc.modes or Mode.fromStopId(gid).bit
                }
                val gs = db.compileStatement("INSERT INTO stop_groups(grp, code, name, search, lat, lon, modes) VALUES(?,?,?,?,?,?,?)")
                for ((grp, a) in groups) {
                    val bgName = stationNames[grp]?.takeIf { it.isNotBlank() } ?: a.name
                    val name = enNames[bgName] ?: enNames[a.name] ?: english(bgName, emptyMap())
                    // search works with English, Bulgarian and transliterated names
                    val search = listOf(name, bgName, Translit.toLatin(bgName), a.code).joinToString(" ").lowercase()
                    gs.clearBindings()
                    gs.bindString(1, grp); gs.bindString(2, a.code); gs.bindString(3, name); gs.bindString(4, search)
                    gs.bindDouble(5, a.lat / a.n); gs.bindDouble(6, a.lon / a.n); gs.bindLong(7, a.modes.toLong())
                    gs.executeInsert()
                }
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        }
        return ids
    }

    private fun importTrips(
        db: SQLiteDatabase,
        input: InputStream,
        routeIds: Map<String, Int>,
        headsignsEn: Map<String, String>,
    ): Pair<Map<String, Int>, Map<String, Int>> {
        val ids = HashMap<String, Int>(40_000)
        val services = HashMap<String, Int>()
        CsvReader(input).use { r ->
            val cId = r.col("trip_id"); val cRoute = r.col("route_id"); val cService = r.col("service_id"); val cHead = r.col("trip_headsign")
            db.beginTransaction()
            try {
                val st = db.compileStatement("INSERT INTO trips(id, gtfs_id, route, service, headsign) VALUES(?,?,?,?,?)")
                while (true) {
                    val row = r.next() ?: break
                    val gid = row.at(cId)
                    val route = routeIds[row.at(cRoute)] ?: continue
                    if (gid.isEmpty() || gid in ids) continue
                    val svc = services.getOrPut(row.at(cService)) { services.size + 1 }
                    val id = ids.size + 1
                    ids[gid] = id
                    st.clearBindings()
                    st.bindLong(1, id.toLong()); st.bindString(2, gid); st.bindLong(3, route.toLong())
                    st.bindLong(4, svc.toLong()); st.bindString(5, english(row.at(cHead), headsignsEn))
                    st.executeInsert()
                }
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        }
        return ids to services
    }

    /** Imports calendar_dates for the active window. Returns (windowStart, windowEnd) as yyyymmdd. */
    private fun importCalendar(db: SQLiteDatabase, input: InputStream?, services: Map<String, Int>): Pair<Int, Int> {
        val today = TimeUtil.today(System.currentTimeMillis() / 1000)
        val from = TimeUtil.dateInt(today.minusDays(DAYS_BACK))
        val to = TimeUtil.dateInt(today.plusDays(DAYS_AHEAD))
        if (input == null) throw IOException("calendar_dates.txt is missing")
        var maxDate = from
        CsvReader(input).use { r ->
            val cService = r.col("service_id"); val cDate = r.col("date"); val cType = r.col("exception_type")
            val added = HashSet<Long>()
            val removed = HashSet<Long>()
            while (true) {
                val row = r.next() ?: break
                val date = row.at(cDate).toIntOrNull() ?: continue
                if (date < from || date > to) continue
                val svc = services[row.at(cService)] ?: continue
                val key = date.toLong() * 1_000_000 + svc
                if (row.at(cType) == "2") removed.add(key) else added.add(key)
                if (date > maxDate) maxDate = date
            }
            added.removeAll(removed)
            db.beginTransaction()
            try {
                val st = db.compileStatement("INSERT OR IGNORE INTO service_dates(date, service) VALUES(?,?)")
                for (k in added) {
                    st.clearBindings()
                    st.bindLong(1, k / 1_000_000); st.bindLong(2, k % 1_000_000)
                    st.executeInsert()
                }
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        }
        return from to maxDate
    }

    private suspend fun importStopTimes(
        db: SQLiteDatabase,
        input: CountingStream,
        tripIds: Map<String, Int>,
        stopIds: Map<String, Int>,
        progress: (Long) -> Unit,
    ) {
        CsvReader(input).use { r ->
            val cTrip = r.col("trip_id"); val cArr = r.col("arrival_time"); val cDep = r.col("departure_time")
            val cStop = r.col("stop_id"); val cSeq = r.col("stop_sequence")
            db.beginTransaction()
            try {
                val st = db.compileStatement("INSERT OR REPLACE INTO stop_times(trip, seq, stop, dep) VALUES(?,?,?,?)")
                var n = 0
                var lastTripKey = ""
                var lastTrip = -1
                while (true) {
                    val row = r.next() ?: break
                    val tk = row.at(cTrip)
                    if (tk != lastTripKey) {
                        lastTripKey = tk
                        lastTrip = tripIds[tk] ?: -1
                    }
                    if (lastTrip < 0) continue
                    val stop = stopIds[row.at(cStop)] ?: continue
                    val seq = row.at(cSeq).toIntOrNull() ?: continue
                    var t = TimeUtil.parseGtfsTime(row.at(cDep))
                    if (t < 0) t = TimeUtil.parseGtfsTime(row.at(cArr))
                    if (t < 0) continue
                    st.bindLong(1, lastTrip.toLong()); st.bindLong(2, seq.toLong())
                    st.bindLong(3, stop.toLong()); st.bindLong(4, t.toLong())
                    st.executeInsert()
                    if (++n % 20_000 == 0) {
                        currentCoroutineContext().ensureActive()
                        progress(input.count)
                    }
                }
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        }
    }
}
