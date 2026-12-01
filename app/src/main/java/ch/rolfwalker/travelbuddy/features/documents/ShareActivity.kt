package ch.rolfwalker.travelbuddy.features.documents

import android.app.Application
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color as AColor
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.outlined.Block
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.InsertDriveFile
import androidx.compose.material.icons.outlined.Luggage
import androidx.compose.material.icons.outlined.NoAccounts
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import ch.rolfwalker.travelbuddy.MainActivity
import ch.rolfwalker.travelbuddy.api.isCancellation
import ch.rolfwalker.travelbuddy.api.writeMessage
import ch.rolfwalker.travelbuddy.core.AppDestination
import ch.rolfwalker.travelbuddy.core.TBDate
import ch.rolfwalker.travelbuddy.core.TripPhase
import ch.rolfwalker.travelbuddy.core.TripSummary
import ch.rolfwalker.travelbuddy.data.AppModel
import ch.rolfwalker.travelbuddy.ui.components.TBLabel
import ch.rolfwalker.travelbuddy.ui.components.TypeBadge
import ch.rolfwalker.travelbuddy.ui.theme.TB
import ch.rolfwalker.travelbuddy.ui.theme.TBType
import ch.rolfwalker.travelbuddy.ui.theme.TravelBuddyTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import java.util.UUID

// Share target «In TravelBuddy ablegen» (port of the iOS share extension TravelBuddyShare): accepts PDF, images,
// calendar files and Wallet passes (up to 10) and files them with TravelBuddy, for a chosen trip or for automatic
// assignment by the server (`POST /v1/documents`).

/** File type from the file header (not the extension); limits and types per contract «Dokumente». Port of `ShareFileKind`. */
enum class ShareFileKind(val mimeType: String, val label: String) {
    PDF("application/pdf", "PDF"),
    JPEG("image/jpeg", "JPG"),
    PNG("image/png", "PNG"),
    HEIC("image/heic", "HEIC"),
    PKPASS("application/vnd.apple.pkpass", "WALLET"),
    ICS("text/calendar", "KALENDER");

    val isImage: Boolean get() = this == JPEG || this == PNG || this == HEIC

    companion object {
        const val MAX_BYTES: Long = 25L * 1024 * 1024

        fun detect(file: File, name: String): ShareFileKind? {
            val head = runCatching { file.inputStream().use { s -> ByteArray(64).let { b -> val n = s.read(b); if (n <= 0) ByteArray(0) else b.copyOf(n) } } }
                .getOrNull() ?: return null
            if (head.size < 4) return null
            val ext = name.substringAfterLast('.', "").lowercase()
            fun starts(vararg bytes: Int) = head.size >= bytes.size && bytes.indices.all { head[it] == bytes[it].toByte() }
            if (String(head, 0, minOf(5, head.size), Charsets.ISO_8859_1) == "%PDF-") return PDF
            if (starts(0xFF, 0xD8, 0xFF)) return JPEG
            if (starts(0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)) return PNG
            if (head.size >= 12 && String(head, 4, 4, Charsets.ISO_8859_1) == "ftyp") {
                val brand = String(head, 8, 4, Charsets.ISO_8859_1)
                if (brand in setOf("heic", "heix", "hevc", "hevx", "heim", "heis", "mif1", "msf1")) return HEIC
            }
            if (starts(0x50, 0x4B, 0x03, 0x04) && ext == "pkpass") return PKPASS
            var text = head
            if (starts(0xEF, 0xBB, 0xBF)) text = head.copyOfRange(3, head.size)
            if (String(text, Charsets.UTF_8).uppercase(Locale.ROOT).startsWith("BEGIN:VCALENDAR")) return ICS
            return null
        }
    }
}

/** State of the share sheet: files, trip choice, upload, result. Port of iOS `ShareModel`. */
class ShareModel(application: Application) : AndroidViewModel(application) {
    enum class Phase { LOADING, NO_SESSION, READY, UPLOADING, FINISHED }

