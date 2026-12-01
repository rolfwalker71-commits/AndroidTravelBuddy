package ch.rolfwalker.travelbuddy

import android.app.Application
import ch.rolfwalker.travelbuddy.data.AppModel
import org.maplibre.android.MapLibre

class TravelBuddyApp : Application() {
    override fun onCreate() {
        super.onCreate()
        AppModel.init(this)
        ch.rolfwalker.travelbuddy.data.Prefs.init(this)
        // Maps: MapLibre with the OpenFreeMap vector style (no key needed).
        MapLibre.getInstance(this)
        // Widgets and the live notification follow every summary refresh.
        ch.rolfwalker.travelbuddy.data.SummarySync.onStored = { ctx ->
            ch.rolfwalker.travelbuddy.widget.Widgets.updateAll(ctx)
            ch.rolfwalker.travelbuddy.notify.LiveNotification.update(ctx)
        }
        ch.rolfwalker.travelbuddy.notify.SummaryWorker.schedule(this)
        // APP-INIT (features add here)
    }
}
