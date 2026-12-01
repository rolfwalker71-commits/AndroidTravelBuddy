package ch.rolfwalker.travelbuddy.features.events

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.outlined.AddPhotoAlternate
import androidx.compose.material.icons.automirrored.outlined.CallMerge
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.CreditCard
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.DownloadDone
import androidx.compose.material.icons.outlined.EventAvailable
import androidx.compose.material.icons.outlined.HideImage
import androidx.compose.material.icons.outlined.HourglassEmpty
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.LinkOff
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material.icons.outlined.SearchOff
import androidx.compose.material.icons.outlined.Verified
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import ch.rolfwalker.travelbuddy.api.isCancellation
import ch.rolfwalker.travelbuddy.api.writeMessage
import ch.rolfwalker.travelbuddy.core.*
import ch.rolfwalker.travelbuddy.data.EventImagePrefs
import ch.rolfwalker.travelbuddy.data.LoadState
import ch.rolfwalker.travelbuddy.data.Prefs
import ch.rolfwalker.travelbuddy.features.documents.DocumentIntake
import ch.rolfwalker.travelbuddy.features.documents.DocumentIntakeMenu
import ch.rolfwalker.travelbuddy.features.documents.UploadStatusList
import ch.rolfwalker.travelbuddy.features.ledger.LedgerTakeover
import ch.rolfwalker.travelbuddy.ui.LocalStore
import ch.rolfwalker.travelbuddy.ui.Route
import ch.rolfwalker.travelbuddy.ui.Router
import ch.rolfwalker.travelbuddy.ui.components.*
import ch.rolfwalker.travelbuddy.ui.theme.TB
import ch.rolfwalker.travelbuddy.ui.theme.TBType
import kotlinx.coroutines.launch

/**
 * Event detail (port of iOS `EventDetailView`): header with the important facts, **map above the booking data**,
 * booking data with origin dots, price and payment, participants, documents, comments.
 * [action]: `document` opens the first document, `route` starts directions (iOS `pendingAction`).
 */
