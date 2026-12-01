package ch.rolfwalker.travelbuddy.features.trips

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import ch.rolfwalker.travelbuddy.api.ApiError
import ch.rolfwalker.travelbuddy.api.isCancellation
import ch.rolfwalker.travelbuddy.api.writeMessage
import ch.rolfwalker.travelbuddy.core.DirectoryUser
import ch.rolfwalker.travelbuddy.core.TravelerInput
import ch.rolfwalker.travelbuddy.core.Traveler
import ch.rolfwalker.travelbuddy.core.TripShareLink
import ch.rolfwalker.travelbuddy.data.LoadState
import ch.rolfwalker.travelbuddy.ui.LocalStore
import ch.rolfwalker.travelbuddy.ui.components.*
import ch.rolfwalker.travelbuddy.ui.theme.TB
import ch.rolfwalker.travelbuddy.ui.theme.TBType
import kotlinx.coroutines.launch

/** Travelers of a trip: add, remove, share, renew and revoke the guest link. Port of iOS `ParticipantsView`. */
@Composable
fun ParticipantsScreen(tripID: Int) {
    val store = LocalStore.current
    val context = LocalContext.current
    val snackbar = LocalSnackbar.current
    val scope = rememberCoroutineScope()
    val detail = store.detail(tripID)

    var newName by remember { mutableStateOf("") }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var removal by remember { mutableStateOf<Traveler?>(null) }
    var directory by remember { mutableStateOf<List<DirectoryUser>>(emptyList()) }

    LaunchedEffect(tripID) {
        if (store.detail(tripID) == null) store.refreshDetail(tripID)
        directory = runCatching { store.api.userDirectory() }.getOrNull() ?: emptyList()
    }

    fun run(action: suspend () -> Unit) {
        busy = true; errorMessage = null
        scope.launch {
            try { action() } catch (e: Exception) {
                if (e.isCancellation) throw e
                errorMessage = if ((e as? ApiError)?.code == "last_traveler") "Mindestens eine Person muss in der Reise bleiben." else e.writeMessage
            } finally { busy = false }
        }
    }

    fun add() {
        val n = newName.trim()
        if (n.isEmpty()) return
        run { store.addTraveler(tripID, TravelerInput(n, null, null)); newName = "" }
    }

    TBScreen("Teilnehmer") { padding ->
        ScreenColumn(padding) {
            errorMessage?.let { InlineMessage(it) }
            if (detail == null) {
                val state = store.detailStates[tripID]
                if (state is LoadState.Failed) StateMessage("Reise nicht verfügbar", state.message, actionTitle = "Wiederholen",
                    action = { scope.launchCatching { store.refreshDetail(tripID) } })
                else Box(Modifier.fillMaxWidth().padding(top = 40.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                return@ScreenColumn
            }

            FormSection("Mitreisende") {
                detail.travelers.forEachIndexed { i, t ->
                    TravelerRow(
                        t, linkURL = t.shareToken?.takeIf { t.userId == null }?.let { TripShareLink.url(store.api.baseURL, it) },
                        busy = busy,
                        onShare = { url -> TripShare.text(context, url, "Gäste-Link von ${t.displayName}") },
                        onCopy = { url ->
                            TripShare.copy(context, "Gäste-Link", url)
                            scope.launch { snackbar.showSnackbar("Link kopiert") }
                        },
                        onRotate = { run { store.rotateShare(tripID, t.id) } },
                        onRevoke = { run { store.revokeShare(tripID, t.id) } },
                        onRemove = { removal = t },
                    )
                    if (i < detail.travelers.lastIndex) TBDivider(Modifier.padding(start = 52.dp))
                }
            }

            FormSection("Gast hinzufügen", footer = "Gäste brauchen kein Konto. Mit dem Link sehen sie die Reise und die Reisekasse.") {
                Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TBTextField(newName, { newName = it }, "Name", Modifier.weight(1f))
                    FilledTonalButton(onClick = ::add, enabled = newName.isNotBlank() && !busy) { Text("Hinzufügen") }
                }
            }

            // Accounts from the user directory that are not yet on the trip (Android addition; API supports `userId`).
            val known = detail.travelers.mapNotNull { it.userId }.toSet()
            val candidates = directory.filter { it.id !in known }
            if (candidates.isNotEmpty()) {
                FormSection("Person mit Konto hinzufügen") {
                    candidates.forEach { u ->
                        ListItem(
                            headlineContent = { Text(u.displayName, style = TBType.text(16)) },
                            leadingContent = { InitialsAvatar(u.displayName, u.id, 36.dp) },
                            trailingContent = {
                                IconButton(onClick = { run { store.addTraveler(tripID, TravelerInput(u.displayName, null, u.id)) } }, enabled = !busy) {
                                    Icon(Icons.Outlined.PersonAdd, "${u.displayName} hinzufügen", tint = TB.colors.accent)
                                }
                            },
                            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                        )
                    }
                }
            }
        }
    }

    removal?.let { t ->
        ConfirmDialog("Mitreisenden entfernen?", t.displayName, "Entfernen",
            onConfirm = { run { store.removeTraveler(tripID, t.id) } }, onDismiss = { removal = null })
    }
}

@Composable
private fun TravelerRow(
    t: Traveler, linkURL: String?, busy: Boolean,
    onShare: (String) -> Unit, onCopy: (String) -> Unit, onRotate: () -> Unit, onRevoke: () -> Unit, onRemove: () -> Unit,
) {
    val c = TB.colors
    var menu by remember { mutableStateOf(false) }
    ListItem(
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        leadingContent = { TravelerAvatar(t, 36.dp) },
        headlineContent = { Text(t.displayName, style = TBType.text(17, FontWeight.SemiBold), color = c.ink) },
        supportingContent = { Text(if (t.userId != null) "Konto" else "Gast", style = TBType.text(13), color = c.mute) },
        trailingContent = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (linkURL != null) IconButton(onClick = { onShare(linkURL) }) { Icon(Icons.Outlined.Link, "Gäste-Link von ${t.displayName} teilen") }
                Box {
                    IconButton(onClick = { menu = true }, enabled = !busy) { Icon(Icons.Filled.MoreVert, "Aktionen für ${t.displayName}") }
                    DropdownMenu(menu, { menu = false }) {
                        if (t.userId == null) {
                            if (linkURL != null) DropdownMenuItem(text = { Text("Link kopieren") }, leadingIcon = { Icon(Icons.Outlined.ContentCopy, null) },
                                onClick = { menu = false; onCopy(linkURL) })
                            DropdownMenuItem(text = { Text("Neuer Link") }, leadingIcon = { Icon(Icons.Outlined.Autorenew, null) },
                                onClick = { menu = false; onRotate() })
                            DropdownMenuItem(text = { Text("Link widerrufen") }, leadingIcon = { Icon(Icons.Outlined.LinkOff, null) },
                                onClick = { menu = false; onRevoke() })
                        }
                        DropdownMenuItem(text = { Text("Entfernen", color = c.negative) }, leadingIcon = { Icon(Icons.Outlined.Delete, null, tint = c.negative) },
                            onClick = { menu = false; onRemove() })
                    }
                }
            }
        },
    )
}
