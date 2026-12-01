package ch.rolfwalker.travelbuddy.features.maps

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import ch.rolfwalker.travelbuddy.api.isCancellation
import ch.rolfwalker.travelbuddy.core.*
import ch.rolfwalker.travelbuddy.data.LoadState
import ch.rolfwalker.travelbuddy.data.TravelStore
import ch.rolfwalker.travelbuddy.ui.LocalStore
import ch.rolfwalker.travelbuddy.ui.Route
import ch.rolfwalker.travelbuddy.ui.Router
import ch.rolfwalker.travelbuddy.ui.components.*
import ch.rolfwalker.travelbuddy.ui.theme.TB
import ch.rolfwalker.travelbuddy.ui.theme.TBType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/**
 * Trip map: markers of all events in type color, route in order, day filter, list of the stops.
 * Events without coordinates are resolved client side (Android Geocoder) and saved via PATCH. Port of iOS `TripMapView`.
 */
@Composable
fun TripMapScreen(tripID: Int, initialDay: String?) {
    val store = LocalStore.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val detail = store.detail(tripID)

    var day by remember(tripID) { mutableStateOf(initialDay) }
    var selected by remember { mutableStateOf<String?>(null) }
    val resolved = remember(tripID) { mutableStateMapOf<Int, Pair<Double, Double>>() }

    LaunchedEffect(tripID) { if (store.detail(tripID) == null) store.refreshDetail(tripID) }
    LaunchedEffect(tripID, detail != null) {
        if (detail != null) TripMapGeocoder.resolveMissing(context, store, tripID, resolved)
    }

    TBScreen("Karte") { padding ->
        if (detail == null) {
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                val state = store.detailStates[tripID]
                if (state is LoadState.Failed) StateMessage("Reise nicht verfügbar", state.message, actionTitle = "Wiederholen",
                    action = { scope.launch { runCatching { store.refreshDetail(tripID) } } })
                else CircularProgressIndicator()
            }
            return@TBScreen
        }
        val points = tripMapPoints(detail, store.catalog, day, resolved)
        val days = remember(detail.events) { detail.events.flatMap { listOfNotNull(it.startDate, it.endDate) }.distinct().sorted() }
        LaunchedEffect(day) { selected = null }

        Column(Modifier.fillMaxSize().padding(padding)) {
            if (store.isOffline) OfflineBanner(store.detailSavedAt[tripID], Modifier.padding(horizontal = 12.dp, vertical = 4.dp))
            DayFilter(days, day) { day = it }
            Box(Modifier.fillMaxWidth().weight(1f)) {
                OsmMap(points, Modifier.fillMaxSize(), route = true, emphasizedID = selected, onMarkerClick = { selected = it.id })
                Text("© OpenFreeMap · OpenStreetMap", style = TBType.text(10), color = TB.colors.ink,
                    modifier = Modifier.align(Alignment.TopEnd).padding(4.dp).clip(RoundedCornerShape(4.dp))
                        .background(TB.colors.surface.copy(alpha = 0.8f)).padding(horizontal = 4.dp, vertical = 1.dp))
                val sel = points.firstOrNull { it.id == selected }
                val eventID = sel?.eventID
                if (sel != null && eventID != null) {
                    SelectionCard(sel, Modifier.align(Alignment.BottomCenter).padding(12.dp)) { Router.push(Route.Event(tripID, eventID)) }
                }
                if (points.isEmpty()) {
                    InlineMessage("Für diese Auswahl gibt es noch keine Orte mit Koordinaten.", MessageStyle.INFO,
                        Modifier.align(Alignment.BottomCenter).padding(16.dp).background(TB.colors.surface, RoundedCornerShape(TB.fieldRadius)))
                }
            }
            if (points.isNotEmpty()) StopList(points, selected, Modifier.fillMaxWidth().heightIn(max = 260.dp)) { p ->
                selected = p.id
                p.eventID?.let { Router.push(Route.Event(tripID, it)) }
            }
        }
    }
}

/** Points of the trip map: known coordinates plus addresses resolved in this session. */
fun tripMapPoints(detail: TripDetail, catalog: EventCatalog, day: String?, resolved: Map<Int, Pair<Double, Double>>): List<MapPoint> {
    val base = MapPoints.tripPoints(detail.events, catalog, day, detail.trip.zone)
    val known = base.mapNotNull { it.eventID }.toSet()
    val extra = TripTimeline.sort(detail.events, detail.trip.zone)
        .filter { it.id !in known && (day == null || it.startDate == day) }
        .mapNotNull { e ->
            val c = resolved[e.id] ?: return@mapNotNull null
            val t = catalog.typeOrFallback(e.type)
            MapPoint("${e.id}-r", c.first, c.second, e.location ?: e.title, e.title, t.icon, t.color, e.id, null)
        }
    return base + extra
}

