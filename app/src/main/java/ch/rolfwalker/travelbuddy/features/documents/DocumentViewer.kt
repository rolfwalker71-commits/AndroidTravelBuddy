package ch.rolfwalker.travelbuddy.features.documents

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color as AColor
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.FileProvider
import ch.rolfwalker.travelbuddy.api.isCancellation
import ch.rolfwalker.travelbuddy.api.isOffline
import ch.rolfwalker.travelbuddy.api.userMessage
import ch.rolfwalker.travelbuddy.core.TBDocument
import ch.rolfwalker.travelbuddy.data.TravelStore
import ch.rolfwalker.travelbuddy.ui.LocalStore
import ch.rolfwalker.travelbuddy.ui.components.StateMessage
import ch.rolfwalker.travelbuddy.ui.theme.TB
import ch.rolfwalker.travelbuddy.ui.theme.TBType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.abs

private sealed interface ViewerPhase {
    data object Loading : ViewerPhase
    data class Pdf(val file: File) : ViewerPhase
    data class Picture(val bitmap: Bitmap, val file: File) : ViewerPhase
    data class Other(val file: File) : ViewerPhase
    data class Failed(val message: String) : ViewerPhase
}

/** Copy of the document with its real file name in the cache, shared through the FileProvider. */
internal object DocumentFiles {
    fun shareCopy(context: Context, source: File, fileName: String): File {
        val dir = File(context.cacheDir, "share/${source.nameWithoutExtension}").apply { deleteRecursively(); mkdirs() }
        val safe = fileName.replace("/", "-").ifBlank { source.name }
        return File(dir, safe).also { source.copyTo(it, overwrite = true) }
    }

    fun uri(context: Context, file: File) = FileProvider.getUriForFile(context, context.packageName + ".files", file)

    fun share(context: Context, file: File, mime: String) {
        val send = Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, uri(context, file))
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        runCatching { context.startActivity(Intent.createChooser(send, "Teilen")) }
    }

    /** Opens the file in another app; false when no app can show it. */
    fun open(context: Context, file: File, mime: String): Boolean {
        val view = Intent(Intent.ACTION_VIEW).setDataAndType(uri(context, file), mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        return try { context.startActivity(view); true } catch (_: ActivityNotFoundException) { false }
    }

    fun isPdf(file: File): Boolean = runCatching {
        file.inputStream().use { s -> ByteArray(5).let { b -> s.read(b) == 5 && String(b) == "%PDF-" } }
    }.getOrDefault(false)

    fun decodeImage(file: File, maxPx: Int = 4096): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        if (bounds.outWidth <= 0) return null
        var sample = 1
        while (bounds.outWidth / sample > maxPx || bounds.outHeight / sample > maxPx) sample *= 2
        return BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })
    }
}

/** Shows a document (PDF pages with PdfRenderer, images directly). Uses the offline copy first. Port of iOS `DocumentViewer`. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DocumentViewerDialog(document: TBDocument, onDismiss: () -> Unit) {
    val store = LocalStore.current
    val context = LocalContext.current
    val c = TB.colors
    var phase by remember { mutableStateOf<ViewerPhase>(ViewerPhase.Loading) }
    var attempt by remember { mutableIntStateOf(0) }
    var notice by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(document.id, attempt) {
        phase = ViewerPhase.Loading
        phase = load(store, document)
    }
    val file = when (val p = phase) { is ViewerPhase.Pdf -> p.file; is ViewerPhase.Picture -> p.file; is ViewerPhase.Other -> p.file; else -> null }
    val mime = when (phase) {
        is ViewerPhase.Pdf -> "application/pdf"
        else -> document.contentType.ifBlank { "application/octet-stream" }
    }
    val fileName = document.fileName.ifBlank { "${document.id}" + if (phase is ViewerPhase.Pdf) ".pdf" else "" }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Scaffold(
            modifier = Modifier.fillMaxSize(),
            containerColor = c.bg,
            topBar = {
                TopAppBar(
                    title = { Text(document.displayTitle, style = TBType.title(20), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    navigationIcon = { IconButton(onClick = onDismiss) { Icon(Icons.Filled.Close, "Schliessen") } },
                    actions = {
                        if (file != null) {
                            IconButton(onClick = {
                                val copy = DocumentFiles.shareCopy(context, file, fileName)
                                if (!DocumentFiles.open(context, copy, mime)) notice = "Keine App zum Öffnen dieses Dateityps gefunden."
                            }) { Icon(Icons.AutoMirrored.Outlined.OpenInNew, "Öffnen in …") }
                            IconButton(onClick = { DocumentFiles.share(context, DocumentFiles.shareCopy(context, file, fileName), mime) }) {
                                Icon(Icons.Outlined.Share, "Teilen")
                            }
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = c.bg),
                )
            },
        ) { padding ->
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                when (val p = phase) {
                    ViewerPhase.Loading -> Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        CircularProgressIndicator()
                        Text("Dokument wird geladen …", style = TBType.text(15), color = c.mute)
                    }
                    is ViewerPhase.Pdf -> PdfPages(p.file)
                    is ViewerPhase.Picture -> ZoomableImage(p.bitmap)
                    is ViewerPhase.Other -> StateMessage("Vorschau nicht möglich", "Dieser Dateityp kann nur geteilt werden.", icon = Icons.Outlined.Description)
                    is ViewerPhase.Failed -> StateMessage("Dokument nicht verfügbar", p.message, actionTitle = "Wiederholen", action = { attempt++ })
                }
            }
        }
        notice?.let { m ->
            AlertDialog(onDismissRequest = { notice = null }, text = { Text(m) }, confirmButton = { TextButton(onClick = { notice = null }) { Text("OK") } })
        }
    }
}

private suspend fun load(store: TravelStore, document: TBDocument): ViewerPhase = try {
    val file = store.documentFile(document.id, document.fileName, document.contentType)
    withContext(Dispatchers.IO) {
        val type = document.contentType.lowercase()
        when {
            type.contains("pdf") || DocumentFiles.isPdf(file) -> ViewerPhase.Pdf(file)
            else -> DocumentFiles.decodeImage(file)?.let { ViewerPhase.Picture(it, file) } ?: ViewerPhase.Other(file)
        }
    }
} catch (e: Exception) {
    if (e.isCancellation) throw e
    ViewerPhase.Failed(if (e.isOffline) "Das Dokument ist noch nicht auf dem Gerät gespeichert. Öffne es einmal mit Verbindung." else e.userMessage)
}

/** Pinch to zoom (two fingers), pan sideways when zoomed, double tap resets. Single finger scrolling stays with the content. */
private fun Modifier.zoomable(current: () -> Pair<Float, Float>, onChange: (Float, Float) -> Unit): Modifier = this
    .clipToBounds()
    .pointerInput(Unit) { detectTapGestures(onDoubleTap = { onChange(1f, 0f) }) }
    .pointerInput(Unit) {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false)
            var (s, x) = current()
            do {
                val event = awaitPointerEvent()
                val pan = event.calculatePan()
                if (event.changes.size >= 2) {
                    s = (s * event.calculateZoom()).coerceIn(1f, 5f)
                    val max = size.width * (s - 1f) / 2f
                    x = (x + pan.x).coerceIn(-max, max)
                    onChange(s, x)
                    event.changes.forEach { it.consume() }
                } else if (s > 1f && abs(pan.x) > abs(pan.y)) {
                    val max = size.width * (s - 1f) / 2f
                    x = (x + pan.x).coerceIn(-max, max)
                    onChange(s, x)
                    event.changes.forEach { it.consume() }
                }
            } while (event.changes.any { it.pressed })
        }
    }

