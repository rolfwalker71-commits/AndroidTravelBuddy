package ch.rolfwalker.travelbuddy.features.events

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import ch.rolfwalker.travelbuddy.api.isCancellation
import ch.rolfwalker.travelbuddy.api.writeMessage
import ch.rolfwalker.travelbuddy.core.*
import ch.rolfwalker.travelbuddy.features.ledger.LedgerTakeover
import ch.rolfwalker.travelbuddy.ui.LocalStore
import ch.rolfwalker.travelbuddy.ui.components.*
import ch.rolfwalker.travelbuddy.ui.theme.TB
import ch.rolfwalker.travelbuddy.ui.theme.TBType
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonPrimitive
import java.time.ZoneId

/**
 * Event form (create / edit), catalog driven. Full screen dialog. Port of iOS `EventFormView`:
 * type tiles, then the form in sections with «Wichtiges / Alle Felder», zones prefilled, price and payment,
 * «In Reisekasse übernehmen», delete.
 * [editing] null = new event (optionally on [startDate]); [onSaved] gets the id of the saved event.
 */
@Composable
fun EventFormDialog(tripID: Int, editing: TripEvent? = null, startDate: String? = null, onDismiss: () -> Unit, onSaved: (Int?) -> Unit = {}) {
    val store = LocalStore.current
    val catalog = store.catalog
    val detail = store.detail(tripID)
    val travelers = detail?.travelers ?: emptyList()
    val tripZoneID = detail?.trip?.timezone ?: ZoneId.systemDefault().id
    val defaultCurrency = detail?.trip?.currency ?: "CHF"
    val scope = rememberCoroutineScope()

    var draft by remember { mutableStateOf(editing?.let { normalizedNumbers(EventDraft.editing(it, tripZoneID, defaultCurrency), catalog) }) }
    var showAll by remember { mutableStateOf(false) }
    var isSaving by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }

    val title = when {
        editing != null -> "Ereignis bearbeiten"
        draft == null -> "Neues Ereignis"
        else -> "Ereignis erfassen"
    }

    fun save() {
        val d = draft ?: return
        if (!d.isValid(catalog)) return
        isSaving = true
        errorMessage = null
        scope.launch {
            try {
                val body = d.makeBody(catalog)
                val id: Int?
                if (editing == null) {
                    id = store.createEvent(tripID, body)
                    if (d.addToLedger && id != null) store.detail(tripID)?.event(id)?.let { ev -> runCatching { LedgerTakeover.perform(store, ev) } }
                } else {
                    store.updateEvent(editing.tripId, editing.id, body)
                    if (d.addToLedger) store.detail(editing.tripId)?.event(editing.id)?.let { ev -> runCatching { LedgerTakeover.perform(store, ev) } }
                    id = editing.id
                }
                isSaving = false
                onSaved(id)
                onDismiss()
            } catch (e: Exception) {
                isSaving = false
                if (e.isCancellation) throw e
                errorMessage = e.writeMessage
            }
        }
    }

    fun delete() {
        val e = editing ?: return
        isSaving = true
        scope.launch {
            try {
                store.deleteEvent(e.tripId, e.id)
                isSaving = false
                onDismiss()
            } catch (ex: Exception) {
                isSaving = false
                if (ex.isCancellation) throw ex
                errorMessage = ex.writeMessage
            }
        }
    }

    FormDialog(
        title = title,
        onDismiss = { if (!isSaving) onDismiss() },
        confirmEnabled = !isSaving && (draft?.isValid(catalog) ?: false),
        busy = isSaving,
        onConfirm = if (draft != null) ({ save() }) else null,
    ) {
        val d = draft
        if (d == null) {
            TypePicker(catalog) { type -> draft = EventDraft.create(type, tripZoneID, startDate ?: detail?.trip?.startDate, defaultCurrency) }
        } else {
            EventForm(
                d = d, edit = { fn -> draft = draft?.fn() }, catalog = catalog, editing = editing, travelers = travelers, tripZoneID = tripZoneID,
                showAll = showAll, onShowAll = { showAll = it }, errorMessage = errorMessage,
                canChangeType = editing == null, onChangeType = { draft = null },
                ledgerAvailable = store.currentLedgerID(tripID) != null,
                onSuggestZone = { lat, lon ->
                    scope.launch {
                        val cur = draft ?: return@launch
                        if (!(cur.string("startTz") == tripZoneID || !cur.hasValue("startTz"))) return@launch
                        val tz = runCatching { store.api.timezone(lat, lon) }.getOrNull() ?: return@launch
                        draft = draft?.withValue("startTz", JsonPrimitive(tz))
                    }
                },
                onDelete = { confirmDelete = true },
            )
        }
    }

    if (confirmDelete) {
        ConfirmDialog(
            title = "Ereignis löschen?", message = "Das Ereignis wird aus der Reise entfernt. Verknüpfte Dokumente bleiben erhalten.",
            confirmText = "Löschen", onConfirm = { delete() }, onDismiss = { confirmDelete = false },
        )
    }
}