@Composable
fun EventDetailScreen(tripID: Int, eventID: Int, action: String) {
    val store = LocalStore.current
    val catalog = store.catalog
    val detail = store.detail(tripID)
    val event = detail?.event(eventID)
    val scope = rememberCoroutineScope()

    var showEdit by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var confirmDiscard by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var triggerRoute by remember { mutableStateOf(false) }
    var actionHandled by rememberSaveable(tripID, eventID, action) { mutableStateOf(false) }
    var seenEvent by remember { mutableStateOf(false) }
    var leaving by remember { mutableStateOf(false) }
    val intake = remember { DocumentIntake() }
    val imageTools = rememberEventImageTools(event)

    LaunchedEffect(tripID) { if (store.detail(tripID) == null) store.refreshDetail(tripID) }

    // Pending action from a notification / deep link.
    LaunchedEffect(event?.id, event?.documents?.size, event?.documentIds?.size) {
        val e = event ?: return@LaunchedEffect
        if (actionHandled) return@LaunchedEffect
        actionHandled = true
        when (action) {
            "route" -> triggerRoute = true
            "document" -> (e.documents.firstOrNull()?.id ?: e.documentIds.firstOrNull())?.let { Router.push(Route.Document(it, tripID)) }
        }
    }

    // Deleted (here, in the form or by merging): back to the previous screen.
    LaunchedEffect(event == null, detail == null) {
        if (event != null) seenEvent = true
        else if (seenEvent && detail != null && !leaving) { leaving = true; Router.pop() }
    }

    fun run(block: suspend () -> Unit) {
        busy = true
        errorMessage = null
        scope.launch {
            try { block() } catch (e: Exception) { if (e.isCancellation) throw e; errorMessage = e.writeMessage } finally { busy = false }
        }
    }

    val title = event?.let { catalog.typeOrFallback(it.type).label } ?: "Ereignis"
    TBScreen(
        title = title,
        actions = {
            if (event != null) {
                Box {
                    IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, "Aktionen") }
                    DropdownMenu(menu, { menu = false }) {
                        DropdownMenuItem(text = { Text("Bearbeiten") }, leadingIcon = { Icon(Icons.Filled.Edit, null) }, onClick = { menu = false; showEdit = true })
                        if (store.isAdmin) {
                            HorizontalDivider(color = TB.colors.line)
                            DropdownMenuItem(text = { Text("Eigenes Bild hochladen …") }, leadingIcon = { Icon(Icons.Outlined.AddPhotoAlternate, null) },
                                enabled = imageTools.busy == null, onClick = { menu = false; imageTools.upload() })
                            DropdownMenuItem(text = { Text("Mit KI neu erzeugen …") }, leadingIcon = { Icon(Icons.Filled.AutoAwesome, null) },
                                enabled = imageTools.busy == null, onClick = { menu = false; imageTools.showRegenerate = true })
                            if (imageTools.hasImage) {
                                DropdownMenuItem(text = { Text("Bild entfernen", color = TB.colors.negative) },
                                    leadingIcon = { Icon(Icons.Outlined.HideImage, null, tint = TB.colors.negative) },
                                    enabled = imageTools.busy == null, onClick = { menu = false; imageTools.confirmRemove = true })
                            }
                            HorizontalDivider(color = TB.colors.line)
                        }
                        DropdownMenuItem(text = { Text("Löschen", color = TB.colors.negative) }, leadingIcon = { Icon(Icons.Outlined.Delete, null, tint = TB.colors.negative) },
                            onClick = { menu = false; confirmDelete = true })
                    }
                }
            }
        },
    ) { padding ->
        when {
            event != null -> Refreshable({ store.refreshDetail(tripID) }, Modifier.padding(padding)) {
                ScreenColumn(PaddingValues(0.dp)) {
                    val type = catalog.typeOrFallback(event.type)
                    if (store.isOffline) OfflineBanner(store.detailSavedAt[tripID])
                    errorMessage?.let { InlineMessage(it) }
                    imageTools.busyText?.let { InlineMessage(it, MessageStyle.INFO) }
                    if (event.status.isProposal) ProposalBanner(event, detail, busy,
                        onConfirm = { run { store.confirmEvent(tripID, eventID) } },
                        onEdit = { showEdit = true },
                        onMerge = { target ->
                            run {
                                leaving = true
                                store.mergeEvent(tripID, eventID, target)
                                Router.pop()
                                Router.push(Route.Event(tripID, target))
                            }
                        },
                        onDiscard = { confirmDiscard = true })
                    Header(event, type, detail)
                    EventMapCard(event, type, autoRoute = triggerRoute) { triggerRoute = false }
                    BookingData(event, type, detail, catalog)
                    PriceCard(event, detail, store.currentLedgerID(tripID) != null)
                    ParticipantsCard(event, detail)
                    DocumentsCard(event, tripID, intake, store.offlineDocumentIDs) { docID ->
                        run { store.api.detachDocument(tripID, eventID, docID); store.refreshDetail(tripID) }
                    }
                    CommentsCard(event, busy,
                        canDelete = { c -> c.userId == store.user.id || store.user.isAdmin },
                        onDelete = { c -> run { store.deleteComment(tripID, eventID, c.id) } },
                        onAdd = { text, done -> run { store.addComment(tripID, eventID, text); done() } })
                    Spacer(Modifier.height(16.dp))
                }
            }
            store.detailStates[tripID] == LoadState.Loading || detail == null ->
                Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            else -> StateMessage("Ereignis nicht gefunden", "Es wurde möglicherweise gelöscht.", icon = Icons.Outlined.SearchOff, modifier = Modifier.padding(padding))
        }
    }

    imageTools.Dialogs()
    if (showEdit && event != null) EventFormDialog(tripID, editing = event, onDismiss = { showEdit = false })
    if (confirmDelete) ConfirmDialog("Ereignis löschen?", null, "Löschen", onConfirm = {
        run { leaving = true; store.deleteEvent(tripID, eventID); Router.pop() }
    }, onDismiss = { confirmDelete = false })
    if (confirmDiscard) ConfirmDialog("Vorschlag verwerfen?", "Das vorgeschlagene Ereignis wird gelöscht. Das Dokument bleibt erhalten.", "Verwerfen", onConfirm = {
        run { leaving = true; store.deleteEvent(tripID, eventID); store.refreshInbox(); Router.pop() }
    }, onDismiss = { confirmDiscard = false })
}

// MARK: Header

