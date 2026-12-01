package ch.rolfwalker.travelbuddy.widget

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalSize
import androidx.glance.action.Action
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.appWidgetBackground
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.updateAll
import androidx.glance.background
import androidx.glance.color.ColorProvider
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.text.FontFamily
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import ch.rolfwalker.travelbuddy.MainActivity
import ch.rolfwalker.travelbuddy.core.*
import ch.rolfwalker.travelbuddy.data.TravelStore
import ch.rolfwalker.travelbuddy.ui.components.VectorRaster
import ch.rolfwalker.travelbuddy.ui.components.typeIcon
import ch.rolfwalker.travelbuddy.ui.theme.typeColor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import androidx.glance.unit.ColorProvider as GColor

/*
 * Widgets (port of the iOS widget bundle: NextWidget, TripWidget, TodayWidget, LedgerWidget) on Glance.
 * Data: the `/v1/summary` cache written by the app and by `SummaryWorker`. Paper look with the ticket tokens.
 */

private val Paper = ColorProvider(Color(0xFFFBF8F1), Color(0xFF1F1D1A))
private val Ink = ColorProvider(Color(0xFF1D1B18), Color(0xFFF1EBDD))
private val Mute = ColorProvider(Color(0xFF6F675A), Color(0xFFA59C8B))
private val Accent = ColorProvider(Color(0xFFD8452B), Color(0xFFF0653F))
private val Positive = ColorProvider(Color(0xFF2F7D4F), Color(0xFF6FCF97))
private val Negative = ColorProvider(Color(0xFFB3261E), Color(0xFFF28B82))

internal enum class WidgetKind { NEXT, TRIP, TODAY, LEDGER }

class NextWidget : TBWidget(WidgetKind.NEXT)
class TripWidget : TBWidget(WidgetKind.TRIP)
class TodayWidget : TBWidget(WidgetKind.TODAY)
class LedgerWidget : TBWidget(WidgetKind.LEDGER)

class NextWidgetReceiver : GlanceAppWidgetReceiver() { override val glanceAppWidget: GlanceAppWidget = NextWidget() }
class TripWidgetReceiver : GlanceAppWidgetReceiver() { override val glanceAppWidget: GlanceAppWidget = TripWidget() }
class TodayWidgetReceiver : GlanceAppWidgetReceiver() { override val glanceAppWidget: GlanceAppWidget = TodayWidget() }
class LedgerWidgetReceiver : GlanceAppWidgetReceiver() { override val glanceAppWidget: GlanceAppWidget = LedgerWidget() }

object Widgets {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** Redraw all placed widgets (after every summary refresh). */
    fun updateAll(context: Context) {
        val ctx = context.applicationContext
        scope.launch {
            listOf(NextWidget(), TripWidget(), TodayWidget(), LedgerWidget()).forEach { runCatching { it.updateAll(ctx) } }
        }
    }

    internal fun open(context: Context, link: String): Action =
        actionStartActivity(Intent(Intent.ACTION_VIEW, Uri.parse(link), context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP))
}

open class TBWidget internal constructor(private val kind: WidgetKind) : GlanceAppWidget() {
    override val sizeMode: SizeMode = SizeMode.Exact

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val summary = WSummary.load(context)
        val catalog = TravelStore.bundledCatalog(context)
        provideContent {
            val link = when (kind) {
                WidgetKind.LEDGER -> summary?.ledger?.let { "travelbuddy://ledger/${it.id}" } ?: "travelbuddy://today"
                WidgetKind.TRIP -> summary?.trip?.let { "travelbuddy://trip/${it.id}" } ?: "travelbuddy://trips"
                WidgetKind.NEXT -> summary?.next()?.link ?: "travelbuddy://today"
                WidgetKind.TODAY -> "travelbuddy://today"
            }
            Box(
                GlanceModifier.fillMaxSize().appWidgetBackground().background(Paper).cornerRadius(20.dp).padding(14.dp)
                    .clickable(Widgets.open(context, link)),
            ) {
                if (summary == null) Empty("Melde dich in TravelBuddy an, um Reisen zu sehen.")
                else when (kind) {
                    WidgetKind.NEXT -> NextView(context, summary, catalog)
                    WidgetKind.TRIP -> TripView(summary)
                    WidgetKind.TODAY -> TodayView(context, summary, catalog)
                    WidgetKind.LEDGER -> LedgerView(summary)
                }
            }
        }
    }
}

