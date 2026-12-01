package ch.rolfwalker.travelbuddy.notify

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import ch.rolfwalker.travelbuddy.MainActivity
import ch.rolfwalker.travelbuddy.R
import ch.rolfwalker.travelbuddy.api.ApiClient
import ch.rolfwalker.travelbuddy.core.*
import ch.rolfwalker.travelbuddy.data.AppModel
import ch.rolfwalker.travelbuddy.data.Prefs
import ch.rolfwalker.travelbuddy.data.SummarySync
import ch.rolfwalker.travelbuddy.data.TravelStore
import ch.rolfwalker.travelbuddy.widget.WSummary
import ch.rolfwalker.travelbuddy.widget.Widgets
import java.util.concurrent.TimeUnit

/**
 * Android counterpart of the iOS Live Activity: an ongoing, silent notification during an active trip with
 * the next event, its time and a countdown (chronometer). Fed by the `/v1/summary` cache.
 */
object LiveNotification {
    private const val CHANNEL = "trip.live"
    private const val ID = 4711

    fun ensureChannel(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        if (nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "Laufende Reise", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Zeigt während einer Reise das nächste Ereignis mit Countdown."
                setShowBadge(false)
            })
        }
    }

    fun canPost(context: Context): Boolean =
        android.os.Build.VERSION.SDK_INT < 33 || ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    /** Shows, updates or removes the notification according to the current summary. */
    fun update(context: Context) {
        val nm = NotificationManagerCompat.from(context)
        val s = WSummary.load(context)
        val next = s?.next()
        if (!Prefs.liveNotification || s == null || !s.isActive || next == null || AppModel.token == null || !canPost(context)) {
            nm.cancel(ID); return
        }
        ensureChannel(context)
        val catalog = TravelStore.bundledCatalog(context)
        val type = catalog.type(next.type)
        val at = next.instant(s.zone)
        val label = next.displayLabel ?: type?.startLabel?.takeIf { it.isNotEmpty() }
        val zoneLabel = next.timeText?.let { TripClock.timeLabel(it, if (next.dayRole == "end") next.endTz ?: next.startTz else next.startTz, s.trip?.timezone) }
        val line = listOfNotNull(label, next.shownDate?.let { TBDate.shortDay(it) }, zoneLabel).joinToString(" · ")
        val day = s.dayIndex?.let { "Tag $it" + (s.dayCount?.let { c -> " von $c" } ?: "") }
        val open = PendingIntent.getActivity(context, 1,
            Intent(Intent.ACTION_VIEW, Uri.parse(next.link), context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val b = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_ticket)
            .setColor(0xFFD8452B.toInt())
            .setContentTitle(next.title)
            .setContentText(line)
            .setSubText(listOfNotNull(s.trip?.title, day).joinToString(" · "))
            .setStyle(NotificationCompat.BigTextStyle().bigText(listOf(line, next.summary.take(3).joinToString("\n") { "${it.first}: ${it.second}" }).filter { it.isNotBlank() }.joinToString("\n")))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_EVENT)
            .setContentIntent(open)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setRequestPromotedOngoing(true)
        if (at != null && at > System.currentTimeMillis()) {
            b.setWhen(at).setShowWhen(true).setUsesChronometer(true).setChronometerCountDown(true)
            b.setShortCriticalText(CountdownText.short((at - AppClock.now()) / 1000.0))
        }
        runCatching { nm.notify(ID, b.build()) }
    }

    fun cancel(context: Context) = NotificationManagerCompat.from(context).cancel(ID)
}

/** Periodic refresh of `/v1/summary` for widgets and the live notification (every 30 minutes, with network). */
class SummaryWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val ctx = applicationContext
        val url = AppModel.baseURL ?: return Result.success()
        val token = AppModel.token ?: return Result.success()
        return try {
            SummarySync.store(ctx, ApiClient(url, token).summaryText())
            Result.success()
        } catch (e: Exception) {
            // Keep the cache; widgets still update their countdowns.
            Widgets.updateAll(ctx); LiveNotification.update(ctx)
            Result.success()
        }
    }

    companion object {
        fun schedule(context: Context) {
            val req = PeriodicWorkRequestBuilder<SummaryWorker>(30, TimeUnit.MINUTES)
                .setConstraints(androidx.work.Constraints.Builder().setRequiredNetworkType(androidx.work.NetworkType.CONNECTED).build())
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork("summary", ExistingPeriodicWorkPolicy.KEEP, req)
        }
    }
}
