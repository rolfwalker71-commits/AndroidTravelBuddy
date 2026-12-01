package ch.rolfwalker.travelbuddy.features.documents

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.CloudDone
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.DocumentScanner
import androidx.compose.material.icons.outlined.HourglassEmpty
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.Luggage
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import ch.rolfwalker.travelbuddy.api.ApiError
import ch.rolfwalker.travelbuddy.api.isCancellation
import ch.rolfwalker.travelbuddy.api.userMessage
import ch.rolfwalker.travelbuddy.api.writeMessage
import ch.rolfwalker.travelbuddy.core.*
import ch.rolfwalker.travelbuddy.ui.LocalStore
import ch.rolfwalker.travelbuddy.ui.Route
import ch.rolfwalker.travelbuddy.ui.Router
import ch.rolfwalker.travelbuddy.ui.components.*
import ch.rolfwalker.travelbuddy.ui.theme.TB
import ch.rolfwalker.travelbuddy.ui.theme.TBType
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

// MARK: - Row

@Composable
fun DocumentRow(document: TBDocument, offline: Boolean = false, modifier: Modifier = Modifier, trailing: (@Composable () -> Unit)? = null) {
    val c = TB.colors
    Row(modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        val shape = RoundedCornerShape(6.dp)
        RemoteImage(ImageSource.Thumbnail(document.id), Modifier.size(48.dp, 56.dp).clip(shape).border(1.dp, c.line, shape).clearAndSetSemantics {}, maxPx = 200) {
            Box(Modifier.fillMaxSize().background(c.surface2), contentAlignment = Alignment.Center) {
                Icon(if (document.isPDF) Icons.Outlined.Description else Icons.Outlined.Image, null, tint = c.mute, modifier = Modifier.size(22.dp))
            }
        }
        Column(Modifier.weight(1f).semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(document.displayTitle, style = TBType.text(16, FontWeight.SemiBold), color = c.ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                document.pages?.let { Text("$it S.", style = TBType.mono(12, FontWeight.Normal), color = c.mute) }
                Text(document.sizeText, style = TBType.mono(12, FontWeight.Normal), color = c.mute)
                if (offline) Icon(Icons.Outlined.CloudDone, "Offline verfügbar", tint = c.positive, modifier = Modifier.size(15.dp))
            }
            if (document.analysisStatus != AnalysisStatus.DONE) {
                val failed = document.analysisStatus == AnalysisStatus.FAILED
                TBChip(document.analysisStatus.title, if (failed) Icons.Outlined.WarningAmber else Icons.Outlined.HourglassEmpty, if (failed) c.negative else c.mute)
            }
        }
        if (trailing != null) trailing() else Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = c.mute)
    }
}

// MARK: - List

