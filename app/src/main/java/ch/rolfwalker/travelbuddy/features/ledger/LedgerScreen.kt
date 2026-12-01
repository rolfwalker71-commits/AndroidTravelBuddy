package ch.rolfwalker.travelbuddy.features.ledger

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.outlined.CreditCard
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.SwapHoriz
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import ch.rolfwalker.travelbuddy.api.isCancellation
import ch.rolfwalker.travelbuddy.api.writeMessage
import ch.rolfwalker.travelbuddy.core.*
import ch.rolfwalker.travelbuddy.data.LedgerModel
import ch.rolfwalker.travelbuddy.data.LoadState
import ch.rolfwalker.travelbuddy.ui.LocalStore
import ch.rolfwalker.travelbuddy.ui.Router
import ch.rolfwalker.travelbuddy.ui.components.*
import ch.rolfwalker.travelbuddy.ui.theme.TB
import ch.rolfwalker.travelbuddy.ui.theme.TBType
import kotlinx.coroutines.launch

/** Ledger tab: ledger of the chosen trip (switcher) or of the trip of the moment. Port of iOS `LedgerRootView` / `LedgerView`. */
@Composable
fun LedgerRootScreen() {
    val store = LocalStore.current
    val current = store.currentTrip
    val selected = Router.selectedLedgerID
    val ledgerID = selected ?: current?.let { store.currentLedgerID(it.id) }
    val tripTitle = ledgerID?.let { id -> store.trips.firstOrNull { it.ledgerId == id || store.currentLedgerID(it.id) == id }?.title }
    val model = remember(ledgerID) {
        ledgerID?.let { id ->
            LedgerModel(store.api, id, store.user.id, store.cache).also { m ->
                m.onChange = { store.scope.launch { store.refreshSummary(); store.refreshToday() } }
            }
        }
    }
    var editor by remember(ledgerID) { mutableStateOf<ExpenseTarget?>(null) }

    TBScreen(
        "Kasse",
        actions = { LedgerSwitcher(ledgerID) },
        floatingActionButton = {
            if (model?.overview != null) {
                FloatingActionButton(onClick = { editor = ExpenseTarget.New }, containerColor = TB.colors.accent, contentColor = TB.colors.onAccent) {
                    Icon(Icons.Filled.Add, "Ausgabe erfassen")
                }
            }
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            when {
                model != null -> LedgerView(model, tripTitle, onEdit = { editor = it })
                store.tripsState == LoadState.Loading || store.tripsState == LoadState.Idle ->
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                else -> Column(Modifier.fillMaxWidth().padding(16.dp)) {
                    IllustrationCard("kasse", height = 150.dp)
                    StateMessage(
                        "Keine Reisekasse", icon = Icons.Outlined.CreditCard,
                        message = "Die Reisekasse entsteht mit der ersten Reise und teilt sich die Mitreisenden mit ihr.",
                    )
                }
            }
        }
    }

    val target = editor
    if (model != null && target != null) {
        ExpenseFormDialog(model, (target as? ExpenseTarget.Edit)?.expense, onDismiss = { editor = null })
    }
}

internal sealed interface ExpenseTarget {
    data object New : ExpenseTarget
    data class Edit(val expense: Expense) : ExpenseTarget
}

/** Trip/ledger switcher in the top bar: trip of the moment or any trip with a ledger. */
@Composable
private fun LedgerSwitcher(ledgerID: Int?) {
    val store = LocalStore.current
    val withLedger = store.trips.mapNotNull { t -> store.currentLedgerID(t.id)?.let { t to it } }
        .sortedByDescending { it.first.startDate ?: "" }
    if (withLedger.size < 2 && Router.selectedLedgerID == null) return
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) { Icon(Icons.Outlined.SwapHoriz, "Reisekasse wählen") }
        DropdownMenu(open, { open = false }) {
            val current = store.currentTrip
            DropdownMenuItem(
                text = { Text(current?.let { "Aktuelle Reise · ${it.title}" } ?: "Aktuelle Reise") },
                leadingIcon = { if (Router.selectedLedgerID == null) Icon(Icons.Filled.Check, null) else Spacer(Modifier.size(24.dp)) },
                onClick = { Router.selectedLedgerID = null; open = false },
            )
            HorizontalDivider(color = TB.colors.line)
            withLedger.forEach { (trip, id) ->
                DropdownMenuItem(
                    text = {
                        Column {
                            Text(trip.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            TBDate.range(trip.startDate, trip.endDate)?.let { Text(it, style = TBType.mono(12, FontWeight.Normal), color = TB.colors.mute) }
                        }
                    },
                    leadingIcon = { if (Router.selectedLedgerID != null && id == ledgerID) Icon(Icons.Filled.Check, null) else Spacer(Modifier.size(24.dp)) },
                    onClick = { Router.selectedLedgerID = id; open = false },
                )
            }
        }
    }
}

