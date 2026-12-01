package ch.rolfwalker.travelbuddy.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.CreditCard
import androidx.compose.material.icons.filled.Luggage
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.material.icons.outlined.AccountCircle
import androidx.compose.material.icons.outlined.CreditCard
import androidx.compose.material.icons.outlined.Luggage
import androidx.compose.material.icons.outlined.WbSunny
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import ch.rolfwalker.travelbuddy.core.AppDestination
import ch.rolfwalker.travelbuddy.data.AppModel
import ch.rolfwalker.travelbuddy.data.TravelStore
import ch.rolfwalker.travelbuddy.features.account.*
import ch.rolfwalker.travelbuddy.features.documents.DocumentDetailScreen
import ch.rolfwalker.travelbuddy.features.documents.DocumentsScreen
import ch.rolfwalker.travelbuddy.features.documents.ReviewScreen
import ch.rolfwalker.travelbuddy.features.events.EventDetailScreen
import ch.rolfwalker.travelbuddy.features.ledger.LedgerRootScreen
import ch.rolfwalker.travelbuddy.features.maps.TripMapScreen
import ch.rolfwalker.travelbuddy.features.today.TodayScreen
import ch.rolfwalker.travelbuddy.features.trips.ParticipantsScreen
import ch.rolfwalker.travelbuddy.features.trips.PlanScreen
import ch.rolfwalker.travelbuddy.features.trips.TripListScreen
import ch.rolfwalker.travelbuddy.ui.components.LocalSnackbar
import ch.rolfwalker.travelbuddy.ui.theme.TB
import ch.rolfwalker.travelbuddy.ui.theme.TBType
import kotlinx.coroutines.delay

/** The signed-in store, available to every screen. */
val LocalStore = staticCompositionLocalOf<TravelStore> { error("Kein Store") }

/** Pending deep link (from intents: links, widgets, notifications, share). Consumed by the main view. */
object DeepLinkInbox {
    var pending by mutableStateOf<AppDestination?>(null)
    fun submit(d: AppDestination) { pending = d }
}

/** Root: launching, login or main view. */
@Composable
fun AppRoot() {
    LaunchedEffect(Unit) { AppModel.restore() }
    AnimatedContent(AppModel.phase, transitionSpec = { fadeIn() togetherWith fadeOut() }, label = "phase") { phase ->
        when (phase) {
            AppModel.Phase.LAUNCHING -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    CircularProgressIndicator()
                    Text("TravelBuddy startet …", style = TBType.text(16), color = TB.colors.mute)
                }
            }
            AppModel.Phase.SIGNED_OUT -> LoginScreen()
            AppModel.Phase.SIGNED_IN -> AppModel.store?.let { store -> key(store) { MainView(store) } }
        }
    }
}

