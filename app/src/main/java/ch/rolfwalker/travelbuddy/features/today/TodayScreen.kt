package ch.rolfwalker.travelbuddy.features.today

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Checklist
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.CreditCard
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Directions
import androidx.compose.material.icons.outlined.EditCalendar
import androidx.compose.material.icons.outlined.Luggage
import androidx.compose.material.icons.outlined.Map
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import ch.rolfwalker.travelbuddy.core.*
import ch.rolfwalker.travelbuddy.data.LoadState
import ch.rolfwalker.travelbuddy.ui.LocalStore
import ch.rolfwalker.travelbuddy.ui.Route
import ch.rolfwalker.travelbuddy.ui.Router
import ch.rolfwalker.travelbuddy.ui.components.*
import ch.rolfwalker.travelbuddy.ui.theme.TB
import ch.rolfwalker.travelbuddy.ui.theme.TBType
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Today mode of an active trip: hero with countdown ring, day band, day list with ticket cards,
 * tomorrow, tasks and deadlines, proposals to review. Pull to refresh; offline the last state. Port of iOS `TodayView`.
 */
@Composable
fun TodayScreen() {
    val store = LocalStore.current
    val plan = store.todayPlan
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) { if (store.todayPlan == null) store.refreshToday() }
    TBScreen(
        "Heute",
        actions = {
            val trip = plan?.trip
            if (trip != null) IconButton(onClick = { Router.push(Route.Map(trip.id, plan.date)) }) { Icon(Icons.Outlined.Map, "Karte") }
        },
    ) { padding ->
        Refreshable(onRefresh = { store.refreshAll() }, modifier = Modifier.padding(padding)) {
            ScreenColumn(PaddingValues(0.dp), spacing = 16) {
                val state = store.todayState
                when {
                    plan != null && plan.trip != null -> TodayContent(plan)
                    state == LoadState.Loading || state == LoadState.Idle -> Column(
                        Modifier.fillMaxWidth().padding(top = 60.dp), horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        CircularProgressIndicator()
                        Text("Heute wird geladen …", style = TBType.text(15), color = TB.colors.mute)
                    }
                    state is LoadState.Failed -> StateMessage(
                        "Heute nicht verfügbar", state.message, actionTitle = "Wiederholen",
                        action = { scope.launch { store.refreshToday() } },
                    )
                    plan?.upcoming != null -> UpcomingCard(plan.upcoming!!)
                    else -> Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        IllustrationCard("heute", height = 160.dp)
                        StateMessage(
                            "Keine aktive Reise", icon = Icons.Outlined.Luggage,
                            message = "Sobald eine Reise beginnt, zeigt «Heute» den Tag mit Zeiten, Gate, Sitz und Code.",
                        )
                    }
                }
            }
        }
    }
}

/** Current time (app clock), refreshed every [periodMs] on the boundary of the period. */
@Composable
internal fun rememberNow(periodMs: Long): Long {
    var now by remember { mutableLongStateOf(AppClock.now()) }
    LaunchedEffect(periodMs) {
        while (true) {
            delay(periodMs - (System.currentTimeMillis() % periodMs) + 5)
            now = AppClock.now()
        }
    }
    return now
}

@Composable
private fun ColumnScope.TodayContent(plan: TodayPlan) {
    val store = LocalStore.current
    if (store.isOffline || plan.isOffline) OfflineBanner(store.todaySavedAt)
    val heroNow = rememberNow(1_000)
    TodayHero(plan, heroNow)
    val minuteNow = rememberNow(60_000)
    TodayDayBandCard(plan, minuteNow)
    SectionHeader("Heute", trailing = TBDate.display(plan.date))
    if (plan.entries.isEmpty()) {
        PlainCard { Text("Heute steht nichts Festes an.", style = TBType.text(16), color = TB.colors.mute, modifier = Modifier.padding(14.dp)) }
    } else {
        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            plan.entries.forEach { TodayEntryCard(it, plan, minuteNow) }
        }
    }
    if (plan.ongoing.isNotEmpty()) {
        SectionHeader("Aufenthalt und Reise")
        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            plan.ongoing.forEach { TodayEntryCard(it, plan, minuteNow) }
        }
    }
    if (plan.tomorrow.isNotEmpty()) {
        SectionHeader("Morgen", trailing = TBDate.display(TBDate.addDays(1, plan.date) ?: plan.date))
        PlainCard {
            plan.tomorrow.forEachIndexed { i, entry ->
                TomorrowRow(entry, plan)
                if (i < plan.tomorrow.size - 1) TBDivider()
            }
        }
    }
    if (plan.tasks.isNotEmpty() || plan.deadlines.isNotEmpty()) TasksCard(plan)
    val reviewCount = maxOf(plan.review, store.inbox?.review?.size ?: 0)
    if (reviewCount > 0) ReviewTeaser(reviewCount)
    plan.ledger?.let { LedgerTeaser(it) }
}