@Composable
private fun Header(e: TripEvent, type: EventTypeDef, detail: TripDetail?) {
    val store = LocalStore.current
    val c = TB.colors
    val tripZone = detail?.trip?.timezone
    val facts = EventFacts.big(e, store.catalog, store.myParticipantID(e.tripId), limit = 4)
    TicketCard(type.icon, type.color, type.label, reference = e.bookingReference, status = e.status) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(e.title, style = TBType.title(26, FontWeight.Bold), color = c.ink)
                    e.provider?.let { Text(it, style = TBType.text(16), color = c.mute) }
                }
                if (EventImagePrefs.isVisible(e, Prefs.showGeneratedImages)) EventImageThumb(e, 96.dp)
            }
            TimeLine(type.startLabel, e.startDate, e.startTime, e.startTz, tripZone)
            if ((e.endDate != null || e.endTime != null) && type.endLabel.isNotEmpty()) {
                TimeLine(type.endLabel, e.endDate ?: e.startDate, e.endTime, e.endTz ?: e.startTz, tripZone)
            }
            if (facts.isNotEmpty()) { TBDivider(); FactGrid(facts) }
        }
    }
}

@Composable
private fun TimeLine(label: String, date: String?, time: String?, zone: String?, tripZone: String?) {
    val c = TB.colors
    Row(Modifier.semantics(mergeDescendants = true) {}, verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        TBLabel(label, Modifier.width(96.dp).padding(top = 4.dp), size = 11)
        Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (date != null) Text(TBDate.shortDay(date), style = TBType.mono(16), color = c.ink)
                else Text("ohne Datum", style = TBType.text(15), color = c.mute)
                if (time != null) Text(time, style = TBType.mono(20, FontWeight.SemiBold), color = c.ink)
            }
            if (zone != null && TripClock.differs(zone, tripZone)) Text("Ortszeit ${TripClock.placeName(zone)}", style = TBType.text(12), color = c.mute)
        }
    }
}

// MARK: Proposal

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ProposalBanner(e: TripEvent, detail: TripDetail?, busy: Boolean, onConfirm: () -> Unit, onEdit: () -> Unit, onMerge: (Int) -> Unit, onDiscard: () -> Unit) {
    val c = TB.colors
    val candidates = (detail?.events ?: emptyList()).filter { it.id != e.id && it.status == EventStatus.CONFIRMED && it.type == e.type }
    var mergeMenu by remember { mutableStateOf(false) }
    PlainCard {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StatusChip(e.status)
                Text("Aus einem Dokument erkannt. Bitte prüfen.", style = TBType.text(14), color = c.mute)
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onConfirm, enabled = !busy) { Icon(Icons.Filled.Check, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Übernehmen") }
                OutlinedButton(onClick = onEdit, enabled = !busy) { Icon(Icons.Filled.Edit, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Bearbeiten") }
                if (candidates.isNotEmpty()) {
                    Box {
                        OutlinedButton(onClick = { mergeMenu = true }, enabled = !busy) {
                            Icon(Icons.AutoMirrored.Outlined.CallMerge, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Zusammenführen")
                        }
                        DropdownMenu(mergeMenu, { mergeMenu = false }) {
                            candidates.forEach { t ->
                                DropdownMenuItem(text = {
                                    Column {
                                        Text(t.title)
                                        t.startDate?.let { d -> Text(TBDate.display(d), style = TBType.mono(12), color = c.mute) }
                                    }
                                }, onClick = { mergeMenu = false; onMerge(t.id) })
                            }
                        }
                    }
                }
                OutlinedButton(onClick = onDiscard, enabled = !busy, colors = ButtonDefaults.outlinedButtonColors(contentColor = c.negative)) {
                    Icon(Icons.Outlined.Delete, "Verwerfen", Modifier.size(18.dp))
                }
            }
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        }
    }
}

// MARK: Booking data

private data class DataGroup(val title: String, val rows: List<Pair<CatalogField, String>>)

@Composable
private fun BookingData(e: TripEvent, type: EventTypeDef, detail: TripDetail?, catalog: EventCatalog) {
    val groups = mutableListOf<DataGroup>()
    val commonRows = catalog.commonFields.filter { it.key in listOf("provider", "bookingReference", "website", "phone", "address", "location") }.mapNotNull { f ->
        val v = when (f.key) {
            "provider" -> e.provider; "bookingReference" -> e.bookingReference; "website" -> e.website
            "phone" -> e.phone; "address" -> e.address; "location" -> e.location; else -> null
        }
        if (v.isNullOrEmpty()) null else f to v
    }
    if (commonRows.isNotEmpty()) groups.add(DataGroup("Buchung", commonRows))
    for (s in type.sections) {
        val rows = s.fields.mapNotNull { f -> displayValue(f, e, detail)?.let { f to it } }
        if (rows.isNotEmpty()) groups.add(DataGroup(s.title, rows))
    }
    if (groups.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        SectionHeader("Buchungsdaten")
        PlainCard {
            groups.forEachIndexed { gi, g ->
                if (gi > 0) TBDivider()
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    TBLabel(g.title, size = 11)
                    g.rows.forEach { (f, v) -> DataRow(f, v, e) }
                }
            }
        }
    }
}

@Composable
private fun DataRow(f: CatalogField, value: String, e: TripEvent) {
    val c = TB.colors
    val context = LocalContext.current
    Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}, verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(Modifier.width(130.dp).padding(top = 2.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            Text(f.label, style = TBType.text(14), color = c.mute, modifier = Modifier.weight(1f, fill = false))
            OriginDot(e.fieldsMeta[f.key])
        }
        val isPhone = f.key == "phone" || f.key.lowercase().contains("phone")
        when {
            f.key == "website" -> Text(value, style = TBType.text(16).copy(textDecoration = TextDecoration.Underline), color = c.accent,
                modifier = Modifier.weight(1f).clickable { openUrl(context, if (value.startsWith("http")) value else "https://$value") })
            isPhone -> Text(value, style = TBType.mono(15), color = c.accent,
                modifier = Modifier.weight(1f).clickable { openUrl(context, "tel:" + value.filter { it.isDigit() || it == '+' }) })
            else -> SelectionContainer(Modifier.weight(1f)) {
                Text(value, style = if (monoLike(f)) TBType.mono(16) else TBType.text(16), color = c.ink)
            }
        }
    }
}

