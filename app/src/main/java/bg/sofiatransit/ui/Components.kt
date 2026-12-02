package bg.sofiatransit.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.text.HtmlCompat
import bg.sofiatransit.R
import bg.sofiatransit.data.Mode
import bg.sofiatransit.data.RouteInfo
import bg.sofiatransit.data.SOFIA_ZONE
import bg.sofiatransit.data.ServiceAlert
import bg.sofiatransit.data.StopGroup
import java.time.Instant
import java.time.format.DateTimeFormatter

private val clockFmt = DateTimeFormatter.ofPattern("HH:mm")
private val dateFmt = DateTimeFormatter.ofPattern("d.MM.yyyy HH:mm")

fun clock(epoch: Long): String = clockFmt.format(Instant.ofEpochSecond(epoch).atZone(SOFIA_ZONE))
fun dateTime(epoch: Long): String = dateFmt.format(Instant.ofEpochSecond(epoch).atZone(SOFIA_ZONE))

/** "now", "5 min" or "14:35" for departures more than an hour away. */
fun relativeTime(epoch: Long, now: Long): String {
    val s = epoch - now
    return when {
        s < 45 -> "now"
        s < 3600 -> "${(s + 15) / 60} min"
        else -> clock(epoch)
    }
}

fun nowEpoch(): Long = System.currentTimeMillis() / 1000

fun htmlToText(html: String): String =
    HtmlCompat.fromHtml(html, HtmlCompat.FROM_HTML_MODE_COMPACT).toString().trim()

@Composable
fun RouteBadge(route: RouteInfo, modifier: Modifier = Modifier, minWidth: Dp = 44.dp, big: Boolean = false) {
    Box(
        modifier
            .defaultMinSize(minWidth = minWidth)
            .clip(RoundedCornerShape(6.dp))
            .background(Color(route.color))
            .padding(horizontal = 6.dp, vertical = if (big) 6.dp else 3.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            route.shortName,
            color = Color(route.textColor),
            fontWeight = FontWeight.Bold,
            fontSize = if (big) 20.sp else 15.sp,
            maxLines = 1,
        )
    }
}

@Composable
fun ModeDots(mask: Int) {
    Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
        Mode.fromMask(mask).forEach { m ->
            Box(Modifier.size(8.dp).clip(CircleShape).background(modeColor(m)))
        }
    }
}

fun modeColor(m: Mode): Color = when (m) {
    Mode.BUS -> Color(0xFFBE1E2D)
    Mode.TROLLEY -> Color(0xFF27AAE1)
    Mode.TRAM -> Color(0xFFF7941D)
    Mode.METRO -> Color(0xFF0B6E4F)
}

@Composable
fun StopRow(stop: StopGroup, isFavorite: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painterResource(if (stop.isMetro) R.drawable.ic_signpost else R.drawable.ic_place),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
        )
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(stop.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Row(verticalAlignment = Alignment.CenterVertically) {
                val code = if (stop.isMetro) "Metro station" else "Code ${stop.code}"
                Text(code, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.width(8.dp))
                ModeDots(stop.modes)
            }
        }
        stop.distanceMeters?.let {
            Text(formatDistance(it), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (isFavorite) {
            Spacer(Modifier.width(8.dp))
            Icon(painterResource(R.drawable.ic_star), null, tint = Color(0xFFF2B01E), modifier = Modifier.size(18.dp))
        }
    }
}

fun formatDistance(m: Double): String = if (m < 1000) "${m.toInt()} m" else "%.1f km".format(m / 1000)

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
        modifier = modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp),
    )
}

@Composable
fun EmptyMessage(text: String, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
        Text(text, textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
fun CenteredMessage(text: String) {
    Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
        Text(text, textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
fun AlertCard(alert: ServiceAlert, routes: List<RouteInfo>, startExpanded: Boolean = false) {
    var expanded by rememberSaveable(alert.id) { mutableStateOf(startExpanded) }
    val uri = LocalUriHandler.current
    val text = remember(alert.description) { htmlToText(alert.description) }
    Card(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp).clickable { expanded = !expanded },
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer),
    ) {
        Column(Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.Top) {
                Icon(painterResource(R.drawable.ic_warning), null, tint = MaterialTheme.colorScheme.onTertiaryContainer, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text(
                    alert.header.ifBlank { text.take(80) },
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onTertiaryContainer,
                    maxLines = if (expanded) Int.MAX_VALUE else 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (routes.isNotEmpty()) {
                Row(Modifier.padding(top = 6.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    routes.take(if (expanded) 30 else 8).forEach { RouteBadge(it, minWidth = 32.dp) }
                    if (!expanded && routes.size > 8) Text("+${routes.size - 8}", style = MaterialTheme.typography.bodySmall)
                }
            }
            if (expanded) {
                if (text.isNotBlank()) {
                    Text(text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 8.dp), color = MaterialTheme.colorScheme.onTertiaryContainer)
                }
                val period = alert.periods.firstOrNull()
                if (period != null && (period.first > 0 || period.second > 0)) {
                    val from = if (period.first > 0) "from ${dateTime(period.first)}" else ""
                    val to = if (period.second > 0) " to ${dateTime(period.second)}" else ""
                    Text("Valid $from$to", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 6.dp))
                }
                if (alert.url.startsWith("http")) {
                    TextButton(onClick = { runCatching { uri.openUri(alert.url) } }) { Text("More information") }
                }
            } else {
                Text("Tap for details", style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(top = 4.dp), color = MaterialTheme.colorScheme.onTertiaryContainer)
            }
        }
    }
}