private data class SettleTarget(val transfer: Transfer, val amountMinor: Long, val hint: String?)

@Composable
private fun LedgerView(model: LedgerModel, tripTitle: String?, onEdit: (ExpenseTarget) -> Unit) {
    val scope = rememberCoroutineScope()
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var pendingDelete by remember { mutableStateOf<Expense?>(null) }
    var pendingSettlementDelete by remember { mutableStateOf<Settlement?>(null) }
    var settleTarget by remember { mutableStateOf<SettleTarget?>(null) }
    LaunchedEffect(model) { model.load() }

    Refreshable(onRefresh = { model.load() }) {
        ScreenColumn(PaddingValues(0.dp), spacing = 16) {
            if (model.isOffline) OfflineBanner(model.savedAt)
            errorMessage?.let { InlineMessage(it) }
            val overview = model.overview
            val state = model.state
            when {
                overview != null -> {
                    Summary(model, overview, tripTitle)
                    Balances(model, overview)
                    if (overview.suggestedTransfers.isNotEmpty()) Transfers(model, overview) { settleTarget = it }
                    Expenses(model, onEdit = { onEdit(ExpenseTarget.Edit(it)) }, onDelete = { pendingDelete = it })
                    if (model.settlements.isNotEmpty()) Settlements(model) { pendingSettlementDelete = it }
                    Spacer(Modifier.height(64.dp)) // room for the FAB
                }
                state is LoadState.Failed -> StateMessage("Kasse nicht verfügbar", state.message, actionTitle = "Wiederholen",
                    action = { scope.launch { model.load() } })
                else -> Box(Modifier.fillMaxWidth().padding(top = 40.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            }
        }
    }

    pendingDelete?.let { e ->
        ConfirmDialog("Ausgabe löschen?", null, "Löschen", onConfirm = {
            scope.launch {
                try { model.deleteExpense(e); errorMessage = null } catch (x: Exception) { if (x.isCancellation) throw x; errorMessage = x.writeMessage }
            }
        }, onDismiss = { pendingDelete = null })
    }
    pendingSettlementDelete?.let { s ->
        ConfirmDialog("Rückzahlung löschen?", null, "Löschen", onConfirm = {
            scope.launch {
                try { model.deleteSettlement(s); errorMessage = null } catch (x: Exception) { if (x.isCancellation) throw x; errorMessage = x.writeMessage }
            }
        }, onDismiss = { pendingSettlementDelete = null })
    }
    settleTarget?.let { t ->
        SettleDialog(
            transfer = t.transfer, prefillMinor = t.amountMinor, hint = t.hint, currency = model.baseCurrency,
            isMeFrom = model.isMe(t.transfer.fromMemberId), isMeTo = model.isMe(t.transfer.toMemberId),
            onDismiss = { settleTarget = null },
        ) { amount, note, date -> model.recordTransfer(t.transfer.fromMemberId, t.transfer.toMemberId, amount, note, date) }
    }
}

@Composable
private fun balanceColor(net: Long, zero: androidx.compose.ui.graphics.Color = TB.colors.ink) =
    if (net == 0L) zero else if (net > 0) TB.colors.positive else TB.colors.negative

@Composable
private fun Summary(model: LedgerModel, o: LedgerOverview, tripTitle: String?) {
    val c = TB.colors
    val shape = RoundedCornerShape(TB.cardRadius)
    Column(
        Modifier.fillMaxWidth().clip(shape).background(c.surface).border(1.dp, c.line, shape).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (tripTitle != null) TBLabel(tripTitle)
        Row(verticalAlignment = Alignment.Bottom) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                TBLabel("Ausgaben gesamt", size = 11)
                Text(Money.formatted(o.totals.expenseMinor, o.ledger.baseCurrency), style = TBType.mono(26, FontWeight.SemiBold), color = c.ink)
            }
            model.myBalanceMinor?.let { mine ->
                Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    TBLabel("Mein Saldo", size = 11)
                    Text(BalancePhrase.text(mine, o.ledger.baseCurrency, null), style = TBType.text(16, FontWeight.SemiBold), color = balanceColor(mine))
                }
            }
        }
    }
}

