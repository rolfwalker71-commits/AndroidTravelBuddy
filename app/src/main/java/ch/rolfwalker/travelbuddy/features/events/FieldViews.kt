package ch.rolfwalker.travelbuddy.features.events

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.UnfoldMore
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.foundation.background
import ch.rolfwalker.travelbuddy.core.*
import ch.rolfwalker.travelbuddy.ui.components.OriginDot
import ch.rolfwalker.travelbuddy.ui.components.TBLabel
import ch.rolfwalker.travelbuddy.ui.theme.TB
import ch.rolfwalker.travelbuddy.ui.theme.TBType
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

// Field rows of the event form (port of iOS `FieldViews.swift`). Display always dd.MM.yyyy / HH:mm, values stay ISO.

/** Row frame: label in UPPERCASE with origin dot (and lock), content below, optional note. */
@Composable
fun FieldRow(label: String, required: Boolean = false, meta: FieldMeta? = null, note: String? = null, noteIsWarning: Boolean = false,
             content: @Composable ColumnScope.() -> Unit) {
    val c = TB.colors
    Column(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            TBLabel(if (required) "$label *" else label, size = 11)
            OriginDot(meta)
            if (meta?.locked == true) Icon(Icons.Filled.Lock, "Gesperrt", tint = c.mute, modifier = Modifier.size(11.dp))
        }
        content()
        if (note != null) Text(note, style = TBType.text(12), color = if (noteIsWarning) c.accent else c.mute)
    }
}

/** Single or multi line text field with label. */
@Composable
fun TextFieldRow(
    label: String, text: String, onText: (String) -> Unit, placeholder: String? = null, meta: FieldMeta? = null,
    required: Boolean = false, mono: Boolean = false, capitalization: KeyboardCapitalization = KeyboardCapitalization.Sentences,
    keyboard: KeyboardType = KeyboardType.Text, multiline: Boolean = false, warning: String? = null,
) {
    FieldRow(label, required, meta, warning, noteIsWarning = warning != null) {
        OutlinedTextField(
            value = text, onValueChange = onText, modifier = Modifier.fillMaxWidth(),
            placeholder = { Text(placeholder ?: label, style = if (mono) TBType.mono(17) else TBType.text(17)) },
            textStyle = if (mono) TBType.mono(17).copy(color = TB.colors.ink) else TBType.text(17).copy(color = TB.colors.ink),
            singleLine = !multiline, minLines = 1, maxLines = if (multiline) 8 else 1,
            keyboardOptions = KeyboardOptions(capitalization = capitalization, keyboardType = keyboard),
        )
    }
}

/** Date `YYYY-MM-DD`, shown as `dd.MM.yyyy`. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DateFieldRow(label: String, value: String?, onChange: (String?) -> Unit, meta: FieldMeta? = null, required: Boolean = false, note: String? = null) {
    var open by remember { mutableStateOf(false) }
    FieldRow(label, required, meta, note) {
        PickerValueRow(
            text = value?.let { TBDate.display(it) }, emptyText = "Datum wählen", mono = true,
            clearLabel = "$label entfernen", onClear = { onChange(null) }, onClick = { open = true },
        )
    }
    if (open) {
        val initial = value?.let { TBDate.localDate(it) } ?: LocalDate.parse(TBDate.today())
        val state = rememberDatePickerState(initialSelectedDateMillis = initial.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli())
        DatePickerDialog(
            onDismissRequest = { open = false },
            confirmButton = {
                TextButton(onClick = {
                    state.selectedDateMillis?.let { onChange(Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate().toString()) }
                    open = false
                }) { Text("OK") }
            },
            dismissButton = { TextButton(onClick = { open = false }) { Text("Abbrechen") } },
        ) { DatePicker(state) }
    }
}

/** Time `HH:mm` (24 h). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TimeFieldRow(label: String, value: String?, onChange: (String?) -> Unit, meta: FieldMeta? = null, note: String? = null) {
    var open by remember { mutableStateOf(false) }
    FieldRow(label, meta = meta, note = note) {
        PickerValueRow(
            text = value, emptyText = "Uhrzeit wählen", mono = true,
            clearLabel = "$label entfernen", onClear = { onChange(null) }, onClick = { open = true },
        )
    }
    if (open) {
        val m = value?.let { TBDate.minutes(it) } ?: (9 * 60)
        val state = rememberTimePickerState(initialHour = m / 60, initialMinute = m % 60, is24Hour = true)
        AlertDialog(
            onDismissRequest = { open = false },
            confirmButton = { TextButton(onClick = { onChange(TBDate.timeString(state.hour * 60 + state.minute)); open = false }) { Text("OK") } },
            dismissButton = { TextButton(onClick = { open = false }) { Text("Abbrechen") } },
            text = { TimePicker(state) },
        )
    }
}

/** Tappable value with clear button (date/time). */
@Composable
private fun PickerValueRow(text: String?, emptyText: String, mono: Boolean, clearLabel: String, onClear: () -> Unit, onClick: () -> Unit) {
    val c = TB.colors
    Row(
        Modifier.fillMaxWidth().heightIn(min = 44.dp).clip(RoundedCornerShape(TB.fieldRadius)).clickable(onClick = onClick).padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (text != null) {
            Text(text, style = if (mono) TBType.mono(17) else TBType.text(17), color = c.ink, modifier = Modifier.weight(1f))
            IconButton(onClick = onClear) { Icon(Icons.Filled.Cancel, clearLabel, tint = c.mute) }
        } else {
            Text(emptyText, style = TBType.text(16), color = c.accent, modifier = Modifier.weight(1f))
        }
    }
}

