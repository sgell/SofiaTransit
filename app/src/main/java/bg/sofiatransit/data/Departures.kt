package bg.sofiatransit.data

/**
 * Combines the static timetable with GTFS-RT trip updates for one stop (group of stop ids).
 * Pure function so it can be unit tested.
 *
 * Rules:
 *  - trip without realtime data -> scheduled time
 *  - trip with realtime update for this stop -> predicted time (absolute time, or schedule + delay)
 *  - trip with realtime updates that no longer include this stop -> vehicle already passed, dropped
 *  - skipped stop -> dropped; canceled trip -> kept but flagged
 *  - realtime trips for this stop missing from the scheduled window (big delays) are added via [rtOnlyTrips]
 */
object DepartureMerger {

    fun merge(
        scheduled: List<ScheduledDeparture>,
        tripUpdates: Map<String, TripUpdate>?,
        stopIds: Set<String>,
        rtOnlyTrips: Map<String, TripInfo>,
        now: Long,
        horizonSeconds: Long,
        graceSeconds: Long = 30,
    ): List<Departure> {
        val out = ArrayList<Departure>()
        val seen = HashSet<String>()

        for (s in scheduled) {
            val key = s.trip.tripId + "|" + s.stopId
            if (!seen.add(key)) continue
            val tu = tripUpdates?.get(s.trip.tripId)
            if (tu == null) {
                out.add(Departure(s.trip, s.scheduled, null, false))
                continue
            }
            if (tu.canceled) {
                out.add(Departure(s.trip, s.scheduled, null, true))
                continue
            }
            val u = tu.stopUpdates.firstOrNull { it.stopId == s.stopId }
            if (u == null) {
                if (tu.stopUpdates.isNotEmpty()) continue // already passed this stop
                val d = tu.delay
                out.add(Departure(s.trip, s.scheduled, if (d != null) s.scheduled + d else null, false))
                continue
            }
            if (u.skipped) continue
            val predicted = when {
                u.time > 0 -> u.time
                u.delay != null -> s.scheduled + u.delay!!
                tu.delay != null -> s.scheduled + tu.delay
                else -> null
            }
            out.add(Departure(s.trip, s.scheduled, predicted, false))
        }

        if (tripUpdates != null) {
            for ((tripId, info) in rtOnlyTrips) {
                val tu = tripUpdates[tripId] ?: continue
                if (tu.canceled) continue
                for (u in tu.stopUpdates) {
                    if (u.stopId !in stopIds || u.skipped || u.time <= 0) continue
                    if (!seen.add(tripId + "|" + u.stopId)) continue
                    out.add(Departure(info, u.time, u.time, false))
                }
            }
        }

        return out
            .filter { it.time >= now - graceSeconds && it.time <= now + horizonSeconds }
            .sortedBy { it.time }
    }

    /** Trip ids from realtime data that serve one of [stopIds] but are not in [scheduledTripIds]. */
    fun rtOnlyTripIds(tripUpdates: Map<String, TripUpdate>, stopIds: Set<String>, scheduledTripIds: Set<String>): Set<String> {
        val res = HashSet<String>()
        for ((id, tu) in tripUpdates) {
            if (id in scheduledTripIds) continue
            if (tu.stopUpdates.any { it.stopId in stopIds }) res.add(id)
        }
        return res
    }

    fun groupByLine(deps: List<Departure>, perLine: Int = 3): List<LineDepartures> =
        deps.filter { !it.canceled }
            .groupBy { it.trip.route.id to it.trip.headsign }
            .map { (k, v) -> LineDepartures(v.first().trip.route, k.second, v.sortedBy { it.time }.take(perLine)) }
            .sortedBy { it.departures.first().time }
}
