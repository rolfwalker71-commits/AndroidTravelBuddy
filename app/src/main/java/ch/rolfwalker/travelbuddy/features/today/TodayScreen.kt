package ch.rolfwalker.travelbuddy.features.today

import androidx.compose.runtime.Composable
import ch.rolfwalker.travelbuddy.ui.components.StateMessage
import ch.rolfwalker.travelbuddy.ui.components.TBScreen

@Composable
fun TodayScreen() {
    TBScreen("TodayScreen") { StateMessage("In Arbeit") }
}

