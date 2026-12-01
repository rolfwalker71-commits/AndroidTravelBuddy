package ch.rolfwalker.travelbuddy.features.documents

import android.content.ActivityNotFoundException
import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ArrowCircleUp
import androidx.compose.material.icons.outlined.CameraAlt
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.HighlightOff
import androidx.compose.material.icons.outlined.Photo
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import ch.rolfwalker.travelbuddy.api.isCancellation
import ch.rolfwalker.travelbuddy.api.writeMessage
import ch.rolfwalker.travelbuddy.core.AnalysisStatus
import ch.rolfwalker.travelbuddy.core.AppClock
import ch.rolfwalker.travelbuddy.core.TBDate
import ch.rolfwalker.travelbuddy.data.TravelStore
import ch.rolfwalker.travelbuddy.data.mimeType
import ch.rolfwalker.travelbuddy.ui.LocalStore
import ch.rolfwalker.travelbuddy.ui.components.PlainCard
import ch.rolfwalker.travelbuddy.ui.components.TBLabel
import ch.rolfwalker.travelbuddy.ui.theme.TB
import ch.rolfwalker.travelbuddy.ui.theme.TBType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

/**
 * Intake for documents: file import (PDF, images, .ics, .pkpass), photo picker and camera. Upload with progress
 * (`POST /v1/trips/:id/documents`), then follows the analysis status until finished. Port of iOS `DocumentIntake`.
 */
class DocumentIntake {
    data class Item(val id: String, val name: String, val state: State, val documentID: Int? = null)
    sealed interface State {
        data class Uploading(val progress: Float) : State
        data object Analyzing : State
        data class Done(val status: AnalysisStatus) : State
        data class Failed(val message: String) : State
    }
    val items = mutableStateListOf<Item>()

    val hasActivity: Boolean get() = items.isNotEmpty()
    val isBusy: Boolean get() = items.any { it.state is State.Uploading || it.state is State.Analyzing }

    fun dismiss(item: Item) { items.removeAll { it.id == item.id } }
    fun clearFinished() { items.removeAll { it.state !is State.Uploading && it.state !is State.Analyzing } }

