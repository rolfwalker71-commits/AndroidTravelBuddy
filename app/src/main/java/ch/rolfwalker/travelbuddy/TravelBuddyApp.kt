package ch.rolfwalker.travelbuddy

import android.app.Application
import ch.rolfwalker.travelbuddy.data.AppModel
import org.osmdroid.config.Configuration

class TravelBuddyApp : Application() {
    override fun onCreate() {
        super.onCreate()
        AppModel.init(this)
        ch.rolfwalker.travelbuddy.data.Prefs.init(this)
        // osmdroid: own user agent and cache below the app files.
        Configuration.getInstance().apply {
            userAgentValue = "TravelBuddy-Android/${BuildConfig.VERSION_NAME}"
            osmdroidBasePath = filesDir.resolve("osmdroid")
            osmdroidTileCache = cacheDir.resolve("osmdroid-tiles")
        }
        // Widgets and the live notification follow every summary refresh.
        ch.rolfwalker.travelbuddy.data.SummarySync.onStored = { ctx ->
            ch.rolfwalker.travelbuddy.widget.Widgets.updateAll(ctx)
            ch.rolfwalker.travelbuddy.notify.LiveNotification.update(ctx)
        }
        ch.rolfwalker.travelbuddy.notify.SummaryWorker.schedule(this)
        // APP-INIT (features add here)
    }
}
