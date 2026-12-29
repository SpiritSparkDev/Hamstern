package app.hamstern.ui.receipt

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.hamstern.R
import app.hamstern.data.look
import app.hamstern.data.AppData
import app.hamstern.data.Feature
import app.hamstern.data.Item
import app.hamstern.data.PriceEntry
import app.hamstern.data.ReceiptSource
import app.hamstern.domain.ParsedReceipt
import app.hamstern.domain.ReviewLine
import app.hamstern.domain.formatCents
import app.hamstern.domain.formatQuantity
import app.hamstern.domain.matchReceipt
import app.hamstern.domain.normalize
import app.hamstern.domain.parseCents
import app.hamstern.domain.toReviewLine
import app.hamstern.receipt.ReadState
import app.hamstern.ui.Routes
import app.hamstern.ui.Ui
import app.hamstern.ui.components.LookTile
import app.hamstern.ui.components.EmptyState
import app.hamstern.ui.components.HamsternTopBar
import app.hamstern.ui.components.Ic
import app.hamstern.ui.components.MainButton
import app.hamstern.ui.components.ToggleChip
import app.hamstern.ui.lists.SectionHeader
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

private val PURCHASED = DateTimeFormatter.ofPattern("d.M.yyyy, HH:mm")

/** Eine Zeile samt dem, was gerade im Preisfeld steht. */
@Serializable
private data class PriceRow(val line: ReviewLine, val amount: String) {
    val cents get() = parseCents(amount)
    val valid get() = amount.isBlank() || cents != null

    fun toEntry(): PriceEntry? {
        val name = line.name ?: return null
        return cents?.let { PriceEntry(name, it, line.quantity, line.unit, line.itemId, line.rawText) }
    }
}

private val RowsSaver = Saver<List<PriceRow>, String>({ Json.encodeToString(it) }, { Json.decodeFromString(it) })

private fun ReviewLine.toRow() = PriceRow(this, amountCents?.let { formatCents(it).removeSuffix(" €") }.orEmpty())

private fun List<PriceRow>.replace(row: PriceRow) = map { if (it.line.id == row.line.id) row else it }

