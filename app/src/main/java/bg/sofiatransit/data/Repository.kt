package bg.sofiatransit.data

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.locks.ReentrantReadWriteLock
import kotlin.concurrent.read
import kotlin.concurrent.write

sealed interface DataState {
    data object Loading : DataState
    data object Missing : DataState
    data class Ready(val info: DataInfo) : DataState
}

data class StopBoard(
    val departures: List<Departure>,
    val realtimeOk: Boolean,
    val alerts: List<ServiceAlert>,
)

class Repository(context: Context) {
    private val appContext = context.applicationContext
    private val dbFile = appContext.getDatabasePath("gtfs.db")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = ReentrantReadWriteLock()
    @Volatile private var db: GtfsDatabase? = null
    private var importJob: Job? = null

    val realtime = RealtimeClient()
    val favorites = Favorites(appContext)

    private val _state = MutableStateFlow<DataState>(DataState.Loading)
    val state: StateFlow<DataState> = _state

    private val _progress = MutableStateFlow<ImportProgress?>(null)
    val progress: StateFlow<ImportProgress?> = _progress

    private val _importError = MutableStateFlow<String?>(null)
    val importError: StateFlow<String?> = _importError

    init {
        scope.launch {
            val opened = GtfsDatabase.open(dbFile)
            lock.write { db = opened }
            if (opened == null) {
                _state.value = DataState.Missing
                startImport()
            } else {
                val info = opened.info()
                _state.value = DataState.Ready(info)
                if (isStale(info)) startImport()
            }
        }
    }

    private fun isStale(info: DataInfo): Boolean {
        val now = System.currentTimeMillis() / 1000
        val today = TimeUtil.dateInt(TimeUtil.today(now))
        val endsSoon = TimeUtil.parseDateInt(info.windowEnd).isBefore(TimeUtil.today(now).plusDays(10))
        return now - info.importedAt > 5 * 24 * 3600 || endsSoon || info.windowStart > today
    }

    /** (Re)download timetables. Safe to call repeatedly; runs at most once at a time. */
    @Synchronized
    fun startImport() {
        if (importJob?.isActive == true) return
        _importError.value = null
        _progress.value = ImportProgress("Preparing", 0f)
        importJob = scope.launch {
            try {
                val tmpTarget = appContext.getDatabasePath("gtfs_new.db")
                GtfsImporter(appContext.cacheDir).run(tmpTarget) { _progress.value = it }
                lock.write {
                    db?.close()
                    db = null
                    dbFile.delete()
                    tmpTarget.renameTo(dbFile)
                    db = GtfsDatabase.open(dbFile)
                }
                val opened = db
                _state.value = if (opened != null) DataState.Ready(opened.info()) else DataState.Missing
                if (opened == null) _importError.value = "The database could not be opened"
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Throwable) {
                _importError.value = when (e) {
                    is java.net.UnknownHostException, is java.net.ConnectException, is java.net.SocketTimeoutException ->
                        "Cannot reach the server. Check your internet connection and try again."
                    else -> e.message ?: e.javaClass.simpleName
                }
            } finally {
                _progress.value = null
            }
        }
    }

    private suspend fun <T> withDb(default: T, block: (GtfsDatabase) -> T): T = withContext(Dispatchers.IO) {
        lock.read { db?.let(block) ?: default }
    }

    // ----- static queries -----

    suspend fun searchStops(q: String) = withDb(emptyList()) { it.searchStops(q) }
    suspend fun nearbyStops(lat: Double, lon: Double) = withDb(emptyList()) { it.nearbyStops(lat, lon) }
    suspend fun stopsInBounds(s: Double, w: Double, n: Double, e: Double) = withDb(emptyList()) { it.stopsInBounds(s, w, n, e) }
    suspend fun stopGroup(key: String) = withDb(null) { it.stopGroup(key) }
    suspend fun stopGroups(keys: Collection<String>) = withDb(emptyList()) { it.stopGroups(keys) }
    suspend fun routesAtGroup(key: String) = withDb(emptyList()) { it.routesAtGroup(key) }
    suspend fun routes() = withDb(emptyList()) { it.routes() }
    suspend fun route(id: Int) = withDb(null) { it.route(id) }
    suspend fun routeByGtfsId(id: String) = withDb(null) { it.routeByGtfsId(id) }
    suspend fun routePatterns(routeId: Int) = withDb(emptyList()) { it.routePatterns(routeId) }

    // ----- realtime -----

    suspend fun stopBoard(group: String, horizonSeconds: Long = 3 * 3600): StopBoard {
        val now = System.currentTimeMillis() / 1000
        val (scheduled, stopIds) = withDb(emptyList<ScheduledDeparture>() to emptySet()) {
            it.scheduledDepartures(group, now, horizonSeconds)
        }
        val feed = runCatching { realtime.get(RealtimeClient.Feed.TRIP_UPDATES) }.getOrNull()
        val tuMap = feed?.tripUpdates?.associateBy { it.tripId }
        val rtOnly = if (tuMap != null) {
            val ids = DepartureMerger.rtOnlyTripIds(tuMap, stopIds, scheduled.mapTo(HashSet()) { it.trip.tripId })
            if (ids.isEmpty()) emptyMap() else withDb(emptyMap()) { it.tripInfos(ids) }
        } else emptyMap()
        val deps = DepartureMerger.merge(scheduled, tuMap, stopIds, rtOnly, now, horizonSeconds)

        val alerts = runCatching { realtime.get(RealtimeClient.Feed.ALERTS, 5 * 60_000) }.getOrNull()?.alerts.orEmpty()
        val routeIds = deps.mapTo(HashSet()) { it.trip.route.gtfsId }
        val relevant = alerts.filter { a -> a.isActive(now) && (a.stopIds.any { it in stopIds } || a.routeIds.any { it in routeIds }) }.distinctBy { it.id }
        return StopBoard(deps, feed != null, relevant)
    }

    suspend fun vehicles(): List<VehicleOnMap> {
        val feed = realtime.get(RealtimeClient.Feed.VEHICLES, 10_000)
        val trips = withDb(emptyMap()) { db -> db.tripInfos(feed.vehicles.map { it.tripId }.filter { it.isNotEmpty() }) }
        return withDb(emptyList()) { db ->
            feed.vehicles.filter { it.lat != 0.0 && it.lon != 0.0 }.map { v ->
                val t = trips[v.tripId]
                VehicleOnMap(v, t?.route ?: db.routeByGtfsId(v.routeId), t?.headsign ?: "")
            }
        }
    }

    suspend fun alerts(): List<ServiceAlert> {
        val now = System.currentTimeMillis() / 1000
        return realtime.get(RealtimeClient.Feed.ALERTS, 60_000).alerts.filter { it.isActive(now) }.distinctBy { it.id }
    }
}
