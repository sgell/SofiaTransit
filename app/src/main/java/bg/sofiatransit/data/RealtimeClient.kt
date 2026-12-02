package bg.sofiatransit.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** Fetches GTFS-RT feeds with a short in-memory cache so screens can poll freely. */
class RealtimeClient(private val ttlMillis: Long = 20_000) {

    enum class Feed(val path: String) {
        TRIP_UPDATES("trip-updates"),
        VEHICLES("vehicle-positions"),
        ALERTS("alerts"),
    }

    private class Entry(val at: Long, val feed: RealtimeFeed)

    private val cache = HashMap<Feed, Entry>()
    private val locks = Feed.entries.associateWith { Mutex() }

    suspend fun get(feed: Feed, maxAgeMillis: Long = ttlMillis): RealtimeFeed = locks.getValue(feed).withLock {
        val now = System.currentTimeMillis()
        cache[feed]?.let { if (now - it.at < maxAgeMillis) return@withLock it.feed }
        val parsed = withContext(Dispatchers.IO) { GtfsRealtimeParser.parse(download(BASE + feed.path)) }
        cache[feed] = Entry(System.currentTimeMillis(), parsed)
        parsed
    }

    /** Last successfully downloaded copy, even if stale. */
    fun cached(feed: Feed): RealtimeFeed? = cache[feed]?.feed

    private fun download(url: String): ByteArray {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 10_000
        conn.readTimeout = 20_000
        conn.setRequestProperty("User-Agent", "SofiaTransit-Android/1.0")
        // HttpURLConnection on Android requests gzip and decompresses transparently.
        try {
            if (conn.responseCode != 200) throw IOException("HTTP ${conn.responseCode}")
            return conn.inputStream.use { it.readBytes() }
        } finally {
            conn.disconnect()
        }
    }

    companion object {
        const val BASE = "https://gtfs.sofiatraffic.bg/api/v1/"
    }
}