    companion object {
        const val MAX_BYTES: Long = 25L * 1024 * 1024
        /** Mime types for the file picker (PDF, images, calendar, Wallet). */
        val allowedTypes = arrayOf("application/pdf", "image/*", "text/calendar", "application/vnd.apple.pkpass")
        private val main = Handler(Looper.getMainLooper())

        /** Display name and size of a content URI. */
        fun describe(context: Context, uri: Uri): Pair<String?, Long?> = runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (!c.moveToFirst()) return@use null to null
                val n = c.getColumnIndex(OpenableColumns.DISPLAY_NAME).takeIf { it >= 0 }?.let { c.getString(it) }
                val s = c.getColumnIndex(OpenableColumns.SIZE).takeIf { it >= 0 && !c.isNull(it) }?.let { c.getLong(it) }
                n to s
            } ?: (null to null)
        }.getOrDefault(null to null)

        fun extension(context: Context, uri: Uri, name: String?): String {
            name?.substringAfterLast('.', "")?.lowercase()?.takeIf { it.isNotEmpty() && it.length <= 6 }?.let { return it }
            val type = context.contentResolver.getType(uri) ?: return ""
            return MimeTypeMap.getSingleton().getExtensionFromMimeType(type) ?: when (type) {
                "text/calendar" -> "ics"
                "application/vnd.apple.pkpass" -> "pkpass"
                else -> ""
            }
        }

        /** Copies a content URI into the cache (the grant of the picker can expire). */
        fun copyToCache(context: Context, uri: Uri, ext: String): File {
            val dir = File(context.cacheDir, "uploads").apply { mkdirs() }
            val target = File(dir, UUID.randomUUID().toString() + if (ext.isEmpty()) "" else ".$ext")
            context.contentResolver.openInputStream(uri).use { input ->
                requireNotNull(input) { "Datei nicht lesbar." }
                target.outputStream().use { input.copyTo(it) }
            }
            return target
        }
    }

    // MARK: Intake

    fun importFiles(context: Context, uris: List<Uri>, tripID: Int, eventID: Int?, store: TravelStore) {
        for (uri in uris) {
            val (display, _) = describe(context, uri)
            val ext = extension(context, uri, display)
            val name = display ?: ("Datei" + if (ext.isEmpty()) "" else ".$ext")
            val type = context.contentResolver.getType(uri)
            ingest(context, uri, name, ext, type, tripID, eventID, store, failure = { "Datei nicht lesbar: $it" })
        }
    }

    fun importPhotos(context: Context, uris: List<Uri>, tripID: Int, eventID: Int?, store: TravelStore) {
        uris.forEachIndexed { i, uri ->
            val (display, _) = describe(context, uri)
            val ext = extension(context, uri, display).ifEmpty { "jpg" }
            val name = "Foto ${TBDate.displayDateTime(AppClock.now())} ${i + 1}.$ext"
            ingest(context, uri, name, ext, context.contentResolver.getType(uri), tripID, eventID, store, failure = { "Foto nicht lesbar." })
        }
    }

    /** Photo taken with the camera (replaces the iOS document scan). */
    fun importCameraPhoto(file: File, tripID: Int, eventID: Int?, store: TravelStore) {
        if (!file.exists() || file.length() == 0L) { file.delete(); return }
        val name = "Foto ${TBDate.displayDateTime(AppClock.now())}.jpg"
        upload(file, name, "image/jpeg", tripID, eventID, store)
    }

    private fun ingest(context: Context, uri: Uri, name: String, ext: String, type: String?, tripID: Int, eventID: Int?, store: TravelStore,
                       failure: (String) -> String) {
        val id = UUID.randomUUID().toString()
        items.add(Item(id, name, State.Uploading(0f)))
        store.scope.launch {
            val file = try {
                withContext(Dispatchers.IO) { copyToCache(context, uri, ext) }
            } catch (e: Exception) {
                if (e.isCancellation) return@launch
                update(id) { it.copy(state = State.Failed(failure(e.message ?: e.javaClass.simpleName))) }
                return@launch
            }
            items.removeAll { it.id == id }
            upload(file, name, type?.takeIf { it != "application/octet-stream" } ?: mimeType(ext), tripID, eventID, store)
        }
    }

    // MARK: Upload

    fun upload(file: File, name: String, contentType: String, tripID: Int, eventID: Int?, store: TravelStore) {
        val id = UUID.randomUUID().toString()
        if (file.length() > MAX_BYTES) {
            file.delete()
            items.add(Item(id, name, State.Failed("Zu gross (höchstens 25 MB).")))
            return
        }
        items.add(Item(id, name, State.Uploading(0f)))
        store.scope.launch {
            try {
                val doc = store.api.uploadDocument(tripID, eventID, { file.inputStream() }, file.length(), name, contentType,
                    progress = { p -> main.post { update(id) { if (it.state is State.Uploading) it.copy(state = State.Uploading(p)) else it } } })
                update(id) { it.copy(state = State.Analyzing, documentID = doc.id) }
                var status = doc.analysisStatus
                // Follow the analysis (runs in the background on the server), at most about 90 seconds.
                var attempts = 0
                while (!status.isFinished && attempts < 45) {
                    delay(2_000)
                    status = runCatching { store.api.document(doc.id) }.getOrNull()?.analysisStatus ?: status
                    attempts++
                }
                update(id) { it.copy(state = State.Done(status)) }
                store.refreshDetail(tripID)
                store.refreshInbox()
                store.refreshToday()
                store.prefetchDocuments(tripID)
            } catch (e: Exception) {
                if (e.isCancellation) return@launch
                update(id) { it.copy(state = State.Failed(e.writeMessage)) }
            } finally {
                withContext(Dispatchers.IO) { file.delete() }
            }
        }
    }

    private fun update(id: String, change: (Item) -> Item) {
        val i = items.indexOfFirst { it.id == id }
        if (i >= 0) items[i] = change(items[i])
    }
}

// MARK: - UI

