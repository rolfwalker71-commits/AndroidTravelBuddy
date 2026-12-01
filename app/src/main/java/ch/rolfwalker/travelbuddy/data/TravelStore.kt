package ch.rolfwalker.travelbuddy.data

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import ch.rolfwalker.travelbuddy.api.ApiClient
import ch.rolfwalker.travelbuddy.api.ApiError
import ch.rolfwalker.travelbuddy.api.isCancellation
import ch.rolfwalker.travelbuddy.api.isOffline
import ch.rolfwalker.travelbuddy.api.userMessage
import ch.rolfwalker.travelbuddy.core.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import java.io.File
import java.time.ZoneId

sealed interface LoadState {
    data object Idle : LoadState
    data object Loading : LoadState
    data object Loaded : LoadState
    data class Failed(val message: String) : LoadState
}

/**
 * Central state of a signed-in session: catalog, trips, trip details, today, review list.
 * Loads from the server and falls back to the local cache without connection. Port of iOS `TravelStore`.
 * All state is Compose state; call from the main thread.
 */
class TravelStore(val context: Context, val api: ApiClient, val user: User, val cache: OfflineStore) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    var catalog: EventCatalog by mutableStateOf(EventCatalog.emergency); private set
    var trips: List<TripSummary> by mutableStateOf(emptyList()); private set
    var tripsState: LoadState by mutableStateOf(LoadState.Idle); private set
    var tripsSavedAt: Long? by mutableStateOf(null); private set
    val details = mutableStateMapOf<Int, TripDetail>()
    val detailSavedAt = mutableStateMapOf<Int, Long>()
    val detailStates = mutableStateMapOf<Int, LoadState>()
    var todayPlan: TodayPlan? by mutableStateOf(null); private set
    var todayState: LoadState by mutableStateOf(LoadState.Idle); private set
    var todaySavedAt: Long? by mutableStateOf(null); private set
    var inbox: InboxResponse? by mutableStateOf(null); private set
    /** Last fetch failed because of the connection; the cache is shown. */
    var isOffline: Boolean by mutableStateOf(false); private set
    var offlineDocumentIDs: Set<Int> by mutableStateOf(emptySet()); private set
    private val prefetching = mutableSetOf<Int>()
    /** Raw `/v1/summary` handed to the widgets. */
    var onSummary: (String) -> Unit = {}

    init {
        catalog = cache.load<String>(CacheKey.CATALOG)?.first?.let { EventCatalog.parse(it) } ?: bundledCatalog(context)
        cache.load<List<TripSummary>>(CacheKey.TRIPS)?.let { trips = it.first; tripsSavedAt = it.second }
        cache.load<InboxResponse>(CacheKey.INBOX)?.let { inbox = it.first }
    }

    companion object {
        fun bundledCatalog(context: Context): EventCatalog =
            runCatching { context.assets.open("event-types.json").bufferedReader().readText() }.getOrNull()?.let { EventCatalog.parse(it) }
                ?: EventCatalog.emergency
    }

    fun close() = scope.cancel()

    // MARK: Derived

    /** Phase relative to today, computed locally (the cache can be days old). */
    fun phase(trip: TripSummary, nowMs: Long = AppClock.now()): TripPhase {
        val zone = TripClock.zone(trip.timezone) ?: ZoneId.systemDefault()
        return TripPhase.compute(trip.startDate, trip.endDate, TBDate.isoDay(nowMs, zone))
    }

    val activeTrip: TripSummary?
        get() = trips.filter { phase(it) == TripPhase.ACTIVE && it.status != TripStatus.CANCELLED }.maxByOrNull { it.startDate ?: "" }

    /** Trip for the ledger: active, otherwise next, otherwise newest past. */
    val currentTrip: TripSummary?
        get() = activeTrip
            ?: trips.filter { phase(it) == TripPhase.UPCOMING }.minByOrNull { it.startDate ?: "9999" }
            ?: trips.filter { phase(it) == TripPhase.PAST }.maxByOrNull { it.startDate ?: "" }

    fun detail(id: Int): TripDetail? = details[id]

    fun currentLedgerID(tripID: Int): Int? = details[tripID]?.trip?.ledgerId ?: trips.firstOrNull { it.id == tripID }?.ledgerId

    /** The participant that belongs to the signed-in account. */
    fun myParticipantID(tripID: Int): Int? = details[tripID]?.travelers?.firstOrNull { it.userId == user.id }?.id

    val reviewCount: Int get() = maxOf(inbox?.review?.size ?: 0, todayPlan?.review ?: 0)

    val isAdmin: Boolean get() = user.isAdmin

    // MARK: Catalog

    suspend fun refreshCatalog() {
        val text = runCatching { api.eventTypesText() }.getOrNull() ?: return
        val fresh = EventCatalog.parse(text) ?: return
        catalog = fresh
        withContext(Dispatchers.IO) { cache.save(text, CacheKey.CATALOG) }
    }

    // MARK: Trips

    suspend fun refreshTrips() {
        if (trips.isEmpty()) tripsState = LoadState.Loading
        try {
            val list = api.trips()
            trips = list
            tripsSavedAt = System.currentTimeMillis()
            tripsState = LoadState.Loaded
            isOffline = false
            withContext(Dispatchers.IO) { cache.save(list, CacheKey.TRIPS) }
        } catch (e: Exception) {
            if (e.isCancellation) throw e
            if (e.isOffline) isOffline = true
            tripsState = if (trips.isNotEmpty()) LoadState.Loaded else LoadState.Failed(e.userMessage)
        }
    }

    suspend fun refreshDetail(id: Int) {
        if (details[id] == null) {
            withContext(Dispatchers.IO) { cache.load<TripDetail>(CacheKey.trip(id)) }?.let { details[id] = it.first; detailSavedAt[id] = it.second }
            if (details[id] == null) detailStates[id] = LoadState.Loading
        }
        try {
            apply(api.trip(id))
            isOffline = false
        } catch (e: Exception) {
            if (e.isCancellation) throw e
            if (e.isOffline) isOffline = true
            detailStates[id] = if (details[id] != null) LoadState.Loaded else LoadState.Failed(e.userMessage)
        }
    }

    /** Takes a trip (delivered by the server) into memory and cache. */
    fun apply(detail: TripDetail) {
        val d = detail.copy(createdEventId = null)
        details[d.trip.id] = d
        detailSavedAt[d.trip.id] = System.currentTimeMillis()
        detailStates[d.trip.id] = LoadState.Loaded
        cache.save(d, CacheKey.trip(d.trip.id))
        val i = trips.indexOfFirst { it.id == d.trip.id }
        if (i >= 0) {
            trips = trips.toMutableList().also {
                it[i] = it[i].copy(title = d.trip.title, destination = d.trip.destination, startDate = d.trip.startDate, endDate = d.trip.endDate,
                    eventCount = d.events.size, travelerCount = d.travelers.size, needsReviewCount = d.events.count { e -> e.status.isProposal },
                    coverUrl = d.trip.coverUrl ?: it[i].coverUrl, timezone = d.trip.timezone ?: it[i].timezone)
            }
            cache.save(trips, CacheKey.TRIPS)
        }
    }

    // MARK: Today

    suspend fun refreshToday() {
        val active = activeTrip
        if (active == null) { todayPlan = null; todayState = LoadState.Loaded; return }
        if (todayPlan == null) todayState = LoadState.Loading
        val zone = TripClock.zone(active.timezone) ?: ZoneId.systemDefault()
        val now = AppClock.now()
        try {
            val day = TBDate.isoDay(now, zone)
            var response = if (AppClock.offsetMs != 0L) api.day(active.id, day) else api.today(day, zone.id)
            if (response.trip == null && AppClock.offsetMs == 0L) {
                runCatching { api.day(active.id, day) }.getOrNull()?.takeIf { it.trip != null }?.let { response = it }
            }
            todayPlan = TodayPlanner.plan(response, catalog, now)
            todayState = LoadState.Loaded
            todaySavedAt = System.currentTimeMillis()
            isOffline = false
            val r = response
            withContext(Dispatchers.IO) { cache.save(r, CacheKey.today(active.id)) }
        } catch (e: Exception) {
            if (e.isCancellation) throw e
            if (e.isOffline) isOffline = true
            val offline = offlineToday(active, now)
            if (offline != null) { todayPlan = offline.first; todaySavedAt = offline.second; todayState = LoadState.Loaded }
            else todayState = LoadState.Failed(e.userMessage)
        }
    }

    /** Today state without server: from the cached trip, otherwise from the last today state. */
    fun offlineToday(trip: TripSummary, nowMs: Long): Pair<TodayPlan, Long?>? {
        val cached = details[trip.id]?.let { it to detailSavedAt[trip.id] } ?: cache.load<TripDetail>(CacheKey.trip(trip.id))?.let { it.first to it.second }
        if (cached != null) {
            val d = cached.first
            val response = TodayPlanner.response(d, nowMs, d.travelers.firstOrNull { it.userId == user.id }?.id, catalog = catalog)
            return TodayPlanner.plan(response, catalog, nowMs, isOffline = true) to cached.second
        }
        val t = cache.load<TodayResponse>(CacheKey.today(trip.id)) ?: return null
        return TodayPlanner.plan(t.first, catalog, nowMs, isOffline = true) to t.second
    }

    // MARK: Review list

    suspend fun refreshInbox() {
        runCatching { api.inbox() }.getOrNull()?.let { inbox = it; withContext(Dispatchers.IO) { cache.save(it, CacheKey.INBOX) } }
    }

    // MARK: Refresh all

    /** Pull-to-refresh and return to the foreground. */
    suspend fun refreshAll() {
        refreshTrips()
        refreshToday()
        activeTrip?.let { active ->
            refreshDetail(active.id)
            if (todayPlan?.isOffline == true) refreshToday()
            prefetchDocuments(active.id)
        }
        refreshInbox()
        refreshSummary()
    }

    suspend fun refreshSummary() {
        val text = runCatching { api.summaryText() }.getOrNull() ?: return
        onSummary(text)
    }

    // MARK: Writes (throw; views show `writeMessage`)

    suspend fun createEvent(tripID: Int, body: JsonObject): Int? {
        val d = api.createEvent(tripID, body)
        apply(d)
        afterWrite(tripID)
        return d.createdEventId
    }

    suspend fun updateEvent(tripID: Int, eventID: Int, body: JsonObject) {
        if (body.isEmpty()) return
        apply(api.updateEvent(tripID, eventID, body))
        afterWrite(tripID)
    }

    suspend fun deleteEvent(tripID: Int, eventID: Int) { apply(api.deleteEvent(tripID, eventID)); afterWrite(tripID) }

    suspend fun confirmEvent(tripID: Int, eventID: Int) { apply(api.confirmEvent(tripID, eventID)); afterWrite(tripID); refreshInbox() }

    suspend fun mergeEvent(tripID: Int, eventID: Int, into: Int) { apply(api.mergeEvent(tripID, eventID, into)); afterWrite(tripID); refreshInbox() }

    suspend fun addComment(tripID: Int, eventID: Int, body: String) { api.addComment(tripID, eventID, body); refreshDetail(tripID) }

    suspend fun deleteComment(tripID: Int, eventID: Int, commentID: Int) { api.deleteComment(tripID, eventID, commentID); refreshDetail(tripID) }

    suspend fun updateTrip(id: Int, body: JsonObject) { apply(api.updateTrip(id, body)); afterWrite(id) }

    suspend fun createTrip(request: CreateTripRequest): Int {
        val d = api.createTrip(request)
        refreshTrips()
        apply(d)
        return d.trip.id
    }

    suspend fun deleteTrip(id: Int, withLedger: Boolean = false) {
        api.deleteTrip(id, withLedger)
        details.remove(id)
        cache.remove(CacheKey.trip(id))
        refreshTrips()
    }

    suspend fun addTraveler(tripID: Int, input: TravelerInput) = apply(api.addTraveler(tripID, input))
    suspend fun removeTraveler(tripID: Int, travelerID: Int) = apply(api.removeTraveler(tripID, travelerID))
    suspend fun rotateShare(tripID: Int, travelerID: Int) = apply(api.rotateTravelerShare(tripID, travelerID))
    suspend fun revokeShare(tripID: Int, travelerID: Int) = apply(api.revokeTravelerShare(tripID, travelerID))

    private suspend fun afterWrite(tripID: Int) {
        if (tripID == activeTrip?.id) refreshToday()
        refreshSummary()
    }

    // MARK: Offline documents

    /** Loads the PDFs/images of the active trip for offline access (one after another, in the background). */
    fun prefetchDocuments(tripID: Int) {
        val d = details[tripID] ?: return
        if (tripID in prefetching) return
        val docs = linkedMapOf<Int, TBDocument>()
        for (e in d.events) {
            e.documents.forEach { docs[it.id] = it }
            e.documentIds.forEach { if (docs[it] == null) docs[it] = TBDocument(it) }
        }
        val wanted = docs.keys.toSet()
        cache.removeDocuments(wanted)
        offlineDocumentIDs = wanted.filter { cache.cachedDocument(it) != null }.toSet()
        val missing = docs.values.filter { cache.cachedDocument(it.id) == null && it.sizeBytes <= 25L * 1024 * 1024 }
        if (missing.isEmpty()) return
        prefetching.add(tripID)
        scope.launch {
            for (doc in missing) {
                val file = runCatching { api.documentFile(doc.id) }.getOrNull() ?: continue
                withContext(Dispatchers.IO) { cache.saveDocument(file.data, doc.id, file.filename ?: doc.fileName, file.contentType ?: doc.contentType) }
                offlineDocumentIDs = offlineDocumentIDs + doc.id
            }
            prefetching.remove(tripID)
        }
    }

    /** Document file: offline copy first, otherwise server (and remember it). */
    suspend fun documentFile(id: Int, fileName: String?, contentType: String?): File {
        cache.cachedDocument(id)?.let { return it }
        val file = api.documentFile(id)
        val saved = withContext(Dispatchers.IO) { cache.saveDocument(file.data, id, file.filename ?: fileName, file.contentType ?: contentType) }
            ?: throw ApiError.UnexpectedStatus(0)
        offlineDocumentIDs = offlineDocumentIDs + id
        return saved
    }

    fun clearLocalData() {
        cache.clear()
        trips = emptyList(); details.clear(); todayPlan = null; inbox = null; offlineDocumentIDs = emptySet()
    }
}

fun mimeType(ext: String): String = when (ext.lowercase()) {
    "pdf" -> "application/pdf"
    "png" -> "image/png"
    "jpg", "jpeg" -> "image/jpeg"
    "heic" -> "image/heic"
    "ics" -> "text/calendar"
    "pkpass" -> "application/vnd.apple.pkpass"
    else -> "application/octet-stream"
}
