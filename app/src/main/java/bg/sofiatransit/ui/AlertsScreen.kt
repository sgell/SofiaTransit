@file:OptIn(ExperimentalMaterial3Api::class)

package bg.sofiatransit.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import bg.sofiatransit.R
import bg.sofiatransit.data.Repository
import bg.sofiatransit.data.RouteInfo
import bg.sofiatransit.data.ServiceAlert

@Composable
fun AlertsScreen(repo: Repository) {
    var alerts by remember { mutableStateOf<List<ServiceAlert>?>(null) }
    var routes by remember { mutableStateOf<Map<String, RouteInfo>>(emptyMap()) }
    var error by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(false) }
    var reload by remember { mutableIntStateOf(0) }
    var query by rememberSaveable { mutableStateOf("") }

    LaunchedEffect(reload) {
        loading = true
        routes = repo.routes().associateBy { it.gtfsId }
        val res = runCatching { repo.alerts() }
        alerts = res.getOrNull() ?: alerts
        error = res.isFailure
        loading = false
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Alerts") },
                actions = { IconButton(onClick = { reload++ }) { Icon(painterResource(R.drawable.ic_refresh), "Refresh") } },
            )
        },
    ) { pad ->
        Column(Modifier.fillMaxSize().padding(top = pad.calculateTopPadding())) {
            if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                placeholder = { Text("Filter by line number") },
                leadingIcon = { Icon(painterResource(R.drawable.ic_search), null) },
                singleLine = true,
            )
            val list = alerts
            when {
                list == null && error -> CenteredMessage("Could not load alerts. Check your connection.")
                list == null -> CenteredMessage("Loading…")
                else -> {
                    val q = query.trim()
                    val shown = list
                        .map { a -> a to a.routeIds.mapNotNull { routes[it] }.sortedBy { it.sortKey } }
                        .filter { (a, rs) -> q.isEmpty() || rs.any { it.shortName.equals(q, true) } || a.header.contains(q, true) }
                        .sortedByDescending { (a, _) -> a.periods.maxOfOrNull { it.first } ?: 0L }
                    LazyColumn(Modifier.fillMaxSize()) {
                        if (shown.isEmpty()) item { EmptyMessage("No active alerts") }
                        items(shown, key = { it.first.id }) { (a, rs) -> AlertCard(a, rs) }
                    }
                }
            }
        }
    }
}
