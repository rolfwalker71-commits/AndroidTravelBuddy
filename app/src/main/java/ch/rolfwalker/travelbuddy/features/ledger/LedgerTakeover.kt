package ch.rolfwalker.travelbuddy.features.ledger

import ch.rolfwalker.travelbuddy.core.*
import ch.rolfwalker.travelbuddy.data.TravelStore
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** «In Reisekasse übernehmen»: turn price and payment data of an event into a ledger expense. Port of iOS `LedgerTakeover`. */
object LedgerTakeover {
    class Failure(message: String) : Exception(message)

    /** Pure body construction. [rate] is `to` units per `from` unit when the currencies differ. */
    fun body(event: TripEvent, baseCurrency: String, memberIDs: List<Int>, payerID: Int?, rate: Double?, fallbackCurrency: String, today: String): JsonObject? {
        val price = event.priceMinor ?: return null
        if (price <= 0 || memberIDs.isEmpty()) return null
        val currency = (event.currency ?: fallbackCurrency).uppercase()
        val beneficiaries = if (event.participantIds.isEmpty()) memberIDs else memberIDs.filter { it in event.participantIds }
        val split = beneficiaries.ifEmpty { memberIDs }
        val payer = payerID ?: event.paidByParticipantId ?: memberIDs.first()
        val foreign = currency != baseCurrency.uppercase()
        val out = linkedMapOf<String, JsonElement>(
            "paidByMemberId" to JsonPrimitive(payer), "amountMinor" to JsonPrimitive(price), "currency" to JsonPrimitive(currency),
            "description" to JsonPrimitive(event.title), "expenseDate" to JsonPrimitive(event.startDate ?: today), "category" to JsonPrimitive(event.type),
            "split" to JsonObject(mapOf("mode" to JsonPrimitive("equal"), "memberIds" to JsonArray(split.map { JsonPrimitive(it) }))),
            "tripEventId" to JsonPrimitive(event.id),
        )
        if (foreign && rate != null) out["exchangeRate"] = JsonPrimitive(rate)
        return JsonObject(out)
    }

    suspend fun perform(store: TravelStore, event: TripEvent) {
        if (event.priceMinor == null) throw Failure("Das Ereignis hat noch keinen Preis.")
        val ledgerID = store.currentLedgerID(event.tripId) ?: throw Failure("Für diese Reise gibt es noch keine Reisekasse.")
        val overview = store.api.ledger(ledgerID)
        val ids = overview.members.filter { !it.hidden }.map { it.id }
        if (ids.isEmpty()) throw Failure("Die Reisekasse hat keine Teilnehmer.")
        val fallback = store.detail(event.tripId)?.trip?.currency ?: overview.ledger.baseCurrency
        val currency = (event.currency ?: fallback).uppercase()
        val rate = if (currency != overview.ledger.baseCurrency.uppercase()) store.api.fxRate(currency, overview.ledger.baseCurrency, event.startDate).rate else null
        val me = store.myParticipantID(event.tripId)
        val body = body(event, overview.ledger.baseCurrency, ids, event.paidByParticipantId ?: me, rate, fallback, TBDate.today())
            ?: throw Failure("Das Ereignis hat noch keinen Preis.")
        store.api.createExpense(ledgerID, body)
        store.refreshDetail(event.tripId)
    }
}
