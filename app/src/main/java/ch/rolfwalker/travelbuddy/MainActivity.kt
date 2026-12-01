package ch.rolfwalker.travelbuddy

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import ch.rolfwalker.travelbuddy.core.AppDestination
import ch.rolfwalker.travelbuddy.ui.AppRoot
import ch.rolfwalker.travelbuddy.ui.DeepLinkInbox
import ch.rolfwalker.travelbuddy.ui.theme.TravelBuddyTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        handle(intent)
        setContent { TravelBuddyTheme { AppRoot() } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handle(intent)
    }

    /** Deep links (`travelbuddy://…`) from links, widgets and notifications. */
    private fun handle(intent: Intent?) {
        intent ?: return
        val link = intent.dataString ?: intent.getStringExtra(EXTRA_LINK)
        AppDestination.parse(link)?.let { DeepLinkInbox.submit(it) }
        // INTENT-HANDLERS (features add here)
    }

    companion object {
        const val EXTRA_LINK = "travelbuddy.link"
    }
}
