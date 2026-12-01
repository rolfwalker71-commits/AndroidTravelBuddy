package ch.rolfwalker.travelbuddy.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.DirectionsWalk
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ch.rolfwalker.travelbuddy.core.*
import ch.rolfwalker.travelbuddy.ui.theme.TB
import ch.rolfwalker.travelbuddy.ui.theme.TBType

// Building blocks of direction B «Ticket» (docs/DESIGN.md) on Material 3.

// MARK: - Labels

/** UPPERCASE label with 0.08 em tracking. */
@Composable
fun TBLabel(text: String, modifier: Modifier = Modifier, color: Color = TB.colors.mute, size: Int = 12) {
    Text(text.uppercase(), style = TBType.label(size), color = color, modifier = modifier.semantics { heading() }, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

/** Section header in lists. */
@Composable
fun SectionHeader(title: String, modifier: Modifier = Modifier, trailing: String? = null, action: (@Composable () -> Unit)? = null) {
    Row(modifier.fillMaxWidth().padding(top = 10.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        TBLabel(title, Modifier.weight(1f))
        if (trailing != null) Text(trailing, style = TBType.mono(12, FontWeight.Normal), color = TB.colors.mute)
        action?.invoke()
    }
}

// MARK: - Type icon

/** Material icon for the catalog icon (`icon` in event-types.json). */
fun typeIcon(icon: String?): ImageVector = when (icon) {
    "plane" -> Icons.Filled.Flight
    "train" -> Icons.Filled.Train
    "car" -> Icons.Filled.DirectionsCar
    "transfer" -> Icons.Filled.AirportShuttle
    "bed" -> Icons.Filled.Hotel
    "ship" -> Icons.Filled.DirectionsBoat
    "map" -> Icons.AutoMirrored.Filled.DirectionsWalk
    "fork" -> Icons.Filled.Restaurant
    "ticket" -> Icons.Filled.ConfirmationNumber
    "shield" -> Icons.Filled.VerifiedUser
    "passport" -> Icons.Filled.Badge
    "task" -> Icons.Filled.Checklist
    "doc" -> Icons.Filled.Description
    else -> Icons.Filled.Circle
}

/** Type symbol: square in type color with white symbol. */
@Composable
fun TypeBadge(icon: String, color: String, size: Dp = 36.dp, modifier: Modifier = Modifier) {
    Box(modifier.size(size).clip(RoundedCornerShape(size * 0.22f)).background(TB.colors.type(color)), contentAlignment = Alignment.Center) {
        Icon(typeIcon(icon), contentDescription = null, tint = Color.White, modifier = Modifier.size(size * 0.56f))
    }
}

// MARK: - Chips

/** «Vorschlag» (dashed border) and «Zu prüfen» (warning border), never color only. */
@Composable
fun StatusChip(status: EventStatus) {
    if (!status.isProposal) return
    val warn = status == EventStatus.NEEDS_REVIEW
    val c = TB.colors
    val tint = if (warn) c.negative else c.mute
    Row(
        Modifier.dashedBorder(tint, dashed = !warn).padding(horizontal = 8.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Icon(if (warn) Icons.Filled.ErrorOutline else Icons.Filled.AutoAwesome, null, tint = if (warn) c.negative else c.ink, modifier = Modifier.size(13.dp))
        Text(status.title, style = TBType.text(12, FontWeight.SemiBold), color = if (warn) c.negative else c.ink)
    }
}

fun Modifier.dashedBorder(color: Color, dashed: Boolean = true, radius: Dp = 8.dp): Modifier = this.drawBehind {
    val r = radius.toPx()
    val stroke = Stroke(width = 1.dp.toPx(), pathEffect = if (dashed) PathEffect.dashPathEffect(floatArrayOf(9f, 6f)) else null)
    drawRoundRect(color, cornerRadius = androidx.compose.ui.geometry.CornerRadius(r, r), style = stroke)
}

@Composable
fun TBChip(text: String, icon: ImageVector? = null, tint: Color = TB.colors.mute) {
    Row(
        Modifier.clip(RoundedCornerShape(8.dp)).background(tint.copy(alpha = 0.12f)).padding(horizontal = 8.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (icon != null) Icon(icon, null, tint = tint, modifier = Modifier.size(13.dp))
        Text(text, style = TBType.text(12, FontWeight.SemiBold), color = tint, maxLines = 1)
    }
}

/** Origin of a field: filled = from document, ring = by hand. */
@Composable
fun OriginDot(meta: FieldMeta?) {
    meta ?: return
    val c = TB.colors
    val desc = if (meta.isFromDocument) "Aus Dokument erkannt" else "Von Hand eingegeben"
    Box(Modifier.size(9.dp).semantics { contentDescription = desc }.then(
        if (meta.isFromDocument) Modifier.clip(CircleShape).background(c.accent) else Modifier.border(1.5.dp, c.mute, CircleShape)
    ))
}

// MARK: - States

/** Empty or failed state with optional action. */
@Composable
fun StateMessage(title: String, message: String? = null, icon: ImageVector = Icons.Outlined.WarningAmber, actionTitle: String? = null, action: (() -> Unit)? = null, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Icon(icon, null, tint = TB.colors.mute, modifier = Modifier.size(36.dp))
        Text(title, style = TBType.title(20), textAlign = TextAlign.Center, color = TB.colors.ink)
        if (message != null) Text(message, style = TBType.text(15), color = TB.colors.mute, textAlign = TextAlign.Center)
        if (actionTitle != null && action != null) OutlinedButton(onClick = action) { Text(actionTitle) }
    }
}

enum class MessageStyle { ERROR, WARNING, INFO }

@Composable
fun InlineMessage(text: String, style: MessageStyle = MessageStyle.ERROR, modifier: Modifier = Modifier) {
    val c = TB.colors
    val tint = when (style) { MessageStyle.ERROR -> c.negative; MessageStyle.WARNING -> c.accent; MessageStyle.INFO -> c.mute }
    Row(modifier.fillMaxWidth().clip(RoundedCornerShape(TB.fieldRadius)).background(tint.copy(alpha = 0.10f)).padding(10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Icon(if (style == MessageStyle.INFO) Icons.Outlined.Info else Icons.Outlined.ErrorOutline, null, tint = tint, modifier = Modifier.size(20.dp))
        Text(text, style = TBType.text(14), color = c.ink, modifier = Modifier.weight(1f))
    }
}

/** Hint at the top: state comes from the cache. */
@Composable
fun OfflineBanner(savedAt: Long?, modifier: Modifier = Modifier) {
    val c = TB.colors
    Row(
        modifier.fillMaxWidth().clip(RoundedCornerShape(TB.fieldRadius)).background(c.surface2).border(1.dp, c.line, RoundedCornerShape(TB.fieldRadius))
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(Icons.Outlined.CloudOff, null, tint = c.ink, modifier = Modifier.size(18.dp))
        Text(savedAt?.let { "Offline · Stand ${TBDate.displayDateTime(it)}" } ?: "Offline", style = TBType.text(13, FontWeight.Medium), color = c.ink)
    }
}

// MARK: - Cards

/** Card with line and paper surface (without perforation) for groups of rows. */
@Composable
fun PlainCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val c = TB.colors
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(TB.cardRadius),
        colors = CardDefaults.cardColors(containerColor = c.surface, contentColor = c.ink),
        border = androidx.compose.foundation.BorderStroke(1.dp, c.line),
        content = content,
    )
}

/** Perforation: dashed line with notches on the sides. */
@Composable
fun Perforation(notch: Dp = 14.dp) {
    val c = TB.colors
    Canvas(Modifier.fillMaxWidth().height(notch)) {
        val n = notch.toPx()
        val y = size.height / 2
        drawLine(c.line, Offset(n, y), Offset(size.width - n, y), strokeWidth = 1.2.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(14f, 10f)))
        drawCircle(c.bg, radius = n / 2, center = Offset(0f, y))
        drawCircle(c.line, radius = n / 2, center = Offset(0f, y), style = Stroke(1.dp.toPx()))
        drawCircle(c.bg, radius = n / 2, center = Offset(size.width, y))
        drawCircle(c.line, radius = n / 2, center = Offset(size.width, y), style = Stroke(1.dp.toPx()))
    }
}

/** Ticket card: header band (type icon, TYPE, reference mono), perforation, main part, optional tear-off strip. */
@Composable
fun TicketCard(
    icon: String, color: String, typeLabel: String, modifier: Modifier = Modifier, reference: String? = null,
    status: EventStatus = EventStatus.CONFIRMED, emphasized: Boolean = false,
    strip: (@Composable ColumnScope.() -> Unit)? = null, main: @Composable ColumnScope.() -> Unit,
) {
    val c = TB.colors
    val tint = c.type(color)
    val shape = RoundedCornerShape(TB.cardRadius)
    Column(modifier.fillMaxWidth().clip(shape).background(c.surface).border(if (emphasized) 1.5.dp else 1.dp, if (emphasized) tint else c.line, shape)) {
        Box(Modifier.fillMaxWidth().height(4.dp).background(tint))
        Row(
            Modifier.fillMaxWidth().background(tint.copy(alpha = 0.10f)).padding(start = 14.dp, end = 14.dp, top = 10.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            TypeBadge(icon, color, 28.dp)
            TBLabel(typeLabel, color = c.ink, size = 13)
            StatusChip(status)
            Spacer(Modifier.weight(1f))
            if (!reference.isNullOrEmpty()) Text(reference, style = TBType.mono(13), color = c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.semantics { contentDescription = "Referenz $reference" })
        }
        Perforation()
        Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp), content = main)
        if (strip != null) {
            Perforation()
            Column(Modifier.fillMaxWidth().background(c.surface2).padding(horizontal = 14.dp, vertical = 10.dp), content = strip)
        }
    }
}

/** Grid of the big facts (terminal, gate, seat …): LABEL, big value, codes in mono. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FactGrid(facts: List<EventFact>, large: Boolean = true) {
    val c = TB.colors
    FlowRow(horizontalArrangement = Arrangement.spacedBy(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        facts.forEach { f ->
            Column(Modifier.widthIn(min = 100.dp).semantics(mergeDescendants = true) {}) {
                TBLabel(f.label, size = 11)
                if (f.mono && f.value.length <= 9) Text(f.value, style = TBType.mono(if (large) 24 else 17, FontWeight.SemiBold), color = c.ink)
                else Text(f.value, style = TBType.title(if (large) 20 else 16), color = c.ink)
            }
        }
    }
}

// MARK: - Infographics

@Composable
fun CountdownRing(remainingSeconds: Double?, progress: Double, size: Dp = 96.dp, track: Color = TB.colors.heroInk.copy(alpha = 0.18f),
                  tint: Color = TB.colors.heroAccent, textColor: Color = TB.colors.heroInk) {
    val desc = remainingSeconds?.let { "Als Nächstes ${CountdownText.spoken(it)}" } ?: "Nichts mehr geplant"
    Box(Modifier.size(size).semantics { contentDescription = desc }, contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val w = size.toPx() * 0.09f
            drawArc(track, 0f, 360f, false, topLeft = Offset(w / 2, w / 2), size = androidx.compose.ui.geometry.Size(this.size.width - w, this.size.height - w), style = Stroke(w))
            drawArc(tint, -90f, (360 * progress.coerceIn(0.02, 1.0)).toFloat(), false, topLeft = Offset(w / 2, w / 2),
                size = androidx.compose.ui.geometry.Size(this.size.width - w, this.size.height - w), style = Stroke(w, cap = StrokeCap.Round))
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            if (remainingSeconds != null) {
                Text(CountdownText.short(remainingSeconds), style = TBType.mono((size.value * 0.24f).toInt(), FontWeight.SemiBold), color = textColor, maxLines = 1)
                val unit = CountdownText.unit(remainingSeconds)
                if (unit.isNotEmpty()) Text(unit.uppercase(), style = TBType.label((size.value * 0.12f).toInt()), color = textColor)
            } else Icon(Icons.Filled.Check, null, tint = textColor, modifier = Modifier.size(size * 0.3f))
        }
    }
}

/** Day band: a day as timeline 06:00–24:00 with the events as marks and the "now" position. */
data class DayMark(val id: String, val minutes: Int, val color: String, val label: String)

@Composable
fun DayBand(marks: List<DayMark>, nowMinutes: Int?, from: Int = 6 * 60, to: Int = 24 * 60) {
    val c = TB.colors
    val lo = minOf(from, (marks.minOfOrNull { it.minutes } ?: from) - 30)
    val hi = maxOf(to, (marks.maxOfOrNull { it.minutes } ?: to) + 30)
    val span = maxOf(60, hi - lo).toFloat()
    val markColors = marks.map { c.type(it.color) }
    Column(Modifier.semantics { contentDescription = "Tagesband mit ${marks.size} Einträgen" }, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Canvas(Modifier.fillMaxWidth().height(20.dp)) {
            val y = size.height / 2
            drawRoundRect(c.surface2, topLeft = Offset(0f, y - 3.dp.toPx()), size = androidx.compose.ui.geometry.Size(size.width, 6.dp.toPx()),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(3.dp.toPx()))
            marks.forEachIndexed { i, m ->
                val x = size.width * (m.minutes - lo) / span
                drawCircle(c.surface, 8.dp.toPx(), Offset(x, y))
                drawCircle(markColors[i], 6.dp.toPx(), Offset(x, y))
            }
            if (nowMinutes != null && nowMinutes in lo..hi) {
                val x = size.width * (nowMinutes - lo) / span
                drawRect(c.accent, topLeft = Offset(x - 1.dp.toPx(), 0f), size = androidx.compose.ui.geometry.Size(2.dp.toPx(), size.height))
            }
        }
        Row(Modifier.fillMaxWidth()) {
            Text(TBDate.timeString(lo), style = TBType.mono(11, FontWeight.Normal), color = c.mute)
            Spacer(Modifier.weight(1f))
            Text(if (hi >= 1440) "24:00" else TBDate.timeString(hi), style = TBType.mono(11, FontWeight.Normal), color = c.mute)
        }
    }
}

/** Trip days as dots: past filled, today accented, upcoming empty. */
@Composable
fun DayDots(dayIndex: Int, dayCount: Int) {
    val c = TB.colors
    val count = dayCount.coerceIn(1, 60)
    Row(Modifier.fillMaxWidth().height(8.dp).semantics { contentDescription = "Tag $dayIndex von $dayCount" }, horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically) {
        for (i in 1..count) {
            Box(Modifier.weight(1f).height(if (i == dayIndex) 8.dp else 5.dp).clip(RoundedCornerShape(4.dp)).background(
                when { i < dayIndex -> c.heroInk.copy(alpha = 0.85f); i == dayIndex -> c.heroAccent; else -> c.heroInk.copy(alpha = 0.22f) }
            ))
        }
    }
}

/** Avatar of a traveler in one of 8 stable colors (`colorIndex`). */
@Composable
fun TravelerAvatar(traveler: Traveler, size: Dp = 32.dp) {
    Box(Modifier.size(size).clip(CircleShape).background(TB.colors.avatar(traveler.colorIndex ?: traveler.id)).semantics { contentDescription = traveler.displayName },
        contentAlignment = Alignment.Center) {
        Text(traveler.initials, style = TBType.title((size.value * 0.4f).toInt()), color = Color.White)
    }
}

@Composable
fun InitialsAvatar(name: String, index: Int, size: Dp = 32.dp) =
    TravelerAvatar(Traveler(id = index, displayName = name, colorIndex = index), size)

/** Balance bar: positive to the right, negative to the left (with sign in text, never color only). */
@Composable
fun BalanceBar(value: Long, maxMagnitude: Long, modifier: Modifier = Modifier) {
    val c = TB.colors
    Canvas(modifier.fillMaxWidth().height(10.dp)) {
        val half = size.width / 2
        drawLine(c.line, Offset(half, 0f), Offset(half, size.height), 1.dp.toPx())
        if (value != 0L && maxMagnitude > 0) {
            val frac = (kotlin.math.abs(value).toFloat() / maxMagnitude).coerceAtMost(1f)
            val w = half * frac
            val x = if (value > 0) half else half - w
            drawRoundRect(if (value > 0) c.positive else c.negative, topLeft = Offset(x, 1.dp.toPx()), size = androidx.compose.ui.geometry.Size(w, 8.dp.toPx()),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(3.dp.toPx()))
        }
    }
}

/** Value with label (stat tile). */
@Composable
fun StatTile(value: String, label: String, modifier: Modifier = Modifier) {
    val c = TB.colors
    Column(
        modifier.clip(RoundedCornerShape(TB.cardRadius)).background(c.surface).border(1.dp, c.line, RoundedCornerShape(TB.cardRadius)).padding(vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(value, style = TBType.mono(24, FontWeight.SemiBold), color = c.ink)
        TBLabel(label, size = 11)
    }
}

/** Two-line key/value row used in detail lists. */
@Composable
fun InfoRow(label: String, value: String, mono: Boolean = false, meta: FieldMeta? = null, trailing: (@Composable () -> Unit)? = null) {
    val c = TB.colors
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                TBLabel(label, size = 11)
                OriginDot(meta)
            }
            Text(value, style = if (mono) TBType.mono(16) else TBType.text(16), color = c.ink)
        }
        trailing?.invoke()
    }
}

@Suppress("unused")
private val unusedSp = 1.sp