private fun monoLike(f: CatalogField): Boolean =
    f.kind == FieldKind.TIME || f.kind == FieldKind.NUMBER || f.kind == FieldKind.MONEY || f.kind == FieldKind.AIRPORT || f.key == "bookingReference" ||
        f.transform == "upper" || f.key in listOf("cabin", "deck", "seat", "terminal", "accessCode")

private fun displayValue(f: CatalogField, e: TripEvent, detail: TripDetail?): String? = when (f.kind) {
    FieldKind.PASSENGERS -> {
        val travelers = detail?.travelers ?: emptyList()
        val lines = (e.details[f.key].arr ?: emptyList()).mapNotNull { it.obj }.mapNotNull { p ->
            val name = travelers.firstOrNull { it.id == p["participantId"].int }?.displayName ?: "Person"
            val rest = f.fields.mapNotNull { sub -> p[sub.key].str?.let { "${sub.label} $it" } }
            if (rest.isEmpty()) null else "$name: " + rest.joinToString(", ")
        }
        lines.takeIf { it.isNotEmpty() }?.joinToString("\n")
    }
    FieldKind.MONEY -> e.details[f.key].str?.toLongOrNull()?.let { Money.formatted(it, e.currency ?: detail?.trip?.currency ?: "CHF") }
    FieldKind.BOOL -> e.details[f.key].bool?.let { if (it) "Ja" else "Nein" }
    FieldKind.SELECT -> e.detail(f.key)?.let { f.optionLabel(it) }
    FieldKind.NUMBER -> e.detail(f.key)?.let { v ->
        if (f.unit == "Min.") v.toIntOrNull()?.let { TBDate.duration(it) } ?: v else f.unit?.let { "$v $it" } ?: v
    }
    FieldKind.DATE -> e.detail(f.key)?.let { TBDate.display(it) }
    FieldKind.PARTICIPANT -> e.details[f.key].int?.let { id -> detail?.travelers?.firstOrNull { it.id == id }?.displayName } ?: e.detail(f.key)
    else -> e.detail(f.key)
}

private fun openUrl(context: Context, url: String) {
    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}

// MARK: Price