private fun text(size: Int, weight: FontWeight = FontWeight.Normal, color: GColor = Ink, mono: Boolean = false) =
    TextStyle(color = color, fontSize = size.sp, fontWeight = weight, fontFamily = if (mono) FontFamily.Monospace else null)

@Composable
private fun Label(t: String, color: GColor = Mute) = Text(t.uppercase(), style = text(11, FontWeight.Medium, color))

@Composable
private fun Empty(message: String) {
    Column(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
        Label("TravelBuddy", Accent)
        Spacer(GlanceModifier.height(4.dp))
        Text(message, style = text(13, color = Mute))
    }
}

@Composable
private fun Badge(context: Context, e: WEvent, catalog: EventCatalog, size: Int = 26) {
    val t = catalog.type(e.type)
    val icon = e.icon ?: t?.icon ?: "doc"
    val color = typeColor(e.color ?: t?.color ?: "doc", false)
    val bmp = VectorRaster.render(typeIcon(icon), (size * context.resources.displayMetrics.density * 0.6f).toInt(), android.graphics.Color.WHITE, context)
    Box(GlanceModifier.size(size.dp).background(GColor(color)).cornerRadius((size * 0.22f).dp), contentAlignment = Alignment.Center) {
        Image(ImageProvider(bmp), null, GlanceModifier.size((size * 0.6f).dp))
    }
}

private fun dateTime(e: WEvent): String = listOfNotNull(e.shownDate?.let { TBDate.shortDay(it) }, e.timeText).joinToString(" · ")

@Composable
private fun NextView(context: Context, s: WSummary, catalog: EventCatalog) {
    val next = s.next()
    Column(GlanceModifier.fillMaxSize()) {
        Label("Als Nächstes", Accent)
        Spacer(GlanceModifier.height(6.dp))
        if (next == null) { Text("Nichts mehr geplant", style = text(15, FontWeight.Medium)); return@Column }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Badge(context, next, catalog)
            Spacer(GlanceModifier.width(8.dp))
            Text(next.displayLabel ?: catalog.type(next.type)?.label ?: next.type, style = text(12, FontWeight.Medium, Mute), maxLines = 1)
        }
        Spacer(GlanceModifier.height(6.dp))
        Text(next.title, style = text(16, FontWeight.Bold), maxLines = 2)
        Text(dateTime(next), style = text(13, FontWeight.Medium, mono = true), maxLines = 1)
        next.instant(s.zone)?.let { at ->
            val left = (at - AppClock.now()) / 1000.0
            if (left > 0) Text("in ${CountdownText.short(left)} ${CountdownText.unit(left)}".trim(), style = text(13, FontWeight.Bold, Accent))
        }
        if (LocalSize.current.height >= 160.dp) {
            next.summary.take(3).forEach { (l, v) -> Text("$l: $v", style = text(12, color = Mute), maxLines = 1) }
            next.bookingReference?.let { Text(it, style = text(12, FontWeight.Medium, mono = true)) }
        }
    }
}

@Composable
private fun TripView(s: WSummary) {
    val trip = s.trip
    Column(GlanceModifier.fillMaxSize()) {
        Label(if (s.isActive) "Unterwegs" else "Nächste Reise", Accent)
        Spacer(GlanceModifier.height(6.dp))
        if (trip == null) { Text("Keine Reise geplant", style = text(15, FontWeight.Medium)); return@Column }
        Text(trip.title, style = text(17, FontWeight.Bold), maxLines = 2)
        trip.destination?.let { Text(it, style = text(13, color = Mute), maxLines = 1) }
        TBDate.range(trip.startDate, trip.endDate)?.let { Text(it, style = text(12, mono = true, color = Mute), maxLines = 1) }
        Spacer(GlanceModifier.height(6.dp))
        if (s.isActive && s.dayIndex != null) {
            Text("Tag ${s.dayIndex}" + (s.dayCount?.let { " von $it" } ?: ""), style = text(14, FontWeight.Bold))
            s.dayCount?.let { count -> DayBar(s.dayIndex, count) }
        } else {
            val days = trip.daysUntil(TBDate.today())
            if (days != null && days >= 0) Text(if (days == 0) "Heute geht es los" else if (days == 1) "Morgen geht es los" else "In $days Tagen",
                style = text(14, FontWeight.Bold, Accent))
        }
    }
}

