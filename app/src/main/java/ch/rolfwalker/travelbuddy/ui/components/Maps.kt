package ch.rolfwalker.travelbuddy.ui.components

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas as ACanvas
import android.graphics.Paint
import android.graphics.drawable.BitmapDrawable
import android.location.Geocoder
import android.net.Uri
import android.os.Build
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.graphics.createBitmap
import ch.rolfwalker.travelbuddy.core.*
import ch.rolfwalker.travelbuddy.ui.theme.TB
import ch.rolfwalker.travelbuddy.ui.theme.typeColor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.BoundingBox
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.CustomZoomButtonsController
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polyline
import java.time.ZoneId
import kotlin.coroutines.resume

// Maps: OpenStreetMap (osmdroid, no key needed) instead of MapKit. Missing coordinates are resolved with the
// Android Geocoder and saved via PATCH (contract «Adressen aus Dokumenten → Karte im Ereignis-Detail»).

data class MapPoint(
    val id: String, val lat: Double, val lon: Double, val title: String, val subtitle: String?,
    val icon: String, val color: String, val eventID: Int?, val role: String?,
)

object MapPoints {
    /** Markers of an event: all places with coordinates (`places`), otherwise the main coordinate. */
    fun points(event: TripEvent, type: EventTypeDef, resolved: Map<String, Pair<Double, Double>> = emptyMap()): List<MapPoint> {
        val out = mutableListOf<MapPoint>()
        for (p in event.resolvedPlaces) {
            val coord = if (p.lat != null && p.lon != null) p.lat to p.lon else resolved[p.id] ?: continue
            out.add(MapPoint("${event.id}-${p.id}", coord.first, coord.second, p.title, if (p.role == "venue") event.title else p.roleTitle,
                type.icon, type.color, event.id, p.role))
        }
        if (out.isEmpty() && event.lat != null && event.lon != null) {
            out.add(MapPoint("${event.id}-main", event.lat, event.lon, event.location ?: event.title, event.title, type.icon, type.color, event.id, null))
        }
        return out
    }

    /** Trip map: markers of all events in order, optionally only one day. */
    fun tripPoints(events: List<TripEvent>, catalog: EventCatalog, day: String?, tripZone: ZoneId): List<MapPoint> =
        TripTimeline.sort(events, tripZone).filter { day == null || it.startDate == day || it.endDate == day }
            .flatMap { points(it, catalog.typeOrFallback(it.type)) }
}

object PlaceResolver {
    data class Hit(val name: String, val address: String, val lat: Double, val lon: Double)

    /** Address or place name → coordinate (Android Geocoder). null when nothing was found. */
    suspend fun resolve(context: Context, query: String): Pair<Double, Double>? = search(context, query, 1).firstOrNull()?.let { it.lat to it.lon }

    suspend fun search(context: Context, query: String, max: Int = 8): List<Hit> {
        val q = query.trim()
        if (q.length < 2 || !Geocoder.isPresent()) return emptyList()
        val geocoder = Geocoder(context, java.util.Locale("de", "CH"))
        val list: List<android.location.Address> = try {
            if (Build.VERSION.SDK_INT >= 33) suspendCancellableCoroutine { cont ->
                geocoder.getFromLocationName(q, max, object : Geocoder.GeocodeListener {
                    override fun onGeocode(addresses: MutableList<android.location.Address>) { if (cont.isActive) cont.resume(addresses) }
                    override fun onError(errorMessage: String?) { if (cont.isActive) cont.resume(emptyList()) }
                })
            } else withContext(Dispatchers.IO) {
                @Suppress("DEPRECATION") geocoder.getFromLocationName(q, max) ?: emptyList()
            }
        } catch (_: Exception) { emptyList() }
        return list.map { a ->
            val lines = (0..a.maxAddressLineIndex).mapNotNull { a.getAddressLine(it) }
            Hit(a.featureName ?: lines.firstOrNull() ?: q, lines.joinToString(", "), a.latitude, a.longitude)
        }
    }
}

object MapsLauncher {
    /** Opens the place in a map app. */
    fun open(context: Context, lat: Double, lon: Double, name: String) {
        val uri = Uri.parse("geo:$lat,$lon?q=$lat,$lon(${Uri.encode(name)})")
        start(context, Intent(Intent.ACTION_VIEW, uri))
    }

