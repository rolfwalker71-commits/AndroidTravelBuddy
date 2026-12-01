package ch.rolfwalker.travelbuddy.update

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.provider.Settings as AndroidSettings
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.IntentCompat
import ch.rolfwalker.travelbuddy.BuildConfig
import ch.rolfwalker.travelbuddy.data.Prefs as Settings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * In-app update from GitHub releases (sideloaded app, no Play Store), adapted from androidHockey:
 * latest release → APK asset `AndroidTravelBuddy-<Version>-<Build>.apk` with a higher versionCode → download →
 * PackageInstaller session. Android asks the user to confirm the install (and once ever to allow installs from this app).
 * The check fails silently (e.g. while the repository is private): the state just stays "up to date".
 */
object Updater {
    data class Release(val tag: String, val name: String, val notes: String, val apkUrl: String, val versionCode: Long, val size: Long, val publishedAt: String?)

    sealed interface State {
        data object Idle : State
        data object Checking : State
        data object UpToDate : State
        data class Available(val release: Release) : State
        data class Downloading(val release: Release, val progress: Float) : State
        data class Installing(val release: Release) : State
        data class Failed(val message: String, val release: Release) : State
    }

    var state by mutableStateOf<State>(State.Idle)
        private set

    private val client by lazy {
        OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).build()
    }
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    val currentVersion get() = "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})"

    /** "AndroidTravelBuddy-1.1-2026120102.apk" or tag "v1.1-2026120102" → 2026120102 */
    private fun codeOf(s: String) = Regex("(\\d{10})").findAll(s).lastOrNull()?.value?.toLongOrNull()

    /** Checks at most every 6 h unless [force]. Never shows an error. */
    suspend fun check(force: Boolean = false) {
        if (state is State.Downloading || state is State.Installing || state is State.Checking) return
        val last = Settings.string("updateChecked")?.toLongOrNull() ?: 0
        if (!force && System.currentTimeMillis() - last < 6 * 3600_000 && state !is State.Idle) return
        val before = state
        state = State.Checking
        state = try {
            val r = latest()
            Settings.set("updateChecked", System.currentTimeMillis().toString())
            if (r != null && r.versionCode > BuildConfig.VERSION_CODE) State.Available(r) else State.UpToDate
        } catch (e: CancellationException) {
            state = before
            throw e
        } catch (e: Exception) {
            if (before is State.Available) before else State.UpToDate   // silent
        }
    }

    private suspend fun latest(): Release? = withContext(Dispatchers.IO) {
        val req = Request.Builder().url(BuildConfig.UPDATE_API)
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "travelbuddy-android-updater")
            .build()
        client.newCall(req).execute().use { r ->
            if (!r.isSuccessful) return@withContext null // no release yet, repository private, rate limit …
            val o = json.parseToJsonElement(r.body.string()).jsonObject
            val tag = o["tag_name"]?.jsonPrimitive?.contentOrNull ?: return@withContext null
            val assets = o["assets"]?.jsonArray?.map { it.jsonObject }.orEmpty()
            val asset = assets.firstOrNull { it["name"]?.jsonPrimitive?.contentOrNull?.let { n -> n.startsWith("AndroidTravelBuddy-") && n.endsWith(".apk") } == true }
                ?: assets.firstOrNull { it["name"]?.jsonPrimitive?.contentOrNull?.endsWith(".apk") == true }
                ?: return@withContext null
            val assetName = asset["name"]!!.jsonPrimitive.content
            Release(
                tag = tag,
                name = o["name"]?.jsonPrimitive?.contentOrNull?.ifBlank { null } ?: tag,
                notes = o["body"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                apkUrl = asset["browser_download_url"]?.jsonPrimitive?.contentOrNull ?: return@withContext null,
                versionCode = codeOf(assetName) ?: codeOf(tag) ?: return@withContext null,
                size = asset["size"]?.jsonPrimitive?.longOrNull ?: 0,
                publishedAt = o["published_at"]?.jsonPrimitive?.contentOrNull,
            )
        }
    }

    /** Android: "Install unknown apps" must be allowed for this app once. */
    fun canInstall(ctx: Context) = ctx.packageManager.canRequestPackageInstalls()

    fun openInstallPermission(ctx: Context) {
        ctx.startActivity(Intent(AndroidSettings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${ctx.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    suspend fun downloadAndInstall(ctx: Context, release: Release) {
        try {
            state = State.Downloading(release, 0f)
            val file = download(ctx, release)
            state = State.Installing(release)
            install(ctx, file)
        } catch (e: CancellationException) {
            state = State.Available(release)
            throw e
        } catch (e: Exception) {
            state = State.Failed(UpdateTexts.downloadFailed(e.message), release)
        }
    }

    private suspend fun download(ctx: Context, release: Release): File = withContext(Dispatchers.IO) {
        val dir = File(ctx.cacheDir, "updates").apply { mkdirs(); listFiles()?.forEach { it.delete() } }
        val file = File(dir, "update-${release.versionCode}.apk")
        val req = Request.Builder().url(release.apkUrl).header("User-Agent", "travelbuddy-android-updater").build()
        client.newCall(req).execute().use { r ->
            if (!r.isSuccessful) throw IllegalStateException("HTTP ${r.code}")
            val total = r.body.contentLength().takeIf { it > 0 } ?: release.size
            r.body.byteStream().use { input ->
                file.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    var done = 0L
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        done += n
                        if (total > 0) state = State.Downloading(release, (done.toFloat() / total).coerceIn(0f, 1f))
                    }
                }
            }
        }
        file
    }

    private suspend fun install(ctx: Context, apk: File) = withContext(Dispatchers.IO) {
        val installer = ctx.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(ctx.packageName)
            if (android.os.Build.VERSION.SDK_INT >= 31) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        val id = installer.createSession(params)
        installer.openSession(id).use { session ->
            session.openWrite("base.apk", 0, apk.length()).use { out -> apk.inputStream().use { it.copyTo(out) }; session.fsync(out) }
            val intent = Intent(ctx, InstallReceiver::class.java).setAction(InstallReceiver.ACTION)
            val pi = PendingIntent.getBroadcast(ctx, id, intent, PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            session.commit(pi.intentSender)
        }
    }

    internal fun onInstallResult(status: Int, message: String?) {
        val release = (state as? State.Installing)?.release
        state = when (status) {
            PackageInstaller.STATUS_SUCCESS -> State.UpToDate // the app is replaced and restarted by the system
            PackageInstaller.STATUS_FAILURE_ABORTED -> release?.let { State.Available(it) } ?: State.Idle
            PackageInstaller.STATUS_FAILURE_CONFLICT, PackageInstaller.STATUS_FAILURE_INCOMPATIBLE ->
                release?.let { State.Failed(UpdateTexts.conflict(), it) } ?: State.Idle
            else -> release?.let { State.Failed(UpdateTexts.installFailed(message), it) } ?: State.Idle
        }
    }
}

/** Receives the PackageInstaller status; asks the user to confirm when Android requires it. */
class InstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            val confirm = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java) ?: return
            context.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return
        }
        Updater.onInstallResult(status, intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE))
    }

    companion object {
        const val ACTION = "ch.rolfwalker.travelbuddy.INSTALL_RESULT"
    }
}
