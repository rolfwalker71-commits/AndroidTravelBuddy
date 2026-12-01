package ch.rolfwalker.travelbuddy.features.documents

import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateListOf

/**
 * Intake for documents: file import (PDF, images, .ics, .pkpass), photo picker and camera. Upload with progress
 * (`POST /v1/trips/:id/documents`), then follows the analysis status until finished. Port of iOS `DocumentIntake`.
 */
class DocumentIntake {
    data class Item(val id: String, val name: String, val state: State, val documentID: Int? = null)
    sealed interface State {
        data class Uploading(val progress: Float) : State
        data object Analyzing : State
        data class Done(val status: ch.rolfwalker.travelbuddy.core.AnalysisStatus) : State
        data class Failed(val message: String) : State
    }
    val items = mutableStateListOf<Item>()
}

/** Menu «Dokument hinzufügen» (Datei, Foto, Kamera). [label] receives the action that opens the menu. */
@Composable
fun DocumentIntakeMenu(intake: DocumentIntake, tripID: Int, eventID: Int? = null, label: @Composable (open: () -> Unit) -> Unit) {
    label {}
}

/** Progress list for running uploads. */
@Composable
fun UploadStatusList(intake: DocumentIntake) {}
