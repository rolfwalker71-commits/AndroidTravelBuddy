package ch.rolfwalker.travelbuddy.features.ledger

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.outlined.HourglassEmpty
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import ch.rolfwalker.travelbuddy.api.isCancellation
import ch.rolfwalker.travelbuddy.api.writeMessage
import ch.rolfwalker.travelbuddy.core.*
import ch.rolfwalker.travelbuddy.data.LedgerModel
import ch.rolfwalker.travelbuddy.ui.components.*
import ch.rolfwalker.travelbuddy.ui.theme.TB
import ch.rolfwalker.travelbuddy.ui.theme.TBType
import kotlinx.coroutines.launch

/** Record or edit an expense: amount, currency with rate, payer, split (equal, shares, exact). Port of iOS `ExpenseFormView`. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExpenseFormDialog(model: LedgerModel, editing: Expense?, onDismiss: () -> Unit) {
    val c = TB.colors
    val scope = rememberCoroutineScope()
    val isCashbook = model.overview?.ledger?.isCashbook == true
    var draft by remember(editing?.id) {
        val ids = model.members.map { it.id }
        val today = TBDate.today()
        mutableStateOf(
            if (editing != null) ExpenseDraft.editing(editing, model.baseCurrency, ids, isCashbook, today)
            else ExpenseDraft.new(model.baseCurrency, ids, isCashbook, today, model.myMemberID ?: ids.firstOrNull())
        )
    }
    var isSaving by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var fetchingRate by remember { mutableStateOf(false) }

    fun fetchRate() {
        if (!draft.isForeign) return
        fetchingRate = true
        scope.launch {
            try {
                val r = model.api.fxRate(draft.currency, draft.baseCurrency, draft.dateISO)
                draft = draft.copy(rateText = Money.formatRate(r.rate))
            } catch (e: Exception) {
                if (e.isCancellation) throw e
            } finally { fetchingRate = false }
        }
    }

    fun save() {
        val body = draft.makeBody(isNew = editing == null) ?: return
        isSaving = true; errorMessage = null
        scope.launch {
            try { model.save(body, editing); onDismiss() }
            catch (e: Exception) { if (!e.isCancellation) errorMessage = e.writeMessage }
            finally { isSaving = false }
        }
    }

    fun name(m: Member) = if (model.isMe(m.id)) "${m.displayName} (du)" else m.displayName

    FormDialog(
        if (editing == null) "Ausgabe erfassen" else "Ausgabe bearbeiten",
        onDismiss = { if (!isSaving) onDismiss() },
        confirmEnabled = draft.isValid && !isSaving, busy = isSaving, onConfirm = { save() },
    ) {
        errorMessage?.let { InlineMessage(it) }

        FormSection("Betrag") {
            if (isCashbook) {
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                    listOf(Direction.EXPENSE to "Ausgabe", Direction.INCOME to "Einnahme").forEachIndexed { i, (d, label) ->
                        SegmentedButton(selected = draft.direction == d, onClick = { draft = draft.copy(direction = d) },
                            shape = SegmentedButtonDefaults.itemShape(i, 2)) { Text(label) }
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    draft.amountText, { draft = draft.copy(amountText = it) }, Modifier.weight(1f),
                    placeholder = { Text("0.00", style = TBType.mono(26, FontWeight.SemiBold)) },
                    textStyle = TBType.mono(26, FontWeight.SemiBold).copy(color = c.ink), singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                )
                CurrencyMenu(draft.currency) { cur ->
                    draft = draft.copy(currency = cur)
                    if (draft.isForeign) fetchRate()
                }
            }
            if (draft.isForeign) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Kurs", style = TBType.text(16), color = c.ink)
                    OutlinedTextField(
                        draft.rateText, { draft = draft.copy(rateText = it) }, Modifier.weight(1f),
                        placeholder = { Text("1.000000", style = TBType.mono(16), textAlign = TextAlign.End, modifier = Modifier.fillMaxWidth()) },
                        textStyle = TBType.mono(16).copy(color = c.ink, textAlign = TextAlign.End), singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    )
                    IconButton(onClick = { fetchRate() }, enabled = !fetchingRate) {
                        Icon(if (fetchingRate) Icons.Outlined.HourglassEmpty else Icons.Filled.Refresh, "Kurs der EZB laden")
                    }
                }
                draft.baseMinor?.let { Text("≈ ${Money.formatted(it, draft.baseCurrency)}", style = TBType.mono(14, FontWeight.Normal), color = c.mute) }
            }
            TBTextField(draft.description, { draft = draft.copy(description = it) }, "Beschreibung")
            DateField("Datum", draft.dateISO, { it?.let { v -> draft = draft.copy(dateISO = v) } }, clearable = false)
            Spacer(Modifier.height(4.dp))
        }

        if (!isCashbook) {
            FormSection("Zahler") {
                ChoiceField("Bezahlt von", model.members.firstOrNull { it.id == draft.paidByMemberID }, model.members, ::name,
                    { m -> draft = draft.copy(paidByMemberID = m?.id) })
                Spacer(Modifier.height(4.dp))
            }

            FormSection("Aufteilung auf") {
                if (draft.splitKind != ExpenseDraft.SplitKind.COUPLES) {
                    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                        val kinds = listOf(ExpenseDraft.SplitKind.EQUAL to "Gleich", ExpenseDraft.SplitKind.SHARES to "Anteile", ExpenseDraft.SplitKind.EXACT to "Exakt")
                        kinds.forEachIndexed { i, (k, label) ->
                            SegmentedButton(selected = draft.splitKind == k, onClick = { draft = draft.switchSplit(k) },
                                shape = SegmentedButtonDefaults.itemShape(i, kinds.size)) { Text(label) }
                        }
                    }
                } else {
                    Text("Aufteilung nach Paaren (nur Anzeige).", style = TBType.text(14), color = c.mute, modifier = Modifier.padding(vertical = 6.dp))
                }
                val preview = draft.sharePreview
                val kind = draft.splitKind
                model.members.forEach { m ->
                    val included = m.id in draft.includedMemberIDs
                    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (kind != ExpenseDraft.SplitKind.EXACT) {
                            IconButton(
                                onClick = { draft = draft.copy(includedMemberIDs = if (included) draft.includedMemberIDs - m.id else draft.includedMemberIDs + m.id) },
                                modifier = Modifier.semantics {
                                    contentDescription = "${m.displayName} beteiligt"; stateDescription = if (included) "ja" else "nein"
                                },
                            ) {
                                Icon(if (included) Icons.Filled.CheckCircle else Icons.Outlined.RadioButtonUnchecked, null, tint = if (included) c.accent else c.mute)
                            }
                        }
                        Text(name(m), style = TBType.text(16), color = c.ink, modifier = Modifier.weight(1f))
                        when (kind) {
                            ExpenseDraft.SplitKind.SHARES -> OutlinedTextField(
                                draft.unitsText[m.id] ?: "1", { draft = draft.copy(unitsText = draft.unitsText + (m.id to it)) }, Modifier.width(72.dp),
                                textStyle = TBType.mono(15).copy(color = c.ink, textAlign = TextAlign.End), singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            )
                            ExpenseDraft.SplitKind.EXACT -> OutlinedTextField(
                                draft.exactText[m.id] ?: "", { draft = draft.copy(exactText = draft.exactText + (m.id to it)) }, Modifier.width(120.dp),
                                placeholder = { Text("0.00", style = TBType.mono(15), textAlign = TextAlign.End, modifier = Modifier.fillMaxWidth()) },
                                textStyle = TBType.mono(15).copy(color = c.ink, textAlign = TextAlign.End), singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            )
                            else -> preview[m.id]?.let { share ->
                                Text(Money.formatMinor(share, draft.baseCurrency), style = TBType.mono(15, FontWeight.Medium), color = c.mute)
                            }
                        }
                    }
                }
                val rest = draft.exactRemainder
                if (kind == ExpenseDraft.SplitKind.EXACT && rest != null && rest != 0L) {
                    Text(
                        if (rest > 0) "Es fehlen noch ${Money.formatted(rest, draft.baseCurrency)}."
                        else "Die Anteile liegen ${Money.formatted(-rest, draft.baseCurrency)} über dem Betrag.",
                        style = TBType.text(14), color = c.negative, modifier = Modifier.padding(vertical = 6.dp),
                    )
                }
            }

            if (editing == null) {
                FormSection(null) {
                    SwitchRow("Bereits ausgeglichen", draft.preSettled, { draft = draft.copy(preSettled = it) })
                }
            }
        }

        val issues = draft.issues
        if (issues.isNotEmpty() && draft.amountText.isNotEmpty()) issues.forEach { InlineMessage(it, MessageStyle.WARNING) }
    }
}

/** Currency code as a compact menu button (iOS `Menu` next to the amount). */
@Composable
private fun CurrencyMenu(currency: String, onChange: (String) -> Unit) {
    val c = TB.colors
    var open by remember { mutableStateOf(false) }
    Box {
        FilledTonalButton(onClick = { open = true }, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)) {
            Text(currency, style = TBType.mono(16, FontWeight.SemiBold), color = c.accent)
        }
        DropdownMenu(open, { open = false }, Modifier.heightIn(max = 360.dp)) {
            Currency.choices(listOf(currency)).forEach { code ->
                DropdownMenuItem(text = { Text(code, style = TBType.mono(15)) }, onClick = { open = false; onChange(code) })
            }
        }
    }
}