/** Choice from a fixed list («Keine Angabe» clears). */
@Composable
fun SelectFieldRow(label: String, options: List<Pair<String, String>>, selection: String?, onChange: (String?) -> Unit, meta: FieldMeta? = null) {
    val c = TB.colors
    var expanded by remember { mutableStateOf(false) }
    FieldRow(label, meta = meta) {
        Box {
            Row(
                Modifier.fillMaxWidth().heightIn(min = 44.dp).clip(RoundedCornerShape(TB.fieldRadius)).clickable { expanded = true },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(options.firstOrNull { it.first == selection }?.second ?: selection ?: "Wählen", style = TBType.text(17),
                    color = if (selection == null) c.mute else c.ink, modifier = Modifier.weight(1f))
                Icon(Icons.Filled.UnfoldMore, null, tint = c.mute, modifier = Modifier.size(18.dp))
            }
            DropdownMenu(expanded, { expanded = false }) {
                DropdownMenuItem(text = { Text("Keine Angabe") }, onClick = { onChange(null); expanded = false })
                options.forEach { (value, title) ->
                    DropdownMenuItem(
                        text = { Text(title) }, onClick = { onChange(value); expanded = false },
                        trailingIcon = if (selection == value) ({ Icon(Icons.Filled.Check, null, tint = c.accent) }) else null,
                    )
                }
            }
        }
    }
}

/** Time zone choice with search (IANA ids, shown as place). */
@Composable
fun TimeZoneFieldRow(label: String, zoneID: String?, onChange: (String?) -> Unit, tripZoneID: String, meta: FieldMeta? = null) {
    val c = TB.colors
    var showing by remember { mutableStateOf(false) }
    FieldRow(label, meta = meta, note = if (zoneID == null || zoneID == tripZoneID) "Zone der Reise" else null) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 44.dp).clip(RoundedCornerShape(TB.fieldRadius)).clickable { showing = true },
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(TripClock.placeName(zoneID ?: tripZoneID), style = TBType.text(17), color = c.ink)
            Text(zoneID ?: tripZoneID, style = TBType.mono(12, FontWeight.Normal), color = c.mute, modifier = Modifier.weight(1f))
            Icon(Icons.Filled.ChevronRight, null, tint = c.mute, modifier = Modifier.size(18.dp))
        }
    }
    if (showing) TimeZonePickerSheet(zoneID ?: tripZoneID, tripZoneID, onPick = { onChange(it); showing = false }, onDismiss = { showing = false })
}

@Composable
fun TimeZonePickerSheet(selection: String, tripZoneID: String, onPick: (String) -> Unit, onDismiss: () -> Unit) {
    val c = TB.colors
    var query by remember { mutableStateOf("") }
    val zones = remember(query) {
        val q = TripListLogic.normalize(query)
        if (q.isEmpty()) TripClock.allZones else TripClock.allZones.filter { TripListLogic.normalize(it.replace("_", " ")).contains(q) }
    }
    SearchSheet("Zeitzone", query, { query = it }, "Ort oder Zone suchen", onDismiss) {
        if (query.isEmpty()) {
            item {
                SheetRow(onClick = { onPick(tripZoneID) }) {
                    Text("Zone der Reise", style = TBType.text(16), color = c.ink, modifier = Modifier.weight(1f))
                    Text(tripZoneID, style = TBType.mono(12, FontWeight.Normal), color = c.mute)
                }
            }
        }
        items(zones, key = { it }) { id ->
            SheetRow(onClick = { onPick(id) }) {
                Text(TripClock.placeName(id), style = TBType.text(16), color = c.ink)
                Spacer(Modifier.width(8.dp))
                Text(id.split("/").first(), style = TBType.text(12), color = c.mute, modifier = Modifier.weight(1f))
                if (id == selection) Icon(Icons.Filled.Check, null, tint = c.accent)
            }
        }
    }
}

