package ch.rolfwalker.travelbuddy.data

import android.content.Context
import android.os.Build
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import ch.rolfwalker.travelbuddy.BuildConfig
import ch.rolfwalker.travelbuddy.api.ApiClient
import ch.rolfwalker.travelbuddy.api.ApiError
import ch.rolfwalker.travelbuddy.api.ServerURL
import ch.rolfwalker.travelbuddy.api.userMessage
import ch.rolfwalker.travelbuddy.core.ServerVersion
import ch.rolfwalker.travelbuddy.core.TBJson
import ch.rolfwalker.travelbuddy.core.User
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Session of the app: server address, login, token. Creates the [TravelStore] after login. Port of iOS `AppModel`.
 * Token, server URL and the cached user live in private SharedPreferences (excluded from backup).
 */
object AppModel {
    enum class Phase { LAUNCHING, SIGNED_OUT, SIGNED_IN }

    var phase by mutableStateOf(Phase.LAUNCHING); private set
    var user: User? by mutableStateOf(null); private set
    var store: TravelStore? by mutableStateOf(null); private set
    var serverVersion: ServerVersion? by mutableStateOf(null); private set
    /** Hint on the login page (e.g. "Sitzung abgelaufen"). */
    var notice: String? by mutableStateOf(null)
    var serverURLText: String by mutableStateOf(""); private set

    private lateinit var app: Context
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val prefs by lazy { app.getSharedPreferences("session", Context.MODE_PRIVATE) }

    val appVersion: String get() = BuildConfig.VERSION_NAME
    val appBuild: String get() = BuildConfig.VERSION_CODE.toString()
    val deviceName: String get() = listOf(Build.MANUFACTURER.replaceFirstChar { it.uppercase() }, Build.MODEL).distinct().joinToString(" ")

    val token: String? get() = prefs.getString("token", null)
    val baseURL: String? get() = prefs.getString("serverURL", null)

    fun init(context: Context) {
        if (::app.isInitialized) return
        app = context.applicationContext
        serverURLText = prefs.getString("serverURL", null) ?: if (BuildConfig.DEBUG) "http://10.0.2.2:7780" else ""
    }

    // MARK: Start

    suspend fun restore() {
        if (phase != Phase.LAUNCHING) return
        val url = baseURL
        val tok = token
        if (url == null || tok == null) { phase = Phase.SIGNED_OUT; return }
        serverURLText = url
        val api = makeAPI(url, tok)
        prefs.getString("cachedUser", null)?.let { runCatching { TBJson.decodeFromString(User.serializer(), it) }.getOrNull() }?.let {
            // Show immediately; without network the app stays usable with the cache.
            beginSession(api, it, url)
        }
        try {
            val fresh = api.me()
            remember(fresh)
            if (phase != Phase.SIGNED_IN) beginSession(api, fresh, url) else user = fresh
        } catch (e: ApiError.Unauthorized) {
            return
        } catch (e: Exception) {
            if (phase != Phase.SIGNED_IN) { phase = Phase.SIGNED_OUT; notice = e.userMessage }
        }
        loadServerVersion()
    }

    suspend fun login(serverInput: String, username: String, password: String) {
        val url = ServerURL.normalize(serverInput) ?: throw ApiError.InvalidServerURL()
        val response = ApiClient.login(url, username.trim(), password, "$deviceName (Android)", null)
        prefs.edit().putString("token", response.token).putString("serverURL", url).apply()
        serverURLText = url
        remember(response.user)
        notice = null
        beginSession(makeAPI(url, response.token), response.user, url)
        loadServerVersion()
    }

    suspend fun logout() {
        store?.api?.let { runCatching { it.logout() } }
        endSession(null)
    }

    private fun makeAPI(url: String, token: String) = ApiClient(url, token) {
        scope.launch { handleUnauthorized() }
    }

    private fun beginSession(api: ApiClient, user: User, url: String) {
        store?.close()
        this.user = user
        val host = runCatching { java.net.URI(url).host }.getOrNull() ?: "server"
        val s = TravelStore(app, api, user, OfflineStore(app.filesDir, "$host-${user.id}"))
        s.onSummary = { SummarySync.store(app, it) }
        store = s
        phase = Phase.SIGNED_IN
        scope.launch { runCatching { api.registerDevice(appVersion) } }
    }

    private fun handleUnauthorized() {
        if (phase == Phase.SIGNED_OUT) return
        endSession("Deine Sitzung ist abgelaufen oder wurde beendet. Bitte melde dich erneut an.")
    }

    private fun endSession(notice: String?) {
        prefs.edit().remove("token").remove("cachedUser").apply()
        store?.clearLocalData()
        store?.close()
        SummarySync.clear(app)
        store = null
        user = null
        this.notice = notice
        phase = Phase.SIGNED_OUT
    }

    private fun remember(user: User) {
        prefs.edit().putString("cachedUser", TBJson.encodeToString(User.serializer(), user)).apply()
    }

    suspend fun loadServerVersion() {
        val url = ServerURL.normalize(serverURLText) ?: return
        serverVersion = runCatching { ApiClient.version(url) }.getOrNull()
    }
}

/** Widget cache: raw `/v1/summary` JSON plus fetch time. Widgets read it; the app refreshes it. */
object SummarySync {
    private const val PREFS = "summary"

    fun store(context: Context, json: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString("json", json).putLong("fetchedAt", System.currentTimeMillis()).apply()
        onStored?.invoke(context)
    }

    fun load(context: Context): Pair<String, Long>? {
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val json = p.getString("json", null) ?: return null
        return json to p.getLong("fetchedAt", 0)
    }

    fun clear(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().clear().apply()
        onStored?.invoke(context)
    }

    /** Hook for the widgets (set in the Application). */
    var onStored: ((Context) -> Unit)? = null
}
