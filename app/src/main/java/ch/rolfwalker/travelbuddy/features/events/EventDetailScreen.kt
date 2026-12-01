package ch.rolfwalker.travelbuddy.features.events

import androidx.compose.runtime.Composable
import ch.rolfwalker.travelbuddy.ui.components.StateMessage
import ch.rolfwalker.travelbuddy.ui.components.TBScreen

@Composable
fun EventDetailScreen(tripID: Int, eventID: Int, action: String) {
    TBScreen("EventDetailScreen") { StateMessage("In Arbeit") }
}