/** Amount with currency; value in minor units. */
@Composable
fun MoneyFieldRow(label: String, minor: Long?, onMinor: (Long?) -> Unit, currency: String, onCurrency: (String) -> Unit, meta: FieldMeta? = null) {
    val c = TB.colors
    var text by remember { mutableStateOf(minor?.let { Money.inputString(it, currency) } ?: "") }
    var menu by remember { mutableStateOf(false) }
    val t = text.trim()
    val invalid = t.isNotEmpty() && Money.parseMinor(t, currency) == null
    FieldRow(label, meta = meta, note = if (invalid) "Betrag ist ungültig (z. B. 12.50)." else null, noteIsWarning = invalid) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedTextField(
                value = text,
                onValueChange = { new ->
                    text = new
                    if (new.isBlank()) onMinor(null) else Money.parseMinor(new, currency)?.let(onMinor)
                },
                modifier = Modifier.weight(1f), singleLine = true,
                placeholder = { Text("0.00", style = TBType.mono(18, FontWeight.SemiBold)) },
                textStyle = TBType.mono(18, FontWeight.SemiBold).copy(color = c.ink),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), isError = invalid,
            )
            Box {
                Text(currency, style = TBType.mono(15, FontWeight.SemiBold), color = c.accent,
                    modifier = Modifier.clip(RoundedCornerShape(6.dp)).background(c.surface2).clickable { menu = true }.padding(horizontal = 12.dp, vertical = 10.dp)
                        .semantics { contentDescription = "Währung $currency" })
                DropdownMenu(menu, { menu = false }) {
                    Currency.choices(listOf(currency)).forEach { code ->
                        DropdownMenuItem(text = { Text(code, style = TBType.mono(15)) }, onClick = {
                            onCurrency(code); menu = false
                            if (t.isNotEmpty()) onMinor(Money.parseMinor(t, code))
                        })
                    }
                }
            }
        }
    }
}

/** Yes/no. */
@Composable
fun BoolFieldRow(label: String, value: Boolean, onChange: (Boolean) -> Unit, meta: FieldMeta? = null) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable { onChange(!value) }.padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(label, style = TBType.text(17), color = TB.colors.ink)
        OriginDot(meta)
        Spacer(Modifier.weight(1f))
        Switch(value, onChange)
    }
}

// MARK: - Search sheet (iOS sheet with `.searchable`)

/** Full screen search dialog: title, «Abbrechen», search field, list. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SearchSheet(
    title: String, query: String, onQuery: (String) -> Unit, prompt: String, onDismiss: () -> Unit,
    capitalization: KeyboardCapitalization = KeyboardCapitalization.Sentences, loading: Boolean = false,
    content: LazyListScope.() -> Unit,
) {
    val c = TB.colors
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Scaffold(
            modifier = Modifier.fillMaxSize(), containerColor = c.bg,
            topBar = {
                TopAppBar(
                    title = { Text(title, style = TBType.title(22)) },
                    navigationIcon = { IconButton(onClick = onDismiss) { Icon(Icons.Filled.Close, "Abbrechen") } },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = c.bg),
                )
            },
        ) { padding ->
            Column(Modifier.fillMaxSize().padding(padding).imePadding()) {
                OutlinedTextField(
                    value = query, onValueChange = onQuery, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                    placeholder = { Text(prompt) }, singleLine = true, leadingIcon = { Icon(Icons.Filled.Search, null) },
                    trailingIcon = if (query.isNotEmpty()) ({ IconButton(onClick = { onQuery("") }) { Icon(Icons.Filled.Cancel, "Leeren") } }) else null,
                    keyboardOptions = KeyboardOptions(capitalization = capitalization),
                )
                if (loading) LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 16.dp))
                LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp), content = content)
            }
        }
    }
}

@Composable
fun SheetRow(onClick: () -> Unit, content: @Composable RowScope.() -> Unit) {
    Column {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(onClick = onClick).padding(vertical = 8.dp, horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically, content = content,
        )
        HorizontalDivider(color = TB.colors.line)
    }
}
