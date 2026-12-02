@file:OptIn(ExperimentalMaterial3Api::class)

package bg.sofiatransit.ui

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import bg.sofiatransit.R
import bg.sofiatransit.data.Repository
import bg.sofiatransit.data.RouteInfo
import bg.sofiatransit.data.StopGroup
import bg.sofiatransit.data.StopRef
import bg.sofiatransit.data.VehicleOnMap
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/** Methods called from the map page (on the WebView's JavaBridge thread). */
class MapBridge(
    private val readyCb: () -> Unit,
    private val moveCb: (DoubleArray) -> Unit,
    private val stopCb: (String) -> Unit,
    private val lineCb: (Int, String) -> Unit,
) {
    private val main = Handler(Looper.getMainLooper())

    @JavascriptInterface fun onReady() { main.post { readyCb() } }
    @JavascriptInterface fun onMove(s: Double, w: Double, n: Double, e: Double, zoom: Int) {
        main.post { moveCb(doubleArrayOf(s, w, n, e, zoom.toDouble())) }
    }
    @JavascriptInterface fun openStop(key: String) { main.post { stopCb(key) } }
    @JavascriptInterface fun openLine(routeId: Int, headsign: String) { main.post { lineCb(routeId, headsign) } }
}

private fun hex(c: Long) = String.format("#%06X", c and 0xFFFFFF)

private fun loadMapHtml(ctx: Context): String {
    fun asset(p: String) = ctx.assets.open(p).bufferedReader().use { it.readText() }
    return asset("map/index.html")
        .replace("/*LEAFLET_CSS*/", asset("map/leaflet.css"))
        .replace("/*LEAFLET_JS*/", asset("map/leaflet.js"))
}

private fun stopsJson(stops: List<StopGroup>): String = JSONArray().apply {
    stops.forEach { s ->
        put(JSONObject().put("g", s.key).put("n", s.name).put("c", s.code).put("la", s.lat).put("lo", s.lon).put("metro", s.isMetro))
    }
}.toString()

private fun routeStopsJson(stops: List<StopRef>): String = JSONArray().apply {
    stops.distinctBy { it.group }.forEach { s ->
        put(JSONObject().put("g", s.group).put("n", s.name).put("c", s.code).put("la", s.lat).put("lo", s.lon).put("metro", s.gtfsId.startsWith("M")))
    }
}.toString()

