package bg.sofiatransit.data

/** Times are Unix epoch seconds; 0 means "not provided". Delays are null when not provided. */
data class StopTimeUpdate(
    val stopId: String,
    val stopSequence: Int,
    val arrivalTime: Long,
    val departureTime: Long,
    val arrivalDelay: Int?,
    val departureDelay: Int?,
    val skipped: Boolean,
) {
    /** Best predicted time at this stop (departure preferred), 0 if only delays are known. */
    val time: Long get() = if (departureTime > 0) departureTime else arrivalTime
    val delay: Int? get() = departureDelay ?: arrivalDelay
}

data class TripUpdate(
    val tripId: String,
    val routeId: String,
    val vehicleId: String,
    val canceled: Boolean,
    val delay: Int?,
    val timestamp: Long,
    val stopUpdates: List<StopTimeUpdate>,
)

data class VehiclePosition(
    val tripId: String,
    val routeId: String,
    val lat: Double,
    val lon: Double,
    val bearing: Float,
    val vehicleId: String,
    val label: String,
    val stopId: String,
    /** 0 = INCOMING_AT, 1 = STOPPED_AT, 2 = IN_TRANSIT_TO */
    val status: Int,
    val timestamp: Long,
)

data class ServiceAlert(
    val id: String,
    val header: String,
    val description: String,
    val url: String,
    val routeIds: Set<String>,
    val stopIds: Set<String>,
    /** start/end epoch seconds, 0 = open-ended */
    val periods: List<Pair<Long, Long>>,
    val effect: Int,
) {
    fun isActive(now: Long): Boolean =
        periods.isEmpty() || periods.any { (s, e) -> (s == 0L || s <= now) && (e == 0L || e >= now) }
}

class RealtimeFeed(
    val timestamp: Long,
    val tripUpdates: List<TripUpdate>,
    val vehicles: List<VehiclePosition>,
    val alerts: List<ServiceAlert>,
)

/** Decoder for the GTFS Realtime FeedMessage (gtfs-realtime.proto v2). */
object GtfsRealtimeParser {

    fun parse(bytes: ByteArray, preferredLang: String = "en"): RealtimeFeed {
        val r = ProtoReader(bytes)
        var ts = 0L
        val tus = ArrayList<TripUpdate>()
        val vps = ArrayList<VehiclePosition>()
        val alerts = ArrayList<ServiceAlert>()
        while (r.next()) {
            when {
                r.field == 1 && r.wireType == 2 -> ts = parseHeader(r.readMessage())
                r.field == 2 && r.wireType == 2 -> parseEntity(r.readMessage(), tus, vps, alerts, preferredLang)
                else -> r.skip()
            }
        }
        return RealtimeFeed(ts, tus, vps, alerts)
    }

    private fun parseHeader(r: ProtoReader): Long {
        var ts = 0L
        while (r.next()) if (r.field == 3 && r.wireType == 0) ts = r.readLong() else r.skip()
        return ts
    }

    private fun parseEntity(
        r: ProtoReader,
        tus: MutableList<TripUpdate>,
        vps: MutableList<VehiclePosition>,
        alerts: MutableList<ServiceAlert>,
        lang: String,
    ) {
        var id = ""
        var deleted = false
        var tu: TripUpdate? = null
        var vp: VehiclePosition? = null
        var al: ServiceAlert? = null
        while (r.next()) {
            when {
                r.field == 1 && r.wireType == 2 -> id = r.readString()
                r.field == 2 && r.wireType == 0 -> deleted = r.readBool()
                r.field == 3 && r.wireType == 2 -> tu = parseTripUpdate(r.readMessage())
                r.field == 4 && r.wireType == 2 -> vp = parseVehicle(r.readMessage())
                r.field == 5 && r.wireType == 2 -> al = parseAlert(id, r.readMessage(), lang)
                else -> r.skip()
            }
        }
        if (deleted) return
        tu?.let { tus.add(it) }
        vp?.let { vps.add(it) }
        al?.let { alerts.add(it.copy(id = id)) }
    }

    private class TripDesc(val tripId: String, val routeId: String, val scheduleRelationship: Int)

    private fun parseTripDesc(r: ProtoReader): TripDesc {
        var trip = ""
        var route = ""
        var rel = 0
        while (r.next()) {
            when {
                r.field == 1 && r.wireType == 2 -> trip = r.readString()
                r.field == 4 && r.wireType == 0 -> rel = r.readInt()
                r.field == 5 && r.wireType == 2 -> route = r.readString()
                else -> r.skip()
            }
        }
        return TripDesc(trip, route, rel)
    }

    private fun parseVehicleDesc(r: ProtoReader): Pair<String, String> {
        var id = ""
        var label = ""
        while (r.next()) {
            when {
                r.field == 1 && r.wireType == 2 -> id = r.readString()
                r.field == 2 && r.wireType == 2 -> label = r.readString()
                else -> r.skip()
            }
        }
        return id to label
    }

    private fun parseTripUpdate(r: ProtoReader): TripUpdate {
        var trip = TripDesc("", "", 0)
        var vehicle = ""
        var ts = 0L
        var delay: Int? = null
        val stus = ArrayList<StopTimeUpdate>()
        while (r.next()) {
            when {
                r.field == 1 && r.wireType == 2 -> trip = parseTripDesc(r.readMessage())
                r.field == 2 && r.wireType == 2 -> stus.add(parseStopTimeUpdate(r.readMessage()))
                r.field == 3 && r.wireType == 2 -> vehicle = parseVehicleDesc(r.readMessage()).first
                r.field == 4 && r.wireType == 0 -> ts = r.readLong()
                r.field == 5 && r.wireType == 0 -> delay = r.readInt()
                else -> r.skip()
            }
        }
        return TripUpdate(trip.tripId, trip.routeId, vehicle, trip.scheduleRelationship == 3, delay, ts, stus)
    }

