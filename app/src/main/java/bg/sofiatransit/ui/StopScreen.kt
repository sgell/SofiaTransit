@file:OptIn(ExperimentalMaterial3Api::class)

package bg.sofiatransit.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import bg.sofiatransit.R
import bg.sofiatransit.data.Departure
import bg.sofiatransit.data.DepartureMerger
import bg.sofiatransit.data.Repository
import bg.sofiatransit.data.RouteInfo
import bg.sofiatransit.data.StopBoard
import bg.sofiatransit.data.StopGroup
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun StopScreen(repo: Repository, key: String, nav: Navigator) {
    val lifecycle = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    var stop by remember { mutableStateOf<StopGroup?>(null) }
    var lines by remember { mutableStateOf<List<RouteInfo>>(emptyList()) }
    var board by remember { mutableStateOf<StopBoard?>(null) }
    var loading by remember { mutableStateOf(false) }
    var updatedAt by remember { mutableLongStateOf(0L) }
    var now by remember { mutableLongStateOf(nowEpoch()) }
    var chronological by rememberSaveable { mutableStateOf(false) }
    val favs by repo.favorites.items.collectAsStateWithLifecycle()
    val allRoutes = remember { HashMap<String, RouteInfo>() }

    suspend fun load() {
        loading = true
        val b = runCatching { repo.stopBoard(key) }.getOrNull()
        if (b != null) { board = b; updatedAt = nowEpoch() }
        loading = false
    }

    LaunchedEffect(key) {
        stop = repo.stopGroup(key)
        lines = repo.routesAtGroup(key)
        repo.routes().forEach { allRoutes[it.gtfsId] = it }
    }
    LaunchedEffect(key) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                load()
                delay(30_000)
            }
        }
    }
    LaunchedEffect(Unit) {
        while (true) { now = nowEpoch(); delay(10_000) }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = { IconButton(onClick = { nav.pop() }) { Icon(painterResource(R.drawable.ic_back), "Back") } },
                title = {
                    Column {
                        Text(stop?.name ?: "", maxLines = 1, overflow = TextOverflow.Ellipsis)
                        stop?.let {
                            Text(
                                if (it.isMetro) "Metro station" else "Stop ${it.code}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                },
                actions = {
                    IconButton(onClick = { scope.launch { load() } }) { Icon(painterResource(R.drawable.ic_refresh), "Refresh") }
                    IconButton(onClick = { nav.push(Screen.Map(focusStop = key)) }) { Icon(painterResource(R.drawable.ic_map), "Map") }
                    val fav = key in favs
                    IconButton(onClick = { repo.favorites.toggle(key) }) {
                        Icon(
                            painterResource(if (fav) R.drawable.ic_star else R.drawable.ic_star_border),
                            if (fav) "Remove from favourites" else "Add to favourites",
                            tint = if (fav) Color(0xFFF2B01E) else MaterialTheme.colorScheme.onSurface,
                        )
                    }
                },
            )
        },
    ) { pad ->
        Column(Modifier.fillMaxSize().padding(pad)) {
            if (loading) LinearProgressIndicator(Modifier.fillMaxWidth()) else Spacer(Modifier.size(4.dp))
            LazyColumn(Modifier.fillMaxSize()) {
                if (lines.isNotEmpty()) {
                    item {
                        Row(
                            Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            lines.forEach { r -> RouteBadge(r, Modifier.clickable { nav.push(Screen.Line(r.id)) }) }
                        }
                    }
                }
                val b = board
                if (b != null) {
                    items(b.alerts, key = { "a" + it.id }) { a ->
                        AlertCard(a, a.routeIds.mapNotNull { allRoutes[it] }.filter { it in lines })
                    }
                    item {
                        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                            FilterChip(selected = !chronological, onClick = { chronological = false }, label = { Text("By line") })
                            Spacer(Modifier.width(8.dp))
                            FilterChip(selected = chronological, onClick = { chronological = true }, label = { Text("By time") })
                            Spacer(Modifier.weight(1f))
                            if (updatedAt > 0) {
                                Text(
                                    if (b.realtimeOk) "live · ${clock(updatedAt)}" else "timetable only",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (b.realtimeOk) LiveGreen else MaterialTheme.colorScheme.error,
                                )
                            }
                        }
                    }
                    if (b.departures.isEmpty()) {
                        item { EmptyMessage("No departures in the next 3 hours.") }
                    } else if (chronological) {
                        items(b.departures.take(80)) { d ->
                            ChronoRow(d, now) { nav.push(Screen.Line(d.trip.route.id, d.trip.headsign)) }
                            HorizontalDivider()
                        }
                    } else {
                        val groups = DepartureMerger.groupByLine(b.departures)
                        items(groups, key = { "g" + it.route.id + it.headsign }) { g ->
                            Row(
                                Modifier.fillMaxWidth().clickable { nav.push(Screen.Line(g.route.id, g.headsign)) }
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                RouteBadge(g.route, minWidth = 52.dp)
                                Spacer(Modifier.width(12.dp))
                                Column(Modifier.weight(1f)) {
                                    Text("→ ${g.headsign}", style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.padding(top = 2.dp)) {
                                        g.departures.forEachIndexed { i, d -> TimeLabel(d, now, primary = i == 0) }
                                    }
                                }
                            }
                            HorizontalDivider()
                        }
                    }
                    item {
                        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                            LiveDot()
                            Text(" live prediction    ", style = MaterialTheme.typography.labelSmall)
                            Text("grey = scheduled", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                } else if (!loading) {
                    item { EmptyMessage("Could not load. Check your connection.") }
                }
            }
        }
    }
}

@Composable
private fun LiveDot() {
    Box(Modifier.size(7.dp).clip(CircleShape).background(LiveGreen))
}

@Composable
private fun TimeLabel(d: Departure, now: Long, primary: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (d.isLive) { LiveDot(); Spacer(Modifier.width(3.dp)) }
        Text(
            relativeTime(d.time, now),
            style = if (primary) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodyMedium,
            fontWeight = if (primary) FontWeight.Bold else FontWeight.Normal,
            color = if (d.isLive) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun ChronoRow(d: Departure, now: Long, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RouteBadge(d.trip.route, minWidth = 52.dp)
        Spacer(Modifier.width(12.dp))
        Text("→ ${d.trip.headsign}", Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        Column(horizontalAlignment = Alignment.End) {
            if (d.canceled) {
                Text(clock(d.scheduled), textDecoration = TextDecoration.LineThrough, color = MaterialTheme.colorScheme.error)
                Text("cancelled", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
            } else {
                TimeLabel(d, now, primary = true)
                val delayMin = d.predicted?.let { (it - d.scheduled) / 60 } ?: 0
                val extra = when {
                    delayMin >= 2 -> "$delayMin min late"
                    delayMin <= -2 -> "${-delayMin} min early"
                    else -> clock(d.time)
                }
                Text(extra, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
