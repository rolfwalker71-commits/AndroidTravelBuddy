package ch.rolfwalker.travelbuddy.features.documents

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.MergeType
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FormatQuote
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import ch.rolfwalker.travelbuddy.api.isCancellation
import ch.rolfwalker.travelbuddy.api.writeMessage
import ch.rolfwalker.travelbuddy.core.*
import ch.rolfwalker.travelbuddy.features.events.EventFormDialog
import ch.rolfwalker.travelbuddy.ui.LocalStore
import ch.rolfwalker.travelbuddy.ui.Route
import ch.rolfwalker.travelbuddy.ui.Router
import ch.rolfwalker.travelbuddy.ui.components.*
import ch.rolfwalker.travelbuddy.ui.theme.TB
import ch.rolfwalker.travelbuddy.ui.theme.TBType
import kotlinx.coroutines.launch

/** «Zu prüfen»: proposals from documents (accept, edit, merge, discard) and documents in progress. Port of iOS `ReviewView`. */
@Composable
fun ReviewScreen() {
    val store = LocalStore.current
    val scope = rememberCoroutineScope()
    var editing by remember { mutableStateOf<InboxResponse.ReviewItem?>(null) }
    var busy by remember { mutableStateOf<Int?>(null) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var discard by remember { mutableStateOf<InboxResponse.ReviewItem?>(null) }

    val review = store.inbox?.review.orEmpty()
    val docs = store.inbox?.documents.orEmpty()

    LaunchedEffect(Unit) {
        store.refreshInbox()
        // Merge candidates need the trips of the proposals.
        store.inbox?.review.orEmpty().map { it.tripId }.distinct().forEach { if (store.detail(it) == null) store.refreshDetail(it) }
    }

    fun act(item: InboxResponse.ReviewItem, block: suspend () -> Unit) {
        scope.launch {
            busy = item.id
            try { block(); errorMessage = null } catch (e: Exception) { if (!e.isCancellation) errorMessage = e.writeMessage } finally { busy = null }
        }
    }

    TBScreen("Zu prüfen") { padding ->
        Refreshable(onRefresh = { store.refreshInbox() }, modifier = Modifier.padding(padding)) {
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                errorMessage?.let { m -> item { InlineMessage(m) } }
                if (store.isOffline) item { OfflineBanner(null) }
                if (review.isEmpty() && docs.isEmpty()) item {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        IllustrationCard("help-review", height = 120.dp)
                        StateMessage("Alles geprüft", "Neue Vorschläge aus Dokumenten erscheinen hier.", icon = Icons.Outlined.CheckCircle)
                    }
                }
                items(review, key = { "r${it.id}" }) { item ->
                    ReviewCard(item, busy == item.id,
                        accept = { act(item) { store.confirmEvent(item.tripId, item.event.id) } },
                        edit = { editing = item },
                        merge = { target -> act(item) { store.mergeEvent(item.tripId, item.event.id, target) } },
                        discard = { discard = item })
                }
                if (docs.isNotEmpty()) {
                    item { TBLabel("Dokumente in Arbeit", Modifier.padding(top = 8.dp, start = 4.dp)) }
                    items(docs, key = { "d${it.id}" }) { d ->
                        PlainCard {
                            DocumentRow(d, modifier = Modifier.clickable { Router.push(Route.Document(d.id, d.tripIds.firstOrNull())) }
                                .padding(horizontal = 12.dp, vertical = 6.dp)) {
                                if (d.analysisStatus == AnalysisStatus.FAILED) {
                                    FilledTonalButton(onClick = {
                                        scope.launch { runCatching { store.api.analyzeDocument(d.id) }; store.refreshInbox() }
                                    }, contentPadding = PaddingValues(horizontal = 12.dp)) { Text("Neu") }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    editing?.let { item ->
        EventFormDialog(tripID = item.tripId, editing = item.event, onDismiss = { editing = null },
            onSaved = { scope.launch { store.refreshInbox() } })
    }
    discard?.let { item ->
        ConfirmDialog("Vorschlag verwerfen?", "Das vorgeschlagene Ereignis wird gelöscht.", "Verwerfen", onConfirm = {
            act(item) { store.deleteEvent(item.tripId, item.event.id); store.refreshInbox() }
        }, onDismiss = { discard = null })
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ReviewCard(item: InboxResponse.ReviewItem, busy: Boolean, accept: () -> Unit, edit: () -> Unit, merge: (Int) -> Unit, discard: () -> Unit) {
    val store = LocalStore.current
    val c = TB.colors
    val e = item.event
    val type = store.catalog.typeOrFallback(e.type)
    val candidates = store.detail(item.tripId)?.events.orEmpty().filter { it.id != e.id && it.status == EventStatus.CONFIRMED && it.type == e.type }
    val facts = EventFacts.big(e, store.catalog, limit = 4)
    TicketCard(type.icon, type.color, type.label, reference = e.bookingReference, status = e.status, strip = {
        Box {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton(onClick = accept, enabled = !busy) { Icon(Icons.Filled.Check, null, Modifier.size(16.dp)); Spacer(Modifier.width(6.dp)); Text("Übernehmen") }
                FilledTonalButton(onClick = edit, enabled = !busy) { Icon(Icons.Filled.Edit, null, Modifier.size(16.dp)); Spacer(Modifier.width(6.dp)); Text("Bearbeiten") }
                if (candidates.isNotEmpty()) {
                    var menu by remember { mutableStateOf(false) }
                    Box {
                        FilledTonalButton(onClick = { menu = true }, enabled = !busy) {
                            Icon(Icons.AutoMirrored.Filled.MergeType, null, Modifier.size(16.dp)); Spacer(Modifier.width(6.dp)); Text("Zusammenführen")
                        }
                        DropdownMenu(menu, { menu = false }) {
                            candidates.forEach { t -> DropdownMenuItem(text = { Text(t.title) }, onClick = { menu = false; merge(t.id) }) }
                        }
                    }
                }
                OutlinedButton(onClick = discard, enabled = !busy, colors = ButtonDefaults.outlinedButtonColors(contentColor = c.negative)) {
                    Icon(Icons.Outlined.Delete, "Verwerfen", Modifier.size(18.dp))
                }
            }
            if (busy) CircularProgressIndicator(Modifier.size(28.dp).align(Alignment.Center), strokeWidth = 2.dp)
        }
    }) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            TBLabel(item.tripTitle, size = 11)
            Text(e.title, style = TBType.title(20), color = c.ink)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                e.startDate?.let { Text(TBDate.display(it), style = TBType.mono(15), color = c.ink) }
                e.startTime?.let { Text(it, style = TBType.mono(15), color = c.ink) }
                (e.provider ?: e.location)?.let { Text(it, style = TBType.text(15), color = c.mute) }
            }
            if (facts.isNotEmpty()) FactGrid(facts, large = false)
            // Source quote of the least certain value.
            val weakest = e.fieldsMeta.filter { it.value.quote != null }.minByOrNull { it.value.confidence ?: 1.0 }
            if (weakest != null) {
                val (key, meta) = weakest
                val label = store.catalog.commonFields.firstOrNull { it.key == key }?.label ?: store.catalog.field(key, type)?.label ?: key
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(Icons.Filled.FormatQuote, null, tint = c.mute, modifier = Modifier.size(13.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text("«${meta.quote}»", style = TBType.text(13), color = c.mute)
                        Text(label + (meta.page?.let { " · Seite $it" } ?: "") + (meta.confidence?.let { " · Sicherheit ${(it * 100).toInt()} %" } ?: ""),
                            style = TBType.mono(11, FontWeight.Normal), color = c.mute)
                    }
                }
            }
        }
    }
}