/** Wer hat bezahlt? Nur für die Abrechnung wichtig, deshalb ohne sie nicht zu sehen. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PayerPicker(data: AppData, payerId: String?, modifier: Modifier = Modifier, onChange: (String) -> Unit) {
    if (Feature.SETTLEMENT !in data || data.persons.size < 2) return
    Column(modifier) {
        Text("Wer hat bezahlt?", style = MaterialTheme.typography.titleMedium)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { data.persons.forEach { p -> ToggleChip(p.name, payerId == p.id, { onChange(p.id) }) } }
    }
}

@Composable
fun ReceiptScreen(ui: Ui, data: AppData, ending: Boolean) {
    val state by ui.receipts.state.collectAsStateWithLifecycle()
    when (val s = state) {
        // Nach einem Neustart der App ist das Bild weg, also zurück zur Auswahl.
        null -> LaunchedEffect(Unit) { ui.back() }
        ReadState.Reading -> Column(Modifier.fillMaxSize().navigationBarsPadding()) {
            HamsternTopBar("Kassenzettel", { ui.receipts.clear() })
            Column(Modifier.fillMaxSize(), Arrangement.spacedBy(16.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
                CircularProgressIndicator()
                Text("Hamstern liest den Kassenzettel", style = MaterialTheme.typography.titleMedium)
            }
        }
        is ReadState.Failed -> Column(Modifier.fillMaxSize().navigationBarsPadding()) {
            HamsternTopBar("Kassenzettel", { ui.receipts.clear() })
            Box(Modifier.weight(1f), Alignment.Center) { EmptyState(R.drawable.ic_receipt, "Das hat nicht geklappt", s.message) }
            MainButton("Noch einmal versuchen", { ui.receipts.clear() }, Modifier.fillMaxWidth().padding(16.dp))
        }
        is ReadState.Ready -> Review(ui, data, s.source, s.receipt, ending)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Review(ui: Ui, data: AppData, source: ReceiptSource, receipt: ParsedReceipt, ending: Boolean) {
    val session = remember { ui.repo.preferences.session.value.takeIf { ending } }
    val printedChain = data.chains.firstOrNull { it.name == receipt.chainName }
    var chainId by rememberSaveable { mutableStateOf(session?.chainId ?: printedChain?.id) }
    val purchasedAt = rememberSaveable { (receipt.purchasedAt?.atZone(ZoneId.systemDefault())?.toInstant() ?: Instant.now()).toEpochMilli() }.let(Instant::ofEpochMilli)
    val bought = remember(chainId) {
        if (session != null) data.cart(session).map { it.item }
        else data.boughtWithoutPrice(chainId, purchasedAt.minus(Duration.ofHours(6)), purchasedAt.plus(Duration.ofHours(6)))
    }
    // Andere Kette, andere bekannte Abkürzungen: dann neu zuordnen.
    var rows by rememberSaveable(chainId, stateSaver = RowsSaver) {
        mutableStateOf(matchReceipt(receipt.lines, bought, chainId?.let { data.prices.aliases(it) }.orEmpty(), data.products).map { it.toRow() })
    }
    var payerId by rememberSaveable { mutableStateOf(data.meId) }
    var assigning by rememberSaveable { mutableStateOf<Int?>(null) }

    val entries = rows.mapNotNull { it.toEntry() }
    val read = rows.filter { it.line.rawText != null }
    val missing = rows.filter { it.line.rawText == null }

    Column(Modifier.fillMaxSize().navigationBarsPadding().imePadding()) {
        HamsternTopBar(
            "Kassenzettel prüfen", { ui.receipts.clear() },
            listOfNotNull(data.chain(chainId)?.name, receipt.purchasedAt?.let { PURCHASED.format(it) }).joinToString(" · ").ifEmpty { null },
        )
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(bottom = 16.dp)) {
            item("check") {
                Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp), Arrangement.spacedBy(8.dp)) {
                    if (session?.chainId == null) {
                        Text("Von welchem Laden?", style = MaterialTheme.typography.titleMedium)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            data.chains.forEach { c -> ToggleChip(c.name, chainId == c.id, { chainId = if (chainId == c.id) null else c.id }) }
                        }
                    } else if (printedChain != null && printedChain.id != session.chainId) {
                        Text("Auf dem Zettel steht ${printedChain.name}. Ist es der richtige?", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyLarge)
                    }
                    PayerPicker(data, payerId) { payerId = it }
                    receipt.totalCents?.let { total -> TotalCheck(read.sumOf { it.cents ?: 0 } + receipt.depositCents, total) }
                }
            }
            priceRows(read, { rows = rows.replace(it) }) { assigning = it.line.id }
            if (missing.isNotEmpty()) {
                item("missing") { SectionHeader("Im Wagen, aber nicht auf dem Zettel erkannt") }
                priceRows(missing, { rows = rows.replace(it) }, null)
            }
        }
        val open = read.count { it.line.name == null }
        if (open > 0) {
            Text(
                if (open == 1) "1 Zeile ohne Produkt wird nicht gespeichert." else "$open Zeilen ohne Produkt werden nicht gespeichert.",
                Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        SaveButton(entries.size, rows.all { it.valid }) {
            val chain = chainId
            ui.run {
                val saved = saveReceipt(source, chain, session?.storeId, purchasedAt, receipt.totalCents, entries, payerId)
                val message = if (saved) "${countPrices(entries.size)} gespeichert" else "Dieser Kassenzettel ist schon gespeichert"
                if (ending) ui.leaveShopping(message) else {
                    ui.message(message)
                    ui.nav.popBackStack(Routes.HOME, false)
                }
                ui.receipts.clear()
            }
        }
    }

    rows.firstOrNull { it.line.id == assigning }?.let { row ->
        AssignSheet(data, row.line, missing.map { it.line }, { assigning = null }) { name, item ->
            assigning = null
            // Ein vorher zugeordneter Artikel aus dem Wagen darf nicht verloren gehen.
            val freed = bought.firstOrNull { it.id == row.line.itemId && it.id != item?.itemId }?.toReviewLine((rows.maxOf { it.line.id }) + 1)?.toRow()
            rows = rows.filter { item == null || it.line.id != item.id }.replace(row.copy(line = row.line.copy(name = name, itemId = item?.itemId))) + listOfNotNull(freed)
        }
    }
}

@Composable
private fun TotalCheck(read: Int, total: Int) {
    Row(Modifier.padding(top = 4.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
        if (read == total) {
            Ic(R.drawable.ic_circle_check, null, tint = MaterialTheme.colorScheme.tertiary)
            Text("Die Summe stimmt: ${formatCents(total)}", style = MaterialTheme.typography.bodyLarge)
        } else {
            Ic(R.drawable.ic_receipt, null)
            Text("Gelesen sind ${formatCents(read)}, auf dem Zettel stehen ${formatCents(total)}. Schau kurz über die Beträge.", style = MaterialTheme.typography.bodyLarge)
        }
    }
}

/** Preise ohne Kassenzettel eintippen, für alles im Wagen. */
@Composable
fun ManualPricesScreen(ui: Ui, data: AppData) {
    val session = remember { ui.repo.preferences.session.value }
    if (session == null) {
        LaunchedEffect(Unit) { ui.nav.popBackStack(Routes.HOME, false) }
        return
    }
    var rows by rememberSaveable(stateSaver = RowsSaver) {
        mutableStateOf(data.cart(session).map { it.item }.sortedBy { it.checkedAt }.mapIndexed { i, item -> item.toReviewLine(i).toRow() })
    }
    var payerId by rememberSaveable { mutableStateOf(data.meId) }
    val entries = rows.mapNotNull { it.toEntry() }
    Column(Modifier.fillMaxSize().navigationBarsPadding().imePadding()) {
        HamsternTopBar("Preise eintragen", ui::back, data.chain(session.chainId)?.name)
        LazyColumn(Modifier.weight(1f)) {
            if (rows.isEmpty()) item { EmptyState(R.drawable.ic_basket, "Der Wagen ist leer", "Hake beim Einkaufen ab, was du gekauft hast. Dann kannst du hier die Preise eintragen.") }
            else item { Text("Trag ein, was du weißt. Leere Felder bleiben einfach leer.", Modifier.padding(16.dp), style = MaterialTheme.typography.bodyLarge) }
            if (rows.isNotEmpty()) item { PayerPicker(data, payerId, Modifier.padding(horizontal = 16.dp)) { payerId = it } }
            priceRows(rows, { rows = rows.replace(it) }, null)
        }
        SaveButton(entries.size, rows.all { it.valid }) {
            ui.run {
                saveReceipt(ReceiptSource.MANUAL, session.chainId, session.storeId, Instant.now(), entries.sumOf { it.amountCents }, entries, payerId)
                ui.leaveShopping("${countPrices(entries.size)} gespeichert")
            }
        }
    }
}

