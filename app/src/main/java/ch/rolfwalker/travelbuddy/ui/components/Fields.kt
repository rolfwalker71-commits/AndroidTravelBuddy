package ch.rolfwalker.travelbuddy.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import ch.rolfwalker.travelbuddy.core.Currency
import ch.rolfwalker.travelbuddy.core.TBDate
import ch.rolfwalker.travelbuddy.core.TripClock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

// Form fields. Display always dd.MM.yyyy and HH:mm; values stay ISO (`YYYY-MM-DD`, `HH:mm`).

@Composable
fun TBTextField(
    value: String, onValueChange: (String) -> Unit, label: String, modifier: Modifier = Modifier,
    placeholder: String? = null, singleLine: Boolean = true, minLines: Int = 1, keyboardType: KeyboardType = KeyboardType.Text,
    supporting: String? = null, isError: Boolean = false, trailing: (@Composable () -> Unit)? = null,
    visualTransformation: VisualTransformation = VisualTransformation.None, enabled: Boolean = true,
) {
    OutlinedTextField(
        value = value, onValueChange = onValueChange, label = { Text(label) }, modifier = modifier.fillMaxWidth(),
        placeholder = placeholder?.let { { Text(it) } }, singleLine = singleLine, minLines = minLines,
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType), isError = isError,
        supportingText = supporting?.let { { Text(it) } }, trailingIcon = trailing, visualTransformation = visualTransformation, enabled = enabled,
    )
}

/** Read-only field that opens a picker on tap. */
@Composable
fun PickerField(label: String, value: String, modifier: Modifier = Modifier, icon: @Composable (() -> Unit)? = null, onClear: (() -> Unit)? = null,
                supporting: String? = null, onClick: () -> Unit) {
    Box(modifier.fillMaxWidth()) {
        OutlinedTextField(
            value = value, onValueChange = {}, readOnly = true, label = { Text(label) }, modifier = Modifier.fillMaxWidth(),
            supportingText = supporting?.let { { Text(it) } },
            trailingIcon = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (onClear != null && value.isNotEmpty()) IconButton(onClick = onClear) { Icon(Icons.Filled.Clear, "Leeren") }
                    icon?.invoke()
                }
            },
        )
        // Transparent click layer (read-only text fields swallow clicks otherwise); leaves room for the clear button.
        Box(Modifier.matchParentSize().padding(end = if (onClear != null && value.isNotEmpty()) 96.dp else 0.dp).clickable(onClick = onClick))
    }
}

/** Date field: ISO in, ISO out, shows `dd.MM.yyyy` (with weekday). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DateField(label: String, iso: String?, onChange: (String?) -> Unit, modifier: Modifier = Modifier, clearable: Boolean = true, supporting: String? = null) {
    var open by remember { mutableStateOf(false) }
    PickerField(label, iso?.let { TBDate.shortDay(it) } ?: "", modifier, icon = { Icon(Icons.Outlined.CalendarMonth, null) },
        onClear = if (clearable) ({ onChange(null) }) else null, supporting = supporting) { open = true }
    if (open) {
        val initial = iso?.let { TBDate.localDate(it) } ?: LocalDate.now()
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

/** Time field `HH:mm` (24 h). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TimeField(label: String, time: String?, onChange: (String?) -> Unit, modifier: Modifier = Modifier, clearable: Boolean = true, supporting: String? = null) {
    var open by remember { mutableStateOf(false) }
    PickerField(label, time ?: "", modifier, icon = { Icon(Icons.Outlined.Schedule, null) }, onClear = if (clearable) ({ onChange(null) }) else null,
        supporting = supporting) { open = true }
    if (open) {
        val m = time?.let { TBDate.minutes(it) } ?: (9 * 60)
        val state = rememberTimePickerState(initialHour = m / 60, initialMinute = m % 60, is24Hour = true)
        AlertDialog(
            onDismissRequest = { open = false },
            confirmButton = { TextButton(onClick = { onChange(TBDate.timeString(state.hour * 60 + state.minute)); open = false }) { Text("OK") } },
            dismissButton = { TextButton(onClick = { open = false }) { Text("Abbrechen") } },
            text = { TimePicker(state) },
        )
    }
}

/** Dropdown choice from a list of values with labels. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun <T> ChoiceField(label: String, value: T?, options: List<T>, display: (T) -> String, onChange: (T?) -> Unit, modifier: Modifier = Modifier,
                    allowEmpty: Boolean = false, emptyLabel: String = "–") {
    var expanded by remember { mutableStateOf(false) }
    ExposedDropdownMenuBox(expanded, { expanded = it }, modifier.fillMaxWidth()) {
        OutlinedTextField(
            value = value?.let(display) ?: "", onValueChange = {}, readOnly = true, label = { Text(label) },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded) },
            modifier = Modifier.menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable).fillMaxWidth(),
        )
        ExposedDropdownMenu(expanded, { expanded = false }) {
            if (allowEmpty) DropdownMenuItem(text = { Text(emptyLabel) }, onClick = { onChange(null); expanded = false })
            options.forEach { o -> DropdownMenuItem(text = { Text(display(o)) }, onClick = { onChange(o); expanded = false }) }
        }
    }
}

@Composable
fun CurrencyField(label: String, value: String, onChange: (String) -> Unit, modifier: Modifier = Modifier, extra: List<String> = emptyList()) =
    ChoiceField(label, value, Currency.choices(extra + value), { it }, { it?.let(onChange) }, modifier)

/** IANA time zone with search. */
@Composable
fun ZoneField(label: String, zone: String?, onChange: (String?) -> Unit, modifier: Modifier = Modifier) {
    var open by remember { mutableStateOf(false) }
    PickerField(label, zone?.let { "${TripClock.placeName(it)} ($it)" } ?: "", modifier, icon = { Icon(Icons.Filled.ArrowDropDown, null) }) { open = true }
    if (open) {
        var q by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { open = false },
            confirmButton = { TextButton(onClick = { open = false }) { Text("Schliessen") } },
            title = { Text(label) },
            text = {
                Column {
                    TBTextField(q, { q = it }, "Suchen")
                    val list = TripClock.allZones.filter { q.isBlank() || it.contains(q.trim().replace(" ", "_"), ignoreCase = true) }.take(200)
                    androidx.compose.foundation.lazy.LazyColumn(Modifier.heightIn(max = 400.dp)) {
                        items(list.size) { i ->
                            val z = list[i]
                            ListItem(headlineContent = { Text(TripClock.placeName(z)) }, supportingContent = { Text(z) },
                                modifier = Modifier.clickable { onChange(z); open = false })
                        }
                    }
                }
            },
        )
    }
}

/** Switch row with label and optional detail. */
@Composable
fun SwitchRow(title: String, checked: Boolean, onChange: (Boolean) -> Unit, detail: String? = null, enabled: Boolean = true) {
    ListItem(
        headlineContent = { Text(title) },
        supportingContent = detail?.let { { Text(it) } },
        trailingContent = { Switch(checked, onChange, enabled = enabled) },
        colors = ListItemDefaults.colors(containerColor = androidx.compose.ui.graphics.Color.Transparent),
        modifier = Modifier.clickable(enabled = enabled) { onChange(!checked) },
    )
}
