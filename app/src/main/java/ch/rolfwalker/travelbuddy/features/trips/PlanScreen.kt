package ch.rolfwalker.travelbuddy.features.trips

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.Checklist
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import ch.rolfwalker.travelbuddy.api.ApiError
import ch.rolfwalker.travelbuddy.api.isCancellation
import ch.rolfwalker.travelbuddy.api.isOffline
import ch.rolfwalker.travelbuddy.api.userMessage
import ch.rolfwalker.travelbuddy.api.writeMessage
import ch.rolfwalker.travelbuddy.core.*
import ch.rolfwalker.travelbuddy.data.EventImagePrefs
import ch.rolfwalker.travelbuddy.data.LoadState
import ch.rolfwalker.travelbuddy.data.Prefs
import ch.rolfwalker.travelbuddy.features.events.EventFormDialog
import ch.rolfwalker.travelbuddy.ui.LocalStore
import ch.rolfwalker.travelbuddy.ui.Route
import ch.rolfwalker.travelbuddy.ui.Router
import ch.rolfwalker.travelbuddy.ui.components.*
import ch.rolfwalker.travelbuddy.ui.theme.TB
import ch.rolfwalker.travelbuddy.ui.theme.TBType
import kotlinx.coroutines.launch

/** Plan of a trip: header with numbers, band, days with events, actions (map, documents, team, calendar). Port of iOS `PlanView`. */
@Composable
fun PlanScreen(tripID: Int) {
    val store = LocalStore.current
    val scope = rememberCoroutineScope()
    val detail = store.detail(tripID)

    var showNewEvent by remember { mutableStateOf(false) }
    var newEventDay by remember { mutableStateOf<String?>(null) }
    var showEditTrip by remember { mutableStateOf(false) }
    var showCalendar by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var confirmDeleteWithLedger by remember { mutableStateOf(false) }
    var deleteError by remember { mutableStateOf<String?>(null) }
    var menuOpen by remember { mutableStateOf(false) }

    LaunchedEffect(tripID) { store.refreshDetail(tripID) }

    fun newEvent(day: String?) { newEventDay = day; showNewEvent = true }

    fun deleteTrip(withLedger: Boolean) {
        scope.launch {
            try {
                store.deleteTrip(tripID, withLedger)
                Router.open(AppDestination.Trips, store.activeTrip != null)
            } catch (e: Exception) {
                if (e.isCancellation) throw e
                val code = (e as? ApiError)?.code
                when {
                    e.isOffline -> deleteError = e.writeMessage
                    // Contract: a ledger with entries needs `?withLedger=1`; ask once more before deleting it too.
                    code == "has_ledger_entries" && !withLedger -> confirmDeleteWithLedger = true
                    code == "has_ledger" -> deleteError = "Die Reise hat eine Reisekasse. Lösche zuerst die Kasse."
                    else -> deleteError = e.userMessage
                }
            }
        }
    }

    TBScreen(
        detail?.trip?.title ?: "Reise",
        actions = {
            IconButton(onClick = { newEvent(null) }) { Icon(Icons.Filled.Add, "Ereignis hinzufügen") }
            Box {
                IconButton(onClick = { menuOpen = true }) { Icon(Icons.Filled.MoreVert, "Weitere Aktionen") }
                DropdownMenu(menuOpen, { menuOpen = false }) {
                    DropdownMenuItem(text = { Text("Reise bearbeiten") }, leadingIcon = { Icon(Icons.Outlined.Edit, null) },
                        enabled = detail != null, onClick = { menuOpen = false; showEditTrip = true })
                    DropdownMenuItem(text = { Text("Kalender exportieren") }, leadingIcon = { Icon(Icons.Outlined.EditCalendar, null) },
                        onClick = { menuOpen = false; showCalendar = true })
                    DropdownMenuItem(text = { Text("Reise löschen", color = TB.colors.negative) },
                        leadingIcon = { Icon(Icons.Outlined.Delete, null, tint = TB.colors.negative) },
                        onClick = { menuOpen = false; confirmDelete = true })
                }
            }
        },
    ) { padding ->
        Refreshable(onRefresh = { store.refreshDetail(tripID) }, modifier = Modifier.padding(padding)) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
                LazyColumn(
                    Modifier.widthIn(max = 760.dp).fillMaxSize(),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    if (store.isOffline) item(key = "offline") { OfflineBanner(store.detailSavedAt[tripID]) }
                    if (detail != null) {
                        planContent(detail, store.catalog, onNewEvent = ::newEvent)
                    } else {
                        item(key = "state") {
                            val state = store.detailStates[tripID]
                            if (state is LoadState.Failed) {
                                StateMessage("Reise nicht verfügbar", state.message, actionTitle = "Wiederholen",
                                    action = { scope.launchCatching { store.refreshDetail(tripID) } })
                            } else {
                                Box(Modifier.fillMaxWidth().padding(top = 40.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showNewEvent) {
        EventFormDialog(tripID, editing = null, startDate = newEventDay, onDismiss = { showNewEvent = false }, onSaved = { id ->
            showNewEvent = false
            if (id != null) Router.push(Route.Event(tripID, id))
        })
    }
    if (showEditTrip && detail != null) TripFormDialog(editing = detail.trip, onDismiss = { showEditTrip = false })
    if (showCalendar) TripCalendarExportSheet(tripID, detail?.trip?.title ?: "Reise", onDismiss = { showCalendar = false })
    if (confirmDelete) {
        ConfirmDialog("Reise löschen?", "Alle Ereignisse der Reise werden gelöscht. Das lässt sich nicht rückgängig machen.", "Reise löschen",
            onConfirm = { deleteTrip(false) }, onDismiss = { confirmDelete = false })
    }
    if (confirmDeleteWithLedger) {
        ConfirmDialog("Reisekasse mit Buchungen",
            "Die Reisekasse dieser Reise hat Buchungen. Sie wird zusammen mit der Reise gelöscht. Das lässt sich nicht rückgängig machen.",
            "Reise und Kasse löschen", onConfirm = { deleteTrip(true) }, onDismiss = { confirmDeleteWithLedger = false })
    }
    ErrorDialog(deleteError, title = "Löschen nicht möglich") { deleteError = null }
}

private fun androidx.compose.foundation.lazy.LazyListScope.planContent(d: TripDetail, catalog: EventCatalog, onNewEvent: (String?) -> Unit) {
    val tripID = d.trip.id
    item(key = "header") { PlanHeader(d) }
    item(key = "actions") { QuickActions(d) }
    val proposals = d.events.count { it.status.isProposal }
    if (proposals > 0) item(key = "review") { ReviewTeaser(proposals) }
    if (d.events.isEmpty()) {
        item(key = "empty") {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                IllustrationCard("reise", height = 130.dp)
                StateMessage("Noch keine Ereignisse", "Erfasse Flüge, Hotels und Ausflüge oder importiere Buchungsbestätigungen als PDF.",
                    icon = Icons.Outlined.EditCalendar, actionTitle = "Ereignis hinzufügen", action = { onNewEvent(null) })
            }
        }
        return
    }
    item(key = "band") { TripBand(d, catalog) }
    val groups = TripTimeline.groups(d.events, d.trip.startDate, d.trip.zone)
    val today = TBDate.isoDay(AppClock.now(), d.trip.zone)
    groups.forEach { group ->
        item(key = "day-${group.id}") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                DayHeader(group, today, onNewEvent)
                PlainCard {
                    group.events.forEachIndexed { i, e ->
                        EventRow(e, d.trip.timezone, catalog) { Router.push(Route.Event(tripID, e.id)) }
                        if (i < group.events.lastIndex) TBDivider(Modifier.padding(start = 64.dp))
                    }
                }
            }
        }
    }
}

private val titleShadow = Shadow(Color.Black.copy(alpha = 0.35f), Offset(0f, 2f), 6f)

@Composable
private fun PlanHeader(d: TripDetail) {
    val c = TB.colors
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Box {
            TripCover(d.trip.coverUrl, height = 120.dp)
            Column(Modifier.align(Alignment.BottomStart).padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                d.trip.destination?.let {
                    Text(it.uppercase(), style = TBType.label(12).copy(shadow = titleShadow), color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Text(d.trip.title, style = TBType.title(28, FontWeight.Bold).copy(shadow = titleShadow), color = Color.White,
                    modifier = Modifier.semantics { heading() })
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            StatTile(dayCount(d.trip)?.toString() ?: "–", "Tage", Modifier.weight(1f))
            StatTile("${d.travelers.size}", "Personen", Modifier.weight(1f))
            StatTile("${d.events.size}", "Ereignisse", Modifier.weight(1f))
        }
        TBDate.range(d.trip.startDate, d.trip.endDate)?.let { Text(it, style = TBType.mono(14, FontWeight.Medium), color = c.mute) }
    }
}

private fun dayCount(t: Trip): Int? {
    val s = t.startDate ?: return null
    val e = t.endDate ?: return null
    return TBDate.days(s, e)?.plus(1)
}

@Composable
private fun QuickActions(d: TripDetail) {
    val tripID = d.trip.id
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        QuickAction("Karte", Icons.Outlined.Map, Modifier.weight(1f)) { Router.push(Route.Map(tripID)) }
        QuickAction("Dokumente", Icons.Outlined.Description, Modifier.weight(1f)) { Router.push(Route.Documents(tripID)) }
        QuickAction("Team", Icons.Outlined.Group, Modifier.weight(1f)) { Router.push(Route.Participants(tripID)) }
        d.trip.ledgerId?.let { ledger -> QuickAction("Kasse", Icons.Outlined.CreditCard, Modifier.weight(1f)) { Router.push(Route.Ledger(ledger)) } }
    }
}

@Composable
private fun QuickAction(title: String, icon: ImageVector, modifier: Modifier, onClick: () -> Unit) {
    val c = TB.colors
    OutlinedCard(
        onClick = onClick, modifier = modifier.heightIn(min = 56.dp),
        shape = RoundedCornerShape(TB.cardRadius),
        colors = CardDefaults.outlinedCardColors(containerColor = c.surface, contentColor = c.ink),
        border = androidx.compose.foundation.BorderStroke(1.dp, c.line),
    ) {
        Column(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Icon(icon, null, Modifier.size(22.dp))
            Text(title, style = TBType.text(12, FontWeight.SemiBold), maxLines = 1)
        }
    }
}

/** Hint to proposals waiting for review (→ review list). Port of iOS `ReviewTeaser`. */
@Composable
fun ReviewTeaser(count: Int) {
    val c = TB.colors
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(TB.cardRadius)).background(c.surface)
            .dashedBorder(c.accent.copy(alpha = 0.6f), radius = TB.cardRadius)
            .clickable { Router.push(Route.Review) }.padding(14.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(Icons.Filled.Checklist, null, tint = c.accent, modifier = Modifier.size(24.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text("$count Vorschl${if (count == 1) "ag" else "äge"} zu prüfen", style = TBType.title(18), color = c.ink)
            Text("Aus Dokumenten erkannt, noch nicht bestätigt.", style = TBType.text(13), color = c.mute)
        }
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = c.mute)
    }
}

@Composable
private fun DayHeader(g: TripDayGroup, today: String, onNewEvent: (String?) -> Unit) {
    val c = TB.colors
    Row(Modifier.fillMaxWidth().padding(top = 6.dp).semantics(mergeDescendants = true) { heading() },
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        val key = g.dayKey
        if (key != null) {
            if (key == today) TBChip("Heute", tint = c.accent)
            Text(TBDate.longDay(key), style = TBType.text(15, FontWeight.SemiBold), color = c.ink, modifier = Modifier.weight(1f))
            g.dayNumber?.let { TBLabel("Tag $it", size = 11) }
            IconButton(onClick = { onNewEvent(key) }, modifier = Modifier.size(36.dp)) {
                Icon(Icons.Outlined.AddCircleOutline, "Ereignis am ${TBDate.display(key)} hinzufügen", tint = c.mute)
            }
        } else {
            Text("Ohne Datum", style = TBType.text(15, FontWeight.SemiBold), color = c.ink, modifier = Modifier.weight(1f))
        }
    }
}

/** Row of an event in the plan: time, type badge, title, summary, status. Port of iOS `EventRowView`. */
@Composable
fun EventRow(event: TripEvent, tripZoneID: String?, catalog: EventCatalog, onClick: () -> Unit) {
    val c = TB.colors
    val type = catalog.typeOrFallback(event.type)
    val summary = type.summary.mapNotNull { EventFacts.fact(it, event, type, catalog, null)?.value }
    val showImage = EventImagePrefs.isVisible(event, Prefs.showGeneratedImages)
    Box(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().clickable(onClickLabel = "Öffnet das Ereignis", onClick = onClick)
                .padding(start = 12.dp, top = 12.dp, bottom = 12.dp, end = if (showImage) 72.dp else 12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(Modifier.width(52.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                val t = event.startTime
                if (t != null) {
                    Text(t, style = TBType.mono(15, FontWeight.SemiBold), color = c.ink)
                    val z = event.startTz
                    if (z != null && TripClock.differs(z, tripZoneID)) {
                        Text(TripClock.placeName(z), style = TBType.text(10), color = c.mute, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                } else {
                    Text("–:–", style = TBType.mono(15, FontWeight.Normal), color = c.mute)
                }
            }
            TypeBadge(type.icon, type.color, 34.dp)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(event.title, style = TBType.text(16, FontWeight.SemiBold), color = c.ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (summary.isNotEmpty()) {
                    Text(summary.take(3).joinToString(" · "), style = TBType.text(13), color = c.mute, maxLines = 2, overflow = TextOverflow.Ellipsis)
                } else (event.provider ?: event.location)?.let {
                    Text(it, style = TBType.text(13), color = c.mute, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    StatusChip(event.status)
                    if (event.hasDocuments) Icon(Icons.Filled.AttachFile, "Dokument angehängt", tint = c.mute, modifier = Modifier.size(14.dp))
                    event.bookingReference?.let { Text(it, style = TBType.mono(11, FontWeight.Normal), color = c.mute, maxLines = 1) }
                }
            }
        }
        // The thumbnail lies above the row so the row height does not change.
        if (showImage) EventImageThumb(event, 48.dp, Modifier.align(Alignment.TopEnd).padding(top = 12.dp, end = 12.dp))
    }
}

/** Small event image; tap opens the large view. Port of iOS `EventImageThumb`. */
@Composable
fun EventImageThumb(event: TripEvent, size: Dp = 52.dp, modifier: Modifier = Modifier) {
    val path = event.imageUrl ?: return
    val c = TB.colors
    var showFull by remember { mutableStateOf(false) }
    val px = with(LocalDensity.current) { (size * 2).roundToPx() }
    val shape = RoundedCornerShape(8.dp)
    RemoteImage(
        ImageSource.Media(path),
        modifier.size(size).clip(shape).border(0.5.dp, c.line, shape)
            .clickable { showFull = true }.semantics { contentDescription = "Bild vergrössern: ${event.title}" },
        maxPx = px,
    ) {
        Box(Modifier.fillMaxSize().background(c.surface2), contentAlignment = Alignment.Center) { Icon(Icons.Outlined.Image, null, tint = c.mute) }
    }
    if (showFull) EventImageViewer(path, event.title) { showFull = false }
}

/** Large view of the event image (full resolution, no cropping). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EventImageViewer(path: String, title: String, onDismiss: () -> Unit) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Scaffold(
            containerColor = Color.Black,
            topBar = {
                TopAppBar(
                    title = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = TBType.title(20)) },
                    navigationIcon = { IconButton(onClick = onDismiss) { Icon(Icons.Filled.Close, "Schliessen") } },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Black, titleContentColor = Color.White,
                        navigationIconContentColor = Color.White),
                )
            },
        ) { padding ->
            RemoteImage(ImageSource.Media(path), Modifier.fillMaxSize().padding(padding), maxPx = 2400, contentScale = ContentScale.Fit) {
                CircularProgressIndicator(color = Color.White)
            }
        }
    }
}

/** Band: one cell per trip day, colored by the main type of the day; today marked. Port of iOS `TripBand`. */
@Composable
fun TripBand(detail: TripDetail, catalog: EventCatalog) {
    val start = detail.trip.startDate ?: return
    val end = detail.trip.endDate ?: return
    val n = TBDate.days(start, end) ?: return
    if (n < 0 || n >= 120) return
    val c = TB.colors
    val today = TBDate.isoDay(AppClock.now(), detail.trip.zone)
    Column(Modifier.semantics(mergeDescendants = true) { contentDescription = "Verlauf über ${n + 1} Tage" },
        verticalArrangement = Arrangement.spacedBy(6.dp)) {
        TBLabel("Verlauf")
        Row(Modifier.fillMaxWidth().height(22.dp), horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.Bottom) {
            for (i in 0..n) {
                val day = TBDate.addDays(i, start) ?: start
                val first = detail.events.firstOrNull { it.startDate == day }
                val color = first?.let { c.type(catalog.typeOrFallback(it.type).color) } ?: c.line
                val isToday = day == today
                Box(Modifier.weight(1f).height(if (isToday) 22.dp else 14.dp).clip(RoundedCornerShape(2.dp)).background(color)) {
                    if (isToday) Box(Modifier.fillMaxWidth().height(3.dp).background(c.accent))
                }
            }
        }
        Row(Modifier.fillMaxWidth()) {
            Text(TBDate.display(start), style = TBType.mono(11, FontWeight.Normal), color = c.mute)
            Spacer(Modifier.weight(1f))
            Text(TBDate.display(end), style = TBType.mono(11, FontWeight.Normal), color = c.mute)
        }
    }
}
