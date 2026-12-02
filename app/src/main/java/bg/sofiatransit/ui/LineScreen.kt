@file:OptIn(ExperimentalMaterial3Api::class)

package bg.sofiatransit.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import bg.sofiatransit.R
import bg.sofiatransit.data.Repository
import bg.sofiatransit.data.RouteInfo
import bg.sofiatransit.data.RoutePattern
import bg.sofiatransit.data.ServiceAlert
import bg.sofiatransit.data.VehicleOnMap
import kotlinx.coroutines.delay

@Composable
fun LineScreen(repo: Repository, routeId: Int, initialHeadsign: String?, nav: Navigator) {
    val lifecycle = LocalLifecycleOwner.current
    var route by remember { mutableStateOf<RouteInfo?>(null) }
    var patterns by remember { mutableStateOf<List<RoutePattern>?>(null) }
    var selected by remember { mutableIntStateOf(0) }
    var vehicles by remember { mutableStateOf<List<VehicleOnMap>>(emptyList()) }
    var alerts by remember { mutableStateOf<List<ServiceAlert>>(emptyList()) }

    LaunchedEffect(routeId) {
        route = repo.route(routeId)
        val p = repo.routePatterns(routeId)
        patterns = p
        if (initialHeadsign != null) {
            val idx = p.indexOfFirst { it.headsign == initialHeadsign }
            if (idx >= 0) selected = idx
        }
        val gid = route?.gtfsId
        alerts = runCatching { repo.alerts() }.getOrDefault(emptyList()).filter { gid != null && gid in it.routeIds }
    }
    LaunchedEffect(routeId) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                val gid = route?.gtfsId
                if (gid != null) {
                    runCatching { repo.vehicles() }.getOrNull()?.let { all -> vehicles = all.filter { it.position.routeId == gid || it.route?.id == routeId } }
                }
                delay(if (gid == null) 500 else 20_000)
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = { IconButton(onClick = { nav.pop() }) { Icon(painterResource(R.drawable.ic_back), "Back") } },
                title = {
                    route?.let { r ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            RouteBadge(r)
                            Spacer(Modifier.width(10.dp))
                            Text(r.mode.title, style = MaterialTheme.typography.titleMedium)
                        }
                    }
                },
                actions = {
                    IconButton(onClick = { nav.push(Screen.Map(routeId = routeId)) }) { Icon(painterResource(R.drawable.ic_map), "Line map") }
                },
            )
        },
    ) { pad ->
        Column(Modifier.fillMaxSize().padding(pad)) {
            val ps = patterns
            when {
                ps == null -> CenteredMessage("Loading…")
                ps.isEmpty() -> CenteredMessage("No route data")
                else -> {
                    val sel = selected.coerceIn(0, ps.lastIndex)
                    if (ps.size > 1) {
                        PrimaryScrollableTabRow(selectedTabIndex = sel, edgePadding = 8.dp) {
                            ps.forEachIndexed { i, p ->
                                Tab(selected = i == sel, onClick = { selected = i }, text = { Text("→ " + p.headsign, maxLines = 1) })
                            }
                        }
                    }
                    val pattern = ps[sel]
                    val atStop = vehicles.groupBy { it.position.stopId }
                    val color = route?.let { Color(it.color) } ?: MaterialTheme.colorScheme.primary
                    LazyColumn(Modifier.fillMaxSize()) {
                        item {
                            Text(
                                "${vehicles.size} " + (if (vehicles.size == 1) "vehicle" else "vehicles") + " running on this line",
                                style = MaterialTheme.typography.labelMedium,
                                color = if (vehicles.isNotEmpty()) LiveGreen else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                            )
                        }
                        alerts.forEach { a -> item(key = "a" + a.id) { AlertCard(a, emptyList()) } }
                        itemsIndexed(pattern.stops, key = { i, s -> "$i-${s.gtfsId}" }) { i, s ->
                            val here = atStop[s.gtfsId].orEmpty()
                            StopTimelineRow(
                                name = s.name,
                                code = s.code,
                                first = i == 0,
                                last = i == pattern.stops.lastIndex,
                                color = color,
                                vehicles = here,
                                onClick = { nav.push(Screen.Stop(s.group)) },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StopTimelineRow(
    name: String,
    code: String,
    first: Boolean,
    last: Boolean,
    color: Color,
    vehicles: List<VehicleOnMap>,
    onClick: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().height(IntrinsicSize.Min).clickable(onClick = onClick).padding(start = 16.dp, end = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(24.dp).fillMaxHeight(), contentAlignment = Alignment.Center) {
            Column(Modifier.fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.width(4.dp).weight(1f).background(if (first) Color.Transparent else color))
                Box(Modifier.width(4.dp).weight(1f).background(if (last) Color.Transparent else color))
            }
            val big = first || last
            Box(
                Modifier.size(if (big) 16.dp else 12.dp).clip(CircleShape).background(color)
                    .padding(3.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surface),
            )
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f).padding(vertical = 10.dp)) {
            Text(
                name,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = if (first || last) FontWeight.Bold else FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (code.isNotEmpty()) {
                Text(code, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (vehicles.isNotEmpty()) {
            val stopped = vehicles.any { it.position.status == 1 }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(painterResource(R.drawable.ic_bus), null, tint = LiveGreen, modifier = Modifier.size(20.dp))
                Text(
                    (if (vehicles.size > 1) "${vehicles.size}× " else "") + if (stopped) "at stop" else "arriving",
                    style = MaterialTheme.typography.labelSmall,
                    color = LiveGreen,
                )
            }
        }
    }
}
