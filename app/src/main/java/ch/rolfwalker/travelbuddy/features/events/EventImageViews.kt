package ch.rolfwalker.travelbuddy.features.events

import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import ch.rolfwalker.travelbuddy.api.isCancellation
import ch.rolfwalker.travelbuddy.api.writeMessage
import ch.rolfwalker.travelbuddy.core.TripEvent
import ch.rolfwalker.travelbuddy.data.TravelStore
import ch.rolfwalker.travelbuddy.ui.LocalStore
import ch.rolfwalker.travelbuddy.ui.components.ConfirmDialog
import ch.rolfwalker.travelbuddy.ui.components.ImageSource
import ch.rolfwalker.travelbuddy.ui.components.LocalSnackbar
import ch.rolfwalker.travelbuddy.ui.components.MediaImageStore
import ch.rolfwalker.travelbuddy.ui.components.RemoteImage
import ch.rolfwalker.travelbuddy.ui.theme.TB
import ch.rolfwalker.travelbuddy.ui.theme.TBType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// Event image: thumbnail, full screen viewer and (admins) image tools. Port of iOS `EventImageViews.swift`;
// the tools follow the web client (`ImageTools.tsx`, contract «Bilder: Titelbild und Ereignisbild»).

/** Small image preview of an event; tap opens the large view. */
@Composable
fun EventImageThumb(event: TripEvent, size: Dp = 52.dp) {
    val path = event.imageUrl ?: return
    val c = TB.colors
    var showFull by remember { mutableStateOf(false) }
    val px = with(LocalDensity.current) { (size * 2).roundToPx() }
    val shape = RoundedCornerShape(8.dp)
    RemoteImage(
        ImageSource.Media(path),
        Modifier.size(size).clip(shape).border(1.dp, c.line, shape).clickable { showFull = true }
            .semantics { contentDescription = "Bild vergrössern: ${event.title}" },
        maxPx = px,
    ) {
        Box(Modifier.fillMaxSize().background(c.surface2), contentAlignment = Alignment.Center) { Icon(Icons.Outlined.Image, null, tint = c.mute) }
    }
    if (showFull) EventImageViewer(path, event.title) { showFull = false }
}

/** Large view of the event image (full resolution, no cropping). Tap anywhere closes. */
@Composable
fun EventImageViewer(path: String, title: String, onDismiss: () -> Unit) {
    val store = LocalStore.current
    var image by remember(path) { mutableStateOf<ImageBitmap?>(null) }
    var failed by remember(path) { mutableStateOf(false) }
    LaunchedEffect(path) {
        try {
            val bmp = MediaImageStore.load("${store.api.baseURL}$path|2400", 2400) { store.api.mediaImage(path) }
            if (bmp != null) image = bmp.asImageBitmap() else failed = true
        } catch (e: Exception) {
            if (e.isCancellation) throw e
            failed = true
        }
    }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Box(Modifier.fillMaxSize().background(Color.Black).clickable(onClick = onDismiss)) {
            Box(Modifier.fillMaxSize().padding(12.dp), contentAlignment = Alignment.Center) {
                val img = image
                when {
                    img != null -> Image(img, title, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
                    failed -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Outlined.Image, null, tint = Color.White)
                        Text("Bild nicht verfügbar", color = Color.White, style = TBType.text(16))
                    }
                    else -> CircularProgressIndicator(color = Color.White)
                }
            }
            IconButton(
                onClick = onDismiss,
                modifier = Modifier.align(Alignment.TopEnd).systemBarsPadding().padding(16.dp).clip(RoundedCornerShape(50)).background(Color.Black.copy(alpha = 0.5f)),
            ) { Icon(Icons.Filled.Close, "Schliessen", tint = Color.White) }
        }
    }
}

/**
 * Image tools of an event (admins only): own image via photo picker, regenerate with AI (optional hints), remove.
 * Create with [rememberEventImageTools], put [Dialogs] into the composition and call the actions from a menu.
 */