    private class Event(val time: Long, val delay: Int?)

    private fun parseEvent(r: ProtoReader): Event {
        var time = 0L
        var delay: Int? = null
        while (r.next()) {
            when {
                r.field == 1 && r.wireType == 0 -> delay = r.readInt()
                r.field == 2 && r.wireType == 0 -> time = r.readLong()
                else -> r.skip()
            }
        }
        return Event(time, delay)
    }

    private fun parseStopTimeUpdate(r: ProtoReader): StopTimeUpdate {
        var seq = -1
        var stop = ""
        var arr: Event? = null
        var dep: Event? = null
        var rel = 0
        while (r.next()) {
            when {
                r.field == 1 && r.wireType == 0 -> seq = r.readInt()
                r.field == 2 && r.wireType == 2 -> arr = parseEvent(r.readMessage())
                r.field == 3 && r.wireType == 2 -> dep = parseEvent(r.readMessage())
                r.field == 4 && r.wireType == 2 -> stop = r.readString()
                r.field == 5 && r.wireType == 0 -> rel = r.readInt()
                else -> r.skip()
            }
        }
        return StopTimeUpdate(
            stopId = stop,
            stopSequence = seq,
            arrivalTime = arr?.time ?: 0,
            departureTime = dep?.time ?: 0,
            arrivalDelay = arr?.delay,
            departureDelay = dep?.delay,
            skipped = rel == 1,
        )
    }

    private fun parseVehicle(r: ProtoReader): VehiclePosition {
        var trip = TripDesc("", "", 0)
        var lat = 0.0
        var lon = 0.0
        var bearing = -1f
        var vehicle = "" to ""
        var stop = ""
        var status = 2
        var ts = 0L
        while (r.next()) {
            when {
                r.field == 1 && r.wireType == 2 -> trip = parseTripDesc(r.readMessage())
                r.field == 2 && r.wireType == 2 -> {
                    val p = r.readMessage()
                    while (p.next()) {
                        when {
                            p.field == 1 && p.wireType == 5 -> lat = p.readFloat().toDouble()
                            p.field == 2 && p.wireType == 5 -> lon = p.readFloat().toDouble()
                            p.field == 3 && p.wireType == 5 -> bearing = p.readFloat()
                            else -> p.skip()
                        }
                    }
                }
                r.field == 4 && r.wireType == 0 -> status = r.readInt()
                r.field == 5 && r.wireType == 0 -> ts = r.readLong()
                r.field == 7 && r.wireType == 2 -> stop = r.readString()
                r.field == 8 && r.wireType == 2 -> vehicle = parseVehicleDesc(r.readMessage())
                else -> r.skip()
            }
        }
        return VehiclePosition(trip.tripId, trip.routeId, lat, lon, bearing, vehicle.first, vehicle.second, stop, status, ts)
    }

    private fun parseTranslated(r: ProtoReader, lang: String): String {
        var best = ""
        var bestIsPreferred = false
        while (r.next()) {
            if (r.field == 1 && r.wireType == 2) {
                val t = r.readMessage()
                var text = ""
                var l = ""
                while (t.next()) {
                    when {
                        t.field == 1 && t.wireType == 2 -> text = t.readString()
                        t.field == 2 && t.wireType == 2 -> l = t.readString()
                        else -> t.skip()
                    }
                }
                val preferred = l.equals(lang, ignoreCase = true)
                // empty translations are ignored so a blank English text never hides the Bulgarian one
                if (text.isNotBlank() && (best.isEmpty() || (preferred && !bestIsPreferred))) {
                    best = text
                    bestIsPreferred = preferred
                }
            } else {
                r.skip()
            }
        }
        return best
    }

    private fun parseAlert(id: String, r: ProtoReader, lang: String): ServiceAlert {
        val periods = ArrayList<Pair<Long, Long>>()
        val routes = HashSet<String>()
        val stops = HashSet<String>()
        var header = ""
        var desc = ""
        var url = ""
        var effect = 0
        while (r.next()) {
            when {
                r.field == 1 && r.wireType == 2 -> {
                    val t = r.readMessage()
                    var s = 0L
                    var e = 0L
                    while (t.next()) {
                        when {
                            t.field == 1 && t.wireType == 0 -> s = t.readLong()
                            t.field == 2 && t.wireType == 0 -> e = t.readLong()
                            else -> t.skip()
                        }
                    }
                    periods.add(s to e)
                }
                r.field == 5 && r.wireType == 2 -> {
                    val sel = r.readMessage()
                    while (sel.next()) {
                        when {
                            sel.field == 2 && sel.wireType == 2 -> routes.add(sel.readString())
                            sel.field == 4 && sel.wireType == 2 -> {
                                val td = parseTripDesc(sel.readMessage())
                                if (td.routeId.isNotEmpty()) routes.add(td.routeId)
                            }
                            sel.field == 5 && sel.wireType == 2 -> stops.add(sel.readString())
                            else -> sel.skip()
                        }
                    }
                }
                r.field == 7 && r.wireType == 0 -> effect = r.readInt()
                r.field == 8 && r.wireType == 2 -> url = parseTranslated(r.readMessage(), lang)
                r.field == 10 && r.wireType == 2 -> header = parseTranslated(r.readMessage(), lang)
                r.field == 11 && r.wireType == 2 -> desc = parseTranslated(r.readMessage(), lang)
                else -> r.skip()
            }
        }
        return ServiceAlert(id, header, desc, url, routes, stops, periods, effect)
    }
}