@Composable
private fun PriceCard(e: TripEvent, detail: TripDetail?, hasLedger: Boolean) {
    if (e.priceMinor == null && e.paymentStatus == null && e.cancelUntil == null) return
    val store = LocalStore.current
    val c = TB.colors
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var ledgerMessage by remember { mutableStateOf<String?>(null) }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        SectionHeader("Preis und Zahlung")
        PlainCard {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    e.priceMinor?.let { Text(Money.formatted(it, e.currency ?: detail?.trip?.currency ?: "CHF"), style = TBType.mono(22, FontWeight.SemiBold), color = c.ink) }
                    Spacer(Modifier.weight(1f))
                    e.paymentStatus?.let { s ->
                        val paid = s == PaymentStatus.PAID
                        TBChip(s.title, if (paid) Icons.Outlined.CheckCircle else Icons.Outlined.RadioButtonUnchecked, if (paid) c.positive else c.mute)
                    }
                }
                val paidBy = e.paidByParticipantId?.let { id -> detail?.travelers?.firstOrNull { it.id == id }?.displayName }
                if (paidBy != null) Text("Bezahlt von $paidBy", style = TBType.text(15), color = c.mute)
                e.cancelUntil?.let {
                    IconLine(Icons.Outlined.EventAvailable, "Kostenlos stornierbar bis ${TBDate.display(it)}", c.ink, 15)
                }
                if (e.expenseId != null) {
                    IconLine(Icons.Outlined.Verified, "In der Reisekasse erfasst", c.positive, 14)
                } else if (e.priceMinor != null && hasLedger) {
                    OutlinedButton(onClick = {
                        busy = true
                        scope.launch {
                            try { LedgerTakeover.perform(store, e); ledgerMessage = "Ausgabe in der Reisekasse angelegt." }
                            catch (ex: Exception) { if (ex.isCancellation) throw ex; ledgerMessage = ex.writeMessage }
                            finally { busy = false }
                        }
                    }, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Outlined.CreditCard, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("In Reisekasse übernehmen")
                    }
                }
                ledgerMessage?.let { Text(it, style = TBType.text(13), color = c.mute) }
            }
        }
    }
}

@Composable
private fun IconLine(icon: androidx.compose.ui.graphics.vector.ImageVector, text: String, color: androidx.compose.ui.graphics.Color, size: Int) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Icon(icon, null, tint = color, modifier = Modifier.size(18.dp))
        Text(text, style = TBType.text(size), color = color)
    }
}

// MARK: Participants

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ParticipantsCard(e: TripEvent, detail: TripDetail?) {
    val c = TB.colors
    val all = detail?.travelers ?: emptyList()
    val chosen = if (e.participantIds.isEmpty()) all else all.filter { it.id in e.participantIds }
    if (chosen.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        SectionHeader("Wer ist dabei", trailing = if (e.participantIds.isEmpty()) "alle" else null)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            chosen.forEach { t ->
                Row(
                    Modifier.clip(CircleShape).background(c.surface).border(1.dp, c.line, CircleShape).padding(horizontal = 10.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    TravelerAvatar(t, 24.dp)
                    Text(t.displayName, style = TBType.text(15, FontWeight.Medium), color = c.ink)
                }
            }
        }
    }
}

// MARK: Documents

@Composable
private fun DocumentsCard(e: TripEvent, tripID: Int, intake: DocumentIntake, offlineIDs: Set<Int>, onDetach: (Int) -> Unit) {
    val c = TB.colors
    val docs = e.documents.toMutableList()
    e.documentIds.forEach { id -> if (docs.none { it.id == id }) docs.add(TBDocument(id = id, title = "Dokument $id")) }
    var detach by remember { mutableStateOf<TBDocument?>(null) }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        SectionHeader("Dokumente", action = {
            DocumentIntakeMenu(intake, tripID, e.id) { open ->
                TextButton(onClick = open) {
                    Icon(Icons.Filled.Add, null, Modifier.size(18.dp), tint = c.accent); Spacer(Modifier.width(4.dp))
                    Text("Hinzufügen", style = TBType.title(14), color = c.accent)
                }
            }
        })
        UploadStatusList(intake)
        if (docs.isEmpty() && intake.items.isEmpty()) {
            Text("Noch keine Dokumente. Füge ein PDF, einen Scan oder ein Foto hinzu.", style = TBType.text(14), color = c.mute)
        }
        if (docs.isNotEmpty()) {
            PlainCard {
                docs.forEachIndexed { i, d ->
                    DocumentLine(d, d.id in offlineIDs, onOpen = { Router.push(Route.Document(d.id, tripID)) }, onDetach = { detach = d })
                    if (i < docs.lastIndex) TBDivider()
                }
            }
        }
    }
    detach?.let { d ->
        ConfirmDialog("Dokument vom Ereignis lösen?", "«${d.displayTitle}» bleibt in der Reise erhalten.", "Lösen",
            onConfirm = { onDetach(d.id) }, onDismiss = { detach = null })
    }
}