@Composable
private fun DayBar(index: Int, count: Int) {
    val n = count.coerceIn(1, 30)
    Row(GlanceModifier.fillMaxWidth().padding(top = 4.dp)) {
        for (i in 1..n) {
            Box(GlanceModifier.defaultWeight().height(if (i == index) 8.dp else 5.dp).padding(horizontal = 1.dp)) {
                Box(GlanceModifier.fillMaxSize().cornerRadius(3.dp).background(if (i < index) Ink else if (i == index) Accent else Mute)) {}
            }
        }
    }
}

@Composable
private fun TodayView(context: Context, s: WSummary, catalog: EventCatalog) {
    val today = s.today ?: TBDate.today(s.zone)
    val list = s.on(today)
    Column(GlanceModifier.fillMaxSize()) {
        Row(GlanceModifier.fillMaxWidth()) {
            Label("Heute", Accent)
            Spacer(GlanceModifier.defaultWeight())
            Text(TBDate.shortDay(today), style = text(11, mono = true, color = Mute))
        }
        Spacer(GlanceModifier.height(6.dp))
        if (list.isEmpty()) { Text(if (s.isActive) "Heute ist nichts geplant." else "Keine aktive Reise.", style = text(14, color = Mute)); return@Column }
        val rows = ((LocalSize.current.height.value - 40) / 34).toInt().coerceAtLeast(1)
        list.take(rows).forEach { e ->
            Row(GlanceModifier.fillMaxWidth().padding(vertical = 3.dp).clickable(Widgets.open(context, e.link)), verticalAlignment = Alignment.CenterVertically) {
                Text(e.timeText ?: "–:–", style = text(13, FontWeight.Medium, mono = true), modifier = GlanceModifier.width(46.dp))
                Badge(context, e, catalog, 22)
                Spacer(GlanceModifier.width(8.dp))
                Column {
                    Text(e.title, style = text(13, FontWeight.Medium), maxLines = 1)
                    val sub = listOfNotNull(e.displayLabel, e.location).joinToString(" · ")
                    if (sub.isNotEmpty()) Text(sub, style = text(11, color = Mute), maxLines = 1)
                }
            }
        }
        if (list.size > rows) Text("+${list.size - rows} weitere", style = text(11, color = Mute))
    }
}

@Composable
private fun LedgerView(s: WSummary) {
    val l = s.ledger
    Column(GlanceModifier.fillMaxSize()) {
        Label("Reisekasse", Accent)
        Spacer(GlanceModifier.height(6.dp))
        if (l == null) { Text("Keine Reisekasse", style = text(15, FontWeight.Medium)); return@Column }
        s.trip?.let { Text(it.title, style = text(13, color = Mute), maxLines = 1) }
        val net = l.balanceMinor ?: 0
        Text(Money.formatted(kotlin.math.abs(net), l.currency), style = text(22, FontWeight.Bold, if (net > 0) Positive else if (net < 0) Negative else Ink, mono = true))
        Text(BalancePhrase.text(net, l.currency, null), style = text(13, color = Mute))
        if (LocalSize.current.height >= 160.dp) {
            Spacer(GlanceModifier.height(6.dp))
            l.balances.take(4).forEach { (name, v) ->
                Row(GlanceModifier.fillMaxWidth()) {
                    Text(name, style = text(12), maxLines = 1, modifier = GlanceModifier.defaultWeight())
                    Text(Money.formatted(v, l.currency, signed = true), style = text(12, FontWeight.Medium, if (v > 0) Positive else if (v < 0) Negative else Mute, mono = true))
                }
            }
        }
    }
}

@Suppress("unused")
private fun argb(c: Color) = c.toArgb()
