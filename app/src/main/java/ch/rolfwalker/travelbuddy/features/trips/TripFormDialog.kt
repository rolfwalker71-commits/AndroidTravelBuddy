package ch.rolfwalker.travelbuddy.features.trips

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.RemoveCircleOutline
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import ch.rolfwalker.travelbuddy.api.isCancellation
import ch.rolfwalker.travelbuddy.api.writeMessage
import ch.rolfwalker.travelbuddy.core.CreateTripRequest
import ch.rolfwalker.travelbuddy.core.DirectoryUser
import ch.rolfwalker.travelbuddy.core.TravelerInput
import ch.rolfwalker.travelbuddy.core.Trip
import ch.rolfwalker.travelbuddy.core.TripStatus
import ch.rolfwalker.travelbuddy.ui.LocalStore
import ch.rolfwalker.travelbuddy.ui.components.*
import ch.rolfwalker.travelbuddy.ui.theme.TB
import ch.rolfwalker.travelbuddy.ui.theme.TBType
import kotlinx.coroutines.launch
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.time.ZoneId

/**
 * Create or edit a trip: title, destination, period, time zone, currency, travelers (create only).
 * [editing] null = new trip. [onSaved] gets the trip id; the dialog closes itself via [onDismiss]. Port of iOS `TripFormView`.
 */
@Composable
fun TripFormDialog(editing: Trip?, onDismiss: () -> Unit, onSaved: (Int) -> Unit = {}) {
    val store = LocalStore.current
    val scope = rememberCoroutineScope()
    val isCreate = editing == null

    var title by remember { mutableStateOf(editing?.title ?: "") }
    var destination by remember { mutableStateOf(editing?.destination ?: "") }
    var startDate by remember { mutableStateOf(editing?.startDate) }
    var endDate by remember { mutableStateOf(editing?.endDate) }
    var summary by remember { mutableStateOf(editing?.summary ?: "") }
    var notes by remember { mutableStateOf(editing?.notes ?: "") }
    var status by remember { mutableStateOf(editing?.status ?: TripStatus.PLANNED) }
    var timezone by remember { mutableStateOf<String?>(editing?.timezone ?: ZoneId.systemDefault().id) }
    var currency by remember { mutableStateOf(editing?.currency ?: "CHF") }
    var directory by remember { mutableStateOf<List<DirectoryUser>>(emptyList()) }
    var selectedUsers by remember { mutableStateOf<Set<Int>>(emptySet()) }
    var guestNames by remember { mutableStateOf<List<String>>(emptyList()) }
    var newGuest by remember { mutableStateOf("") }
    var isSaving by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    val endsBeforeStart = startDate != null && endDate != null && endDate!! < startDate!!
    val canSave = title.isNotBlank() && !endsBeforeStart && !isSaving

    LaunchedEffect(isCreate) {
        if (isCreate) directory = runCatching { store.api.userDirectory() }.getOrNull() ?: emptyList()
    }

    fun addGuest() {
        val n = newGuest.trim()
        if (n.isEmpty()) return
        guestNames = guestNames + n
        newGuest = ""
    }

    fun clean(s: String): String? = s.trim().takeIf { it.isNotEmpty() }

    fun save() {
        if (!canSave) return
        isSaving = true; errorMessage = null
        scope.launch {
            try {
                if (editing == null) {
                    val travelers = selectedUsers.mapNotNull { id -> directory.firstOrNull { it.id == id }?.let { TravelerInput(it.displayName, null, it.id) } } +
                        guestNames.map { TravelerInput(it, null, null) }
                    val id = store.createTrip(CreateTripRequest(
                        title = title.trim(), destination = clean(destination), startDate = startDate, endDate = endDate,
                        summary = clean(summary), homeCurrency = currency, timezone = timezone, travelers = travelers,
                    ))
                    onSaved(id)
                } else {
                    // Like iOS `UpdateTripRequest`: empty text fields are sent explicitly as null (clears them).
                    val body = buildJsonObject {
                        put("title", title.trim())
                        put("destination", clean(destination))
                        put("startDate", startDate)
                        put("endDate", endDate)
                        put("summary", clean(summary))
                        put("notes", clean(notes))
                        put("status", status.raw)
                        put("homeCurrency", currency)
                        timezone?.let { put("timezone", it) }
                    }
                    store.updateTrip(editing.id, body)
                    onSaved(editing.id)
                }
                isSaving = false
                onDismiss()
            } catch (e: Exception) {
                isSaving = false
                if (e.isCancellation) throw e
                errorMessage = e.writeMessage
            }
        }
    }

    FormDialog(
        if (isCreate) "Neue Reise" else "Reise bearbeiten",
        onDismiss = { if (!isSaving) onDismiss() },
        confirmEnabled = canSave,
        busy = isSaving,
        onConfirm = ::save,
    ) {
        errorMessage?.let { InlineMessage(it) }

        FormSection("Reise") {
            FieldStack {
                TBTextField(title, { title = it }, "Titel *")
                TBTextField(destination, { destination = it }, "Ziel")
                DateField("Abreise", startDate, { startDate = it })
                DateField("Rückkehr", endDate, { endDate = it })
                if (endsBeforeStart) InlineMessage("Die Rückkehr liegt vor der Abreise.", MessageStyle.WARNING)
            }
        }

        FormSection("Zeit und Geld") {
            FieldStack {
                ZoneField("Zeitzone der Reise", timezone, { timezone = it })
                CurrencyField("Währung der Reisekasse", currency, { currency = it })
            }
        }

        FormSection("Weiteres") {
            FieldStack {
                TBTextField(summary, { summary = it }, "Zusammenfassung", singleLine = false, minLines = 2)
                if (!isCreate) {
                    TBTextField(notes, { notes = it }, "Notizen", singleLine = false, minLines = 3)
                    ChoiceField("Status", status, TripStatus.entries, { it.title }, { status = it ?: TripStatus.PLANNED })
                }
            }
        }

        if (isCreate) {
            FormSection("Mitreisende", footer = "Du bist automatisch dabei. Gäste brauchen kein Konto und erhalten einen Link.") {
                directory.filter { it.id != store.user.id }.forEach { u ->
                    SwitchRow(u.displayName, u.id in selectedUsers, { on -> selectedUsers = if (on) selectedUsers + u.id else selectedUsers - u.id })
                }
                guestNames.forEach { n ->
                    ListItem(
                        headlineContent = { Text(n, style = TBType.text(16)) },
                        supportingContent = { Text("Gast", style = TBType.text(13), color = TB.colors.mute) },
                        trailingContent = {
                            IconButton(onClick = { guestNames = guestNames.filterNot { it == n } }) {
                                Icon(Icons.Outlined.RemoveCircleOutline, "$n entfernen", tint = TB.colors.mute)
                            }
                        },
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                    )
                }
                Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TBTextField(newGuest, { newGuest = it }, "Gast ohne Konto hinzufügen", Modifier.weight(1f))
                    FilledTonalButton(onClick = ::addGuest, enabled = newGuest.isNotBlank()) { Text("Hinzufügen") }
                }
            }
        }
    }
}

/** Vertical stack of fields inside a [FormSection] card. */
@Composable
internal fun FieldStack(content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(10.dp), content = content)
}