@Composable
private fun Balances(model: LedgerModel, o: LedgerOverview) {
    val c = TB.colors
    val maxMag = o.balances.maxOfOrNull { kotlin.math.abs(it.netMinor) } ?: 0L
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionHeader("Saldo je Person", trailing = o.ledger.baseCurrency)
        PlainCard {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                o.balances.forEach { b ->
                    Column(Modifier.semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(if (model.isMe(b.memberId)) "${b.displayName} (du)" else b.displayName, style = TBType.text(16, FontWeight.Medium),
                                color = c.ink, modifier = Modifier.weight(1f))
                            Text(Money.formatted(b.netMinor, o.ledger.baseCurrency, signed = true), style = TBType.mono(15, FontWeight.SemiBold),
                                color = balanceColor(b.netMinor, c.mute))
                        }
                        BalanceBar(b.netMinor, maxMag)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Transfers(model: LedgerModel, o: LedgerOverview, onSettle: (SettleTarget) -> Unit) {
    val c = TB.colors
    var byPayer by remember { mutableStateOf(false) }
    val payerView = byPayer && o.showsPayerDebts
    val list = if (payerView) o.payerDebts else o.suggestedTransfers
    val base = o.ledger.baseCurrency
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val n = list.size
        SectionHeader("Ausgleich", trailing = "$n Überweisung${if (n == 1) "" else "en"}")
        if (o.showsPayerDebts) {
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                listOf(false to "Wenigste", true to "Nach Zahler").forEachIndexed { i, (v, label) ->
                    SegmentedButton(selected = byPayer == v, onClick = { byPayer = v }, shape = SegmentedButtonDefaults.itemShape(i, 2)) { Text(label) }
                }
            }
            Text(
                if (payerView) "Wer wem wegen welcher Ausgaben noch etwas schuldet, paarweise verrechnet." else "Der kürzeste Weg, damit alle quitt sind.",
                style = TBType.text(13), color = c.mute,
            )
        }
        PlainCard {
            list.forEachIndexed { i, t ->
                Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Row(Modifier.weight(1f).semantics(mergeDescendants = true) {}, horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Text(t.fromName, style = TBType.text(15, FontWeight.SemiBold), color = c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false))
                        Icon(Icons.AutoMirrored.Filled.ArrowForward, "an", tint = c.mute, modifier = Modifier.size(18.dp))
                        Text(t.toName, style = TBType.text(15, FontWeight.SemiBold), color = c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false))
                    }
                    Text(Money.formatted(t.amountMinor, base), style = TBType.mono(15, FontWeight.SemiBold), color = c.ink, maxLines = 1)
                    FilledTonalButton(onClick = {
                        var amount = t.amountMinor
                        var hint: String? = null
                        if (payerView) {
                            val net = o.balances.firstOrNull { it.memberId == t.toMemberId }?.netMinor ?: 0L
                            if (net in 1 until amount) {
                                amount = net
                                hint = "Auf den offenen Saldo von ${t.toName} begrenzt (${Money.formatted(net, base)})."
                            }
                        }
                        onSettle(SettleTarget(t, amount, hint))
                    }, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)) { Text("Erfassen") }
                }
                if (i < list.size - 1) TBDivider()
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Expenses(model: LedgerModel, onEdit: (Expense) -> Unit, onDelete: (Expense) -> Unit) {
    val c = TB.colors
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionHeader("Ausgaben", trailing = "${model.expenses.size}")
        if (model.expenses.isEmpty()) Text("Noch keine Ausgaben.", style = TBType.text(15), color = c.mute)
        model.expenseGroups.forEach { group ->
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(TBDate.longDay(group.dayKey), style = TBType.text(13, FontWeight.SemiBold), color = c.mute)
                PlainCard {
                    group.expenses.forEachIndexed { i, e ->
                        var menu by remember(e.id) { mutableStateOf(false) }
                        Box {
                            ExpenseRow(model, e, Modifier.combinedClickable(onClick = { onEdit(e) }, onLongClick = { menu = true },
                                onLongClickLabel = "Löschen"))
                            DropdownMenu(menu, { menu = false }) {
                                DropdownMenuItem(text = { Text("Löschen", color = c.negative) },
                                    leadingIcon = { Icon(Icons.Outlined.Delete, null, tint = c.negative) },
                                    onClick = { menu = false; onDelete(e) })
                            }
                        }
                        if (i < group.expenses.size - 1) TBDivider()
                    }
                }
            }
        }
    }
}

