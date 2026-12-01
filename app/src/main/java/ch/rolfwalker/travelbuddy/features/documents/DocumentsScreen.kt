package ch.rolfwalker.travelbuddy.features.documents

import androidx.compose.runtime.Composable
import ch.rolfwalker.travelbuddy.ui.components.StateMessage
import ch.rolfwalker.travelbuddy.ui.components.TBScreen

@Composable
fun DocumentsScreen(tripID: Int) {
    TBScreen("DocumentsScreen") { StateMessage("In Arbeit") }
}

@Composable
fun DocumentDetailScreen(id: Int, tripID: Int?) {
    TBScreen("DocumentDetailScreen") { StateMessage("In Arbeit") }
}

@Composable
fun ReviewScreen() {
    TBScreen("ReviewScreen") { StateMessage("In Arbeit") }
}