    sealed interface ItemState {
        data object Pending : ItemState
        data class Uploading(val progress: Float) : ItemState
        /** Title of the document, when delivered. */
        data class Done(val title: String?) : ItemState
        data class Failed(val reason: String) : ItemState
    }

    data class Item(
        val id: String, val file: File?, val name: String, val size: Long, val kind: ShareFileKind?, val problem: String?,
        val thumbnail: Bitmap? = null, val state: ItemState = ItemState.Pending,
    ) {
        val isValid: Boolean get() = problem == null && kind != null
    }

    var phase by mutableStateOf(Phase.LOADING); private set
    val items = mutableStateListOf<Item>()
    var trips by mutableStateOf<List<TripSummary>>(emptyList()); private set
    var tripsLoading by mutableStateOf(false); private set
    /** null = «Automatisch zuordnen». */
    var selectedTripID by mutableStateOf<Int?>(null)
    var notice by mutableStateOf<String?>(null); private set

    private var started = false
    private var workDirectory: File? = null
    private val main = Handler(Looper.getMainLooper())

    companion object { const val MAX_FILES = 10 }

    fun start(uris: List<Uri>) {
        if (started) return
        started = true
        val app = getApplication<Application>()
        viewModelScope.launch {
            AppModel.init(app)
            if (AppModel.phase == AppModel.Phase.LAUNCHING) AppModel.restore()
            val store = AppModel.store
            if (AppModel.phase != AppModel.Phase.SIGNED_IN || store == null) { phase = Phase.NO_SESSION; return@launch }
            launch { loadTrips() }
            loadFiles(app, uris)
            if (phase == Phase.LOADING) phase = Phase.READY
        }
    }

    private suspend fun loadTrips() {
        val store = AppModel.store ?: return
        fun rank(t: TripSummary) = when (store.phase(t)) { TripPhase.ACTIVE -> 0; TripPhase.UPCOMING -> 1; else -> 2 }
        fun sorted(list: List<TripSummary>) = list.sortedWith(compareBy<TripSummary> { rank(it) }.thenByDescending { it.startDate ?: "" })
        trips = sorted(store.trips)
        tripsLoading = true
        try {
            store.refreshTrips()
            if (AppModel.store == null) { phase = Phase.NO_SESSION; return }
            // The trip list is optional: «Automatisch zuordnen» works without it.
            trips = sorted(store.trips)
        } finally { tripsLoading = false }
    }

    // MARK: Files

    private suspend fun loadFiles(context: Context, uris: List<Uri>) {
        if (uris.size > MAX_FILES) notice = "Es werden nur die ersten $MAX_FILES Dateien übernommen."
        val root = File(context.cacheDir, "ShareUploads").apply { mkdirs() }
        cleanupOld(root)
        val dir = File(root, UUID.randomUUID().toString()).apply { mkdirs() }
        workDirectory = dir
        for (uri in uris.take(MAX_FILES)) items.add(withContext(Dispatchers.IO) { load(context, uri, dir) })
        if (items.isEmpty()) notice = "Es wurden keine Dateien erkannt, die sich ablegen lassen."
    }

    private fun load(context: Context, uri: Uri, dir: File): Item {
        val (display, _) = DocumentIntake.describe(context, uri)
        var name = display ?: uri.lastPathSegment?.substringAfterLast('/') ?: "Datei"
        val ext = DocumentIntake.extension(context, uri, display)
        if (ext.isNotEmpty() && !name.lowercase().endsWith(".$ext")) name += ".$ext"
        if (name.isBlank()) name = "Datei"
        val target = File(File(dir, UUID.randomUUID().toString()).apply { mkdirs() }, name.replace("/", "-"))
        val ok = runCatching {
            context.contentResolver.openInputStream(uri)!!.use { input -> target.outputStream().use { input.copyTo(it) } }
        }.isSuccess
        if (!ok) return Item(UUID.randomUUID().toString(), null, name, 0, null, "Die Datei konnte nicht gelesen werden.")
        val size = target.length()
        val kind = ShareFileKind.detect(target, name)
        val problem = when {
            size == 0L -> "Die Datei ist leer."
            size > ShareFileKind.MAX_BYTES -> "Zu gross (höchstens 25 MB)."
            kind == null -> "Dateityp wird nicht unterstützt (PDF, JPG, PNG, HEIC)."
            else -> null
        }
        return Item(UUID.randomUUID().toString(), target, name, size, kind, problem, thumbnail(target, kind))
    }

