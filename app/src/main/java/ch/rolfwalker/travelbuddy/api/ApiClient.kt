package ch.rolfwalker.travelbuddy.api

import ch.rolfwalker.travelbuddy.core.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.serializer
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okio.BufferedSink
import okio.source
import java.io.IOException
import java.io.InputStream
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Error envelope of the API: `{ "error": { "code", "message" } }`. */
@Serializable
private data class ErrorEnvelope(val error: Body) {
    @Serializable data class Body(val code: String = "", val message: String = "")
}

sealed class ApiError(message: String) : Exception(message) {
    /** Server answered with an envelope (`message` is German, for people). */
    class Server(val httpStatus: Int, val errorCode: String, message: String) : ApiError(message)
    /** 401 with token: session invalid or revoked. */
    class Unauthorized(message: String) : ApiError(message)
    /** No connection / timeout / TLS. */
    class Network(detail: String) : ApiError("Der Server ist nicht erreichbar. $detail")
    class Decoding(detail: String) : ApiError("Die Antwort des Servers wurde nicht verstanden. Ist die Server-Adresse richtig?") { val detail = detail }
    class InvalidServerURL : ApiError("Die Server-Adresse ist ungültig. Beispiel: https://travelbuddy.example.ch")
    class UnexpectedStatus(val httpStatus: Int) : ApiError("Unerwartete Antwort des Servers (HTTP $httpStatus).")

    val code: String? get() = when (this) { is Server -> errorCode; is Unauthorized -> "unauthorized"; else -> null }
    val status: Int? get() = when (this) { is Server -> httpStatus; is UnexpectedStatus -> httpStatus; is Unauthorized -> 401; else -> null }
}

/** Text for the UI. */
val Throwable.userMessage: String get() = message ?: toString()

/** Missing connection (for "Du bist offline" on writes). */
val Throwable.isOffline: Boolean get() = this is ApiError.Network

val Throwable.isCancellation: Boolean get() = this is CancellationException

/** Message for writes: clear hint without network. */
val Throwable.writeMessage: String
    get() = if (isOffline) "Du bist offline. Änderungen sind nur mit Verbindung zum Server möglich. Versuche es erneut, sobald du wieder online bist."
    else userMessage

/** Normalizes and checks the server address entered by the user. */
object ServerURL {
    /** `https://…` always; `http://` only for local development (localhost, LAN, emulator host, `*.local`, `*.test`). */
    fun normalize(input: String): String? {
        var text = input.trim()
        if (text.isEmpty()) return null
        if (!text.contains("://")) text = (if (isLocalHost(hostPart(text))) "http://" else "https://") + text
        text = text.trimEnd('/')
        val url = text.toHttpUrlOrNull() ?: return null
        if (url.host.isEmpty()) return null
        if (url.scheme != "https" && !(url.scheme == "http" && isLocalHost(url.host))) return null
        return url.newBuilder().query(null).fragment(null).build().toString().trimEnd('/')
    }

    fun isLocalHost(host: String): Boolean {
        val h = host.lowercase().trim('[', ']')
        if (h == "localhost" || h == "127.0.0.1" || h == "::1" || h == "10.0.2.2") return true
        if (h.endsWith(".local") || h.endsWith(".localhost") || h.endsWith(".test")) return true
        // Private LAN addresses (home server)
        val p = h.split(".").mapNotNull { it.toIntOrNull() }
        if (p.size == 4) {
            if (p[0] == 10 || (p[0] == 192 && p[1] == 168) || (p[0] == 172 && p[1] in 16..31)) return true
        }
        return false
    }

    private fun hostPart(text: String): String {
        var host = text.substringBefore("/")
        if (host.startsWith("[")) return host.substringAfter("[").substringBefore("]")
        if (host.count { it == ':' } == 1) host = host.substringBefore(":")
        return host
    }
}

/** Only paths under `/v1/media/` of the own server. The bearer token must never go to a foreign host. */
object MediaPath {
    fun isValid(path: String): Boolean {
        if (!path.startsWith("/v1/media/") || path.startsWith("//")) return false
        if (path.contains("..") || path.contains("\\") || path.contains("://") || path.contains("@")) return false
        return path.none { it.isISOControl() || it == ' ' }
    }
}

data class RawFile(val data: ByteArray, val contentType: String?, val filename: String?)

/**
 * Thin client for `/v1` of the TravelBuddy server (bearer token, JSON, error envelope). Port of iOS `APIClient`.
 * A new client is created on login/logout.
 */
