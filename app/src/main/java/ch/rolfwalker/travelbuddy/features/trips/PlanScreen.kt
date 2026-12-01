package ch.rolfwalker.travelbuddy.features.trips

import androidx.compose.runtime.Composable
import ch.rolfwalker.travelbuddy.ui.components.StateMessage
import ch.rolfwalker.travelbuddy.ui.components.TBScreen

@Composable
fun PlanScreen(tripID: Int) {
    TBScreen("PlanScreen") { StateMessage("In Arbeit") }
}