    private fun thumbnail(file: File, kind: ShareFileKind?): Bitmap? = runCatching {
        when {
            kind == ShareFileKind.PDF -> PdfRenderer(ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)).use { r ->
                if (r.pageCount == 0) return@use null
                r.openPage(0).use { page ->
                    val w = 140
                    val h = (w * page.height.toFloat() / page.width.coerceAtLeast(1)).toInt().coerceIn(1, 400)
                    Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also {
                        it.eraseColor(AColor.WHITE)
                        page.render(it, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    }
                }
            }
            // Read scaled down so that big photos stay small in memory.
            kind?.isImage == true -> DocumentFiles.decodeImage(file, 220)
            else -> null
        }
    }.getOrNull()

    private fun cleanupOld(root: File) {
        val limit = System.currentTimeMillis() - 86_400_000L
        root.listFiles()?.forEach { if (it.lastModified() < limit) it.deleteRecursively() }
    }

    // MARK: Upload

    val validItems: List<Item> get() = items.filter { it.isValid }

    val progress: Float
        get() {
            val list = validItems
            if (list.isEmpty()) return 0f
            return list.sumOf { i ->
                when (val s = i.state) { ItemState.Pending -> 0.0; is ItemState.Uploading -> s.progress.toDouble(); else -> 1.0 }
            }.toFloat() / list.size
        }

    val doneCount: Int get() = items.count { it.state is ItemState.Done }
    val failedItems: List<Item> get() = items.filter { it.state is ItemState.Failed }

    fun startUpload() {
        val store = AppModel.store ?: return
        if (phase != Phase.READY || validItems.isEmpty()) return
        phase = Phase.UPLOADING
        val tripID = selectedTripID
        val targets = validItems
        // Runs in the session scope: the transfer continues when the sheet is closed.
        store.scope.launch {
            for (item in targets) {
                val file = item.file ?: continue
                val kind = item.kind ?: continue
                setState(item.id, ItemState.Uploading(0f))
                try {
                    val doc = store.api.uploadDocument(tripID, null, { file.inputStream() }, file.length(), item.name, kind.mimeType,
                        progress = { p -> main.post { setState(item.id, ItemState.Uploading(p)) } })
                    main.post { setState(item.id, ItemState.Done(doc.title.takeIf { it.isNotEmpty() })) }
                } catch (e: Exception) {
                    if (e.isCancellation) throw e
                    main.post { setState(item.id, ItemState.Failed(e.writeMessage)) }
                }
            }
            main.post {
                phase = Phase.FINISHED
                workDirectory?.let { d -> Thread { d.deleteRecursively() }.start() }
            }
            store.refreshInbox()
            if (tripID != null) store.refreshDetail(tripID)
        }
    }

    private fun setState(id: String, state: ItemState) {
        val i = items.indexOfFirst { it.id == id }
        if (i < 0) return
        // Late progress callbacks must not overwrite the result.
        if (state is ItemState.Uploading && (items[i].state is ItemState.Done || items[i].state is ItemState.Failed)) return
        items[i] = items[i].copy(state = state)
    }

    val headline: String
        get() = when (phase) {
            Phase.FINISHED -> when {
                failedItems.isEmpty() -> "Abgelegt, wird ausgewertet"
                doneCount == 0 -> "Nicht abgelegt"
                else -> "$doneCount von ${validItems.size} abgelegt"
            }
            else -> "In TravelBuddy ablegen"
        }
}

