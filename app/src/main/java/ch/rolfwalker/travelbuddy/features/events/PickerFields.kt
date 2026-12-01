package ch.rolfwalker.travelbuddy.features.events

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.PinDrop
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import ch.rolfwalker.travelbuddy.api.isCancellation
import ch.rolfwalker.travelbuddy.api.isOffline
import ch.rolfwalker.travelbuddy.api.userMessage
import ch.rolfwalker.travelbuddy.core.*
import ch.rolfwalker.travelbuddy.ui.LocalStore
import ch.rolfwalker.travelbuddy.ui.components.InlineMessage
import ch.rolfwalker.travelbuddy.ui.components.MessageStyle
import ch.rolfwalker.travelbuddy.ui.components.PlaceResolver
import ch.rolfwalker.travelbuddy.ui.components.TravelerAvatar
import ch.rolfwalker.travelbuddy.ui.theme.TB
import ch.rolfwalker.travelbuddy.ui.theme.TBType
import kotlinx.coroutines.delay

// Picker fields of the event form (port of iOS `PickerFields.swift`).

/** Airport: IATA code with search (`GET /v1/meta/airports?q=`). The airport zone fills the time zone. */
@Composable
fun AirportFieldRow(label: String, code: String, meta: FieldMeta?, onPick: (Airport) -> Unit, onManual: (String) -> Unit) {
    val c = TB.colors
    var showing by remember { mutableStateOf(false) }
    FieldRow(label, meta = meta) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 44.dp).clip(RoundedCornerShape(TB.fieldRadius)).clickable { showing = true },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (code.isEmpty()) Text("Flughafen suchen", style = TBType.text(17), color = c.accent, modifier = Modifier.weight(1f))
            else Text(code, style = TBType.mono(20, FontWeight.SemiBold), color = c.ink, modifier = Modifier.weight(1f))
            Icon(Icons.Filled.Search, null, tint = c.mute)
        }
    }
    if (showing) AirportSearchSheet(onPick = { onPick(it); showing = false }, onManual = { onManual(it); showing = false }, onDismiss = { showing = false })
}

@Composable
fun AirportSearchSheet(onPick: (Airport) -> Unit, onManual: (String) -> Unit, onDismiss: () -> Unit) {
    val c = TB.colors
    val store = LocalStore.current
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<Airport>>(emptyList()) }
    var failed by remember { mutableStateOf<String?>(null) }
    var searching by remember { mutableStateOf(false) }
    LaunchedEffect(query) {
        val q = query.trim()
        if (q.length < 2) { results = emptyList(); return@LaunchedEffect }
        delay(250)
        searching = true
        try { results = store.api.airports(q); failed = null }
        catch (e: Exception) {
            if (e.isCancellation) throw e
            failed = if (e.isOffline) "Ohne Verbindung keine Flughafensuche. Den 3-Buchstaben-Code kannst du trotzdem direkt eingeben." else e.userMessage
        } finally { searching = false }
    }
    SearchSheet("Flughafen", query, { query = it }, "IATA-Code oder Ort", onDismiss,
        capitalization = KeyboardCapitalization.Characters, loading = searching && results.isEmpty()) {
        failed?.let { f -> item { InlineMessage(f, MessageStyle.WARNING, Modifier.padding(vertical = 6.dp)) } }
        if (query.trim().length == 3 && results.isEmpty() && !searching) {
            item {
                SheetRow(onClick = { onManual(query.trim().uppercase()) }) {
                    Icon(Icons.Filled.CheckCircle, null, tint = c.accent)
                    Spacer(Modifier.width(8.dp))
                    Text("«${query.trim().uppercase()}» übernehmen", style = TBType.text(16), color = c.ink)
                }
            }
        }
        items(results, key = { it.iata }) { a ->
            SheetRow(onClick = { onPick(a) }) {
                Text(a.iata, style = TBType.mono(18, FontWeight.SemiBold), color = c.ink, modifier = Modifier.width(56.dp))
                Column(Modifier.weight(1f)) {
                    Text(listOfNotNull(a.city, a.country).joinToString(", "), style = TBType.text(16, FontWeight.SemiBold), color = c.ink)
                    Text(a.name, style = TBType.text(13), color = c.mute)
                }
                a.tz?.let { Text(TripClock.placeName(it), style = TBType.text(12), color = c.mute) }
            }
        }
    }
}

