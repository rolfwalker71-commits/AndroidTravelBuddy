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
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point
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

/** Vector map style (OpenFreeMap «Liberty», based on OpenStreetMap data; no API key). */
private const val STYLE_URL = "https://tiles.openfreemap.org/styles/liberty"

/**
 * Map view (MapLibre, OpenFreeMap vector tiles) with type-colored markers and an optional route line in order.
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
    val ctx = LocalContext.current
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    val icons = rememberMarkerIcons(points, emphasizedID)
    val lineColor = TB.colors.accent.toArgb()
    val haloColor = TB.colors.surface.toArgb()
    val mapView = remember { MapView(ctx).also { it.onCreate(null) } }
    var map by remember { mutableStateOf<MapLibreMap?>(null) }
    var styleReady by remember { mutableStateOf(false) }
    var fittedFor by remember { mutableStateOf<List<String>?>(null) }
    val currentPoints by rememberUpdatedState(points)
    val currentClick by rememberUpdatedState(onMarkerClick)

    DisposableEffect(lifecycle, mapView) {
        val obs = androidx.lifecycle.LifecycleEventObserver { _, e ->
            when (e) {
                androidx.lifecycle.Lifecycle.Event.ON_START -> mapView.onStart()
                androidx.lifecycle.Lifecycle.Event.ON_RESUME -> mapView.onResume()
                androidx.lifecycle.Lifecycle.Event.ON_PAUSE -> mapView.onPause()
                androidx.lifecycle.Lifecycle.Event.ON_STOP -> mapView.onStop()
                else -> {}
            }
        }
        lifecycle.addObserver(obs)
        if (lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)) mapView.onStart()
        if (lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)) mapView.onResume()
        onDispose {
            lifecycle.removeObserver(obs)
            mapView.onPause(); mapView.onStop(); mapView.onDestroy()
        }
    }

    LaunchedEffect(mapView) {
        mapView.getMapAsync { m ->
            m.uiSettings.apply {
                isCompassEnabled = false
                isRotateGesturesEnabled = false
                isTiltGesturesEnabled = false
                if (!interactive) setAllGesturesEnabled(false)
                isLogoEnabled = true
                isAttributionEnabled = true
            }
            m.setStyle(Style.Builder().fromUri(STYLE_URL)) { style ->
                style.addSource(GeoJsonSource("route"))
                style.addSource(GeoJsonSource("points"))
                style.addLayer(LineLayer("route-line", "route").withProperties(
                    PropertyFactory.lineColor(lineColor), PropertyFactory.lineWidth(3.5f), PropertyFactory.lineOpacity(0.85f),
                    PropertyFactory.lineCap("round"), PropertyFactory.lineJoin("round")))
                style.addLayer(SymbolLayer("points-symbols", "points").withProperties(
                    PropertyFactory.iconImage(Expression.get("k")), PropertyFactory.iconAllowOverlap(true), PropertyFactory.iconIgnorePlacement(true),
                    PropertyFactory.iconAnchor("center")))
                map = m
                styleReady = true
            }
            if (interactive) m.addOnMapClickListener { latLng ->
                val px = m.projection.toScreenLocation(latLng)
                val hit = m.queryRenderedFeatures(px, "points-symbols").firstOrNull()?.getStringProperty("id")
                val p = currentPoints.firstOrNull { it.id == hit }
                if (p != null) currentClick?.invoke(p)
                p != null
            }
        }
    }

    LaunchedEffect(styleReady, points, icons, emphasizedID, route) {
        val m = map ?: return@LaunchedEffect
        if (!styleReady) return@LaunchedEffect
        m.getStyle { style ->
            icons.forEach { (k, d) -> style.addImage(k, d.bitmap) }
            val feats = points.map { p ->
                Feature.fromGeometry(Point.fromLngLat(p.lon, p.lat)).also {
                    it.addStringProperty("id", p.id); it.addStringProperty("k", "${p.icon}|${p.color}|${p.id == emphasizedID}")
                }
            }
            style.getSourceAs<GeoJsonSource>("points")?.setGeoJson(FeatureCollection.fromFeatures(feats))
            val line = if (route && points.size >= 2) LineString.fromLngLats(points.map { Point.fromLngLat(it.lon, it.lat) }) else null
            val routeSource = style.getSourceAs<GeoJsonSource>("route")
            if (line != null) routeSource?.setGeoJson(Feature.fromGeometry(line)) else routeSource?.setGeoJson(FeatureCollection.fromFeatures(emptyList<Feature>()))
        }
        val ids = points.map { it.id }
        if (fittedFor != ids && points.isNotEmpty()) {
            fittedFor = ids
            if (points.size == 1) m.moveCamera(CameraUpdateFactory.newLatLngZoom(LatLng(points[0].lat, points[0].lon), 14.5))
            else {
                val b = LatLngBounds.Builder().apply { points.forEach { include(LatLng(it.lat, it.lon)) } }.build()
                m.moveCamera(CameraUpdateFactory.newLatLngBounds(b, 90))
            }
        }
    }
    @Suppress("UNUSED_VARIABLE") val keep = haloColor
    AndroidView(factory = { mapView }, modifier = modifier)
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