/** Documents of a trip: import, camera, analysis status, offline marker. Port of iOS `DocumentsView`. */
@Composable
fun DocumentsScreen(tripID: Int) {
    val store = LocalStore.current
    val scope = rememberCoroutineScope()
    val intake = remember { DocumentIntake() }
    var extra by remember { mutableStateOf<List<TBDocument>>(emptyList()) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var confirmDelete by remember { mutableStateOf<TBDocument?>(null) }

    suspend fun loadExtra() { runCatching { store.api.tripDocuments(tripID) }.getOrNull()?.let { extra = it } }

    LaunchedEffect(tripID) {
        if (store.detail(tripID) == null) store.refreshDetail(tripID)
        store.refreshInbox()
        loadExtra()
    }
    // Reload the server list once uploads are finished.
    val busy = intake.isBusy
    LaunchedEffect(busy) { if (!busy && intake.hasActivity) loadExtra() }

    val documents: List<TBDocument> = run {
        val map = linkedMapOf<Int, TBDocument>()
        for (e in store.detail(tripID)?.events.orEmpty()) {
            e.documents.forEach { map[it.id] = it }
            e.documentIds.forEach { if (map[it] == null) map[it] = TBDocument(it, title = "Dokument $it") }
        }
        for (d in extra) if (d.tripIds.contains(tripID) || d.tripIds.isEmpty()) map[d.id] = d
        for (d in store.inbox?.documents.orEmpty()) if (d.tripIds.contains(tripID)) map[d.id] = d
        map.values.sortedByDescending { it.id }
    }

    TBScreen("Dokumente", actions = {
        DocumentIntakeMenu(intake, tripID) { open -> IconButton(onClick = open) { Icon(Icons.Filled.Add, "Dokument hinzufügen") } }
    }) { padding ->
        Refreshable(onRefresh = { store.refreshDetail(tripID); store.refreshInbox(); loadExtra() }, modifier = Modifier.padding(padding)) {
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (intake.hasActivity) item { UploadStatusList(intake) }
                errorMessage?.let { m -> item { InlineMessage(m) } }
                if (store.isOffline) item { OfflineBanner(store.detailSavedAt[tripID]) }
                if (documents.isEmpty()) item {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        IllustrationCard("dokument-scan", height = 130.dp)
                        StateMessage("Noch keine Dokumente",
                            "Importiere Buchungsbestätigungen als PDF oder scanne sie. TravelBuddy schlägt daraus Ereignisse vor.",
                            icon = Icons.Outlined.DocumentScanner)
                    }
                }
                items(documents, key = { it.id }) { doc ->
                    PlainCard {
                        DocumentRow(doc, store.offlineDocumentIDs.contains(doc.id),
                            Modifier.clickable { Router.push(Route.Document(doc.id, tripID)) }.padding(start = 12.dp, top = 6.dp, bottom = 6.dp, end = 4.dp)) {
                            var menu by remember { mutableStateOf(false) }
                            Box {
                                IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, "Aktionen") }
                                DropdownMenu(menu, { menu = false }) {
                                    DropdownMenuItem(text = { Text("Neu auswerten") }, leadingIcon = { Icon(Icons.Outlined.Refresh, null) }, onClick = {
                                        menu = false
                                        scope.launch {
                                            try {
                                                store.api.analyzeDocument(doc.id); store.refreshDetail(tripID); store.refreshInbox(); loadExtra()
                                                errorMessage = null
                                            } catch (e: Exception) { if (!e.isCancellation) errorMessage = e.writeMessage }
                                        }
                                    })
                                    DropdownMenuItem(text = { Text("Dokument löschen", color = TB.colors.negative) },
                                        leadingIcon = { Icon(Icons.Outlined.Delete, null, tint = TB.colors.negative) },
                                        onClick = { menu = false; confirmDelete = doc })
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    confirmDelete?.let { doc ->
        ConfirmDialog("Dokument löschen?", "Datei und Verknüpfungen werden entfernt. Ereignisse bleiben bestehen.", "Löschen", onConfirm = {
            scope.launch {
                try {
                    store.api.deleteDocument(doc.id)
                    extra = extra.filter { it.id != doc.id }
                    store.refreshDetail(tripID); store.refreshInbox()
                    errorMessage = null
                } catch (e: Exception) { if (!e.isCancellation) errorMessage = e.writeMessage }
            }
        }, onDismiss = { confirmDelete = null })
    }
}

// MARK: - Detail

/** Document detail: status, open file, recognized addresses with map preview, «Dem Ereignis zuordnen», proposed trip. */
@Composable
fun DocumentDetailScreen(id: Int, tripID: Int?) {
    val store = LocalStore.current
    val scope = rememberCoroutineScope()
    var document by remember { mutableStateOf<TBDocument?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var attachMessage by remember { mutableStateOf<String?>(null) }
    var viewing by remember { mutableStateOf(false) }

    val effectiveTripID = tripID ?: document?.tripIds?.firstOrNull()
    val detail = effectiveTripID?.let { store.detail(it) }
    val linkedEvents = detail?.events.orEmpty().filter { e ->
        e.documentIds.contains(id) || e.documents.any { it.id == id } || e.sourceDocumentId == id || (document?.eventIds?.contains(e.id) == true)
    }

    suspend fun load() {
        if (document == null) document = detail?.events?.flatMap { it.documents }?.firstOrNull { it.id == id }
        try { document = store.api.document(id); error = null } catch (e: Exception) {
            if (e.isCancellation) throw e
            if (document == null) error = e.userMessage
        }
    }

    LaunchedEffect(id) {
        load()
        val t = tripID ?: document?.tripIds?.firstOrNull()
        if (t != null && store.detail(t) == null) store.refreshDetail(t)
    }

    fun run(block: suspend () -> Unit) {
        scope.launch {
            busy = true
            try { block() } catch (e: Exception) { if (!e.isCancellation) error = e.writeMessage } finally { busy = false }
        }
    }

    TBScreen("Dokument") { padding ->
        ScreenColumn(padding) {
            error?.let { InlineMessage(it) }
            val d = document
            if (d != null) {
                DocumentHeader(d, store.offlineDocumentIDs.contains(d.id))
                d.summary?.takeIf { it.isNotEmpty() }?.let { s -> PlainCard { Text(s, style = TBType.text(15), color = TB.colors.ink, modifier = Modifier.padding(14.dp)) } }
                Button(onClick = { viewing = true }, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Outlined.Description, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("Dokument öffnen")
                }
                if (d.proposedTrip != null && store.isAdmin) ProposedTripCard(d, d.proposedTrip!!, busy) { body ->
                    run {
                        val result = store.api.adoptTrip(d.id, body)
                        store.refreshTrips(); store.refreshInbox()
                        load()
                        val newTrip = (result as? JsonObject)?.let { o ->
                            ((o["trip"] as? JsonObject)?.get("id") ?: o["tripId"] ?: ((o["trip"] as? JsonObject)?.get("trip") as? JsonObject)?.get("id")).int
                        } ?: (body["tripId"]).int
                        if (newTrip != null) { store.refreshDetail(newTrip); Router.push(Route.Trip(newTrip)) }
                    }
                }
                Addresses(d, linkedEvents, detail, onAttach = { event ->
                    scope.launch {
                        val t = effectiveTripID ?: return@launch
                        attachMessage = try {
                            store.api.attachDocument(t, event.id, d.id)
                            store.refreshDetail(t)
                            "Zugeordnet: ${event.title}"
                        } catch (e: Exception) {
                            if (e.isCancellation) return@launch
                            if ((e as? ApiError)?.code == "forbidden") "Nur Administratoren können Dokumente Ereignissen zuordnen." else e.writeMessage
                        }
                    }
                }, attachMessage = attachMessage)
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = {
                        run {
                            document = store.api.analyzeDocument(id)
                            effectiveTripID?.let { store.refreshDetail(it) }
                            store.refreshInbox()
                        }
                    }, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Outlined.Refresh, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("Neu auswerten")
                    }
                    OutlinedButton(onClick = { confirmDelete = true }, enabled = !busy, modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = TB.colors.negative)) {
                        Icon(Icons.Outlined.Delete, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("Dokument löschen")
                    }
                }
            } else if (error == null) {
                Box(Modifier.fillMaxWidth().padding(top = 40.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            }
        }
    }
    if (confirmDelete) {
        ConfirmDialog("Dokument löschen?", "Datei und Verknüpfungen werden entfernt. Ereignisse bleiben bestehen.", "Löschen", onConfirm = {
            run {
                store.api.deleteDocument(id)
                effectiveTripID?.let { store.refreshDetail(it) }
                store.refreshInbox()
                Router.pop()
            }
        }, onDismiss = { confirmDelete = false })
    }
    if (viewing) document?.let { DocumentViewerDialog(it) { viewing = false } }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DocumentHeader(d: TBDocument, offline: Boolean) {
    val c = TB.colors
    PlainCard {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(d.displayTitle, style = TBType.title(22, FontWeight.Bold), color = c.ink)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                val s = d.analysisStatus
                TBChip(s.title,
                    when (s) { AnalysisStatus.DONE -> Icons.Outlined.CheckCircle; AnalysisStatus.FAILED -> Icons.Outlined.WarningAmber; else -> Icons.Outlined.HourglassEmpty },
                    when (s) { AnalysisStatus.FAILED -> c.negative; AnalysisStatus.DONE -> c.positive; else -> c.mute })
                if (offline) TBChip("Offline verfügbar", Icons.Outlined.CloudDone, c.positive)
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(d.fileName, style = TBType.mono(12, FontWeight.Normal), color = c.mute, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(d.sizeText, style = TBType.mono(12, FontWeight.Normal), color = c.mute)
                d.pages?.let { Text("$it Seiten", style = TBType.mono(12, FontWeight.Normal), color = c.mute) }
            }
            d.analysisError?.let { Text(it, style = TBType.text(14), color = c.negative) }
            d.createdAt?.let { Text("Hinzugefügt ${TBDate.displayDateTime(it)}", style = TBType.text(13), color = c.mute) }
        }
    }
}

/** Trip suggested by the server for a document without trip (`proposedTrip`): create it or attach to an existing one. */
@Composable
private fun ProposedTripCard(d: TBDocument, p: ProposedTrip, busy: Boolean, adopt: (JsonObject) -> Unit) {
    val store = LocalStore.current
    val c = TB.colors
    val candidates = p.candidateTripIds.mapNotNull { id -> store.trips.firstOrNull { it.id == id } }
    PlainCard {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            TBLabel("Vorgeschlagene Reise")
            Text(p.title ?: d.displayTitle, style = TBType.title(20), color = c.ink)
            val line = listOfNotNull(TBDate.range(p.startDate, p.endDate), p.destination?.takeIf { it.isNotEmpty() }).joinToString(" · ")
            if (line.isNotEmpty()) Text(line, style = TBType.text(14), color = c.mute)
            if (p.eventCount > 0) Text(if (p.eventCount == 1) "1 vorgeschlagenes Ereignis" else "${p.eventCount} vorgeschlagene Ereignisse",
                style = TBType.text(14), color = c.mute)
            Button(onClick = { adopt(JsonObject(emptyMap())) }, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Outlined.Luggage, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("Als neue Reise anlegen")
            }
            candidates.forEach { t ->
                OutlinedButton(onClick = { adopt(JsonObject(mapOf("tripId" to JsonPrimitive(t.id)))) }, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
                    Text("An «${t.title}» anhängen", maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

@Composable
private fun Addresses(d: TBDocument, linkedEvents: List<TripEvent>, detail: TripDetail?, onAttach: (TripEvent) -> Unit, attachMessage: String?) {
    val store = LocalStore.current
    val c = TB.colors
    val items: List<Pair<TripEvent?, EventPlace>> = linkedEvents.flatMap { e -> e.resolvedPlaces.map { e to it } }.ifEmpty {
        // Addresses delivered with the document (contract `addresses`), when no event is linked yet.
        d.addresses.filter { it.address != null || it.label != null }.map { a ->
            detail?.event(a.eventId ?: -1) to EventPlace("venue", a.label, a.address, a.lat, a.lon)
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SectionHeader("Erkannte Adressen")
        if (items.isEmpty()) Text("Aus diesem Dokument wurden keine Adressen erkannt.", style = TBType.text(15), color = c.mute)
        items.distinctBy { (e, p) -> "${e?.id}|${p.id}" }.forEach { (event, place) ->
            AddressPreview(event, place, store.catalog.typeOrFallback(event?.type))
        }
        val events = detail?.events.orEmpty().filter { it.type != "Aufgabe" }
        if (linkedEvents.isEmpty() && events.isNotEmpty()) {
            var menu by remember { mutableStateOf(false) }
            Box {
                OutlinedButton(onClick = { menu = true }, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Outlined.Link, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("Dem Ereignis zuordnen")
                }
                DropdownMenu(menu, { menu = false }) {
                    events.forEach { e -> DropdownMenuItem(text = { Text(e.title) }, onClick = { menu = false; onAttach(e) }) }
                }
            }
        }
        attachMessage?.let { InlineMessage(it, MessageStyle.INFO) }
    }
}

/** Address of a recognized place with a small map preview. */
@Composable
private fun AddressPreview(event: TripEvent?, place: EventPlace, type: EventTypeDef) {
    val context = LocalContext.current
    val c = TB.colors
    var coordinate by remember(place.id) { mutableStateOf(if (place.lat != null && place.lon != null) place.lat to place.lon else null) }
    var searched by remember(place.id) { mutableStateOf(coordinate != null) }
    LaunchedEffect(place.id) {
        if (coordinate != null) return@LaunchedEffect
        val q = place.address ?: place.label
        if (q != null) coordinate = PlaceResolver.resolve(context, q)
        searched = true
    }
    PlainCard(Modifier.clickable {
        val co = coordinate
        if (co != null) MapsLauncher.open(context, co.first, co.second, place.title) else (place.address ?: place.label)?.let { MapsLauncher.openQuery(context, it) }
    }) {
        coordinate?.let { (lat, lon) ->
            OsmMap(listOf(MapPoint(place.id, lat, lon, place.title, null, type.icon, type.color, event?.id, place.role)),
                Modifier.fillMaxWidth().height(110.dp), route = false, interactive = false)
        }
        Column(Modifier.padding(12.dp).semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(3.dp)) {
            TBLabel(listOfNotNull(event?.title, place.roleTitle).joinToString(" · "), size = 11)
            Text(place.title, style = TBType.title(17), color = c.ink)
            place.address?.let { Text(it, style = TBType.text(14), color = c.mute) }
            if (coordinate == null && !searched) Text("Adresse wird gesucht …", style = TBType.text(13), color = c.mute)
        }
    }
}
