package ch.rolfwalker.travelbuddy.features.account

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.outlined.Chat
import androidx.compose.material.icons.automirrored.outlined.HelpOutline
import androidx.compose.material.icons.automirrored.outlined.Logout
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import ch.rolfwalker.travelbuddy.api.isCancellation
import ch.rolfwalker.travelbuddy.api.userMessage
import ch.rolfwalker.travelbuddy.api.writeMessage
import ch.rolfwalker.travelbuddy.core.*
import ch.rolfwalker.travelbuddy.data.AppModel
import ch.rolfwalker.travelbuddy.data.Prefs
import ch.rolfwalker.travelbuddy.ui.LocalStore
import ch.rolfwalker.travelbuddy.ui.Route
import ch.rolfwalker.travelbuddy.ui.Router
import ch.rolfwalker.travelbuddy.ui.components.*
import ch.rolfwalker.travelbuddy.ui.theme.TB
import ch.rolfwalker.travelbuddy.ui.theme.TBType
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

// Account and settings: person, server, notifications per kind, devices, password, help, version. Port of iOS `AccountView`.

@Composable
private fun ValueRow(label: String, value: String, mono: Boolean = false) {
    val c = TB.colors
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(label, style = TBType.text(16), color = c.ink)
        Text(value, style = if (mono) TBType.mono(14) else TBType.text(16, FontWeight.SemiBold), color = if (mono) c.ink else c.ink,
            textAlign = TextAlign.End, modifier = Modifier.weight(1f))
    }
}

@Composable
private fun NavRow(title: String, icon: ImageVector, detail: String? = null, onClick: () -> Unit) {
    ListItem(
        headlineContent = { Text(title, style = TBType.text(16)) },
        supportingContent = detail?.let { { Text(it, style = TBType.text(13), color = TB.colors.mute) } },
        leadingContent = { Icon(icon, null, tint = TB.colors.mute) },
        trailingContent = { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = TB.colors.mute) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = Modifier.clickable(onClick = onClick),
    )
}

@Composable
fun AccountScreen() {
    val store = LocalStore.current
    val scope = rememberCoroutineScope()
    val c = TB.colors
    var confirmLogout by remember { mutableStateOf(false) }
    var confirmReset by remember { mutableStateOf(false) }
    val user = store.user

    LaunchedEffect(Unit) { AppModel.loadServerVersion() }

    TBScreen("Konto", large = true) { padding ->
        ScreenColumn(padding) {
            FormSection(null) {
                ValueRow("Name", user.displayName)
                TBDivider()
                ValueRow("Benutzername", user.username, mono = true)
                user.email?.let { TBDivider(); ValueRow("E-Mail", it) }
                if (user.isAdmin) { TBDivider(); ValueRow("Rolle", "Administrator") }
            }

            FormSection("Server") {
                ValueRow("Adresse", AppModel.serverURLText, mono = true)
                TBDivider()
                ValueRow("Dieses Gerät", AppModel.deviceName)
                if (store.isOffline) {
                    Row(Modifier.padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Outlined.CloudOff, null, tint = c.mute, modifier = Modifier.size(18.dp))
                        Text("Offline: Anzeige aus dem Zwischenspeicher", style = TBType.text(14), color = c.mute)
                    }
                }
            }

            FormSection("Darstellung",
                footer = "Blendet die automatisch erzeugten Bilder aus. Eigene, hochgeladene Bilder bleiben sichtbar. Gilt nur für dieses Gerät.") {
                SwitchRow("KI-Bilder bei Ereignissen anzeigen", Prefs.showGeneratedImages, { Prefs.showGeneratedImages = it })
            }

            FormSection("Mitteilungen") {
                NavRow("Mitteilungen", Icons.Outlined.Notifications, "Arten, Vorlaufzeiten und Ruhezeiten") { Router.push(Route.Notifications) }
            }

            FormSection("Sicherheit und Hilfe") {
                NavRow("Geräte", Icons.Outlined.PhoneAndroid) { Router.push(Route.Devices) }
                TBDivider()
                NavRow("Passwort ändern", Icons.Outlined.Key) { Router.push(Route.Password) }
                TBDivider()
                NavRow("Hilfe", Icons.AutoMirrored.Outlined.HelpOutline) { Router.push(Route.Help) }
            }

            // APP-UPDATE-ROW (main session adds the in-app update row here)

            FormSection(null, footer = "Löscht den Zwischenspeicher und die offline gespeicherten Dokumente auf diesem Gerät und lädt alles neu vom Server.") {
                ListItem(
                    headlineContent = { Text("Lokale Daten zurücksetzen", style = TBType.text(16)) },
                    leadingContent = { Icon(Icons.Outlined.DeleteSweep, null, tint = c.mute) },
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                    modifier = Modifier.clickable { confirmReset = true },
                )
            }

            FormSection(null, footer = "Beim Abmelden wird das Token dieses Geräts auf dem Server widerrufen und vom Gerät gelöscht. Der Zwischenspeicher wird geleert.") {
                ListItem(
                    headlineContent = { Text("Abmelden", style = TBType.text(17, FontWeight.SemiBold), color = c.negative) },
                    leadingContent = { Icon(Icons.AutoMirrored.Outlined.Logout, null, tint = c.negative) },
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                    modifier = Modifier.clickable { confirmLogout = true },
                )
            }

            VersionFooter()
        }
    }
    if (confirmLogout) ConfirmDialog("Abmelden?", null, "Abmelden", onConfirm = { scope.launch { AppModel.logout() } }, onDismiss = { confirmLogout = false })
    if (confirmReset) ConfirmDialog("Lokale Daten zurücksetzen?", "Daten auf dem Server bleiben erhalten.", "Zurücksetzen", onConfirm = {
        scope.launch {
            store.clearLocalData()
            store.refreshCatalog()
            store.refreshAll()
        }
    }, onDismiss = { confirmReset = false })
}