/** Share sheet activity (translucent), started by ACTION_SEND / ACTION_SEND_MULTIPLE. */
class ShareActivity : ComponentActivity() {
    private val model: ShareModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        model.start(sharedUris(intent))
        setContent {
            TravelBuddyTheme {
                ShareSheet(model, onClose = { finish() }, onOpenApp = {
                    startActivity(Intent(this, MainActivity::class.java).setData(Uri.parse(AppDestination.url(AppDestination.Inbox)))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP))
                    finish()
                })
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun sharedUris(intent: Intent?): List<Uri> {
        intent ?: return emptyList()
        val out = mutableListOf<Uri>()
        when (intent.action) {
            Intent.ACTION_SEND -> {
                val u = if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java) else intent.getParcelableExtra(Intent.EXTRA_STREAM)
                u?.let(out::add)
            }
            Intent.ACTION_SEND_MULTIPLE -> {
                val list = if (Build.VERSION.SDK_INT >= 33) intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java)
                else intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM)
                list?.let(out::addAll)
            }
        }
        if (out.isEmpty()) intent.clipData?.let { clip -> for (i in 0 until clip.itemCount) clip.getItemAt(i).uri?.let(out::add) }
        return out.distinct()
    }
}

// MARK: - UI (style B: paper, ticket cards, mono codes, vermilion as action)

@Composable
private fun ShareSheet(model: ShareModel, onClose: () -> Unit, onOpenApp: () -> Unit) {
    val c = TB.colors
    BackHandler { onClose() }
    Box(
        Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.4f))
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { if (model.phase != ShareModel.Phase.UPLOADING) onClose() },
        contentAlignment = Alignment.BottomCenter,
    ) {
        Column(
            Modifier.widthIn(max = 640.dp).fillMaxWidth().fillMaxHeight(0.92f)
                .clip(RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp)).background(c.bg)
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {},
        ) {
            Header(model, onClose)
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                when (model.phase) {
                    ShareModel.Phase.LOADING -> LoadingCard()
                    ShareModel.Phase.NO_SESSION -> NoSessionCard()
                    ShareModel.Phase.READY -> { FilesCard(model); TripCard(model) }
                    ShareModel.Phase.UPLOADING -> { FilesCard(model); ProgressCard(model) }
                    ShareModel.Phase.FINISHED -> { ResultCard(model); FilesCard(model) }
                }
            }
            Footer(model, onClose, onOpenApp)
        }
    }
}

@Composable
private fun TicketBox(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val c = TB.colors
    val shape = RoundedCornerShape(TB.cardRadius)
    Column(modifier.fillMaxWidth().clip(shape).background(c.surface).border(1.dp, c.line, shape), content = content)
}

@Composable
private fun Header(model: ShareModel, onClose: () -> Unit) {
    val c = TB.colors
    Column(Modifier.background(c.surface)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            TypeBadge("doc", "air", 30.dp)
            Column(Modifier.weight(1f)) {
                TBLabel("TravelBuddy", size = 10)
                Text("In TravelBuddy ablegen", style = TBType.title(19, FontWeight.Bold), color = c.ink)
            }
            if (model.phase != ShareModel.Phase.FINISHED) TextButton(onClick = onClose) { Text("Abbrechen", style = TBType.text(15, FontWeight.Medium), color = c.mute) }
        }
        HorizontalDivider(color = c.line)
    }
}

@Composable
private fun Footer(model: ShareModel, onClose: () -> Unit, onOpenApp: () -> Unit) {
    val c = TB.colors
    val content: (@Composable ColumnScope.() -> Unit)? = when (model.phase) {
        ShareModel.Phase.READY -> ({
            val n = model.validItems.size
            ActionButton(if (n == 1) "Ablegen" else "$n Dateien ablegen", filled = true, enabled = n > 0) { model.startUpload() }
        })
        ShareModel.Phase.FINISHED -> ({
            if (model.doneCount > 0) ActionButton("In TravelBuddy öffnen", filled = true, enabled = true, action = onOpenApp)
            ActionButton("Fertig", filled = model.doneCount == 0, enabled = true, action = onClose)
        })
        ShareModel.Phase.NO_SESSION -> ({ ActionButton("Schliessen", filled = false, enabled = true, action = onClose) })
        else -> null
    }
    if (content != null) {
        Column(Modifier.background(c.surface)) {
            HorizontalDivider(color = c.line)
            Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp), content = content)
        }
    } else Spacer(Modifier.navigationBarsPadding())
}

