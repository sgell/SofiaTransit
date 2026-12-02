@file:OptIn(ExperimentalMaterial3Api::class)

package bg.sofiatransit.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import bg.sofiatransit.R
import bg.sofiatransit.data.Mode
import bg.sofiatransit.data.Repository
import bg.sofiatransit.data.RouteInfo

@Composable
fun LinesScreen(repo: Repository, nav: Navigator) {
    var routes by remember { mutableStateOf<List<RouteInfo>>(emptyList()) }
    var modeName by rememberSaveable { mutableStateOf<String?>(null) }
    var query by rememberSaveable { mutableStateOf("") }
    LaunchedEffect(Unit) { routes = repo.routes() }

    val mode = modeName?.let { Mode.valueOf(it) }
    val filtered = routes.filter { r ->
        (mode == null || r.mode == mode) &&
            (query.isBlank() || r.shortName.contains(query.trim(), ignoreCase = true) || r.longName.contains(query.trim(), ignoreCase = true))
    }

    Scaffold(topBar = { TopAppBar(title = { Text("Lines") }) }) { pad ->
        Column(Modifier.fillMaxSize().padding(top = pad.calculateTopPadding())) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                placeholder = { Text("Number or destination") },
                leadingIcon = { Icon(painterResource(R.drawable.ic_search), null) },
                trailingIcon = {
                    if (query.isNotEmpty()) IconButton(onClick = { query = "" }) { Icon(painterResource(R.drawable.ic_close), "Clear") }
                },
                singleLine = true,
            )
            Row(
                Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilterChip(selected = mode == null, onClick = { modeName = null }, label = { Text("All") })
                Mode.entries.sortedBy { it.sortOrder }.forEach { m ->
                    FilterChip(selected = mode == m, onClick = { modeName = m.name }, label = { Text(m.title) })
                }
            }
            LazyVerticalGrid(
                columns = GridCells.Adaptive(68.dp),
                contentPadding = PaddingValues(12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxSize(),
            ) {
                if (filtered.isEmpty() && routes.isNotEmpty()) {
                    item(span = { GridItemSpan(maxLineSpan) }) { EmptyMessage("No matching lines") }
                }
                items(filtered, key = { it.id }) { r ->
                    RouteBadge(r, Modifier.fillMaxWidth().clickable { nav.push(Screen.Line(r.id)) }, big = true)
                }
            }
        }
    }
}