@Composable
private fun DocumentLine(d: TBDocument, offline: Boolean, onOpen: () -> Unit, onDetach: () -> Unit) {
    val c = TB.colors
    var menu by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onOpen).padding(start = 12.dp, top = 8.dp, bottom = 8.dp, end = 0.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        val shape = RoundedCornerShape(6.dp)
        RemoteImage(ImageSource.Thumbnail(d.id), Modifier.size(width = 48.dp, height = 56.dp).clip(shape).border(1.dp, c.line, shape), maxPx = 160) {
            Box(Modifier.fillMaxSize().background(c.surface2), contentAlignment = Alignment.Center) {
                Icon(if (d.isPDF) Icons.Outlined.Description else Icons.Outlined.Image, null, tint = c.mute)
            }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(d.displayTitle, style = TBType.text(16, FontWeight.SemiBold), color = c.ink, maxLines = 2)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                d.pages?.let { Text("$it S.", style = TBType.mono(12, FontWeight.Normal), color = c.mute) }
                if (d.sizeBytes > 0) Text(d.sizeText, style = TBType.mono(12, FontWeight.Normal), color = c.mute)
                if (offline) Icon(Icons.Outlined.DownloadDone, "Offline verfügbar", tint = c.positive, modifier = Modifier.size(14.dp))
            }
            if (d.analysisStatus != AnalysisStatus.DONE) {
                val failed = d.analysisStatus == AnalysisStatus.FAILED
                TBChip(d.analysisStatus.title, if (failed) Icons.Outlined.WarningAmber else Icons.Outlined.HourglassEmpty, if (failed) c.negative else c.mute)
            }
        }
        Box {
            IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, "Aktionen für ${d.displayTitle}", tint = c.mute) }
            DropdownMenu(menu, { menu = false }) {
                DropdownMenuItem(text = { Text("Öffnen") }, leadingIcon = { Icon(Icons.Filled.ChevronRight, null) }, onClick = { menu = false; onOpen() })
                DropdownMenuItem(text = { Text("Vom Ereignis lösen") }, leadingIcon = { Icon(Icons.Outlined.LinkOff, null) }, onClick = { menu = false; onDetach() })
            }
        }
    }
}

// MARK: Comments

@Composable
private fun CommentsCard(e: TripEvent, busy: Boolean, canDelete: (TripComment) -> Boolean, onDelete: (TripComment) -> Unit, onAdd: (String, () -> Unit) -> Unit) {
    val c = TB.colors
    var comment by rememberSaveable { mutableStateOf("") }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        SectionHeader("Kommentare", trailing = if (e.comments.isEmpty()) null else "${e.comments.size}")
        PlainCard {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                e.comments.forEach { cm ->
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(cm.author, style = TBType.text(14, FontWeight.SemiBold), color = c.ink)
                            Text(TBDate.displayDateTime(cm.createdAt), style = TBType.mono(11, FontWeight.Normal), color = c.mute, modifier = Modifier.weight(1f))
                            if (canDelete(cm)) IconButton(onClick = { onDelete(cm) }, enabled = !busy, modifier = Modifier.size(32.dp)) {
                                Icon(Icons.Outlined.Delete, "Kommentar löschen", tint = c.mute, modifier = Modifier.size(18.dp))
                            }
                        }
                        Text(cm.body, style = TBType.text(15), color = c.ink)
                    }
                    TBDivider()
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(comment, { comment = it }, Modifier.weight(1f), placeholder = { Text("Kommentar schreiben") },
                        textStyle = TBType.text(16).copy(color = c.ink), maxLines = 4)
                    val text = comment.trim()
                    IconButton(onClick = { if (text.isNotEmpty()) onAdd(text) { comment = "" } }, enabled = text.isNotEmpty() && !busy) {
                        Icon(Icons.AutoMirrored.Filled.Send, "Kommentar senden", tint = if (text.isNotEmpty()) c.accent else c.mute)
                    }
                }
            }
        }
    }
}