// MARK: Type picker

@Composable
private fun TypePicker(catalog: EventCatalog, onPick: (EventTypeDef) -> Unit) {
    val c = TB.colors
    val ctx = LocalContext.current
    val illustrations = remember { Illustrations.available(ctx) }
    TBLabel("Was möchtest du erfassen?")
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val columns = maxOf(1, ((maxWidth + 10.dp) / (114.dp)).toInt())
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            catalog.types.chunked(columns).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    row.forEach { type ->
                        val shape = RoundedCornerShape(TB.cardRadius)
                        Column(
                            Modifier.weight(1f).heightIn(min = 112.dp).clip(shape).background(c.surface).border(1.dp, c.line, shape)
                                .clickable { onPick(type) }.semantics(mergeDescendants = true) { contentDescription = type.label }.padding(8.dp),
                            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
                        ) {
                            if ("type-${type.id}" in illustrations) {
                                Box(contentAlignment = Alignment.BottomEnd) {
                                    IllustrationImage("type-${type.id}", Modifier.size(width = 72.dp, height = 52.dp))
                                    TypeBadge(type.icon, type.color, 22.dp)
                                }
                            } else TypeBadge(type.icon, type.color, 44.dp)
                            Text(type.label, style = TBType.text(15, FontWeight.SemiBold), color = c.ink, textAlign = TextAlign.Center,
                                maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

// MARK: Form

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun EventForm(
    d: EventDraft, edit: (EventDraft.() -> EventDraft) -> Unit, catalog: EventCatalog, editing: TripEvent?, travelers: List<Traveler>, tripZoneID: String,
    showAll: Boolean, onShowAll: (Boolean) -> Unit, errorMessage: String?, canChangeType: Boolean, onChangeType: () -> Unit,
    ledgerAvailable: Boolean, onSuggestZone: (Double, Double) -> Unit, onDelete: () -> Unit,
) {
    val c = TB.colors
    val type = catalog.typeOrFallback(d.typeID)
    val sections = d.sections(catalog, showAll)

    PlainCard {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                TypeBadge(type.icon, type.color, 40.dp)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    TBLabel("Typ")
                    Text(type.label, style = TBType.title(20), color = c.ink)
                }
                if (canChangeType && d.isNew) TextButton(onClick = onChangeType) { Text("Ändern", style = TBType.title(15)) }
            }
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                listOf(false to "Wichtiges", true to "Alle Felder").forEachIndexed { i, (value, label) ->
                    SegmentedButton(selected = showAll == value, onClick = { onShowAll(value) }, shape = SegmentedButtonDefaults.itemShape(i, 2)) { Text(label) }
                }
            }
        }
    }

    if (errorMessage != null) InlineMessage(errorMessage)

    sections.forEach { section ->
        FormSection(section.title) {
            section.fields.forEach { f -> FieldRowFor(f, d, edit, editing, travelers, tripZoneID, onSuggestZone) }
        }
    }

    if ((d.isNew || d.original?.expenseId == null) && d.long("priceMinor") != null && ledgerAvailable) {
        PlainCard {
            SwitchRow("In Reisekasse übernehmen", d.addToLedger, { v -> edit { copy(addToLedger = v) } }, detail = "Legt eine Ausgabe für alle Beteiligten an.")
        }
    }

    val issues = d.issues(catalog)
    val warning = d.timeWarning
    if (issues.isNotEmpty() || warning != null) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            issues.forEach { InlineMessage(it, MessageStyle.WARNING) }
            if (warning != null) InlineMessage(warning, MessageStyle.INFO)
        }
    }

    if (editing != null) {
        PlainCard {
            TextButton(onClick = onDelete, modifier = Modifier.fillMaxWidth().padding(4.dp), colors = ButtonDefaults.textButtonColors(contentColor = c.negative)) {
                Text("Ereignis löschen", style = TBType.text(17, FontWeight.SemiBold))
            }
        }
    }
    Spacer(Modifier.height(24.dp))
}

