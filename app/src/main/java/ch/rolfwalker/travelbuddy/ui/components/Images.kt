package ch.rolfwalker.travelbuddy.ui.components

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import ch.rolfwalker.travelbuddy.api.ApiClient
import ch.rolfwalker.travelbuddy.api.ApiError
import ch.rolfwalker.travelbuddy.core.*
import ch.rolfwalker.travelbuddy.data.AppModel
import ch.rolfwalker.travelbuddy.ui.theme.TB
import ch.rolfwalker.travelbuddy.ui.theme.TBType
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.svg.SvgDecoder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

/** Memory cache for images loaded with bearer token (covers, thumbnails). Missing images (404/403) are remembered. */
object MediaImageStore {
    private val cache = object : LruCache<String, Bitmap>(48 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }
    private val absent = mutableSetOf<String>()
    private val locks = mutableMapOf<String, Mutex>()

    fun cached(key: String): Bitmap? = cache.get(key)

    suspend fun load(key: String, maxPx: Int, fetch: suspend () -> ByteArray): Bitmap? {
        cache.get(key)?.let { return it }
        if (key in absent) return null
        val lock = synchronized(locks) { locks.getOrPut(key) { Mutex() } }
        return lock.withLock {
            cache.get(key)?.let { return@withLock it }
            val bytes = try { fetch() } catch (e: ApiError.Server) {
                if (e.status == 404 || e.status == 403) { absent.add(key); return@withLock null } else throw e
            }
            val bmp = withContext(Dispatchers.Default) { decode(bytes, maxPx) }
            if (bmp != null) cache.put(key, bmp) else absent.add(key)
            bmp
        }
    }

    fun invalidate(prefix: String) {
        cache.snapshot().keys.filter { it.startsWith(prefix) }.forEach { cache.remove(it) }
        absent.removeAll { it.startsWith(prefix) }
    }

    fun clear() { cache.evictAll(); absent.clear() }

    fun decode(bytes: ByteArray, maxPx: Int): Bitmap? {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
        var sample = 1
        while (o.outWidth / (sample * 2) >= maxPx && o.outHeight / (sample * 2) >= maxPx) sample *= 2
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
    }
}

sealed interface ImageSource {
    /** `/v1/media/...` */
    data class Media(val path: String) : ImageSource
    /** Document preview. */
    data class Thumbnail(val documentId: Int) : ImageSource
}

/** Loads an image with bearer token through the API, keeps it in memory and shows a placeholder until then. */
@Composable
fun RemoteImage(source: ImageSource?, modifier: Modifier = Modifier, maxPx: Int = 600, contentScale: ContentScale = ContentScale.Crop,
                placeholder: @Composable () -> Unit = {}) {
    val api: ApiClient? = AppModel.store?.api
    val key = when (source) { is ImageSource.Media -> source.path; is ImageSource.Thumbnail -> "thumb:${source.documentId}"; null -> null }
    val fullKey = key?.let { "${api?.baseURL}$it|$maxPx" }
    var image by remember(fullKey) { mutableStateOf<ImageBitmap?>(fullKey?.let { MediaImageStore.cached(it) }?.asImageBitmap()) }
    LaunchedEffect(fullKey) {
        if (fullKey == null || api == null || image != null) return@LaunchedEffect
        image = runCatching {
            MediaImageStore.load(fullKey, maxPx) {
                when (source) {
                    is ImageSource.Media -> api.mediaImage(source.path)
                    is ImageSource.Thumbnail -> api.documentThumbnail(source.documentId)
                    null -> ByteArray(0)
                }
            }
        }.getOrNull()?.asImageBitmap()
    }
    Box(modifier, contentAlignment = Alignment.Center) {
        val img = image
        if (img != null) Image(img, null, Modifier.matchParentSize(), contentScale = contentScale) else placeholder()
    }
}

/** Cover image of a trip; without image a hatched area in vermilion (as in the design). */
@Composable
fun TripCover(path: String?, modifier: Modifier = Modifier, height: Dp = 140.dp, cornerRadius: Dp = TB.cardRadius) {
    val accent = TB.colors.accent
    RemoteImage(path?.let { ImageSource.Media(it) }, modifier.fillMaxWidth().height(height).clip(RoundedCornerShape(cornerRadius)), maxPx = 1200) {
        Canvas(Modifier.fillMaxSize()) {
            drawRect(accent)
            var x = -size.height
            while (x < size.width) {
                drawLine(Color.Black.copy(alpha = 0.10f), Offset(x, size.height), Offset(x + size.height, 0f), strokeWidth = 14.dp.toPx())
                x += 28.dp.toPx()
            }
        }
    }
}

// MARK: - Illustrations

object Illustrations {
    private var keys: Set<String>? = null

