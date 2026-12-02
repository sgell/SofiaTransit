package bg.sofiatransit.data

import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/**
 * Optional check against real downloaded GTFS-RT files.
 * Run with: SOFIA_RT_DIR=/path/with/sofia_rt_*.pb ./gradlew testDebugUnitTest
 */
class RealFeedTest {
    private val dir = System.getenv("SOFIA_RT_DIR")?.let { File(it) }

    private fun load(name: String): RealtimeFeed {
        val f = File(dir, "sofia_rt_$name.pb")
        assumeTrue("no $f", f.isFile)
        return GtfsRealtimeParser.parse(f.readBytes())
    }

    @Test
    fun tripUpdates() {
        assumeTrue(dir != null)
        val feed = load("trip-updates")
        val tus = feed.tripUpdates
        println("trip updates: ${tus.size}, stop updates: ${tus.sumOf { it.stopUpdates.size }}")
        assertTrue(tus.size > 100)
        assertTrue(tus.all { it.tripId.isNotEmpty() })
        val withTimes = tus.flatMap { it.stopUpdates }.count { it.time > feed.timestamp - 3600 && it.time < feed.timestamp + 6 * 3600 }
        val total = tus.sumOf { it.stopUpdates.size }
        println("stop updates with plausible absolute times: $withTimes / $total")
        assertTrue(withTimes > total * 0.9)
        assertTrue(tus.flatMap { it.stopUpdates }.all { it.stopId.isNotEmpty() })
    }

    @Test
    fun vehicles() {
        assumeTrue(dir != null)
        val v = load("vehicle-positions").vehicles
        println("vehicles: ${v.size}; sample: ${v.first()}")
        assertTrue(v.size > 50)
        assertTrue(v.count { it.lat in 42.4..42.95 && it.lon in 23.0..23.7 } > v.size * 0.95)
    }

    @Test
    fun alerts() {
        assumeTrue(dir != null)
        val a = load("alerts").alerts
        println("alerts: ${a.size}; first header: ${a.firstOrNull()?.header}")
        assertTrue(a.isNotEmpty())
        assertTrue(a.count { it.header.isNotBlank() || it.description.isNotBlank() } == a.size)
    }
}