// MARK: - Hero

@Composable
private fun TodayHero(plan: TodayPlan, now: Long) {
    val c = TB.colors
    val trip = plan.trip
    val shape = RoundedCornerShape(TB.cardRadius + 4.dp)
    Column(
        Modifier.fillMaxWidth().clip(shape).background(c.hero).border(1.dp, c.heroInk.copy(alpha = 0.12f), shape).padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (trip != null) {
                val dayText = if (trip.dayIndex != null && trip.dayCount != null) " · Tag ${trip.dayIndex} von ${trip.dayCount}" else ""
                Text("${trip.title}$dayText".uppercase(), style = TBType.label(12), color = c.heroInk.copy(alpha = 0.7f), maxLines = 2,
                    overflow = TextOverflow.Ellipsis)
            }
            Text(TBDate.longDay(plan.date), style = TBType.title(26, FontWeight.Bold), color = c.heroInk)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                val ink = c.heroInk.copy(alpha = 0.75f)
                trip?.destination?.let { Text(it, style = TBType.text(14), color = ink, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false)) }
                Text("·", style = TBType.text(14), color = ink)
                Text(TBDate.displayTime(now, plan.tripZone), style = TBType.mono(14, FontWeight.Medium), color = ink)
                Text("Ortszeit", style = TBType.text(14), color = ink)
            }
        }
        val i = trip?.dayIndex; val n = trip?.dayCount
        if (i != null && n != null && n > 0) DayDots(i, n)
        Box(Modifier.fillMaxWidth().height(1.dp).background(c.heroInk.copy(alpha = 0.15f)))
        val next = plan.next
        if (next != null) {
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                CountdownRing(plan.remaining(now), plan.ringProgress(now), size = 92.dp)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    TBLabel("Als Nächstes", color = c.heroAccent)
                    Text(next.title(plan, LocalStore.current.catalog), style = TBType.title(22, FontWeight.Bold), color = c.heroInk, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    next.subtitle(plan, now)?.let {
                        Text(it, style = TBType.mono(14, FontWeight.Medium), color = c.heroInk.copy(alpha = 0.85f))
                    }
                }
            }
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.CheckCircle, null, tint = c.heroAccent, modifier = Modifier.size(30.dp))
                Text("Für heute ist alles erledigt.", style = TBType.text(17, FontWeight.Medium), color = c.heroInk)
            }
        }
    }
}

/** Event title with role: «Check-out Hotel Negresco», «Abflug ZRH → BCN». */
internal fun TodayEntry.title(plan: TodayPlan, catalog: EventCatalog): String {
    if (role == TodayEntry.Role.ONGOING) return event.title
    val t = catalog.typeOrFallback(event.type)
    val label = this.label ?: (if (role == TodayEntry.Role.END) t.endLabel else t.startLabel)
    if (event.type == "Flug" && role != TodayEntry.Role.END) {
        val a = event.detail("departureAirport"); val b = event.detail("arrivalAirport")
        if (a != null && b != null) return "$label $a → $b"
    }
    if (label.isEmpty() || event.title.lowercase().startsWith(label.lowercase())) return event.title
    if (role == TodayEntry.Role.END || event.type in listOf("Hotel", "Unterkunft", "Mietauto")) return "$label ${event.title}"
    return event.title
}

/** Time (with local time hint) and place. */
internal fun TodayEntry.subtitle(plan: TodayPlan, now: Long): String? {
    val parts = mutableListOf<String>()
    time?.let { parts.add(TripClock.timeLabel(it, zoneID, plan.zoneID, instant ?: now)) }
    val place = event.location ?: event.provider
    if (place != null && !event.title.contains(place, ignoreCase = true)) parts.add(place)
    return if (parts.isEmpty()) null else parts.joinToString(" · ")
}

// MARK: - Day band

