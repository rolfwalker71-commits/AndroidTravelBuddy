package ch.rolfwalker.travelbuddy.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import ch.rolfwalker.travelbuddy.ui.Router
import ch.rolfwalker.travelbuddy.ui.theme.TB
import ch.rolfwalker.travelbuddy.ui.theme.TBType
import kotlinx.coroutines.launch

/** Snackbar host shared by all screens (`LocalSnackbar.current.showSnackbar(...)`). */
val LocalSnackbar = staticCompositionLocalOf { SnackbarHostState() }

/**
 * Screen with Material 3 top app bar on paper background. [onBack] defaults to popping the router stack
 * when the screen is not the root of its tab.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TBScreen(
    title: String,
    onBack: (() -> Unit)? = if (Router.stack().isNotEmpty()) ({ Router.pop() }) else null,
    actions: @Composable RowScope.() -> Unit = {},
    floatingActionButton: @Composable () -> Unit = {},
    large: Boolean = false,
    content: @Composable (PaddingValues) -> Unit,
) {
    val c = TB.colors
    val scroll = if (large) TopAppBarDefaults.exitUntilCollapsedScrollBehavior() else TopAppBarDefaults.pinnedScrollBehavior()
    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = c.bg,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            val colors = TopAppBarDefaults.topAppBarColors(containerColor = c.bg, scrolledContainerColor = c.surface2, titleContentColor = c.ink)
            val nav: @Composable () -> Unit = {
                if (onBack != null) IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Zurück") }
            }
            val t: @Composable () -> Unit = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = if (large) TBType.title(30) else TBType.title(22)) }
            if (large) LargeTopAppBar(title = t, navigationIcon = nav, actions = actions, colors = colors, scrollBehavior = scroll)
            else TopAppBar(title = t, navigationIcon = nav, actions = actions, colors = colors, windowInsets = TopAppBarDefaults.windowInsets)
        },
        floatingActionButton = floatingActionButton,
    ) { padding -> content(padding) }
}

/** Pull to refresh around content. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Refreshable(onRefresh: suspend () -> Unit, modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    var refreshing by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    PullToRefreshBox(isRefreshing = refreshing, onRefresh = {
        scope.launch { refreshing = true; try { onRefresh() } finally { refreshing = false } }
    }, modifier = modifier.fillMaxSize(), content = content)
}

/** Scrollable column with the usual screen padding and a max width (tablets). */
@Composable
fun ScreenColumn(padding: PaddingValues, modifier: Modifier = Modifier, spacing: Int = 14, content: @Composable ColumnScope.() -> Unit) {
    Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.TopCenter) {
        Column(
            modifier.widthIn(max = 760.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(spacing.dp), content = content,
        )
    }
}

/**
 * Full screen form dialog (iOS sheet with Abbrechen/Sichern): close icon, title, confirm action.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FormDialog(
    title: String,
    onDismiss: () -> Unit,
    confirmText: String = "Sichern",
    confirmEnabled: Boolean = true,
    busy: Boolean = false,
    onConfirm: (() -> Unit)?,
    content: @Composable ColumnScope.() -> Unit,
) {
    val c = TB.colors
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Scaffold(
            modifier = Modifier.fillMaxSize(),
            containerColor = c.bg,
            topBar = {
                TopAppBar(
                    title = { Text(title, style = TBType.title(22), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    navigationIcon = { IconButton(onClick = onDismiss) { Icon(Icons.Filled.Close, "Abbrechen") } },
                    actions = {
                        if (busy) CircularProgressIndicator(Modifier.size(24.dp).padding(end = 4.dp), strokeWidth = 2.dp)
                        else if (onConfirm != null) TextButton(onClick = onConfirm, enabled = confirmEnabled) { Text(confirmText) }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = c.bg),
                )
            },
        ) { padding ->
            Box(Modifier.fillMaxSize().padding(padding).imePadding(), contentAlignment = Alignment.TopCenter) {
                Column(
                    Modifier.widthIn(max = 640.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp), content = content,
                )
            }
        }
    }
}

/** Simple confirm dialog (iOS confirmationDialog / alert). */
@Composable
fun ConfirmDialog(title: String, message: String?, confirmText: String, destructive: Boolean = true, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = message?.let { { Text(it) } },
        confirmButton = {
            TextButton(onClick = { onDismiss(); onConfirm() }, colors = if (destructive) ButtonDefaults.textButtonColors(contentColor = TB.colors.negative) else ButtonDefaults.textButtonColors()) {
                Text(confirmText)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Abbrechen") } },
    )
}

@Composable
fun ErrorDialog(message: String?, title: String = "Fehler", onDismiss: () -> Unit) {
    if (message == null) return
    AlertDialog(onDismissRequest = onDismiss, title = { Text(title) }, text = { Text(message) }, confirmButton = { TextButton(onClick = onDismiss) { Text("OK") } })
}

/** Paper section card with a label header, for forms and detail lists. */
@Composable
fun FormSection(title: String?, modifier: Modifier = Modifier, footer: String? = null, content: @Composable ColumnScope.() -> Unit) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (title != null) TBLabel(title, Modifier.padding(start = 4.dp))
        PlainCard { Column(Modifier.padding(horizontal = 14.dp, vertical = 8.dp), content = content) }
        if (footer != null) Text(footer, style = TBType.text(12), color = TB.colors.mute, modifier = Modifier.padding(horizontal = 4.dp))
    }
}

@Composable
fun TBDivider(modifier: Modifier = Modifier) = HorizontalDivider(modifier, color = TB.colors.line)

@Suppress("unused")
private fun Modifier.paper() = this.background(androidx.compose.ui.graphics.Color.Transparent)