/** «TravelBuddy 0.1.0 (Build 1) · Server 0.1.0 · Stand 11.10.2026 14:30», with a hint for a different major version. */
@Composable
fun VersionFooter() {
    val line = VersionLine.text(AppModel.appVersion, AppModel.appBuild, AppModel.serverVersion)
    val mismatch = VersionLine.mismatch(AppModel.appVersion, AppModel.serverVersion?.version)
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(line, style = TBType.mono(12, FontWeight.Normal), color = TB.colors.mute, textAlign = TextAlign.Center)
        if (mismatch) InlineMessage("App und Server haben unterschiedliche Hauptversionen (App ${AppModel.appVersion}, Server ${AppModel.serverVersion?.version ?: "?"}). Bitte die App oder den Server aktualisieren.",
            MessageStyle.WARNING)
    }
}

// MARK: - Notifications

private fun TripNotificationKind.icon(): ImageVector = when (this) {
    TripNotificationKind.TODAY -> Icons.Outlined.WbSunny
    TripNotificationKind.DEPART -> Icons.Outlined.FlightTakeoff
    TripNotificationKind.STAY -> Icons.Outlined.Hotel
    TripNotificationKind.PICKUP -> Icons.Outlined.DirectionsCar
    TripNotificationKind.DEADLINE -> Icons.Outlined.EventBusy
    TripNotificationKind.REVIEW -> Icons.Outlined.Checklist
    TripNotificationKind.COMMENT -> Icons.AutoMirrored.Outlined.Chat
    TripNotificationKind.EXPENSE -> Icons.Outlined.CreditCard
    TripNotificationKind.SETTLEMENT -> Icons.Outlined.SwapHoriz
}

private fun quietJson(q: QuietHours): JsonElement =
    JsonObject(mapOf("enabled" to JsonPrimitive(q.enabled), "from" to JsonPrimitive(q.from), "to" to JsonPrimitive(q.to)))

