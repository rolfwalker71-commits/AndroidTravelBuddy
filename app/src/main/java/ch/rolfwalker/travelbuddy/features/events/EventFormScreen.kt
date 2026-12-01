package ch.rolfwalker.travelbuddy.features.events

import androidx.compose.runtime.Composable
import ch.rolfwalker.travelbuddy.core.TripEvent
import ch.rolfwalker.travelbuddy.ui.components.FormDialog
import ch.rolfwalker.travelbuddy.ui.components.StateMessage

/**
 * Event form (create / edit), catalog driven. Full screen dialog.
 * [editing] null = new event (optionally on [startDate]); [onSaved] gets the id of the new event (null when editing).
 */
@Composable
fun EventFormDialog(tripID: Int, editing: TripEvent? = null, startDate: String? = null, onDismiss: () -> Unit, onSaved: (Int?) -> Unit = {}) {
    FormDialog(if (editing == null) "Neues Ereignis" else "Ereignis bearbeiten", onDismiss = onDismiss, onConfirm = null) { StateMessage("In Arbeit") }
}