@Composable
private fun ActionButton(title: String, filled: Boolean, enabled: Boolean, action: () -> Unit) {
    val c = TB.colors
    val shape = RoundedCornerShape(TB.fieldRadius)
    val style = TBType.title(17, FontWeight.Bold)
    if (filled) Button(onClick = action, enabled = enabled, shape = shape, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
        colors = ButtonDefaults.buttonColors(containerColor = c.accent, contentColor = c.onAccent)) { Text(title, style = style) }
    else OutlinedButton(onClick = action, enabled = enabled, shape = shape, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
        border = BorderStroke(1.dp, c.line), colors = ButtonDefaults.outlinedButtonColors(contentColor = c.ink)) { Text(title, style = style) }
}

@Composable
private fun LoadingCard() {
    TicketBox {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            Text("Dateien werden gelesen …", style = TBType.text(15), color = TB.colors.mute)
        }
    }
}

@Composable
private fun NoSessionCard() {
    val c = TB.colors
    TicketBox {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Outlined.NoAccounts, null, tint = c.accent, modifier = Modifier.size(20.dp))
                TBLabel("Nicht angemeldet", size = 11)
            }
            Text("Bitte zuerst in TravelBuddy anmelden", style = TBType.title(20, FontWeight.Bold), color = c.ink)
            Text("Öffne die App TravelBuddy, melde dich an und teile die Datei danach erneut.", style = TBType.text(15), color = c.mute)
        }
    }
}

@Composable
private fun FilesCard(model: ShareModel) {
    val c = TB.colors
    TicketBox {
        TBLabel(if (model.items.size == 1) "Datei" else "${model.items.size} Dateien", Modifier.padding(horizontal = 14.dp, vertical = 10.dp), size = 11)
        model.items.forEachIndexed { index, item ->
            HorizontalDivider(Modifier.padding(start = if (index == 0) 0.dp else 14.dp), color = c.line)
            FileRow(item)
        }
        model.notice?.let {
            HorizontalDivider(color = c.line)
            Text(it, style = TBType.text(13), color = c.mute, modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp))
        }
    }
}

@Composable
private fun FileRow(item: ShareModel.Item) {
    val c = TB.colors
    Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        val shape = RoundedCornerShape(4.dp)
        Box(Modifier.size(46.dp, 58.dp).clip(shape).background(c.surface2).border(1.dp, c.line, shape), contentAlignment = Alignment.Center) {
            val t = item.thumbnail
            if (t != null) Image(t.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            else Icon(if (item.kind == ShareFileKind.PDF) Icons.Outlined.Description else Icons.Outlined.InsertDriveFile, null, tint = c.mute)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(item.name, style = TBType.text(15, FontWeight.SemiBold), color = c.ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                item.kind?.let { Text(it.label, style = TBType.mono(11, FontWeight.SemiBold), color = c.mute) }
                Text(sizeText(item.size), style = TBType.mono(11), color = c.mute)
            }
            if (item.problem != null) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Icon(Icons.Filled.Warning, null, tint = c.negative, modifier = Modifier.size(14.dp))
                    Text(item.problem, style = TBType.text(13), color = c.negative)
                }
            } else when (val s = item.state) {
                ShareModel.ItemState.Pending -> {}
                is ShareModel.ItemState.Uploading -> Text("Wird hochgeladen · ${Math.round(s.progress * 100)} %", style = TBType.mono(12), color = c.accent)
                is ShareModel.ItemState.Done -> Text("Abgelegt, wird ausgewertet", style = TBType.text(13, FontWeight.Medium), color = c.positive)
                is ShareModel.ItemState.Failed -> Text(s.reason, style = TBType.text(13), color = c.negative)
            }
        }
        when (item.state) {
            is ShareModel.ItemState.Done -> Icon(Icons.Filled.CheckCircle, "Abgelegt", tint = c.positive)
            is ShareModel.ItemState.Failed -> Icon(Icons.Filled.Cancel, "Fehlgeschlagen", tint = c.negative)
            is ShareModel.ItemState.Uploading -> CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            ShareModel.ItemState.Pending -> if (!item.isValid) Icon(Icons.Outlined.Block, null, tint = c.mute)
        }
    }
}