private fun leadJson(l: LeadTimes): JsonElement = JsonObject(mapOf(
    "departHours" to JsonArray(l.departHours.map { JsonPrimitive(it) }), "checkoutMinutes" to JsonPrimitive(l.checkoutMinutes),
    "deadlineDays" to JsonPrimitive(l.deadlineDays), "todayBriefing" to JsonPrimitive(l.todayBriefing),
))

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun NotificationsScreen() {
    val store = LocalStore.current
    val scope = rememberCoroutineScope()
    val c = TB.colors
    var prefs by remember { mutableStateOf(NotificationPrefs()) }
    var loaded by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        try { prefs = store.api.notificationPrefs(); loaded = true } catch (e: Exception) { if (!e.isCancellation) errorMessage = e.userMessage }
    }

    /** Sends only the changed keys; on failure the old state stays. */
    fun send(next: NotificationPrefs, fields: Map<String, JsonElement>) {
        val old = prefs
        prefs = next
        scope.launch {
            try { prefs = store.api.updateNotificationPrefs(JsonObject(fields)); errorMessage = null }
            catch (e: Exception) { if (e.isCancellation) return@launch; prefs = old; errorMessage = e.writeMessage }
        }
    }
    fun setLead(l: LeadTimes) = send(prefs.withLeadTimes(l), mapOf("leadTimes" to leadJson(l)))
    fun setQuiet(q: QuietHours) = send(prefs.withQuietHours(q), mapOf("quietHours" to quietJson(q)))

    TBScreen("Mitteilungen") { padding ->
        ScreenColumn(padding) {
            FormSection("Dieses Gerät",
                footer = "Zeigt während einer Reise eine laufende Mitteilung mit dem nächsten Ereignis. Gilt nur für dieses Gerät.") {
                SwitchRow("Laufende Mitteilung während der Reise", Prefs.liveNotification, { Prefs.liveNotification = it })
            }
            errorMessage?.let { InlineMessage(it, MessageStyle.WARNING) }
            FormSection("Mitteilungen",
                footer = "Push-Mitteilungen werden an Android-Geräte noch nicht zugestellt. Die Schalter werden mit deinem Konto synchronisiert und gelten für deine anderen Geräte.") {
                TripNotificationKind.entries.forEachIndexed { i, kind ->
                    if (i > 0) TBDivider()
                    ListItem(
                        headlineContent = { Text(kind.title, style = TBType.text(16)) },
                        supportingContent = { Text(kind.detail, style = TBType.text(12), color = c.mute) },
                        leadingContent = { Icon(kind.icon(), null, tint = c.mute) },
                        trailingContent = { Switch(prefs.isOn(kind), { v -> send(prefs.set(kind, v), mapOf(kind.prefKey to JsonPrimitive(v))) }, enabled = loaded) },
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                    )
                }
            }
            if (loaded) {
                val quiet = prefs.quietHours
                val lead = prefs.leadTimes
                FormSection("Zeiten") {
                    SwitchRow("Ruhezeiten", quiet.enabled, { setQuiet(quiet.copy(enabled = it)) }, detail = "In dieser Zeit kommen Mitteilungen ohne Ton.")
                    if (quiet.enabled) {
                        Row(Modifier.padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            TimeField("Von", quiet.from, { v -> v?.let { setQuiet(quiet.copy(from = it)) } }, Modifier.weight(1f), clearable = false)
                            TimeField("Bis", quiet.to, { v -> v?.let { setQuiet(quiet.copy(to = it)) } }, Modifier.weight(1f), clearable = false)
                        }
                    }
                    TBDivider()
                    TimeField("Morgenbriefing um", lead.todayBriefing, { v -> v?.let { setLead(lead.copy(todayBriefing = it)) } },
                        Modifier.padding(vertical = 8.dp), clearable = false)
                    TBDivider()
                    StepperRow("Check-out-Erinnerung ${lead.checkoutMinutes} Min. vorher", lead.checkoutMinutes, 15..240, 15) { setLead(lead.copy(checkoutMinutes = it)) }
                    TBDivider()
                    StepperRow("Fristen ${lead.deadlineDays} Tage vorher", lead.deadlineDays, 1..14, 1) { setLead(lead.copy(deadlineDays = it)) }
                    TBDivider()
                    Column(Modifier.padding(vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Abflug-Erinnerungen (Stunden vorher)", style = TBType.text(16), color = c.ink)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf(48, 24, 12, 6, 3, 2, 1).forEach { h ->
                                val on = lead.departHours.contains(h)
                                FilterChip(
                                    selected = on,
                                    onClick = {
                                        val hours = (if (on) lead.departHours - h else lead.departHours + h).distinct().sortedDescending()
                                        setLead(lead.copy(departHours = hours))
                                    },
                                    label = { Text("$h Std.", style = TBType.mono(13, FontWeight.SemiBold)) },
                                    colors = FilterChipDefaults.filterChipColors(selectedContainerColor = c.accent, selectedLabelColor = c.onAccent,
                                        containerColor = c.surface2, labelColor = c.ink),
                                )
                            }
                        }
                    }
                }
            } else if (errorMessage == null) {
                Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            }
        }
    }
}

@Composable
private fun StepperRow(title: String, value: Int, range: IntRange, step: Int, onChange: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).semantics { stateDescription = "$value" }, verticalAlignment = Alignment.CenterVertically) {
        Text(title, style = TBType.text(16), color = TB.colors.ink, modifier = Modifier.weight(1f))
        OutlinedIconButton(onClick = { onChange((value - step).coerceIn(range)) }, enabled = value - step >= range.first) { Icon(Icons.Filled.Remove, "Weniger") }
        Spacer(Modifier.width(8.dp))
        OutlinedIconButton(onClick = { onChange((value + step).coerceIn(range)) }, enabled = value + step <= range.last) { Icon(Icons.Filled.Add, "Mehr") }
    }
}

// MARK: - Devices

