package ch.rolfwalker.travelbuddy.features.trips

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.io.File

// Small Android helpers of the trips feature (share sheet, clipboard, FileProvider).

/** Launches [block] and swallows errors (reads that already handle their own state). */
internal fun CoroutineScope.launchCatching(block: suspend () -> Unit): Job = launch {
    try { block() } catch (e: Exception) { if (e is CancellationException) throw e }
}

internal object TripShare {
    /** Android share sheet with plain text (iOS `ShareLink(item: url)`). */
    fun text(context: Context, text: String, title: String? = null) {
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
        if (title != null) send.putExtra(Intent.EXTRA_SUBJECT, title)
        start(context, Intent.createChooser(send, title))
    }

    fun copy(context: Context, label: String, text: String) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        cm.setPrimaryClip(ClipData.newPlainText(label, text))
    }

    /** content:// URI for a file in the cache or files directory (authority `${applicationId}.files`). */
    fun uri(context: Context, file: File): Uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)

    fun file(context: Context, file: File, mime: String, title: String?) {
        val uri = uri(context, file)
        val send = Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        start(context, Intent.createChooser(send, title))
    }

    /** Opens the file with a matching app (e.g. calendar import). false when no app can open it. */
    fun open(context: Context, file: File, mime: String): Boolean {
        val view = Intent(Intent.ACTION_VIEW).setDataAndType(uri(context, file), mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        return start(context, view)
    }

    private fun start(context: Context, intent: Intent): Boolean = runCatching {
        if (context !is android.app.Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    }.isSuccess
}