private fun vehiclesJson(list: List<VehicleOnMap>, now: Long): String = JSONArray().apply {
    list.forEach { v ->
        val r = v.route
        val o = JSONObject()
            .put("la", v.position.lat).put("lo", v.position.lon)
            .put("b", if (v.position.bearing >= 0) v.position.bearing.toDouble() else -1.0)
            .put("s", r?.shortName ?: v.position.routeId)
            .put("m", r?.mode?.title ?: "")
            .put("h", v.headsign)
            .put("c", r?.let { hex(it.color) } ?: "#555555")
            .put("tc", r?.let { hex(it.textColor) } ?: "#FFFFFF")
            .put("r", r?.id ?: 0)
        if (v.position.timestamp > 0) o.put("age", (now - v.position.timestamp).coerceAtLeast(0))
        put(o)
    }
}.toString()

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun MapScreen(repo: Repository, nav: Navigator, routeId: Int?, focusStop: String?, showBack: Boolean) {
    val ctx = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    var web by remember { mutableStateOf<WebView?>(null) }
    var ready by remember { mutableStateOf(false) }
    var bounds by remember { mutableStateOf<DoubleArray?>(null) }
    var route by remember { mutableStateOf<RouteInfo?>(null) }
    var vehicles by remember { mutableStateOf<List<VehicleOnMap>>(emptyList()) }
    var status by remember { mutableStateOf<String?>(null) }
    val html = remember { loadMapHtml(ctx) }
    val currentNav by rememberUpdatedState(nav)

    fun js(code: String) { web?.evaluateJavascript(code, null) }

    fun showMe(center: Boolean) {
        scope.launch {
            val loc = LocationHelper.current(ctx)
            if (loc == null) { status = "Location not available"; return@launch }
            js("setMe(${loc.latitude}, ${loc.longitude});")
            if (center) js("centerOn(${loc.latitude}, ${loc.longitude}, 16);")
        }
    }

    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { res ->
        if (res.values.any { it }) showMe(true)
    }

    // initial view
    LaunchedEffect(ready) {
        if (!ready) return@LaunchedEffect
        when {
            routeId != null -> {
                route = repo.route(routeId)
                val patterns = repo.routePatterns(routeId)
                val r = route
                if (patterns.isNotEmpty() && r != null) {
                    val lines = JSONArray()
                    patterns.take(2).forEach { p ->
                        lines.put(JSONArray().apply { p.stops.forEach { s -> put(JSONArray().put(s.lat).put(s.lon)) } })
                    }
                    js("setRoute($lines, '${hex(r.color)}');")
                    val all = patterns.take(2).flatMap { it.stops }
                    js("setStops(${routeStopsJson(all)});")
                    js("fitTo(${all.minOf { it.lat }}, ${all.minOf { it.lon }}, ${all.maxOf { it.lat }}, ${all.maxOf { it.lon }});")
                }
            }
            focusStop != null -> {
                repo.stopGroup(focusStop)?.let { g -> js("centerOn(${g.lat}, ${g.lon}, 17);") }
            }
            LocationHelper.hasPermission(ctx) -> showMe(true)
        }
    }

    // stops for the visible area (general map only)
    LaunchedEffect(bounds, ready) {
        val b = bounds ?: return@LaunchedEffect
        if (!ready || routeId != null) return@LaunchedEffect
        if (b[4] >= 15) {
            js("setStops(${stopsJson(repo.stopsInBounds(b[0], b[1], b[2], b[3]))});")
        } else {
            js("setStops([]);")
        }
    }

    // live vehicles
    LaunchedEffect(ready) {
        if (!ready) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                val res = runCatching { repo.vehicles() }
                res.onSuccess { list ->
                    vehicles = if (routeId != null) list.filter { it.route?.id == routeId } else list
                    status = null
                }.onFailure { status = "No connection to live data" }
                delay(15_000)
            }
        }
    }
    LaunchedEffect(vehicles, bounds, ready) {
        if (!ready) return@LaunchedEffect
        val b = bounds
        val visible = if (routeId != null || b == null) vehicles else {
            val padLat = (b[2] - b[0]) * 0.2
            val padLon = (b[3] - b[1]) * 0.2
            if (b[4] < 12) emptyList() else vehicles.filter {
                it.position.lat in (b[0] - padLat)..(b[2] + padLat) && it.position.lon in (b[1] - padLon)..(b[3] + padLon)
            }
        }
        js("setVehicles(${vehiclesJson(visible, nowEpoch())});")
        if (routeId == null && b != null && b[4] < 12) status = "Zoom in to see vehicles"
        else if (status == "Zoom in to see vehicles") status = null
    }

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = {
                    if (showBack) IconButton(onClick = { nav.pop() }) { Icon(painterResource(R.drawable.ic_back), "Back") }
                },
                title = {
                    val r = route
                    if (r != null) Text("${r.mode.title} ${r.shortName}") else Text("Map")
                },
            )
        },
        floatingActionButton = {
            FloatingActionButton(onClick = {
                if (LocationHelper.hasPermission(ctx)) showMe(true) else permLauncher.launch(LocationHelper.PERMISSIONS)
            }) { Icon(painterResource(R.drawable.ic_my_location), "My location") }
        },
    ) { pad ->
        Box(Modifier.fillMaxSize().padding(top = pad.calculateTopPadding())) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { c ->
                    WebView(c).apply {
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.userAgentString = settings.userAgentString + " SofiaTransit/1.0"
                        webViewClient = WebViewClient()
                        addJavascriptInterface(
                            MapBridge(
                                readyCb = { ready = true },
                                moveCb = { bounds = it },
                                stopCb = { currentNav.push(Screen.Stop(it)) },
                                lineCb = { id, h -> currentNav.push(Screen.Line(id, h.ifEmpty { null })) },
                            ),
                            "Android",
                        )
                        loadDataWithBaseURL("https://sofiatransit.app/map/", html, "text/html", "utf-8", null)
                        web = this
                    }
                },
                onRelease = { it.destroy() },
            )
            status?.let {
                Surface(
                    Modifier.align(Alignment.TopCenter).padding(8.dp),
                    shape = MaterialTheme.shapes.small,
                    color = MaterialTheme.colorScheme.inverseSurface,
                ) {
                    Text(it, Modifier.padding(horizontal = 10.dp, vertical = 6.dp), color = MaterialTheme.colorScheme.inverseOnSurface, style = MaterialTheme.typography.labelMedium)
                }
            }
        }
    }
}
