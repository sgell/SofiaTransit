@file:OptIn(ExperimentalMaterial3Api::class)

package bg.sofiatransit.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import bg.sofiatransit.R
import bg.sofiatransit.data.Repository
import bg.sofiatransit.data.StopGroup
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun StopsScreen(repo: Repository, nav: Navigator, onInfo: () -> Unit) {
    val ctx = LocalContext.current
    val focus = LocalFocusManager.current
    val scope = rememberCoroutineScope()
    var query by rememberSaveable { mutableStateOf("") }
    var results by remember { mutableStateOf<List<StopGroup>>(emptyList()) }
    val favKeys by repo.favorites.items.collectAsStateWithLifecycle()
    var favorites by remember { mutableStateOf<List<StopGroup>>(emptyList()) }
    var nearby by remember { mutableStateOf<List<StopGroup>?>(null) }
    var locating by remember { mutableStateOf(false) }
    var locationError by remember { mutableStateOf<String?>(null) }

    fun locate() {
        scope.launch {
            locating = true
            locationError = null
            val loc = LocationHelper.current(ctx)
            if (loc == null) {
                locationError = "Location not available. Turn on location on your phone."
            } else {
                nearby = repo.nearbyStops(loc.latitude, loc.longitude)
                if (nearby.isNullOrEmpty()) locationError = "No stops within 800 m."
            }
            locating = false
        }
    }

    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { res ->
        if (res.values.any { it }) locate() else locationError = "Location permission is needed to find nearby stops."
    }

    LaunchedEffect(query) {
        if (query.isBlank()) { results = emptyList(); return@LaunchedEffect }
        delay(200)
        results = repo.searchStops(query)
    }
    LaunchedEffect(favKeys) { favorites = repo.stopGroups(favKeys) }
    LaunchedEffect(Unit) { if (LocationHelper.hasPermission(ctx) && nearby == null) locate() }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Sofia Transit") },
                actions = {
                    IconButton(onClick = onInfo) { Icon(painterResource(R.drawable.ic_refresh), "Timetables and info") }
                },
            )
        },
    ) { pad ->
        Column(Modifier.fillMaxSize().padding(top = pad.calculateTopPadding())) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                placeholder = { Text("Stop name or code") },
                leadingIcon = { Icon(painterResource(R.drawable.ic_search), null) },
                trailingIcon = {
                    if (query.isNotEmpty()) IconButton(onClick = { query = ""; focus.clearFocus() }) {
                        Icon(painterResource(R.drawable.ic_close), "Clear")
                    }
                },
                singleLine = true,
            )
            LazyColumn(Modifier.fillMaxSize()) {
                if (query.isNotBlank()) {
                    if (results.isEmpty()) item { EmptyMessage("No stops found") }
                    items(results, key = { "r" + it.key }) { s ->
                        StopRow(s, s.key in favKeys) { nav.push(Screen.Stop(s.key)) }
                        HorizontalDivider(Modifier.padding(start = 54.dp))
                    }
                } else {
                    if (favorites.isNotEmpty()) {
                        item { SectionTitle("Favourites") }
                        items(favorites, key = { "f" + it.key }) { s ->
                            StopRow(s, true) { nav.push(Screen.Stop(s.key)) }
                            HorizontalDivider(Modifier.padding(start = 54.dp))
                        }
                    }
                    item {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            SectionTitle("Near you", Modifier.weight(1f))
                            if (locating) CircularProgressIndicator(Modifier.size(18.dp).padding(end = 0.dp), strokeWidth = 2.dp)
                            Spacer(Modifier.width(16.dp))
                        }
                    }
                    val near = nearby
                    if (near.isNullOrEmpty()) {
                        item {
                            Column(Modifier.fillMaxWidth().padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                locationError?.let { Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium) }
                                OutlinedButton(onClick = {
                                    if (LocationHelper.hasPermission(ctx)) locate() else permLauncher.launch(LocationHelper.PERMISSIONS)
                                }, enabled = !locating) {
                                    Icon(painterResource(R.drawable.ic_my_location), null, Modifier.size(18.dp))
                                    Spacer(Modifier.width(8.dp))
                                    Text("Show nearby stops")
                                }
                            }
                        }
                    } else {
                        items(near, key = { "n" + it.key }) { s ->
                            StopRow(s, s.key in favKeys) { nav.push(Screen.Stop(s.key)) }
                            HorizontalDivider(Modifier.padding(start = 54.dp))
                        }
                        item {
                            Row(Modifier.fillMaxWidth().padding(8.dp), horizontalArrangement = Arrangement.Center) {
                                OutlinedButton(onClick = { locate() }, enabled = !locating) { Text("Refresh location") }
                            }
                        }
                    }
                    if (favorites.isEmpty()) {
                        item {
                            Text(
                                "Tip: open a stop and tap ☆ to add it to favourites.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(16.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}