    fun openQuery(context: Context, query: String) = start(context, Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=${Uri.encode(query)}")))

    /** Directions from the current location (or with [from] from the first to the second place). */
    fun route(context: Context, lat: Double, lon: Double, from: Pair<Double, Double>? = null) {
        val url = buildString {
            append("https://www.google.com/maps/dir/?api=1&destination=$lat,$lon")
            if (from != null) append("&origin=${from.first},${from.second}")
        }
        start(context, Intent(Intent.ACTION_VIEW, Uri.parse(url)))
    }

    /** Route to the main place of an event; resolves the address when needed. */
    suspend fun route(context: Context, event: TripEvent): Boolean {
        val coords = mutableListOf<Pair<Double, Double>>()
        for (p in event.resolvedPlaces) {
            if (p.lat != null && p.lon != null) coords.add(p.lat to p.lon)
            else listOfNotNull(p.address, p.label).firstOrNull()?.let { q -> PlaceResolver.resolve(context, q)?.let { coords.add(it) } }
        }
        if (coords.isEmpty()) (event.address ?: event.location)?.let { q -> PlaceResolver.resolve(context, q)?.let { coords.add(it) } }
        val last = coords.lastOrNull() ?: return false
        route(context, last.first, last.second, if (coords.size >= 2) coords.first() else null)
        return true
    }

    private fun start(context: Context, intent: Intent) {
        runCatching { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }
}

/** Marker bitmap: circle in type color with white type icon. */
@Composable
private fun rememberMarkerIcons(points: List<MapPoint>, emphasizedID: String?): Map<String, BitmapDrawable> {
    val ctx = LocalContext.current
    val dark = TB.colors.dark
    val density = ctx.resources.displayMetrics.density
    val keys = points.map { Triple(it.icon, it.color, it.id == emphasizedID) }.distinct()
    return remember(keys, dark) {
        keys.associate { k ->
            val (icon, color, big) = k
            val sizePx = ((if (big) 34 else 28) * density).toInt()
            val bmp = createBitmap(sizePx, sizePx)
            val canvas = ACanvas(bmp)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG)
            paint.color = android.graphics.Color.WHITE
            canvas.drawCircle(sizePx / 2f, sizePx / 2f, sizePx / 2f, paint)
            paint.color = typeColor(color, dark).toArgb()
            canvas.drawCircle(sizePx / 2f, sizePx / 2f, sizePx / 2f - 2 * density, paint)
            drawVector(ctx, typeIcon(icon), canvas, sizePx, (sizePx * 0.55f).toInt())
            "$icon|$color|$big" to BitmapDrawable(ctx.resources, bmp)
        }
    }
}

/** Draws a Material icon (white) centered into the canvas using the framework vector rasterizer. */
private fun drawVector(context: Context, icon: ImageVector, canvas: ACanvas, sizePx: Int, iconPx: Int) {
    val bmp = VectorRaster.render(icon, iconPx, android.graphics.Color.WHITE, context)
    canvas.drawBitmap(bmp, (sizePx - iconPx) / 2f, (sizePx - iconPx) / 2f, null)
}

/**
 * OpenStreetMap view with type-colored markers and an optional route line in order.
 * [interactive] false for small previews (no gestures).
 */
@Composable
fun OsmMap(
    points: List<MapPoint>,
    modifier: Modifier = Modifier,
    route: Boolean = true,
    interactive: Boolean = true,
    emphasizedID: String? = null,
    onMarkerClick: ((MapPoint) -> Unit)? = null,
) {
    val icons = rememberMarkerIcons(points, emphasizedID)
    val lineColor = TB.colors.accent.toArgb()
    var fittedFor by remember { mutableStateOf<List<String>?>(null) }
    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            MapView(ctx).apply {
                setTileSource(TileSourceFactory.MAPNIK)
                setMultiTouchControls(interactive)
                zoomController.setVisibility(CustomZoomButtonsController.Visibility.NEVER)
                isTilesScaledToDpi = true
                if (!interactive) setOnTouchListener { _, _ -> true }
                controller.setZoom(3.0)
            }
        },
        update = { map ->
            map.overlays.clear()
            val geo = points.map { GeoPoint(it.lat, it.lon) }
            if (route && geo.size >= 2) {
                map.overlays.add(Polyline(map).apply {
                    setPoints(geo)
                    outlinePaint.color = lineColor
                    outlinePaint.strokeWidth = 6f
                    outlinePaint.alpha = 200
                })
            }
            points.forEach { p ->
                map.overlays.add(Marker(map).apply {
                    position = GeoPoint(p.lat, p.lon)
                    title = p.title
                    subDescription = p.subtitle
                    icon = icons["${p.icon}|${p.color}|${p.id == emphasizedID}"]
                    setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
                    setOnMarkerClickListener { _, _ -> onMarkerClick?.invoke(p); onMarkerClick == null }
                })
            }
            val ids = points.map { it.id }
            if (fittedFor != ids && geo.isNotEmpty()) {
                fittedFor = ids
                map.post {
                    if (geo.size == 1) { map.controller.setZoom(15.0); map.controller.setCenter(geo[0]) }
                    else {
                        val box = BoundingBox.fromGeoPointsSafe(geo)
                        val pad = (box.latitudeSpan.coerceAtLeast(0.01) * 0.25)
                        val padded = BoundingBox(box.latNorth + pad, box.lonEast + pad, box.latSouth - pad, box.lonWest - pad)
                        map.zoomToBoundingBox(padded, false, 48)
                    }
                }
            }
            map.invalidate()
        },
        onRelease = { it.onDetach() },
    )
}

/** Rasterizes a Compose [ImageVector] to an Android bitmap (for map markers and notifications). */
object VectorRaster {
    fun render(icon: ImageVector, sizePx: Int, color: Int, context: Context): Bitmap {
        val bmp = createBitmap(sizePx, sizePx)
        val canvas = ACanvas(bmp)
        val sx = sizePx / icon.viewportWidth
        val sy = sizePx / icon.viewportHeight
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color; style = Paint.Style.FILL }
        canvas.scale(sx, sy)
        drawGroup(icon.root, canvas, paint)
        return bmp
    }

    private fun drawGroup(group: androidx.compose.ui.graphics.vector.VectorGroup, canvas: ACanvas, paint: Paint) {
        for (node in group) {
            when (node) {
                is androidx.compose.ui.graphics.vector.VectorPath -> {
                    val path = androidx.compose.ui.graphics.vector.PathParser().addPathNodes(node.pathData).toPath()
                    val ap = (path as androidx.compose.ui.graphics.AndroidPath).internalPath
                    canvas.drawPath(ap, paint)
                }
                is androidx.compose.ui.graphics.vector.VectorGroup -> {
                    canvas.save()
                    canvas.translate(node.translationX, node.translationY)
                    drawGroup(node, canvas, paint)
                    canvas.restore()
                }
            }
        }
    }
}

@Suppress("unused")
@Composable
private fun keepImports() { Modifier.fillMaxSize() }