/** Menu «Dokument hinzufügen» (Datei, Foto, Kamera). [label] receives the action that opens the menu. */
@Composable
fun DocumentIntakeMenu(intake: DocumentIntake, tripID: Int, eventID: Int? = null, label: @Composable (open: () -> Unit) -> Unit) {
    val store = LocalStore.current
    val context = LocalContext.current
    var expanded by remember { mutableStateOf(false) }
    var cameraUnavailable by remember { mutableStateOf(false) }
    var cameraPath by rememberSaveable { mutableStateOf<String?>(null) }

    val files = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) intake.importFiles(context, uris, tripID, eventID, store)
    }
    val photos = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(10)) { uris ->
        if (uris.isNotEmpty()) intake.importPhotos(context, uris, tripID, eventID, store)
    }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val file = cameraPath?.let(::File)
        cameraPath = null
        if (file != null) {
            if (ok) intake.importCameraPhoto(file, tripID, eventID, store) else file.delete()
        }
    }

    Box {
        label { expanded = true }
        DropdownMenu(expanded, { expanded = false }) {
            DropdownMenuItem(text = { Text("Datei importieren") }, leadingIcon = { Icon(Icons.Outlined.Folder, null) }, onClick = {
                expanded = false
                runCatching { files.launch(DocumentIntake.allowedTypes) }
            })
            DropdownMenuItem(text = { Text("Foto auswählen") }, leadingIcon = { Icon(Icons.Outlined.Photo, null) }, onClick = {
                expanded = false
                runCatching { photos.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
            })
            DropdownMenuItem(text = { Text("Foto aufnehmen") }, leadingIcon = { Icon(Icons.Outlined.CameraAlt, null) }, onClick = {
                expanded = false
                val dir = File(context.cacheDir, "camera").apply { mkdirs() }
                val file = File(dir, UUID.randomUUID().toString() + ".jpg")
                try {
                    val uri = FileProvider.getUriForFile(context, context.packageName + ".files", file)
                    cameraPath = file.path
                    camera.launch(uri)
                } catch (e: ActivityNotFoundException) {
                    cameraPath = null
                    cameraUnavailable = true
                } catch (e: IllegalArgumentException) {
                    cameraPath = null
                    cameraUnavailable = true
                }
            })
        }
    }
    if (cameraUnavailable) {
        AlertDialog(
            onDismissRequest = { cameraUnavailable = false },
            title = { Text("Kamera nicht verfügbar") },
            text = { Text("Auf diesem Gerät steht die Kamera nicht zur Verfügung. Importiere stattdessen eine Datei oder ein Foto.") },
            confirmButton = { TextButton(onClick = { cameraUnavailable = false }) { Text("OK") } },
        )
    }
}

/** Progress list for running uploads. */
@Composable
fun UploadStatusList(intake: DocumentIntake) {
    if (!intake.hasActivity) return
    PlainCard {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TBLabel("Dokumente", Modifier.weight(1f))
                if (!intake.isBusy) TextButton(onClick = { intake.clearFinished() }) { Text("Schliessen", style = TBType.title(14, FontWeight.SemiBold)) }
            }
            intake.items.forEach { UploadRow(it) }
        }
    }
}

@Composable
private fun UploadRow(item: DocumentIntake.Item) {
    val c = TB.colors
    Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            when (val s = item.state) {
                is DocumentIntake.State.Uploading -> Icon(Icons.Outlined.ArrowCircleUp, null, tint = c.accent, modifier = Modifier.size(20.dp))
                DocumentIntake.State.Analyzing -> CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                is DocumentIntake.State.Done -> {
                    val failed = s.status == AnalysisStatus.FAILED
                    Icon(if (failed) Icons.Outlined.WarningAmber else Icons.Outlined.CheckCircle, null,
                        tint = if (failed) c.negative else c.positive, modifier = Modifier.size(20.dp))
                }
                is DocumentIntake.State.Failed -> Icon(Icons.Outlined.HighlightOff, null, tint = c.negative, modifier = Modifier.size(20.dp))
            }
            Text(item.name, style = TBType.text(15, FontWeight.Medium), color = c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            when (val s = item.state) {
                is DocumentIntake.State.Uploading -> Text("${(s.progress * 100).toInt()} %", style = TBType.mono(13), color = c.mute)
                DocumentIntake.State.Analyzing -> Text("Auswertung …", style = TBType.text(13), color = c.mute)
                is DocumentIntake.State.Done -> Text(s.status.title, style = TBType.text(13), color = c.mute)
                is DocumentIntake.State.Failed -> {}
            }
        }
        (item.state as? DocumentIntake.State.Uploading)?.let {
            LinearProgressIndicator(progress = { it.progress }, modifier = Modifier.fillMaxWidth(), color = c.accent, trackColor = c.surface2)
        }
        (item.state as? DocumentIntake.State.Failed)?.let { Text(it.message, style = TBType.text(13), color = c.negative) }
    }
}