class ApiClient(val baseURL: String, private val token: String?, private val onUnauthorized: (() -> Unit)? = null) {

    companion object {
        val http: OkHttpClient by lazy {
            OkHttpClient.Builder().connectTimeout(20, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).writeTimeout(60, TimeUnit.SECONDS).build()
        }
        val longHttp: OkHttpClient by lazy {
            http.newBuilder().readTimeout(300, TimeUnit.SECONDS).writeTimeout(300, TimeUnit.SECONDS).callTimeout(300, TimeUnit.SECONDS).build()
        }
        private val JSON_TYPE = "application/json; charset=utf-8".toMediaType()

        suspend fun login(baseURL: String, username: String, password: String, deviceName: String?, platform: String?): LoginResponse =
            ApiClient(baseURL, null).send("POST", "/v1/auth/login", body = TBJson.encodeToJsonElement(LoginRequest.serializer(), LoginRequest(username, password, deviceName, platform)))

        suspend fun version(baseURL: String): ServerVersion = ApiClient(baseURL, null).version()

        private fun describe(e: IOException): String = when (e) {
            is UnknownHostException -> "Der Servername wurde nicht gefunden."
            is SocketTimeoutException -> "Zeitüberschreitung."
            is ConnectException -> "Verbindung zum Server abgelehnt."
            is SSLException -> "Die sichere Verbindung (HTTPS) ist fehlgeschlagen."
            else -> "Netzwerkfehler (${e.javaClass.simpleName})."
        }
    }

    // MARK: Transport

    private fun url(path: String, query: Map<String, String?> = emptyMap()): HttpUrl {
        val u = (baseURL + path).toHttpUrlOrNull() ?: throw ApiError.InvalidServerURL()
        val b = u.newBuilder()
        query.forEach { (k, v) -> if (v != null) b.addQueryParameter(k, v) }
        return b.build()
    }

    private fun request(method: String, path: String, query: Map<String, String?> = emptyMap(), body: RequestBody? = null, accept: String = "application/json"): Request {
        val b = Request.Builder().url(url(path, query)).header("Accept", accept)
        token?.let { b.header("Authorization", "Bearer $it") }
        val needsBody = method == "POST" || method == "PUT" || method == "PATCH"
        b.method(method, body ?: if (needsBody) "{}".toRequestBody(JSON_TYPE) else null)
        return b.build()
    }

    private suspend fun execute(req: Request, long: Boolean = false): Response {
        val call = (if (long) longHttp else http).newCall(req)
        val response: Response = try {
            suspendCancellableCoroutine<Response> { cont ->
                cont.invokeOnCancellation { call.cancel() }
                call.enqueue(object : Callback {
                    override fun onFailure(call: Call, e: IOException) { if (!cont.isCancelled) cont.resumeWithException(e) }
                    override fun onResponse(call: Call, response: Response) { cont.resume(response) }
                })
            }
        } catch (e: IOException) {
            throw ApiError.Network(describe(e))
        }
        if (!response.isSuccessful) {
            val text = withContext(Dispatchers.IO) { response.body.string() }
            response.close()
            val env = runCatching { TBJson.decodeFromString(ErrorEnvelope.serializer(), text) }.getOrNull()
            if (response.code == 401 && token != null) {
                onUnauthorized?.invoke()
                throw ApiError.Unauthorized(env?.error?.message ?: "Bitte erneut anmelden.")
            }
            if (env == null) throw ApiError.UnexpectedStatus(response.code)
            throw ApiError.Server(response.code, env.error.code, env.error.message)
        }
        return response
    }

    private suspend fun text(req: Request, long: Boolean = false): String {
        val r = execute(req, long)
        return withContext(Dispatchers.IO) { r.use { it.body.string() } }
    }

    suspend fun <T> send(method: String, path: String, serializer: KSerializer<T>, query: Map<String, String?> = emptyMap(),
                         body: JsonElement? = null, long: Boolean = false): T {
        val rb = body?.let { TBJsonNulls.encodeToString(JsonElement.serializer(), it).toRequestBody(JSON_TYPE) }
        val t = text(request(method, path, query, rb), long)
        return try { TBJson.decodeFromString(serializer, t) } catch (e: Exception) { throw ApiError.Decoding(e.toString()) }
    }

    suspend inline fun <reified T> send(method: String, path: String, query: Map<String, String?> = emptyMap(), body: JsonElement? = null, long: Boolean = false): T =
        send(method, path, serializer<T>(), query, body, long)