@Composable
private fun ExpenseRow(model: LedgerModel, e: Expense, modifier: Modifier) {
    val c = TB.colors
    Row(modifier.fillMaxWidth().padding(12.dp).semantics(mergeDescendants = true) {}, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(e.description?.takeIf { it.isNotEmpty() } ?: "Ausgabe", style = TBType.text(16, FontWeight.SemiBold), color = c.ink, maxLines = 2,
                overflow = TextOverflow.Ellipsis)
            Text("bezahlt von ${if (model.isMe(e.paidByMemberId)) "dir" else model.memberName(e.paidByMemberId)}", style = TBType.text(13), color = c.mute)
            if (e.isSettled) TBChip("Ausgeglichen", Icons.Filled.Check, c.positive)
        }
        Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(Money.formatted(e.amountMinor, e.currency), style = TBType.mono(15, FontWeight.SemiBold), color = c.ink, maxLines = 1)
            if (e.isForeignCurrency) Text(Money.formatted(e.amountBaseMinor, model.baseCurrency), style = TBType.mono(12, FontWeight.Normal), color = c.mute)
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Settlements(model: LedgerModel, onDelete: (Settlement) -> Unit) {
    val c = TB.colors
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionHeader("Rückzahlungen", trailing = "${model.settlements.size}")
        PlainCard {
            model.settlements.forEachIndexed { i, s ->
                var menu by remember(s.id) { mutableStateOf(false) }
                Box {
                    Row(
                        Modifier.fillMaxWidth().combinedClickable(enabled = !s.auto, onClick = {}, onLongClick = { menu = true }, onLongClickLabel = "Löschen")
                            .padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text("${model.memberName(s.fromMemberId)} → ${model.memberName(s.toMemberId)}", style = TBType.text(15, FontWeight.SemiBold), color = c.ink)
                            Text(TBDate.display(s.settledAt), style = TBType.mono(12, FontWeight.Normal), color = c.mute)
                        }
                        Text(Money.formatted(s.amountMinor, s.currency), style = TBType.mono(15, FontWeight.SemiBold), color = c.ink)
                    }
                    if (!s.auto) DropdownMenu(menu, { menu = false }) {
                        DropdownMenuItem(text = { Text("Löschen", color = c.negative) },
                            leadingIcon = { Icon(Icons.Outlined.Delete, null, tint = c.negative) },
                            onClick = { menu = false; onDelete(s) })
                    }
                }
                if (i < model.settlements.size - 1) TBDivider()
            }
        }
    }
}

/** Record a transfer as paid. Amount is prefilled but editable (partial payment). Port of iOS `SettleSheet`. */
@Composable
private fun SettleDialog(
    transfer: Transfer, prefillMinor: Long, hint: String?, currency: String, isMeFrom: Boolean, isMeTo: Boolean,
    onDismiss: () -> Unit, onSave: suspend (Long, String?, String) -> Unit,
) {
    val c = TB.colors
    val scope = rememberCoroutineScope()
    var amountText by remember { mutableStateOf(Money.inputString(prefillMinor, currency)) }
    var dateISO by remember { mutableStateOf(TBDate.today()) }
    var note by remember { mutableStateOf("") }
    var isSaving by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    val amountMinor = Money.parseMinor(amountText, currency)?.takeIf { it > 0 }

    FormDialog(
        "Rückzahlung erfassen", onDismiss = { if (!isSaving) onDismiss() }, confirmText = "Erfassen",
        confirmEnabled = amountMinor != null && !isSaving, busy = isSaving,
        onConfirm = {
            val amount = amountMinor ?: return@FormDialog
            isSaving = true; errorMessage = null
            scope.launch {
                try { onSave(amount, note, dateISO); onDismiss() }
                catch (e: Exception) { if (!e.isCancellation) errorMessage = e.writeMessage }
                finally { isSaving = false }
            }
        },
    ) {
        FormSection(null) {
            InfoRow("Von", if (isMeFrom) "${transfer.fromName} (du)" else transfer.fromName)
            InfoRow("An", if (isMeTo) "${transfer.toName} (du)" else transfer.toName)
        }
        FormSection("Betrag", footer = "Vorschlag: ${Money.formatted(transfer.amountMinor, currency)}. Bei einer Teilzahlung den Betrag anpassen.") {
            TBTextField(amountText, { amountText = it }, "Betrag", keyboardType = androidx.compose.ui.text.input.KeyboardType.Decimal,
                trailing = { Text(currency, style = TBType.mono(15, FontWeight.SemiBold), color = c.mute, modifier = Modifier.padding(end = 12.dp)) })
            DateField("Datum", dateISO, { it?.let { v -> dateISO = v } }, clearable = false)
            TBTextField(note, { note = it }, "Notiz")
            Spacer(Modifier.height(4.dp))
        }
        hint?.let { InlineMessage(it, MessageStyle.INFO) }
        if (amountMinor == null && amountText.isNotEmpty()) InlineMessage("Betrag ist ungültig (z. B. 12.50).", MessageStyle.WARNING)
        errorMessage?.let { InlineMessage(it) }
    }
}