@Composable
private fun PdfPages(file: File) {
    val c = TB.colors
    val mutex = remember { Mutex() }
    val renderer = remember(file) {
        runCatching { PdfRenderer(ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)) }.getOrNull()
    }
    DisposableEffect(renderer) { onDispose { runCatching { renderer?.close() } } }
    if (renderer == null) {
        StateMessage("Vorschau nicht möglich", "Dieser Dateityp kann nur geteilt werden.", icon = Icons.Outlined.Description)
        return
    }
    val ratios = remember(renderer) {
        (0 until renderer.pageCount).map { i -> renderer.openPage(i).use { it.height.toFloat() / it.width.coerceAtLeast(1) } }
    }
    var scale by remember { mutableFloatStateOf(1f) }
    var offsetX by remember { mutableFloatStateOf(0f) }
    BoxWithConstraints(Modifier.fillMaxSize().zoomable({ scale to offsetX }) { s, x -> scale = s; offsetX = x }) {
        val widthPx = constraints.maxWidth.coerceIn(400, 1600)
        LazyColumn(
            Modifier.fillMaxSize().graphicsLayer { scaleX = scale; scaleY = scale; translationX = offsetX },
            contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(ratios.size) { index ->
                var bitmap by remember(index) { mutableStateOf<Bitmap?>(null) }
                LaunchedEffect(index, widthPx) {
                    bitmap = withContext(Dispatchers.IO) {
                        mutex.withLock {
                            runCatching {
                                renderer.openPage(index).use { page ->
                                    val w = (widthPx * 1.5f).toInt()
                                    val h = (w * ratios[index]).toInt().coerceAtLeast(1)
                                    Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also {
                                        it.eraseColor(AColor.WHITE)
                                        page.render(it, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                                    }
                                }
                            }.getOrNull()
                        }
                    }
                }
                Box(Modifier.fillMaxWidth().aspectRatio(1f / ratios[index].coerceAtLeast(0.1f)).background(androidx.compose.ui.graphics.Color.White),
                    contentAlignment = Alignment.Center) {
                    val b = bitmap
                    if (b != null) Image(b.asImageBitmap(), "Seite ${index + 1}", Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
                    else CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp, color = c.mute)
                }
            }
        }
    }
}

@Composable
private fun ZoomableImage(bitmap: Bitmap) {
    var scale by remember { mutableFloatStateOf(1f) }
    var offsetX by remember { mutableFloatStateOf(0f) }
    Box(Modifier.fillMaxSize().zoomable({ scale to offsetX }) { s, x -> scale = s; offsetX = x }, contentAlignment = Alignment.Center) {
        Image(bitmap.asImageBitmap(), null, Modifier.fillMaxSize().padding(8.dp).graphicsLayer { scaleX = scale; scaleY = scale; translationX = offsetX },
            contentScale = ContentScale.Fit)
    }
}