@Composable
private fun TripCard(model: ShareModel) {
    val c = TB.colors
    TicketBox {
        Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            TBLabel("Reise wählen", Modifier.weight(1f), size = 11)
            if (model.tripsLoading) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
        }
        TripRow("Automatisch zuordnen", "TravelBuddy erkennt die passende Reise aus dem Dokument.", true, model.selectedTripID == null) { model.selectedTripID = null }
        model.trips.forEach { trip ->
            HorizontalDivider(Modifier.padding(start = 14.dp), color = c.line)
            val subtitle = listOfNotNull(TBDate.range(trip.startDate, trip.endDate), trip.destination).filter { it.isNotEmpty() }.joinToString(" · ")
            TripRow(trip.title, subtitle, false, model.selectedTripID == trip.id) { model.selectedTripID = trip.id }
        }
    }
}

@Composable
private fun TripRow(title: String, subtitle: String, auto: Boolean, selected: Boolean, onSelect: () -> Unit) {
    val c = TB.colors
    Row(
        Modifier.fillMaxWidth().selectable(selected, role = Role.RadioButton, onClick = onSelect).padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(if (auto) Icons.Filled.AutoAwesome else Icons.Outlined.Luggage, null, tint = if (selected) c.accent else c.mute, modifier = Modifier.size(20.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = TBType.text(16, FontWeight.SemiBold), color = c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (subtitle.isNotEmpty()) Text(subtitle, style = TBType.text(13), color = c.mute, maxLines = 2)
        }
        RadioButton(selected, onClick = null, colors = RadioButtonDefaults.colors(selectedColor = c.accent, unselectedColor = c.line))
    }
}

@Composable
private fun ProgressCard(model: ShareModel) {
    val c = TB.colors
    TicketBox {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TBLabel("Upload", Modifier.weight(1f), size = 11)
                Text("${Math.round(model.progress * 100)} %", style = TBType.mono(14, FontWeight.SemiBold), color = c.ink)
            }
            LinearProgressIndicator(progress = { model.progress }, Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)),
                color = c.accent, trackColor = c.surface2)
            Text("Du kannst das Blatt schliessen, die Übertragung läuft im Hintergrund weiter.", style = TBType.text(13), color = c.mute)
        }
    }
}

@Composable
private fun ResultCard(model: ShareModel) {
    val c = TB.colors
    val ok = model.failedItems.isEmpty()
    val partial = !ok && model.doneCount > 0
    TicketBox {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Icon(if (ok) Icons.Filled.CheckCircle else if (partial) Icons.Filled.Error else Icons.Filled.Cancel, null,
                    tint = if (ok) c.positive else c.negative, modifier = Modifier.size(26.dp))
                Text(model.headline, style = TBType.title(21, FontWeight.Bold), color = c.ink)
            }
            if (ok) {
                Text(if (model.selectedTripID == null) "TravelBuddy ordnet die Unterlagen einer Reise zu und schlägt Ereignisse vor. Du findest sie im Eingang."
                else "Die Unterlagen hängen an der gewählten Reise. Erkannte Ereignisse erscheinen als Vorschlag.", style = TBType.text(14), color = c.mute)
            } else {
                model.failedItems.forEach { item ->
                    (item.state as? ShareModel.ItemState.Failed)?.let { Text("${item.name}: ${it.reason}", style = TBType.text(14), color = c.mute) }
                }
            }
        }
    }
}

private fun sizeText(bytes: Long): String =
    if (bytes >= 1_000_000) String.format(Locale.forLanguageTag("de-CH"), "%.1f MB", bytes / 1_000_000.0)
    else "${maxOf(1, Math.round(bytes / 1000.0))} kB"
