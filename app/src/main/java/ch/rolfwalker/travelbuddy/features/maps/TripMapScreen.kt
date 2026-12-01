package ch.rolfwalker.travelbuddy.features.maps

import androidx.compose.runtime.Composable
import ch.rolfwalker.travelbuddy.ui.components.StateMessage
import ch.rolfwalker.travelbuddy.ui.components.TBScreen

@Composable
fun TripMapScreen(tripID: Int, initialDay: String?) {
    TBScreen("TripMapScreen") { StateMessage("In Arbeit") }
}