    fun available(context: Context): Set<String> =
        keys ?: (context.assets.list("illustrations/light")?.map { it.removeSuffix(".svg") }?.toSet() ?: emptySet()).also { keys = it }

    /** Asset key for a request: direct name, type card `type-<Typ>` or a semantic alias. */
    fun resolve(context: Context, key: String): String? {
        val all = available(context)
        if (key in all) return key
        if ("type-$key" in all) return "type-$key"
        val k = key.lowercase()
        val alias = mapOf(
            "reise" to "empty-trips", "trips" to "empty-trips", "karte" to "cover-city", "kasse" to "empty-ledger", "ledger" to "empty-ledger",
            "dokument" to "empty-documents", "documents" to "empty-documents", "heute" to "help-today", "today" to "empty-day", "tag" to "empty-day",
            "offline" to "offline", "fehler" to "error",
        )
        return alias.entries.firstOrNull { k.contains(it.key) }?.value?.takeIf { it in all }
    }

    fun uri(key: String, dark: Boolean) = "file:///android_asset/illustrations/${if (dark) "dark" else "light"}/$key.svg"
}

/** Illustration in a card: SVG from the shared catalog (light/dark). */
@Composable
fun IllustrationCard(key: String, modifier: Modifier = Modifier, height: Dp = 150.dp, caption: String? = null) {
    val c = TB.colors
    val ctx = LocalContext.current
    val resolved = remember(key) { Illustrations.resolve(ctx, key) }
    Box(modifier.fillMaxWidth().height(height).clip(RoundedCornerShape(TB.cardRadius)).background(c.surface2).border(1.dp, c.line, RoundedCornerShape(TB.cardRadius))) {
        if (resolved != null) {
            AsyncImage(
                model = ImageRequest.Builder(ctx).data(Illustrations.uri(resolved, c.dark)).decoderFactory(SvgDecoder.Factory()).build(),
                contentDescription = caption, modifier = Modifier.fillMaxSize().padding(6.dp), contentScale = ContentScale.Fit,
            )
        }
        if (caption != null) Text(caption, style = TBType.text(12, FontWeight.Medium), color = c.ink,
            modifier = Modifier.align(Alignment.BottomStart).padding(8.dp).clip(RoundedCornerShape(4.dp)).background(c.surface.copy(alpha = 0.92f)).padding(horizontal = 8.dp, vertical = 4.dp))
    }
}

/** Small illustration without card (event type picture). */
@Composable
fun IllustrationImage(key: String, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val dark = TB.colors.dark
    val resolved = remember(key) { Illustrations.resolve(ctx, key) } ?: return
    AsyncImage(ImageRequest.Builder(ctx).data(Illustrations.uri(resolved, dark)).decoderFactory(SvgDecoder.Factory()).build(), null, modifier, contentScale = ContentScale.Fit)
}

// MARK: - Help cards

data class HelpCardEntry(val id: String, val title: String, val text: String, val steps: List<Pair<String, String>>, val illustrationKey: String?)

object HelpCards {
    private var cached: List<HelpCardEntry>? = null

    fun all(context: Context): List<HelpCardEntry> = cached ?: runCatching {
        val root = TBJson.parseToJsonElement(context.assets.open("help-cards.json").bufferedReader().readText()) as JsonObject
        (root["cards"] as JsonArray).mapNotNull { e ->
            val o = e as? JsonObject ?: return@mapNotNull null
            HelpCardEntry(
                id = o["id"].str ?: return@mapNotNull null, title = o["title"].str ?: "",
                text = o["summary"].str ?: o["text"].str ?: "",
                steps = (o["steps"] as? JsonArray)?.mapNotNull { s -> (s as? JsonObject)?.let { (it["title"].str ?: "") to (it["text"].str ?: "") } } ?: emptyList(),
                illustrationKey = o["illustration"].str,
            )
        }
    }.getOrDefault(emptyList()).also { cached = it }

    fun card(context: Context, id: String) = all(context).firstOrNull { it.id == id }
}

/** Help card: illustration, title, text and steps (from `help-cards.json`). */
@Composable
fun HelpCard(card: HelpCardEntry, modifier: Modifier = Modifier) {
    val c = TB.colors
    PlainCard(modifier) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            card.illustrationKey?.let { IllustrationCard(it, height = 120.dp) }
            Text(card.title, style = TBType.title(20), color = c.ink)
            if (card.text.isNotEmpty()) Text(card.text, style = TBType.text(15), color = c.mute)
            card.steps.forEachIndexed { i, (title, text) ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("${i + 1}", style = TBType.mono(13, FontWeight.SemiBold), color = c.accent)
                    Column {
                        if (title.isNotEmpty()) Text(title, style = TBType.text(15, FontWeight.SemiBold), color = c.ink)
                        Text(text, style = TBType.text(15), color = c.ink)
                    }
                }
            }
        }
    }
}
