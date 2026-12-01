package ch.rolfwalker.travelbuddy.features.events

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Directions
import androidx.compose.material.icons.outlined.LocationOff
import androidx.compose.material.icons.outlined.Map
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import ch.rolfwalker.travelbuddy.api.isCancellation
import ch.rolfwalker.travelbuddy.core.EventPlace
import ch.rolfwalker.travelbuddy.core.EventTypeDef
import ch.rolfwalker.travelbuddy.core.TripEvent
import ch.rolfwalker.travelbuddy.ui.LocalStore
import ch.rolfwalker.travelbuddy.ui.components.*
import ch.rolfwalker.travelbuddy.ui.theme.TB
import ch.rolfwalker.travelbuddy.ui.theme.TBType
import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Map in the event detail, above the booking data (port of iOS `EventMapCard`): places from `places[]` with markers
 * in type color, with two places as a line; address as text; «In Karten öffnen», «Route», copy address.
 * Missing coordinates are resolved with the geocoder and saved via PATCH (`placeCoords`, contract).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun EventMapCard(event: TripEvent, type: EventTypeDef, autoRoute: Boolean = false, onRouteHandled: () -> Unit = {}) {
    val store = LocalStore.current
    val context = LocalContext.current
    val c = TB.colors
    var resolved by remember(event.id) { mutableStateOf<Map<String, Pair<Double, Double>>>(emptyMap()) }
    var searching by remember { mutableStateOf(false) }
    var failedPlaces by remember { mutableStateOf<Set<String>>(emptySet()) }
    var copied by remember { mutableStateOf(false) }
    var routeFailed by remember { mutableStateOf(false) }
    var routeRequest by remember { mutableIntStateOf(0) }

    val places = event.resolvedPlaces
    val points = MapPoints.points(event, type, resolved)
    if (places.isEmpty() && points.isEmpty()) return

    val placeKey = places.joinToString(";") { "${it.id}|${it.lat ?: 0}|${it.lon ?: 0}" } + "${event.lat ?: 0}"

    LaunchedEffect(placeKey) {
        val missing = places.filter { !it.hasCoordinate && resolved[it.id] == null }
        if (missing.isEmpty()) return@LaunchedEffect
        searching = true
        failedPlaces = emptySet()
        val found = linkedMapOf<String, JsonElement>()
        val now = resolved.toMutableMap()
        try {
            for (p in missing) {
                val query = listOfNotNull(p.address, p.label).firstOrNull { it.isNotEmpty() } ?: continue
                val q = if (p.address != null && p.label != null && p.address != p.label) "${p.label}, ${p.address}" else query
                var coord = PlaceResolver.resolve(context, q)
                if (coord == null && q != query) coord = PlaceResolver.resolve(context, query)
                if (coord != null) {
                    now[p.id] = coord
                    resolved = now.toMap()
                    found[p.role] = JsonObject(mapOf("lat" to JsonPrimitive(coord.first), "lon" to JsonPrimitive(coord.second)))
                } else failedPlaces = failedPlaces + p.id
            }
        } finally { searching = false }
        // Save; when that fails (offline, locked), the map is still right.
        if (found.isNotEmpty() && !store.isOffline) {
            val body = linkedMapOf<String, JsonElement>("placeCoords" to JsonObject(found))
            // The event itself has no coordinate yet: store the first place as main coordinate too.
            val first = missing.firstOrNull()?.let { now[it.id] }
            if (event.lat == null && event.lon == null && first != null) {
                body["lat"] = JsonPrimitive(first.first); body["lon"] = JsonPrimitive(first.second)
            }
            try { store.updateEvent(event.tripId, event.id, JsonObject(body)) } catch (e: Exception) { if (e.isCancellation) throw e }
        }
    }

    LaunchedEffect(autoRoute, routeRequest) {
        if (autoRoute || routeRequest > 0) {
            routeFailed = !MapsLauncher.route(context, event)
            if (autoRoute) onRouteHandled()
        }
    }

    LaunchedEffect(copied) { if (copied) { delay(1500); copied = false } }

    val shape = RoundedCornerShape(TB.cardRadius)
    Column(Modifier.fillMaxWidth().clip(shape).background(c.surface).border(1.dp, c.line, shape)) {
        if (points.isEmpty()) {
            Box(Modifier.fillMaxWidth().height(120.dp).background(c.surface2), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(if (searching) Icons.Outlined.Search else Icons.Outlined.LocationOff, null, tint = c.mute, modifier = Modifier.size(26.dp))
                    Text(if (searching) "Adresse wird gesucht …" else "Noch kein Kartenpunkt", style = TBType.text(13), color = c.mute)
                }
            }
        } else {
            OsmMap(
                points, Modifier.fillMaxWidth().height(190.dp)
                    .semantics { contentDescription = "Karte mit ${points.size} Ort${if (points.size == 1) "" else "en"}" },
                route = points.size == 2, interactive = false,
            )
        }
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            places.forEach { PlaceRow(it, showRole = places.size > 1) }
            if (searching) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                    Text("Adresse wird gesucht …", style = TBType.text(14), color = c.mute)
                }
            }
            if (failedPlaces.isNotEmpty() && !searching) {
                InlineMessage("Die Adresse konnte nicht auf der Karte gefunden werden. Prüfe die Schreibweise im Ereignis.", MessageStyle.WARNING)
            }
            if (routeFailed) InlineMessage("Für die Route fehlt ein auffindbarer Ort.", MessageStyle.WARNING)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { points.firstOrNull()?.let { MapsLauncher.open(context, it.lat, it.lon, it.title) } }, enabled = points.isNotEmpty()) {
                    Icon(Icons.Outlined.Map, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("In Karten öffnen", style = TBType.title(14))
                }
                OutlinedButton(onClick = { routeRequest++ }) {
                    Icon(Icons.Outlined.Directions, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Route", style = TBType.title(14))
                }
                OutlinedButton(onClick = {
                    val text = places.mapNotNull { it.address ?: it.label }.joinToString("\n")
                    copy(context, text.ifEmpty { event.address ?: event.location ?: "" })
                    copied = true
                }) {
                    Icon(if (copied) Icons.Filled.Check else Icons.Outlined.ContentCopy, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp))
                    Text(if (copied) "Kopiert" else "Adresse kopieren", style = TBType.title(14))
                }
            }
        }
    }
}

@Composable
private fun PlaceRow(place: EventPlace, showRole: Boolean) {
    val c = TB.colors
    Column(Modifier.semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        if (showRole) TBLabel(place.roleTitle, size = 11)
        Text(place.title, style = TBType.title(17), color = c.ink)
        val a = place.address
        if (!a.isNullOrEmpty() && a != place.title) SelectionContainer { Text(a, style = TBType.text(14), color = c.mute) }
    }
}

private fun copy(context: Context, text: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    cm.setPrimaryClip(ClipData.newPlainText("Adresse", text))
}