private fun countPrices(n: Int) = if (n == 1) "1 Preis" else "$n Preise"

@Composable
private fun SaveButton(count: Int, valid: Boolean, onClick: () -> Unit) {
    // Doppelt getippt soll nicht doppelt speichern.
    var pressed by remember { mutableStateOf(false) }
    MainButton("${countPrices(count)} speichern", { pressed = true; onClick() }, Modifier.fillMaxWidth().padding(16.dp), enabled = count > 0 && valid && !pressed)
}

private fun LazyListScope.priceRows(rows: List<PriceRow>, onChange: (PriceRow) -> Unit, onAssign: ((PriceRow) -> Unit)?) {
    items(rows, key = { it.line.id }) { row ->
        val line = row.line
        val name = line.name ?: line.rawText.orEmpty()
        Row(
            Modifier.fillMaxWidth().heightIn(min = 64.dp).then(if (onAssign != null) Modifier.clickable(onClickLabel = "Produkt zuordnen") { onAssign(row) } else Modifier)
                .padding(horizontal = 16.dp, vertical = 4.dp),
            Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(line.name ?: "Was ist das?", style = MaterialTheme.typography.titleMedium, color = if (line.name == null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
                val details = listOfNotNull(line.rawText, formatQuantity(line.quantity, line.unit).takeIf { line.quantity != 1.0 || line.unit != null }?.let { "zusammen für $it" })
                if (details.isNotEmpty()) Text(details.joinToString(" · "), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            OutlinedTextField(
                row.amount, { onChange(row.copy(amount = it.take(9))) }, Modifier.width(120.dp).semantics { contentDescription = "Preis für $name" },
                singleLine = true, isError = !row.valid, suffix = { Text("€") }, textStyle = MaterialTheme.typography.bodyLarge.copy(textAlign = TextAlign.End),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Next),
            )
        }
    }
}

/** Welches Produkt steckt hinter der Abkürzung? Zuerst, was im Wagen noch keinen Preis hat. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun AssignSheet(data: AppData, line: ReviewLine, cart: List<ReviewLine>, onDismiss: () -> Unit, onAssign: (String?, ReviewLine?) -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    val results = remember(query) { data.products.search(query, limit = 6) }
    ModalBottomSheet(onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.imePadding().padding(start = 16.dp, end = 16.dp, bottom = 24.dp), Arrangement.spacedBy(8.dp)) {
            Text("Was ist „${line.rawText}“?", style = MaterialTheme.typography.titleLarge)
            Text("Hamstern merkt sich das für den nächsten Kassenzettel.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (cart.isNotEmpty()) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    cart.forEach { c -> ToggleChip(c.name.orEmpty(), false, { onAssign(c.name, c) }, icon = R.drawable.ic_basket) }
                }
            }
            OutlinedTextField(
                query, { query = it.take(120) }, Modifier.fillMaxWidth(), label = { Text("Anderes Produkt, ohne Marke") }, singleLine = true,
                keyboardOptions = KeyboardOptions(KeyboardCapitalization.Sentences),
            )
            results.forEach { p ->
                Row(Modifier.fillMaxWidth().clickable { onAssign(p.name, null) }.heightIn(min = 48.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                    LookTile(p.look, data.tree, size = 34.dp)
                    Text(p.name, style = MaterialTheme.typography.bodyLarge)
                }
            }
            val name = query.trim()
            if (name.isNotEmpty() && results.none { normalize(it.name) == normalize(name) }) {
                TextButton({ onAssign(name.replaceFirstChar { it.uppercase() }, null) }) { Text("„$name“ neu anlegen") }
            }
            if (line.name != null) TextButton({ onAssign(null, null) }) { Text("Diese Zeile nicht speichern") }
        }
    }
}
