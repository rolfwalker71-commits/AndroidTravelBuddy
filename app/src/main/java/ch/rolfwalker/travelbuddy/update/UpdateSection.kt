package ch.rolfwalker.travelbuddy.update

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import ch.rolfwalker.travelbuddy.core.TBDate
import ch.rolfwalker.travelbuddy.ui.components.PlainCard
import ch.rolfwalker.travelbuddy.ui.theme.TB
import ch.rolfwalker.travelbuddy.ui.theme.TBType
import kotlinx.coroutines.launch

/**
 * In-app update card (sideloaded APK from the GitHub releases). Checks at most every 6 hours and renders nothing
 * unless a newer APK exists (or one is being downloaded/installed).
 */
@Composable
fun UpdateSection(modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var tick by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) { tick++; onPauseOrDispose { } }
    LaunchedEffect(Unit) { Updater.check() }
    val canInstall = remember(tick) { Updater.canInstall(ctx) }
    val st = Updater.state
    if (st !is Updater.State.Available && st !is Updater.State.Downloading && st !is Updater.State.Installing && st !is Updater.State.Failed) return
    val c = TB.colors

    fun start(r: Updater.Release) {
        if (!Updater.canInstall(ctx)) Updater.openInstallPermission(ctx) else scope.launch { Updater.downloadAndInstall(ctx, r) }
    }

    PlainCard(modifier) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.SystemUpdate, null, tint = c.accent, modifier = Modifier.size(24.dp))
                Spacer(Modifier.width(12.dp))
                Text("App-Update", Modifier.weight(1f), style = TBType.title(18))
                Text("Version ${Updater.currentVersion}", color = c.mute, style = TBType.text(12))
            }
            when (st) {
                is Updater.State.Available -> {
                    val r = st.release
                    Text("Neue Version verfügbar: ${r.name}", fontWeight = FontWeight.SemiBold)
                    Text(listOfNotNull("Build ${r.versionCode}", r.size.takeIf { it > 0 }?.let { "%.1f MB".format(it / 1_048_576.0) },
                        r.publishedAt?.let { "vom ${TBDate.displayDateTime(it)}" }).joinToString(" · "), color = c.mute, style = TBType.text(12))
                    if (r.notes.isNotBlank()) Text(r.notes.trim().take(600), style = TBType.text(13))
                    if (!canInstall) Text("Android fragt einmalig, ob diese App Updates installieren darf. Erlauben und danach zurückkehren.",
                        color = c.accent, style = TBType.text(12))
                    Button(onClick = { start(r) }) { Text(if (canInstall) "Herunterladen und installieren" else "Installation erlauben") }
                }
                is Updater.State.Downloading -> {
                    Text("Lade ${st.release.name} herunter …")
                    LinearProgressIndicator(progress = { st.progress }, modifier = Modifier.fillMaxWidth())
                }
                is Updater.State.Installing -> Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(10.dp))
                    Text("Installiere … Bitte die Android-Abfrage bestätigen.")
                }
                is Updater.State.Failed -> {
                    Text(st.message, color = c.negative)
                    OutlinedButton(onClick = { start(st.release) }) { Text("Erneut versuchen") }
                }
                else -> {}
            }
        }
    }
}