@Composable
private fun TodayDayBandCard(plan: TodayPlan, now: Long) {
    val catalog = LocalStore.current.catalog
    val marks = plan.entries.mapNotNull { e ->
        val m = e.time?.let { TBDate.minutes(it) } ?: return@mapNotNull null
        DayMark(e.id, m, catalog.typeOrFallback(e.event.type).color, e.event.title)
    }
    if (marks.isEmpty()) return
    val zoned = java.time.Instant.ofEpochMilli(now).atZone(plan.tripZone)
    val nowMin = if (plan.date == TBDate.isoDay(now, plan.tripZone)) zoned.hour * 60 + zoned.minute else null
    PlainCard {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            TBLabel("Tagesband")
            DayBand(marks, nowMin)
        }
    }
}

// MARK: - Entry

private fun TripEvent.tripID(plan: TodayPlan) = if (tripId == 0) (plan.trip?.id ?: 0) else tripId

@Composable
private fun TodayEntryCard(entry: TodayEntry, plan: TodayPlan, now: Long) {
    val store = LocalStore.current
    val c = TB.colors
    val event = entry.event
    val type = store.catalog.typeOrFallback(event.type)
    val isPast = (entry.instant ?: Long.MAX_VALUE) < now && entry.role != TodayEntry.Role.ONGOING
    val isNext = plan.next?.id == entry.id
    val tripID = event.tripID(plan)
    val facts = EventFacts.big(event, store.catalog, store.myParticipantID(tripID), limit = 4)
    val title = entry.title(plan, store.catalog)
    val a11y = buildList {
        entry.time?.let { add("$it Uhr") }
        add(type.label); add(title)
        facts.forEach { add("${it.label} ${it.value}") }
        if (isPast) add("Erledigt")
    }.joinToString(", ")
    val hasRoute = event.hasCoordinate || event.address != null || event.places.isNotEmpty()
    TicketCard(
        icon = type.icon, color = type.color, typeLabel = type.label, reference = event.bookingReference, status = event.status, emphasized = isNext,
        modifier = Modifier.alpha(if (isPast) 0.62f else 1f)
            .clickable { Router.push(Route.Event(tripID, event.id)) }
            .clearAndSetSemantics {
                contentDescription = "$a11y. Öffnet das Ereignis"; role = Role.Button
                onClick { Router.push(Route.Event(tripID, event.id)); true }
            },
        strip = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                event.documents.take(2).forEach { doc ->
                    StripLabel(doc.displayTitle, Icons.Outlined.Description, c.ink, Modifier.weight(1f, fill = false))
                }
                if (event.documents.isEmpty() && event.documentIds.isNotEmpty()) {
                    val n = event.documentIds.size
                    StripLabel("$n Dokument${if (n == 1) "" else "e"}", Icons.Outlined.Description, c.ink)
                }
                Spacer(Modifier.weight(1f))
                if (hasRoute) StripLabel("Route", Icons.Outlined.Directions, c.accent,
                    Modifier.clip(RoundedCornerShape(6.dp)).clickable { Router.push(Route.Event(tripID, event.id, "route")) })
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = c.mute)
            }
        },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Top) {
                if (entry.time != null) {
                    Text(entry.time, style = TBType.mono(30, FontWeight.SemiBold), color = c.ink)
                } else {
                    Text((entry.label ?: "ohne Zeit").uppercase(), style = TBType.mono(13, FontWeight.Medium), color = c.mute,
                        modifier = Modifier.widthIn(max = 96.dp).padding(top = 4.dp))
                }
                Column(Modifier.weight(1f).padding(top = if (entry.time != null) 4.dp else 0.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(title, style = TBType.title(20), color = c.ink)
                    val z = entry.zoneID
                    if (z != null && entry.time != null && TripClock.differs(z, plan.zoneID, entry.instant ?: now)) {
                        Text("Ortszeit ${TripClock.placeName(z)}", style = TBType.text(13), color = c.mute)
                    }
                    val place = event.location ?: event.address
                    if (place != null && !event.title.contains(place, ignoreCase = true)) {
                        Text(place, style = TBType.text(14), color = c.mute, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
                if (isPast) Icon(Icons.Filled.CheckCircle, "Erledigt", tint = c.positive, modifier = Modifier.padding(top = 6.dp))
            }
            if (facts.isNotEmpty()) FactGrid(facts)
        }
    }
}

@Composable
private fun StripLabel(text: String, icon: androidx.compose.ui.graphics.vector.ImageVector, tint: androidx.compose.ui.graphics.Color, modifier: Modifier = Modifier) {
    Row(modifier.padding(vertical = 2.dp), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = tint, modifier = Modifier.size(16.dp))
        Text(text, style = TBType.text(13, FontWeight.SemiBold), color = tint, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun TomorrowRow(entry: TodayEntry, plan: TodayPlan) {
    val store = LocalStore.current
    val c = TB.colors
    val type = store.catalog.typeOrFallback(entry.event.type)
    val tripID = entry.event.tripID(plan)
    Row(
        Modifier.fillMaxWidth().clickable { Router.push(Route.Event(tripID, entry.event.id)) }.padding(12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(entry.time ?: "–:–", style = TBType.mono(15, FontWeight.SemiBold), color = c.mute, modifier = Modifier.width(52.dp))
        TypeBadge(type.icon, type.color, 30.dp)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(entry.title(plan, store.catalog), style = TBType.text(16, FontWeight.SemiBold), color = c.ink)
            (entry.event.location ?: entry.event.provider)?.let { Text(it, style = TBType.text(13), color = c.mute) }
        }
        StatusChip(entry.event.status)
    }
}

// MARK: - Tasks, deadlines, review, ledger

@Composable
private fun TasksCard(plan: TodayPlan) {
    val c = TB.colors
    val tripID = plan.trip?.id ?: 0
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionHeader("Aufgaben und Fristen")
        PlainCard {
            plan.tasks.forEach { task ->
                Row(
                    Modifier.fillMaxWidth().clickable { Router.push(Route.Event(tripID, task.eventId)) }.padding(12.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Outlined.RadioButtonUnchecked, null, tint = c.mute, modifier = Modifier.size(20.dp))
                    Text(task.title, style = TBType.text(16), color = c.ink, modifier = Modifier.weight(1f))
                    task.dueDate?.let { Text(TBDate.display(it), style = TBType.mono(13, FontWeight.Normal), color = c.mute) }
                }
                TBDivider()
            }
            plan.deadlines.forEachIndexed { i, dl ->
                Row(
                    Modifier.fillMaxWidth().clickable { Router.push(Route.Event(tripID, dl.eventId)) }.padding(12.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Outlined.EditCalendar, null, tint = c.accent, modifier = Modifier.size(20.dp))
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                        Text(dl.title, style = TBType.text(16), color = c.ink)
                        Text(dl.kindTitle, style = TBType.text(13), color = c.mute)
                    }
                    Text(TBDate.display(dl.date), style = TBType.mono(13, FontWeight.Medium), color = c.ink)
                }
                if (i < plan.deadlines.size - 1) TBDivider()
            }
        }
    }
}

@Composable
private fun ReviewTeaser(count: Int) {
    val c = TB.colors
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(TB.cardRadius)).background(c.surface)
            .dashedBorder(c.accent.copy(alpha = 0.6f), radius = TB.cardRadius)
            .clickable { Router.push(Route.Review) }.padding(14.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Filled.Checklist, null, tint = c.accent, modifier = Modifier.size(24.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text("$count Vorschl${if (count == 1) "ag" else "äge"} zu prüfen", style = TBType.title(18), color = c.ink)
            Text("Aus Dokumenten erkannt, noch nicht bestätigt.", style = TBType.text(13), color = c.mute)
        }
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = c.mute)
    }
}