    suspend fun sendVoid(method: String, path: String, body: JsonElement? = null) {
        val rb = body?.let { TBJsonNulls.encodeToString(JsonElement.serializer(), it).toRequestBody(JSON_TYPE) }
        execute(request(method, path, body = rb)).close()
    }

    suspend fun rawData(path: String, query: Map<String, String?> = emptyMap(), accept: String = "*/*"): RawFile {
        val r = execute(request("GET", path, query, accept = accept), long = true)
        return withContext(Dispatchers.IO) {
            r.use { RawFile(it.body.bytes(), it.header("Content-Type"), filename(it.header("Content-Disposition"))) }
        }
    }

    private fun filename(header: String?): String? {
        header ?: return null
        header.substringAfter("filename*=UTF-8''", "").takeIf { it.isNotEmpty() }?.substringBefore(";")?.let {
            return runCatching { java.net.URLDecoder.decode(it, "UTF-8") }.getOrNull()?.takeIf { s -> s.isNotEmpty() }
        }
        val i = header.indexOf("filename=\"")
        if (i >= 0) return header.substring(i + 10).substringBefore("\"")
        return null
    }

    private inline fun <reified T> enc(v: T): JsonElement = TBJson.encodeToJsonElement(serializer<T>(), v)

    // MARK: Login, version

    suspend fun me(): User = send<MeResponse>("GET", "/v1/me").user
    suspend fun logout() = sendVoid("POST", "/v1/auth/logout")
    suspend fun version(): ServerVersion = send("GET", "/v1/version")

    // MARK: Catalog

    suspend fun eventTypesText(): String = String(rawData("/v1/meta/event-types", accept = "application/json").data)
    suspend fun airports(q: String): List<Airport> = send<AirportsResponse>("GET", "/v1/meta/airports", mapOf("q" to q)).airports
    suspend fun timezone(lat: Double, lon: Double): String = send<TimezoneResponse>("GET", "/v1/meta/timezone", mapOf("lat" to lat.toString(), "lon" to lon.toString())).tz

    // MARK: Trips

    suspend fun trips(): List<TripSummary> = send<TripListResponse>("GET", "/v1/trips").trips
    suspend fun trip(id: Int): TripDetail = send("GET", "/v1/trips/$id")
    suspend fun createTrip(body: CreateTripRequest): TripDetail = send("POST", "/v1/trips", body = enc(body))
    /** Partial change (PATCH); empty fields are sent explicitly as `null`. */
    suspend fun updateTrip(id: Int, body: JsonObject): TripDetail = send("PATCH", "/v1/trips/$id", body = body)
    suspend fun deleteTrip(id: Int, withLedger: Boolean = false) {
        execute(request("DELETE", "/v1/trips/$id", if (withLedger) mapOf("withLedger" to "1") else emptyMap())).close()
    }
    suspend fun addTraveler(tripID: Int, input: TravelerInput): TripDetail = send("POST", "/v1/trips/$tripID/travelers", body = enc(input))
    suspend fun removeTraveler(tripID: Int, travelerID: Int): TripDetail = send("DELETE", "/v1/trips/$tripID/travelers/$travelerID")
    suspend fun rotateTravelerShare(tripID: Int, travelerID: Int): TripDetail = send("POST", "/v1/trips/$tripID/travelers/$travelerID/share/rotate")
    suspend fun revokeTravelerShare(tripID: Int, travelerID: Int): TripDetail = send("POST", "/v1/trips/$tripID/travelers/$travelerID/share/revoke")
    suspend fun userDirectory(): List<DirectoryUser> = send<UserDirectoryResponse>("GET", "/v1/users/directory").users
    suspend fun tripICS(tripID: Int): RawFile = rawData("/v1/trips/$tripID/ics", accept = "text/calendar")

    // MARK: Events