class EventImageTools internal constructor(
    private val store: TravelStore, private val context: Context, private val scope: kotlinx.coroutines.CoroutineScope,
    private val showMessage: (String) -> Unit,
) {
    var event: TripEvent? by mutableStateOf(null)
    /** Running action: "upload", "generate" or "remove". */
    var busy: String? by mutableStateOf(null); private set
    var showRegenerate by mutableStateOf(false)
    var confirmRemove by mutableStateOf(false)
    internal var launchPicker: () -> Unit = {}

    val hasImage: Boolean get() = event?.imageUrl != null
    val busyText: String? get() = when (busy) { "generate" -> "Bild wird erzeugt …"; "upload" -> "Wird hochgeladen …"; "remove" -> "Wird entfernt …"; else -> null }

    fun upload() = launchPicker()

    internal fun uploadUri(uri: Uri) = run("upload", "Bild hochgeladen") { e ->
        val type = context.contentResolver.getType(uri) ?: "image/jpeg"
        val bytes = withContext(Dispatchers.IO) { context.contentResolver.openInputStream(uri)?.use { it.readBytes() } } ?: error("Das Bild konnte nicht gelesen werden.")
        store.api.uploadImage("event_image", e.id, bytes, type)
    }

    internal fun regenerate(extra: String, onDone: () -> Unit) = run("generate", "Neues Bild erzeugt", onDone) { e ->
        store.api.regenerateImage("event_image", e.id, extra.trim().take(1000).ifEmpty { null })
    }

    internal fun remove() = run("remove", "Bild entfernt") { e -> store.api.deleteImage("event_image", e.id) }

    private fun run(what: String, done: String, onDone: () -> Unit = {}, action: suspend (TripEvent) -> Unit) {
        val e = event ?: return
        busy = what
        scope.launch {
            try {
                action(e)
                e.imageUrl?.let { MediaImageStore.invalidate("${store.api.baseURL}$it") }
                store.refreshDetail(e.tripId)
                showMessage(done)
                onDone()
            } catch (ex: Exception) {
                if (ex.isCancellation) throw ex
                showMessage(ex.writeMessage)
            } finally {
                busy = null
            }
        }
    }

    @Composable
    fun Dialogs() {
        if (confirmRemove) {
            ConfirmDialog(
                title = "Bild entfernen?", message = "Das Bild wird gelöscht und nicht automatisch neu erzeugt. Neu erzeugen geht jederzeit von Hand.",
                confirmText = "Entfernen", onConfirm = { remove() }, onDismiss = { confirmRemove = false },
            )
        }
        if (showRegenerate) {
            var extra by remember { mutableStateOf("") }
            val generating = busy == "generate"
            AlertDialog(
                onDismissRequest = { if (!generating) showRegenerate = false },
                title = { Text("Bild mit KI neu erzeugen") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("Das aktuelle Bild wird ersetzt. Die Erzeugung dauert etwa eine halbe bis eine Minute.", style = TBType.text(14), color = TB.colors.mute)
                        OutlinedTextField(
                            value = extra, onValueChange = { extra = it.take(1000) }, modifier = Modifier.fillMaxWidth(), minLines = 4, maxLines = 6,
                            label = { Text("Zusätzliche Hinweise (optional)") },
                            placeholder = { Text("z. B. bei Sonnenuntergang, mit Logo der Fluggesellschaft, Blick auf das Meer") },
                            supportingText = { Text("Die Hinweise gelten für diese eine Erzeugung und werden nicht gespeichert.") },
                            enabled = !generating,
                        )
                        if (generating) LinearProgressIndicator(Modifier.fillMaxWidth())
                    }
                },
                confirmButton = {
                    TextButton(enabled = !generating, onClick = { regenerate(extra) { showRegenerate = false } }) { Text("Bild erzeugen") }
                },
                dismissButton = { TextButton(enabled = !generating, onClick = { showRegenerate = false }) { Text("Abbrechen") } },
            )
        }
    }
}

@Composable
fun rememberEventImageTools(event: TripEvent?): EventImageTools {
    val store = LocalStore.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = LocalSnackbar.current
    val tools = remember(store) { EventImageTools(store, context, scope) { msg -> scope.launch { snackbar.showSnackbar(msg) } } }
    SideEffect { tools.event = event }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri -> if (uri != null) tools.uploadUri(uri) }
    SideEffect { tools.launchPicker = { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) } }
    return tools
}