/** One field row per catalog field kind. */
@Composable
private fun FieldRowFor(
    f: CatalogField, d: EventDraft, edit: (EventDraft.() -> EventDraft) -> Unit, editing: TripEvent?, travelers: List<Traveler>, tripZoneID: String,
    onSuggestZone: (Double, Double) -> Unit,
) {
    val m = editing?.fieldsMeta?.get(f.key)
    fun optional(key: String): String? = d.values[key].str
    fun setOptional(key: String, v: String?) = edit { withValue(key, v?.takeIf { it.isNotEmpty() }?.let { JsonPrimitive(it) }) }
    when (f.kind) {
        FieldKind.TEXT -> if (f.key == "bookingReference" || f.transform == "upper") {
            TextFieldRow(f.label, d.string(f.key), { edit { set(f.key, it, f) } }, f.placeholder, m, f.required, mono = true,
                capitalization = KeyboardCapitalization.Characters, warning = d.patternWarning(f))
        } else {
            TextFieldRow(f.label, d.string(f.key), { edit { set(f.key, it, f) } }, f.placeholder, m, f.required,
                capitalization = if (f.key == "website") KeyboardCapitalization.None else KeyboardCapitalization.Sentences,
                keyboard = when (f.key) { "website" -> KeyboardType.Uri; "phone" -> KeyboardType.Phone; else -> KeyboardType.Text },
                warning = d.patternWarning(f))
        }
        FieldKind.LONGTEXT -> TextFieldRow(f.label, d.string(f.key), { edit { set(f.key, it, f) } }, f.placeholder, m, multiline = true)
        FieldKind.DATE -> DateFieldRow(f.label, optional(f.key), { setOptional(f.key, it) }, m, f.required)
        FieldKind.TIME -> {
            val duration = if (f.key == "endTime") d.computedDurationMinutes?.let { "Dauer ${TBDate.duration(it)}" } else null
            TimeFieldRow(f.label, optional(f.key), { setOptional(f.key, it) }, m, note = duration)
        }
        FieldKind.NUMBER -> TextFieldRow(
            f.unit?.let { "${f.label} ($it)" } ?: f.label, d.values[f.key].str ?: "",
            { t ->
                val digits = t.filter { it.isDigit() }.take(9)
                edit { withValue(f.key, if (digits.isEmpty()) null else JsonPrimitive(digits.toInt())) }
            },
            meta = m, mono = true, keyboard = KeyboardType.Number,
        )
        FieldKind.MONEY -> MoneyFieldRow(
            f.label, d.long(f.key), { edit { withValue(f.key, it?.let { v -> JsonPrimitive(v) }) } },
            d.string(EventDraft.MONEY_CURRENCY_KEY).ifEmpty { "CHF" }, { edit { withValue(EventDraft.MONEY_CURRENCY_KEY, JsonPrimitive(it)) } }, m,
        )
        FieldKind.SELECT -> if (f.optionsAreZones) {
            TimeZoneFieldRow(f.label, optional(f.key), { setOptional(f.key, it) }, tripZoneID, m)
        } else {
            SelectFieldRow(f.label, (f.options ?: emptyList()).map { it to f.optionLabel(it) }, optional(f.key), { setOptional(f.key, it) }, m)
        }
        FieldKind.BOOL -> BoolFieldRow(f.label, d.bool(f.key), { edit { withValue(f.key, JsonPrimitive(it)) } }, m)
        FieldKind.AIRPORT -> AirportFieldRow(f.label, d.string(f.key), m,
            onPick = { a -> edit { applyAirport(f.key, a) } }, onManual = { code -> edit { withValue(f.key, JsonPrimitive(code)) } })
        FieldKind.PLACE -> PlaceFieldRow(f.label, d.string(f.key), { edit { set(f.key, it, f) } }, m, f.placeholder) { hit ->
            // Text is set first (onText), then the hit; work on the updated draft.
            edit { set(f.key, hit.name, f).let { if (f.key == "location") it.applyPlace(hit.name, hit.address, hit.lat, hit.lon) else it } }
            if (f.key == "location") onSuggestZone(hit.lat, hit.lon)
        }
        FieldKind.PARTICIPANTS -> ParticipantsFieldRow(f.label, travelers, d.participantIDs, { edit { setParticipants(it) } }, m)
        FieldKind.PARTICIPANT -> ParticipantPickerRow(f.label, travelers, d.int(f.key), { edit { withValue(f.key, it?.let { v -> JsonPrimitive(v) }) } }, m)
        FieldKind.PASSENGERS -> PassengersFieldRow(f, travelers, d, edit, m)
        FieldKind.UNKNOWN -> TextFieldRow(f.label, d.string(f.key), { edit { set(f.key, it, f) } }, meta = m)
    }
}

/** Numbers and amounts must go to the server as JSON integers: convert values that arrived as strings. */
private fun normalizedNumbers(d: EventDraft, catalog: EventCatalog): EventDraft {
    val type = catalog.typeOrFallback(d.typeID)
    var out = d
    for (f in catalog.fields(type) + catalog.commonFields) {
        if (f.kind != FieldKind.NUMBER && f.kind != FieldKind.MONEY) continue
        val v = d.values[f.key] as? JsonPrimitive ?: continue
        if (!v.isString) continue
        val n = v.content.trim().toLongOrNull()
        out = out.withValue(f.key, n?.let { JsonPrimitive(it) })
    }
    return out
}