/** Place with map search. The text stays editable; the search suggests places with address. */
@Composable
fun PlaceFieldRow(label: String, text: String, onText: (String) -> Unit, meta: FieldMeta?, placeholder: String?, onPick: ((PlaceResolver.Hit) -> Unit)?) {
    val c = TB.colors
    var showing by remember { mutableStateOf(false) }
    FieldRow(label, meta = meta) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            OutlinedTextField(
                value = text, onValueChange = onText, modifier = Modifier.weight(1f),
                placeholder = { Text(placeholder ?: label, style = TBType.text(17)) },
                textStyle = TBType.text(17).copy(color = c.ink), maxLines = 3,
            )
            IconButton(onClick = { showing = true }) { Icon(Icons.Outlined.PinDrop, "$label auf der Karte suchen", tint = c.accent) }
        }
    }
    if (showing) PlaceSearchSheet(text, onPick = { hit -> onText(hit.name); onPick?.invoke(hit); showing = false }, onDismiss = { showing = false })
}

@Composable
fun PlaceSearchSheet(initial: String, onPick: (PlaceResolver.Hit) -> Unit, onDismiss: () -> Unit) {
    val c = TB.colors
    val context = LocalContext.current
    var query by remember { mutableStateOf(initial) }
    var hits by remember { mutableStateOf<List<PlaceResolver.Hit>>(emptyList()) }
    var searching by remember { mutableStateOf(false) }
    var searched by remember { mutableStateOf("") }
    LaunchedEffect(query) {
        delay(350)
        searching = true
        hits = PlaceResolver.search(context, query)
        searched = query
        searching = false
    }
    SearchSheet("Ort suchen", query, { query = it }, "Adresse oder Ort", onDismiss, loading = searching && hits.isEmpty()) {
        items(hits.size) { i ->
            val h = hits[i]
            SheetRow(onClick = { onPick(h) }) {
                Column(Modifier.weight(1f)) {
                    Text(h.name, style = TBType.text(16, FontWeight.SemiBold), color = c.ink)
                    if (h.address.isNotEmpty()) Text(h.address, style = TBType.text(13), color = c.mute)
                }
            }
        }
        if (hits.isEmpty() && !searching && query.trim().length >= 2 && searched == query) {
            item { Text("Keine Treffer. Prüfe die Schreibweise.", style = TBType.text(15), color = c.mute, modifier = Modifier.padding(vertical = 12.dp)) }
        }
    }
}

/** Who is in: empty = all. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ParticipantsFieldRow(label: String, travelers: List<Traveler>, selected: List<Int>, onChange: (List<Int>) -> Unit, meta: FieldMeta?) {
    val c = TB.colors
    FieldRow(label, meta = meta, note = if (selected.isEmpty()) "Keine Auswahl heisst: alle Mitreisenden." else null) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            travelers.forEach { t ->
                val on = t.id in selected
                Row(
                    Modifier.clip(CircleShape).background(if (on) c.accent else c.surface2).border(1.dp, c.line, CircleShape)
                        .clickable { onChange(if (on) selected - t.id else selected + t.id) }
                        .semantics { this.selected = on }
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    TravelerAvatar(t, 22.dp)
                    Text(t.displayName, style = TBType.text(15, FontWeight.Medium), color = if (on) c.onAccent else c.ink)
                }
            }
        }
    }
}

@Composable
fun ParticipantPickerRow(label: String, travelers: List<Traveler>, selection: Int?, onChange: (Int?) -> Unit, meta: FieldMeta?) {
    SelectFieldRow(label, travelers.map { "${it.id}" to it.displayName }, selection?.toString(), { onChange(it?.toIntOrNull()) }, meta)
}

/** Seat, ticket and co. per traveler. */
@Composable
fun PassengersFieldRow(field: CatalogField, travelers: List<Traveler>, draft: EventDraft, edit: (EventDraft.() -> EventDraft) -> Unit, meta: FieldMeta?) {
    val c = TB.colors
    FieldRow(field.label, meta = meta) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            travelers.forEach { t ->
                var open by rememberSaveable(t.id) { mutableStateOf(false) }
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 44.dp).clickable { open = !open },
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    TravelerAvatar(t, 26.dp)
                    Text(t.displayName, style = TBType.text(16, FontWeight.SemiBold), color = c.ink, modifier = Modifier.weight(1f))
                    val seat = draft.passengerValue(t.id, "seat")
                    if (seat.isNotEmpty()) Text(seat, style = TBType.mono(14, FontWeight.SemiBold), color = c.mute)
                    Icon(if (open) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore, null, tint = c.mute)
                }
                if (open) {
                    Column(Modifier.padding(start = 34.dp)) {
                        field.fields.forEach { sub ->
                            TextFieldRow(sub.label, draft.passengerValue(t.id, sub.key), { v -> edit { setPassenger(t.id, sub.key, v) } },
                                placeholder = sub.placeholder, mono = true, capitalization = KeyboardCapitalization.Characters)
                        }
                    }
                }
            }
            if (travelers.isEmpty()) Text("Noch keine Mitreisenden in der Reise.", style = TBType.text(14), color = c.mute)
        }
    }
}
