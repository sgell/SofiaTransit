package bg.sofiatransit.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import bg.sofiatransit.R
import bg.sofiatransit.data.DataState
import bg.sofiatransit.data.Repository
import bg.sofiatransit.data.TimeUtil

sealed interface Screen {
    data class Stop(val key: String) : Screen
    data class Line(val routeId: Int, val headsign: String? = null) : Screen
    data class Map(val routeId: Int? = null, val focusStop: String? = null) : Screen
}

enum class Tab(val title: String, val icon: Int) {
    STOPS("Stops", R.drawable.ic_place),
    LINES("Lines", R.drawable.ic_bus),
    MAP("Map", R.drawable.ic_map),
    ALERTS("Alerts", R.drawable.ic_warning),
}

class Navigator {
    val stack = mutableStateListOf<Screen>()
    fun push(s: Screen) { stack.add(s) }
    fun pop(): Boolean = if (stack.isNotEmpty()) { stack.removeAt(stack.lastIndex); true } else false
}

@Composable
fun AppRoot(repo: Repository) {
    val state by repo.state.collectAsStateWithLifecycle()
    val progress by repo.progress.collectAsStateWithLifecycle()
    val error by repo.importError.collectAsStateWithLifecycle()

    when (state) {
        DataState.Loading -> ImportScreen(null, null) {}
        DataState.Missing -> ImportScreen(progress, error) { repo.startImport() }
        is DataState.Ready -> MainUi(repo, progress, error)
    }
}

@Composable
private fun MainUi(repo: Repository, progress: bg.sofiatransit.data.ImportProgress?, error: String?) {
    val nav = remember { Navigator() }
    var tab by rememberSaveable { mutableStateOf(Tab.STOPS) }
    var showInfo by remember { mutableStateOf(false) }

    BackHandler(enabled = nav.stack.isNotEmpty()) { nav.pop() }
    BackHandler(enabled = nav.stack.isEmpty() && tab != Tab.STOPS) { tab = Tab.STOPS }

    val top = nav.stack.lastOrNull()
    Column(Modifier.fillMaxSize()) {
        Box(Modifier.weight(1f)) {
            when (top) {
                is Screen.Stop -> StopScreen(repo, top.key, nav)
                is Screen.Line -> LineScreen(repo, top.routeId, top.headsign, nav)
                is Screen.Map -> MapScreen(repo, nav, top.routeId, top.focusStop, showBack = true)
                null -> Scaffold(
                    bottomBar = {
                        NavigationBar {
                            Tab.entries.forEach { t ->
                                NavigationBarItem(
                                    selected = t == tab,
                                    onClick = { tab = t },
                                    icon = { Icon(painterResource(t.icon), null) },
                                    label = { Text(t.title) },
                                )
                            }
                        }
                    },
                ) { pad ->
                    Box(Modifier.padding(bottom = pad.calculateBottomPadding())) {
                        when (tab) {
                            Tab.STOPS -> StopsScreen(repo, nav, onInfo = { showInfo = true })
                            Tab.LINES -> LinesScreen(repo, nav)
                            Tab.MAP -> MapScreen(repo, nav, null, null, showBack = false)
                            Tab.ALERTS -> AlertsScreen(repo)
                        }
                    }
                }
            }
        }
    }

    if (progress != null) {
        // background timetable refresh
        Box(Modifier.fillMaxWidth().statusBarsPadding()) {
            LinearProgressIndicator(
                progress = { progress.fraction ?: 0f },
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }

    if (showInfo) {
        val st by repo.state.collectAsStateWithLifecycle()
        val info = (st as? DataState.Ready)?.info
        AlertDialog(
            onDismissRequest = { showInfo = false },
            confirmButton = {
                TextButton(onClick = { repo.startImport(); showInfo = false }, enabled = progress == null) {
                    Text(if (progress == null) "Update timetables" else "Updating…")
                }
            },
            dismissButton = { TextButton(onClick = { showInfo = false }) { Text("Close") } },
            title = { Text("About") },
            text = {
                Column {
                    if (info != null) {
                        Text("Timetables downloaded: ${dateTime(info.importedAt)}")
                        Text("Valid until: ${TimeUtil.parseDateInt(info.windowEnd).let { "${it.dayOfMonth}.${"%02d".format(it.monthValue)}.${it.year}" }}")
                    }
                    if (error != null) Text("Last error: $error", color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 8.dp))
                    Text(
                        "Data: Sofia Urban Mobility Center / Sofia Municipality (GTFS, CC BY 4.0). " +
                            "Map: © OpenStreetMap contributors, Leaflet.\n\n" +
                            "Timetables update automatically every 5 days. Live data refreshes " +
                            "only while a departure board or the map is on screen.",
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(top = 12.dp),
                    )
                }
            },
        )
    }
}