@Composable
private fun LedgerTeaser(ledger: TodayLedger) {
    val c = TB.colors
    val shape = RoundedCornerShape(TB.cardRadius)
    val net = ledger.balanceMinor
    Row(
        Modifier.fillMaxWidth().clip(shape).background(c.surface).border(1.dp, c.line, shape)
            .clickable { Router.push(Route.Ledger(ledger.id)) }.padding(14.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Outlined.CreditCard, null, tint = c.mute, modifier = Modifier.size(22.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            TBLabel("Reisekasse")
            Text(BalancePhrase.text(net, ledger.currency, null), style = TBType.text(16, FontWeight.SemiBold),
                color = if (net == 0L) c.ink else if (net > 0) c.positive else c.negative)
        }
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = c.mute)
    }
}

@Composable
private fun UpcomingCard(upcoming: TodayUpcoming) {
    val c = TB.colors
    Column(verticalArrangement = Arrangement.spacedBy(14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        IllustrationCard("heute", height = 150.dp)
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            TBLabel("Nächste Reise")
            Text(upcoming.title, style = TBType.title(24, FontWeight.Bold), color = c.ink, textAlign = TextAlign.Center)
            upcoming.daysUntil?.let { d ->
                Text(if (d <= 0) "Beginnt heute" else if (d == 1) "Noch 1 Tag" else "Noch $d Tage", style = TBType.mono(16, FontWeight.Medium), color = c.mute)
            }
            upcoming.startDate?.let { Text("ab ${TBDate.display(it)}", style = TBType.text(14), color = c.mute) }
        }
    }
}
