package ch.rolfwalker.travelbuddy.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import ch.rolfwalker.travelbuddy.core.AppDestination

/** Targets within the navigation stacks (iOS `TripRoute` plus account sub pages). */
sealed interface Route {
    data class Trip(val id: Int) : Route
    /** [action]: `open`, `document` or `route` (notification actions / deep link `?section=`). */
    data class Event(val tripID: Int, val eventID: Int, val action: String = "open") : Route
    data class Map(val tripID: Int, val initialDay: String? = null) : Route
    data class Documents(val tripID: Int) : Route
    data class Participants(val tripID: Int) : Route
    data class Document(val id: Int, val tripID: Int?) : Route
    data class Ledger(val ledgerID: Int) : Route
    /** Review list (inbox: proposals and documents in progress). */
    data object Review : Route
    data object Devices : Route
    data object Notifications : Route
    data object Password : Route
    data object Help : Route
}

enum class Tab(val title: String) { TODAY("Heute"), TRIPS("Reisen"), LEDGER("Kasse"), ACCOUNT("Konto") }

/** Navigation for the phone: tabs with their own stacks. Port of iOS `Router`. */
object Router {
    var tab by mutableStateOf(Tab.TRIPS)
    private val stacks: Map<Tab, SnapshotStateList<Route>> = Tab.entries.associateWith { mutableStateListOf() }
    /** Ledger chosen in the ledger tab (null = trip of the moment). */
    var selectedLedgerID by mutableStateOf<Int?>(null)

    fun stack(t: Tab = tab): SnapshotStateList<Route> = stacks.getValue(t)
    val top: Route? get() = stack().lastOrNull()

    fun push(route: Route) {
        if (route is Route.Ledger) { selectedLedgerID = route.ledgerID; tab = Tab.LEDGER; stack(Tab.LEDGER).clear(); return }
        stack().add(route)
    }

    /** Back within the current tab; false when the stack is empty. */
    fun pop(): Boolean {
        val s = stack()
        if (s.isEmpty()) return false
        s.removeAt(s.lastIndex)
        return true
    }

    fun popTo(route: Route) {
        val s = stack()
        val i = s.lastIndexOf(route)
        if (i >= 0) while (s.size > i + 1) s.removeAt(s.lastIndex)
    }

    fun select(t: Tab) {
        if (tab == t) stack(t).clear() else tab = t
    }

    fun reset() {
        stacks.values.forEach { it.clear() }
        selectedLedgerID = null
    }

    fun open(destination: AppDestination, hasActiveTrip: Boolean) {
        when (destination) {
            AppDestination.Today -> tab = if (hasActiveTrip) Tab.TODAY else Tab.TRIPS
            AppDestination.Trips -> { tab = Tab.TRIPS; stack(Tab.TRIPS).clear() }
            AppDestination.Account -> tab = Tab.ACCOUNT
            AppDestination.Inbox -> { tab = Tab.TRIPS; stack(Tab.TRIPS).apply { clear(); add(Route.Review) } }
            is AppDestination.LedgerDest -> push(Route.Ledger(destination.id))
            is AppDestination.TripDest -> { tab = Tab.TRIPS; stack(Tab.TRIPS).apply { clear(); add(Route.Trip(destination.id)) } }
            is AppDestination.EventDest -> {
                tab = Tab.TRIPS
                stack(Tab.TRIPS).apply { clear(); add(Route.Trip(destination.tripID)); add(Route.Event(destination.tripID, destination.eventID, destination.action)) }
            }
        }
    }
}