/** Root after login: tabs (Heute only during an active trip), stacks, refresh on foreground, deep links. */
@Composable
fun MainView(store: TravelStore) {
    val snackbar = remember { SnackbarHostState() }
    val lifecycle = LocalLifecycleOwner.current
    var didInitialRoute by remember { mutableStateOf(false) }
    var openedByLink by remember { mutableStateOf(DeepLinkInbox.pending != null) }
    var lastRefresh by remember { mutableLongStateOf(0L) }

    LaunchedEffect(store) {
        if (!openedByLink) Router.reset()
        store.refreshCatalog()
        store.refreshAll()
        lastRefresh = System.currentTimeMillis()
        if (!didInitialRoute) {
            didInitialRoute = true
            if (!openedByLink && DeepLinkInbox.pending == null) Router.tab = if (store.activeTrip != null) Tab.TODAY else Tab.TRIPS
        }
    }
    // Back to the foreground after more than 30 s: refresh.
    LaunchedEffect(lifecycle) {
        lifecycle.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            if (System.currentTimeMillis() - lastRefresh > 30_000 && lastRefresh > 0) {
                lastRefresh = System.currentTimeMillis()
                store.refreshAll()
            }
            // Today countdown and next event stay current while visible.
            while (true) {
                delay(60_000)
                if (store.activeTrip != null) store.refreshToday()
            }
        }
    }
    val pending = DeepLinkInbox.pending
    LaunchedEffect(pending) {
        val d = pending ?: return@LaunchedEffect
        DeepLinkInbox.pending = null
        openedByLink = true
        Router.open(d, store.activeTrip != null)
        when (d) {
            is AppDestination.TripDest -> store.refreshDetail(d.id)
            is AppDestination.EventDest -> store.refreshDetail(d.tripID)
            else -> {}
        }
    }

    val hasActive = store.activeTrip != null
    // Live notification during a trip needs the notification permission (Android 13+); ask once.
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val permission = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) {
        ch.rolfwalker.travelbuddy.notify.LiveNotification.update(ctx)
    }
    LaunchedEffect(hasActive) {
        if (hasActive && android.os.Build.VERSION.SDK_INT >= 33 && ch.rolfwalker.travelbuddy.data.Prefs.liveNotification &&
            !ch.rolfwalker.travelbuddy.notify.LiveNotification.canPost(ctx) && ch.rolfwalker.travelbuddy.data.Prefs.string("askedNotifications") == null) {
            ch.rolfwalker.travelbuddy.data.Prefs.set("askedNotifications", "1")
            permission.launch(android.Manifest.permission.POST_NOTIFICATIONS)
        }
    }
    if (!hasActive && Router.tab == Tab.TODAY) Router.tab = Tab.TRIPS
    val tabs = buildList { if (hasActive) add(Tab.TODAY); add(Tab.TRIPS); add(Tab.LEDGER); add(Tab.ACCOUNT) }

    BackHandler(enabled = Router.stack().isNotEmpty()) { Router.pop() }

    CompositionLocalProvider(LocalStore provides store, LocalSnackbar provides snackbar) {
        Scaffold(
            containerColor = TB.colors.bg,
            snackbarHost = { SnackbarHost(snackbar) },
            bottomBar = {
                NavigationBar(containerColor = TB.colors.surface) {
                    tabs.forEach { t ->
                        val selected = Router.tab == t
                        NavigationBarItem(
                            selected = selected, onClick = { Router.select(t) },
                            icon = { Icon(icon(t, selected), null) }, label = { Text(t.title) },
                        )
                    }
                }
            },
        ) { padding ->
            Box(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding)) {
                val route = Router.top
                AnimatedContent(Router.tab to route, transitionSpec = { fadeIn() togetherWith fadeOut() }, label = "route") { (tab, r) ->
                    if (r == null) TabRoot(tab) else RouteView(r)
                }
            }
        }
    }
}

private fun icon(t: Tab, selected: Boolean): ImageVector = when (t) {
    Tab.TODAY -> if (selected) Icons.Filled.WbSunny else Icons.Outlined.WbSunny
    Tab.TRIPS -> if (selected) Icons.Filled.Luggage else Icons.Outlined.Luggage
    Tab.LEDGER -> if (selected) Icons.Filled.CreditCard else Icons.Outlined.CreditCard
    Tab.ACCOUNT -> if (selected) Icons.Filled.AccountCircle else Icons.Outlined.AccountCircle
}

@Composable
private fun TabRoot(tab: Tab) = when (tab) {
    Tab.TODAY -> TodayScreen()
    Tab.TRIPS -> TripListScreen()
    Tab.LEDGER -> LedgerRootScreen()
    Tab.ACCOUNT -> AccountScreen()
}

/** Targets within the navigation stacks. */
@Composable
fun RouteView(route: Route) = when (route) {
    is Route.Trip -> PlanScreen(route.id)
    is Route.Event -> EventDetailScreen(route.tripID, route.eventID, route.action)
    is Route.Map -> TripMapScreen(route.tripID, route.initialDay)
    is Route.Documents -> DocumentsScreen(route.tripID)
    is Route.Participants -> ParticipantsScreen(route.tripID)
    is Route.Document -> DocumentDetailScreen(route.id, route.tripID)
    is Route.Ledger -> LedgerRootScreen()
    Route.Review -> ReviewScreen()
    Route.Devices -> DevicesScreen()
    Route.Notifications -> NotificationsScreen()
    Route.Password -> PasswordScreen()
    Route.Help -> HelpScreen()
}