    suspend fun createEvent(tripID: Int, body: JsonObject): TripDetail = send("POST", "/v1/trips/$tripID/events", body = body)
    suspend fun updateEvent(tripID: Int, eventID: Int, body: JsonObject): TripDetail = send("PATCH", "/v1/trips/$tripID/events/$eventID", body = body)
    suspend fun deleteEvent(tripID: Int, eventID: Int): TripDetail = send("DELETE", "/v1/trips/$tripID/events/$eventID")
    suspend fun confirmEvent(tripID: Int, eventID: Int): TripDetail = send("POST", "/v1/trips/$tripID/events/$eventID/confirm", body = JsonObject(emptyMap()))
    suspend fun mergeEvent(tripID: Int, eventID: Int, into: Int): TripDetail =
        send("POST", "/v1/trips/$tripID/events/$eventID/merge", body = JsonObject(mapOf("intoEventId" to JsonPrimitive(into))))
    suspend fun geocodeEvent(tripID: Int, eventID: Int): TripDetail = send("POST", "/v1/trips/$tripID/events/$eventID/geocode", body = JsonObject(emptyMap()), long = true)
    suspend fun attachDocument(tripID: Int, eventID: Int, documentID: Int) =
        sendVoid("POST", "/v1/trips/$tripID/events/$eventID/documents", JsonObject(mapOf("documentId" to JsonPrimitive(documentID))))
    suspend fun detachDocument(tripID: Int, eventID: Int, documentID: Int) = sendVoid("DELETE", "/v1/trips/$tripID/events/$eventID/documents/$documentID")
    suspend fun addComment(tripID: Int, eventID: Int, body: String): TripComment =
        send<TripCommentResponse>("POST", "/v1/trips/$tripID/events/$eventID/comments", body = JsonObject(mapOf("body" to JsonPrimitive(body)))).comment
    suspend fun deleteComment(tripID: Int, eventID: Int, commentID: Int) = sendVoid("DELETE", "/v1/trips/$tripID/events/$eventID/comments/$commentID")

    // MARK: Today

    suspend fun today(date: String?, tz: String?): TodayResponse = send("GET", "/v1/today", mapOf("date" to date, "tz" to tz))
    suspend fun day(tripID: Int, date: String): TodayResponse = send("GET", "/v1/trips/$tripID/day/$date")
    suspend fun summaryText(tripID: Int? = null): String =
        String(rawData("/v1/summary", tripID?.let { mapOf("tripId" to it.toString()) } ?: emptyMap(), accept = "application/json").data)

    // MARK: Documents

    suspend fun inbox(): InboxResponse = send("GET", "/v1/inbox")
    suspend fun tripDocuments(tripID: Int): List<TBDocument> = send<DocumentListResponse>("GET", "/v1/trips/$tripID/documents").documents
    suspend fun document(id: Int): TBDocument = decodeDocument(text(request("GET", "/v1/documents/$id")))
    suspend fun documentFile(id: Int): RawFile = rawData("/v1/documents/$id/file")
    suspend fun documentThumbnail(id: Int): ByteArray = rawData("/v1/documents/$id/thumbnail", accept = "image/*").data
    suspend fun analyzeDocument(id: Int): TBDocument = decodeDocument(text(request("POST", "/v1/documents/$id/analyze"), long = true))
    suspend fun deleteDocument(id: Int) = sendVoid("DELETE", "/v1/documents/$id")
    suspend fun adoptTrip(documentID: Int, body: JsonObject = JsonObject(emptyMap())): JsonElement =
        send("POST", "/v1/documents/$documentID/adopt-trip", body = body, long = true)

    private fun decodeDocument(text: String): TBDocument =
        runCatching { TBJson.decodeFromString(DocumentResponse.serializer(), text).document }.getOrNull()
            ?: try { TBJson.decodeFromString(TBDocument.serializer(), text) } catch (e: Exception) { throw ApiError.Decoding(e.toString()) }

    /**
     * Uploads a file (multipart). [tripID] null = "Einwurf" without trip (share menu, `POST /v1/documents`).
     * [progress] reports 0…1.
     */
    suspend fun uploadDocument(tripID: Int?, eventID: Int?, open: () -> InputStream, length: Long, fileName: String, contentType: String,
                               progress: (Float) -> Unit = {}): TBDocument {
        val safe = fileName.replace("\"", "_").replace("\r", "").replace("\n", "")
        val fileBody = object : RequestBody() {
            override fun contentType(): MediaType = contentType.toMediaType()
            override fun contentLength(): Long = length
            override fun writeTo(sink: BufferedSink) {
                open().source().use { src ->
                    var total = 0L
                    val buf = okio.Buffer()
                    while (true) {
                        val n = src.read(buf, 256 * 1024)
                        if (n == -1L) break
                        sink.write(buf, n)
                        total += n
                        if (length > 0) progress((total.toFloat() / length).coerceAtMost(1f))
                    }
                }
            }
        }
        val mb = MultipartBody.Builder().setType(MultipartBody.FORM)
        if (eventID != null) mb.addFormDataPart("eventId", eventID.toString())
        mb.addFormDataPart("file", safe, fileBody)
        val path = if (tripID != null) "/v1/trips/$tripID/documents" else "/v1/documents"
        val t = text(request("POST", path, body = mb.build()), long = true)
        progress(1f)
        return decodeDocument(t)
    }

