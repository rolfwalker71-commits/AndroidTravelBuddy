package ch.rolfwalker.travelbuddy.data

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import ch.rolfwalker.travelbuddy.api.ApiClient
import ch.rolfwalker.travelbuddy.api.isCancellation
import ch.rolfwalker.travelbuddy.api.isOffline
import ch.rolfwalker.travelbuddy.api.userMessage
import ch.rolfwalker.travelbuddy.core.*
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

data class ExpenseDayGroup(val dayKey: String, val expenses: List<Expense>)

/** Ledger of a trip: overview, expenses, settlements. Offline the last state stays readable. Port of iOS `LedgerModel`. */
class LedgerModel(val api: ApiClient, val ledgerID: Int, val userID: Int, private val cache: OfflineStore?) {
    @Serializable
    data class Snapshot(val overview: LedgerOverview, val expenses: List<Expense>, val settlements: List<Settlement>)

    var onChange: () -> Unit = {}
    var overview: LedgerOverview? by mutableStateOf(null); private set
    var expenses: List<Expense> by mutableStateOf(emptyList()); private set
    var settlements: List<Settlement> by mutableStateOf(emptyList()); private set
    var state: LoadState by mutableStateOf(LoadState.Idle); private set
    var isOffline: Boolean by mutableStateOf(false); private set
    var savedAt: Long? by mutableStateOf(null); private set

    init {
        cache?.load<Snapshot>(CacheKey.ledger(ledgerID))?.let { (s, at) ->
            overview = s.overview; expenses = s.expenses; settlements = s.settlements; savedAt = at; state = LoadState.Loaded
        }
    }

    val baseCurrency: String get() = overview?.ledger?.baseCurrency ?: "CHF"
    val members: List<Member> get() = (overview?.members ?: emptyList()).filter { !it.hidden }
    val myMemberID: Int? get() = overview?.members?.firstOrNull { it.userId == userID }?.id
    val myBalanceMinor: Long? get() = myMemberID?.let { id -> overview?.balances?.firstOrNull { it.memberId == id }?.netMinor }

    fun memberName(id: Int): String =
        overview?.members?.firstOrNull { it.id == id }?.displayName ?: overview?.balances?.firstOrNull { it.memberId == id }?.displayName ?: "Unbekannt"

    fun isMe(id: Int) = id == myMemberID

    val expenseGroups: List<ExpenseDayGroup>
        get() {
            val order = mutableListOf<String>()
            val buckets = mutableMapOf<String, MutableList<Expense>>()
            for (e in expenses) {
                if (buckets[e.dayKey] == null) order.add(e.dayKey)
                buckets.getOrPut(e.dayKey) { mutableListOf() }.add(e)
            }
            return order.map { ExpenseDayGroup(it, buckets[it] ?: emptyList()) }
        }

    suspend fun load() {
        if (overview == null) state = LoadState.Loading
        try {
            coroutineScope {
                val o = async { api.ledger(ledgerID) }
                val e = async { api.expenses(ledgerID) }
                val s = async { api.settlements(ledgerID) }
                overview = o.await(); expenses = e.await(); settlements = s.await()
            }
            state = LoadState.Loaded
            isOffline = false
            savedAt = System.currentTimeMillis()
            cache?.save(Snapshot(overview!!, expenses, settlements), CacheKey.ledger(ledgerID))
        } catch (e: Exception) {
            if (e.isCancellation) throw e
            if (e.isOffline) isOffline = true
            state = if (overview == null) LoadState.Failed(e.userMessage) else LoadState.Loaded
        }
    }

    private suspend fun reload() { load(); onChange() }

    suspend fun recordTransfer(from: Int, to: Int, amountMinor: Long, note: String?, dateISO: String) {
        val trimmed = note?.trim()?.takeIf { it.isNotEmpty() }
        api.createSettlement(ledgerID, SettlementBody(from, to, amountMinor, baseCurrency, trimmed, dateISO))
        reload()
    }

    suspend fun save(body: JsonObject, editing: Expense?) {
        if (editing != null) api.updateExpense(ledgerID, editing.id, body) else api.createExpense(ledgerID, body)
        reload()
    }

    suspend fun deleteExpense(e: Expense) { api.deleteExpense(ledgerID, e.id); reload() }
    suspend fun deleteSettlement(s: Settlement) { api.deleteSettlement(ledgerID, s.id); reload() }
    suspend fun addMember(name: String) { api.addMember(ledgerID, name); reload() }
    suspend fun removeMember(id: Int) { api.removeMember(ledgerID, id); reload() }
}