@Composable
fun DevicesScreen() {
    val store = LocalStore.current
    val scope = rememberCoroutineScope()
    val c = TB.colors
    var devices by remember { mutableStateOf<List<UserDevice>>(emptyList()) }
    var failed by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(true) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    suspend fun load() {
        try { devices = store.api.devices(); failed = null } catch (e: Exception) { if (e.isCancellation) throw e; failed = e.userMessage }
        loading = false
    }
    LaunchedEffect(Unit) { load() }

    TBScreen("Geräte") { padding ->
        Refreshable(onRefresh = { load() }, modifier = Modifier.padding(padding)) {
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                errorMessage?.let { m -> item { InlineMessage(m) } }
                failed?.let { m ->
                    item { StateMessage("Geräte nicht verfügbar", m, actionTitle = "Wiederholen", action = { scope.launch { load() } }) }
                }
                if (loading) item { Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() } }
                // Current device first, then as delivered by the server (last active).
                items(devices.sortedByDescending { it.current }, key = { it.id }) { d ->
                    PlainCard {
                        Row(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Icon(deviceIcon(d.platform), null, tint = c.mute, modifier = Modifier.size(28.dp))
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Text(d.displayName, style = TBType.text(16, FontWeight.SemiBold), color = c.ink, modifier = Modifier.weight(1f, fill = false))
                                    if (d.current) TBChip("Dieses Gerät", tint = c.accent)
                                }
                                Text(d.activityLine(), style = TBType.text(13), color = c.mute)
                                if (d.push) Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Outlined.Notifications, null, tint = c.mute, modifier = Modifier.size(14.dp))
                                    Text("Mitteilungen", style = TBType.text(12), color = c.mute)
                                }
                            }
                            if (!d.current) TextButton(onClick = {
                                scope.launch {
                                    try { store.api.revokeDevice(d.id); errorMessage = null; load() }
                                    catch (e: Exception) { if (!e.isCancellation) errorMessage = e.writeMessage }
                                }
                            }, colors = ButtonDefaults.textButtonColors(contentColor = c.negative)) { Text("Abmelden") }
                        }
                    }
                }
            }
        }
    }
}

private fun deviceIcon(platform: String?): ImageVector = when (platform) {
    "ios" -> Icons.Outlined.PhoneIphone
    "ipados" -> Icons.Outlined.TabletMac
    "macos" -> Icons.Outlined.LaptopMac
    "android" -> Icons.Outlined.PhoneAndroid
    "web" -> Icons.Outlined.Language
    else -> Icons.Outlined.Devices
}

// MARK: - Password

@Composable
fun PasswordScreen() {
    val store = LocalStore.current
    val scope = rememberCoroutineScope()
    var current by remember { mutableStateOf("") }
    var new by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var done by remember { mutableStateOf(false) }
    val problems = PasswordPolicy.problems(current, new, confirm)

    TBScreen("Passwort ändern") { padding ->
        ScreenColumn(padding, spacing = 12) {
            PlainCard {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    PasswordField(current, { current = it; done = false }, "Aktuelles Passwort")
                    PasswordField(new, { new = it; done = false }, "Neues Passwort")
                    PasswordField(confirm, { confirm = it; done = false }, "Neues Passwort wiederholen")
                }
            }
            if (problems.isNotEmpty() && !(new.isEmpty() && confirm.isEmpty())) problems.forEach { InlineMessage(it, MessageStyle.WARNING) }
            errorMessage?.let { InlineMessage(it) }
            if (done) InlineMessage("Das Passwort wurde geändert.", MessageStyle.INFO)
            Button(onClick = {
                scope.launch {
                    busy = true; errorMessage = null
                    try {
                        store.api.changePassword(current, new)
                        current = ""; new = ""; confirm = ""; done = true
                    } catch (e: Exception) { if (!e.isCancellation) errorMessage = e.writeMessage } finally { busy = false }
                }
            }, enabled = problems.isEmpty() && !busy, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                Text(if (busy) "Wird gespeichert …" else "Passwort ändern")
            }
        }
    }
}

@Composable
private fun PasswordField(value: String, onChange: (String) -> Unit, label: String) {
    OutlinedTextField(value, onChange, label = { Text(label) }, singleLine = true, modifier = Modifier.fillMaxWidth(),
        visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
}

// MARK: - Help

@Composable
fun HelpScreen() {
    val context = LocalContext.current
    val cards = remember { HelpCards.all(context) }
    TBScreen("Hilfe") { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            if (cards.isEmpty()) item {
                Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    IllustrationCard("heute", height = 150.dp)
                    StateMessage("Hilfe folgt", "Die Hilfekarten werden mit der nächsten Version der Illustrationen geliefert.",
                        icon = Icons.AutoMirrored.Outlined.HelpOutline)
                }
            }
            items(cards, key = { it.id }) { HelpCard(it, Modifier.widthIn(max = 700.dp)) }
        }
    }
}