    suspend fun mediaImage(path: String): ByteArray {
        if (!MediaPath.isValid(path)) throw ApiError.InvalidServerURL()
        val p = path.substringBefore("?")
        val q = path.substringAfter("?", "").split("&").filter { it.contains("=") }.associate { it.substringBefore("=") to it.substringAfter("=") }
        return rawData(p, q, accept = "image/*").data
    }

    /** `PUT /v1/media/:kind/:ownerId` (own image). */
    suspend fun uploadImage(kind: String, ownerId: Int, bytes: ByteArray, contentType: String) {
        val mb = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("file", "bild." + (contentType.substringAfter("/").replace("jpeg", "jpg")), bytes.toRequestBody(contentType.toMediaType()))
        execute(request("PUT", "/v1/media/$kind/$ownerId", body = mb.build()), long = true).close()
    }

    suspend fun regenerateImage(kind: String, ownerId: Int, extra: String?) =
        execute(request("POST", "/v1/media/$kind/$ownerId/regenerate",
            body = TBJsonNulls.encodeToString(JsonElement.serializer(), JsonObject(if (extra.isNullOrBlank()) emptyMap() else mapOf("extra" to JsonPrimitive(extra)))).toRequestBody(JSON_TYPE)), long = true).close()

    suspend fun deleteImage(kind: String, ownerId: Int) = sendVoid("DELETE", "/v1/media/$kind/$ownerId")

    // MARK: Ledger

    suspend fun ledger(id: Int): LedgerOverview = send("GET", "/v1/ledgers/$id")
    suspend fun expenses(ledgerID: Int): List<Expense> = send<ExpenseListResponse>("GET", "/v1/ledgers/$ledgerID/expenses").expenses
    suspend fun settlements(ledgerID: Int): List<Settlement> = send<SettlementListResponse>("GET", "/v1/ledgers/$ledgerID/settlements").settlements
    suspend fun createExpense(ledgerID: Int, body: JsonObject): Expense = send<ExpenseResponse>("POST", "/v1/ledgers/$ledgerID/expenses", body = body).expense
    suspend fun updateExpense(ledgerID: Int, expenseID: Int, body: JsonObject): Expense =
        send<ExpenseResponse>("PATCH", "/v1/ledgers/$ledgerID/expenses/$expenseID", body = JsonObject(body - "preSettled")).expense
    suspend fun deleteExpense(ledgerID: Int, expenseID: Int) = sendVoid("DELETE", "/v1/ledgers/$ledgerID/expenses/$expenseID")
    suspend fun createSettlement(ledgerID: Int, body: SettlementBody): Settlement =
        send<SettlementResponse>("POST", "/v1/ledgers/$ledgerID/settlements", body = enc(body)).settlement
    suspend fun deleteSettlement(ledgerID: Int, settlementID: Int) = sendVoid("DELETE", "/v1/ledgers/$ledgerID/settlements/$settlementID")
    suspend fun addMember(ledgerID: Int, displayName: String): Member = send<MemberResponse>("POST", "/v1/ledgers/$ledgerID/members", body = enc(AddMemberRequest(displayName))).member
    suspend fun removeMember(ledgerID: Int, memberID: Int) = sendVoid("DELETE", "/v1/ledgers/$ledgerID/members/$memberID")
    suspend fun fxRate(from: String, to: String, date: String?): FxRate = send("GET", "/v1/fx", mapOf("from" to from, "to" to to, "date" to date))

    // MARK: Account

    suspend fun registerDevice(appVersion: String) = sendVoid("PUT", "/v1/devices/current",
        JsonObject(mapOf("apnsToken" to kotlinx.serialization.json.JsonNull, "environment" to JsonPrimitive("production"),
            "appVersion" to JsonPrimitive(appVersion), "platform" to JsonPrimitive("android"))))
    suspend fun notificationPrefs(): NotificationPrefs = NotificationPrefs(send<NotificationPrefsResponse>("GET", "/v1/me/notification-prefs").prefs)
    suspend fun updateNotificationPrefs(patch: JsonObject): NotificationPrefs =
        NotificationPrefs(send<NotificationPrefsResponse>("PUT", "/v1/me/notification-prefs", body = patch).prefs)
    suspend fun devices(): List<UserDevice> = send<UserDevicesResponse>("GET", "/v1/me/devices").devices
    suspend fun revokeDevice(id: Int) = sendVoid("DELETE", "/v1/me/devices/$id")
    suspend fun changePassword(current: String, new: String) = sendVoid("POST", "/v1/me/password", enc(ChangePasswordRequest(current, new)))
}
