package ch.rolfwalker.travelbuddy.features.trips

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Checklist
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.NearMe
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.Luggage
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import ch.rolfwalker.travelbuddy.core.TBDate
import ch.rolfwalker.travelbuddy.core.TripListLogic
import ch.rolfwalker.travelbuddy.core.TripPhase
import ch.rolfwalker.travelbuddy.core.TripSummary
import ch.rolfwalker.travelbuddy.data.LoadState
import ch.rolfwalker.travelbuddy.ui.LocalStore
import ch.rolfwalker.travelbuddy.ui.Route
import ch.rolfwalker.travelbuddy.ui.Router
import ch.rolfwalker.travelbuddy.ui.components.*
import ch.rolfwalker.travelbuddy.ui.theme.TB
import ch.rolfwalker.travelbuddy.ui.theme.TBType

/** Reisen: grouped by phase, search, pull to refresh, new trip. Port of iOS `TripListView`. */
@Composable
fun TripListScreen() {
    val store = LocalStore.current
    var query by rememberSaveable { mutableStateOf("") }
    var showNew by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        if (store.trips.isEmpty() || store.tripsState == LoadState.Idle) store.refreshTrips()
    }

    TBScreen(
        "Reisen",
        actions = { IconButton(onClick = { showNew = true }) { Icon(Icons.Filled.Add, "Neue Reise") } },
    ) { padding ->
        val groups = TripListLogic.groups(store.trips, { store.phase(it) }, query)
        Refreshable(onRefresh = { store.refreshAll() }, modifier = Modifier.padding(padding)) {
            LazyColumn(
                Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                item(key = "search") { TripSearchField(query) { query = it } }
                if (store.isOffline) item(key = "offline") { OfflineBanner(store.tripsSavedAt) }
                if (store.trips.isEmpty()) {
                    item(key = "state") {
                        when (val s = store.tripsState) {
                            is LoadState.Failed -> {
                                val scope = rememberCoroutineScope()
                                StateMessage("Reisen nicht verfügbar", s.message, actionTitle = "Wiederholen",
                                    action = { scope.launchCatching { store.refreshTrips() } })
                            }
                            LoadState.Loading, LoadState.Idle ->
                                Box(Modifier.fillMaxWidth().padding(top = 40.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                            LoadState.Loaded -> Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                                IllustrationCard("reise", height = 150.dp)
                                StateMessage("Noch keine Reise", "Lege eine Reise an oder importiere eine Buchungsbestätigung.",
                                    icon = Icons.Outlined.Luggage, actionTitle = "Reise anlegen", action = { showNew = true })
                            }
                        }
                    }
                }
                groups.forEach { group ->
                    item(key = "h-${group.phase.name}") { TBLabel(group.phase.title, Modifier.padding(start = 4.dp, top = 10.dp)) }
                    item(key = "g-${group.phase.name}") {
                        PlainCard {
                            group.trips.forEachIndexed { i, trip ->
                                TripRow(trip, group.phase) { Router.push(Route.Trip(trip.id)) }
                                if (i < group.trips.lastIndex) TBDivider(Modifier.padding(start = 86.dp))
                            }
                        }
                    }
                }
            }
        }
    }

    if (showNew) TripFormDialog(editing = null, onDismiss = { showNew = false }, onSaved = { id -> Router.push(Route.Trip(id)) })
}

/** Material 3 search field (iOS `.searchable`, prompt «Reisen durchsuchen»). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TripSearchField(query: String, onChange: (String) -> Unit) {
    val c = TB.colors
    SearchBarDefaults.InputField(
        query = query,
        onQueryChange = onChange,
        onSearch = {},
        expanded = false,
        onExpandedChange = {},
        modifier = Modifier.fillMaxWidth(),
        placeholder = { Text("Reisen durchsuchen") },
        leadingIcon = { Icon(Icons.Filled.Search, null) },
        trailingIcon = if (query.isNotEmpty()) ({ IconButton(onClick = { onChange("") }) { Icon(Icons.Filled.Clear, "Suche leeren") } }) else null,
        colors = SearchBarDefaults.inputFieldColors(focusedContainerColor = c.surface, unfocusedContainerColor = c.surface),
    )
}

/** Row of a trip: cover, title, destination, period, chips. Port of iOS `TripRowView`. */
@Composable
fun TripRow(trip: TripSummary, phase: TripPhase, onClick: () -> Unit) {
    val c = TB.colors
    val range = TBDate.range(trip.startDate, trip.endDate)
    val description = listOfNotNull(trip.title, trip.destination?.takeIf { it.isNotEmpty() }, range,
        if (phase == TripPhase.ACTIVE) "Unterwegs" else null,
        if (trip.needsReviewCount > 0) "${trip.needsReviewCount} zu prüfen" else null).joinToString(", ")
    ListItem(
        modifier = Modifier.clickable(onClick = onClick).clearAndSetSemantics {
            contentDescription = description
            onClick { onClick(); true }
        },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        leadingContent = { TripCover(trip.coverUrl, Modifier.width(60.dp), height = 60.dp, cornerRadius = 8.dp) },
        headlineContent = {
            Text(trip.title, style = TBType.title(19, FontWeight.SemiBold), color = c.ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
        },
        supportingContent = {
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                trip.destination?.takeIf { it.isNotEmpty() }?.let {
                    Text(it, style = TBType.text(14), color = c.mute, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                range?.let { Text(it, style = TBType.mono(12, FontWeight.Normal), color = c.mute) }
                if (phase == TripPhase.ACTIVE || trip.needsReviewCount > 0) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(top = 2.dp)) {
                        if (phase == TripPhase.ACTIVE) TBChip("Unterwegs", Icons.Filled.NearMe, c.accent)
                        if (trip.needsReviewCount > 0) TBChip("${trip.needsReviewCount} zu prüfen", Icons.Filled.Checklist, c.negative)
                    }
                }
            }
        },
        trailingContent = { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = c.mute) },
    )
}
