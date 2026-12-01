package ch.rolfwalker.travelbuddy.features.trips

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.EditCalendar
import androidx.compose.material.icons.outlined.Event
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import ch.rolfwalker.travelbuddy.api.isCancellation
import ch.rolfwalker.travelbuddy.api.writeMessage
import ch.rolfwalker.travelbuddy.ui.LocalStore
import ch.rolfwalker.travelbuddy.ui.components.LocalSnackbar
import ch.rolfwalker.travelbuddy.ui.components.StateMessage
import ch.rolfwalker.travelbuddy.ui.theme.TB
import ch.rolfwalker.travelbuddy.ui.theme.TBType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

private const val ICS_MIME = "text/calendar"

private sealed interface IcsPhase {
    data object Loading : IcsPhase
    data class Ready(val file: File) : IcsPhase
    data class Failed(val message: String) : IcsPhase
}

/**
 * Loads the calendar file (ICS) of a trip from the server and offers it to share, open or save.
 * Bottom sheet (iOS sheet with medium detent). Port of iOS `TripCalendarExportView`.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TripCalendarExportSheet(tripID: Int, tripTitle: String, onDismiss: () -> Unit) {
    val store = LocalStore.current
    val context = LocalContext.current
    val snackbar = LocalSnackbar.current
    val scope = rememberCoroutineScope()
    var phase by remember { mutableStateOf<IcsPhase>(IcsPhase.Loading) }
    var attempt by remember { mutableIntStateOf(0) }

    LaunchedEffect(tripID, attempt) {
        phase = IcsPhase.Loading
        phase = try {
            val raw = store.api.tripICS(tripID)
            val file = withContext(Dispatchers.IO) {
                val dir = File(context.cacheDir, "travelbuddy-ics-${UUID.randomUUID()}").apply { mkdirs() }
                File(dir, TripCalendarExport.safeFilename(raw.filename ?: "")).apply { writeBytes(raw.data) }
            }
            IcsPhase.Ready(file)
        } catch (e: Exception) {
            if (e.isCancellation) throw e
            IcsPhase.Failed(e.writeMessage)
        }
    }

    val saver = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(ICS_MIME)) { uri ->
        val file = (phase as? IcsPhase.Ready)?.file ?: return@rememberLauncherForActivityResult
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching { context.contentResolver.openOutputStream(uri)?.use { it.write(file.readBytes()) } != null }.getOrDefault(false)
            }
            snackbar.showSnackbar(if (ok) "Gesichert" else "Sichern fehlgeschlagen")
        }
    }

    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = TB.colors.bg) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Kalender exportieren", style = TBType.title(22), color = TB.colors.ink, modifier = Modifier.weight(1f))
                TextButton(onClick = onDismiss) { Text("Fertig") }
            }
            Box(Modifier.fillMaxWidth().heightIn(min = 220.dp), contentAlignment = Alignment.Center) {
                when (val p = phase) {
                    IcsPhase.Loading -> Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        CircularProgressIndicator()
                        Text("Kalenderdatei wird erstellt …", style = TBType.text(15), color = TB.colors.mute)
                    }
                    is IcsPhase.Failed -> StateMessage("Export nicht möglich", p.message, actionTitle = "Wiederholen", action = { attempt++ })
                    is IcsPhase.Ready -> Ready(p.file, tripTitle,
                        onShare = { TripShare.file(context, p.file, ICS_MIME, p.file.name) },
                        onOpen = {
                            if (!TripShare.open(context, p.file, ICS_MIME)) scope.launch { snackbar.showSnackbar("Keine App zum Öffnen von Kalenderdateien gefunden.") }
                        },
                        onSave = { saver.launch(p.file.name) })
                }
            }
        }
    }
}

@Composable
private fun Ready(file: File, tripTitle: String, onShare: () -> Unit, onOpen: () -> Unit, onSave: () -> Unit) {
    val c = TB.colors
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(18.dp)) {
        Icon(Icons.Outlined.EditCalendar, null, tint = c.accent, modifier = Modifier.size(44.dp))
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(file.name, style = TBType.mono(15, FontWeight.SemiBold), color = c.ink, textAlign = TextAlign.Center)
            Text("Alle Ereignisse mit Datum von «$tripTitle» als Kalenderdatei (ICS).", style = TBType.text(15), color = c.mute, textAlign = TextAlign.Center)
        }
        Column(Modifier.widthIn(max = 360.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(onClick = onShare, modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(containerColor = c.accent, contentColor = c.onAccent)) {
                Icon(Icons.Outlined.Share, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("Teilen")
            }
            FilledTonalButton(onClick = onOpen, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Outlined.Event, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("Im Kalender öffnen")
            }
            OutlinedButton(onClick = onSave, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Outlined.Folder, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("In Dateien sichern …")
            }
        }
    }
}

object TripCalendarExport {
    /** Only the last path component, with `.ics` extension. */
    fun safeFilename(name: String): String {
        var base = name.substringAfterLast('/').replace("/", "_")
        if (base.isEmpty()) base = "reise.ics"
        if (!base.lowercase().endsWith(".ics")) base += ".ics"
        return base
    }
}