object TripMapGeocoder {
    /**
     * Resolves events without any coordinate (address, otherwise location) with the Android Geocoder.
     * Hits are kept in [resolved] and saved to the event (PATCH `lat`/`lon`, `placeCoords` for the first place),
     * as the iOS event map does; when saving fails (offline, no right), the map stays correct anyway.
     */
    suspend fun resolveMissing(context: android.content.Context, store: TravelStore, tripID: Int, resolved: MutableMap<Int, Pair<Double, Double>>) {
        val detail = store.detail(tripID) ?: return
        var canSave = !store.isOffline
        for (e in detail.events) {
            if (e.hasCoordinate || e.places.any { it.hasCoordinate } || resolved[e.id] != null) continue
            val q = (e.address ?: e.location)?.takeIf { it.isNotBlank() } ?: continue
            val c = PlaceResolver.resolve(context, q) ?: continue
            resolved[e.id] = c
            if (!canSave) continue
            val body = buildJsonObject {
                put("lat", c.first)
                put("lon", c.second)
                e.places.firstOrNull()?.let { p ->
                    putJsonObject("placeCoords") { putJsonObject(p.role) { put("lat", c.first); put("lon", c.second) } }
                }
            }
            try { store.updateEvent(tripID, e.id, body) } catch (ex: Exception) {
                if (ex is CancellationException || ex.isCancellation) throw ex
                canSave = false
            }
        }
    }
}

@Composable
private fun DayFilter(days: List<String>, day: String?, onSelect: (String?) -> Unit) {
    val c = TB.colors
    val colors = FilterChipDefaults.filterChipColors(
        containerColor = c.surface, labelColor = c.ink,
        selectedContainerColor = c.accent, selectedLabelColor = c.onAccent,
    )
    LazyRow(
        Modifier.fillMaxWidth().background(c.surface2),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        item(key = "all") {
            FilterChip(day == null, { onSelect(null) }, label = { Text("Alle", style = TBType.mono(13, FontWeight.SemiBold)) }, colors = colors)
        }
        items(days, key = { it }) { d ->
            FilterChip(day == d, { onSelect(d) }, label = { Text(TBDate.display(d), style = TBType.mono(13, FontWeight.SemiBold)) }, colors = colors)
        }
    }
}

@Composable
private fun SelectionCard(p: MapPoint, modifier: Modifier, onClick: () -> Unit) {
    val c = TB.colors
    Card(
        onClick = onClick, modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(TB.cardRadius),
        colors = CardDefaults.cardColors(containerColor = c.surface, contentColor = c.ink),
        border = androidx.compose.foundation.BorderStroke(1.dp, c.line),
        elevation = CardDefaults.cardElevation(defaultElevation = 4.dp),
    ) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            TypeBadge(p.icon, p.color, 36.dp)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(p.subtitle ?: p.title, style = TBType.title(17), color = c.ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(p.title, style = TBType.text(14), color = c.mute, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = c.mute)
        }
    }
}

/** List of the stops in route order (number, type, place); tap opens the event. */
@Composable
private fun StopList(points: List<MapPoint>, selected: String?, modifier: Modifier, onClick: (MapPoint) -> Unit) {
    val c = TB.colors
    Column(modifier.background(c.bg)) {
        TBDivider()
        LazyColumn(contentPadding = PaddingValues(vertical = 4.dp)) {
            items(points.size, key = { points[it].id }) { i ->
                val p = points[i]
                ListItem(
                    modifier = Modifier.clickable { onClick(p) },
                    colors = ListItemDefaults.colors(containerColor = if (p.id == selected) c.surface2 else Color.Transparent),
                    leadingContent = {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("${i + 1}", style = TBType.mono(13, FontWeight.SemiBold), color = c.mute, modifier = Modifier.width(22.dp))
                            TypeBadge(p.icon, p.color, 30.dp)
                        }
                    },
                    headlineContent = { Text(p.subtitle ?: p.title, style = TBType.text(15, FontWeight.SemiBold), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    supportingContent = { Text(p.title, style = TBType.text(13), color = c.mute, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    trailingContent = { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = c.mute) },
                )
            }
        }
    }
}
