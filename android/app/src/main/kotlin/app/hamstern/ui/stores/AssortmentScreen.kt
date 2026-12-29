package app.hamstern.ui.stores

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.hamstern.R
import app.hamstern.data.look
import app.hamstern.data.Look
import app.hamstern.data.AppData
import app.hamstern.data.Assorted
import app.hamstern.data.Feature
import app.hamstern.data.Price
import app.hamstern.data.PriceEntry
import app.hamstern.domain.formatCents
import app.hamstern.domain.formatNumber
import app.hamstern.domain.formatQuantity
import app.hamstern.domain.normalize
import app.hamstern.domain.parseCents
import app.hamstern.domain.parseQuantity
import app.hamstern.ui.Ui
import app.hamstern.ui.components.LookTile
import app.hamstern.ui.components.EmptyState
import app.hamstern.ui.components.HamsternTopBar
import app.hamstern.ui.components.Ic
import app.hamstern.ui.components.MainButton
import app.hamstern.ui.components.ToggleChip
import app.hamstern.ui.lists.OfferComparison
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt

private val DAY = DateTimeFormatter.ofPattern("d.M.yyyy")
private val PRICE_UNITS = listOf(null, "g", "kg", "ml", "l")

private val Price.day: String get() = DAY.format(observedAt.atZone(ZoneId.systemDefault()))

/** "1,19 €" oder "2,00 € für 1 kg". */
private val Price.text: String
    get() = formatCents(amountCents) + if (quantity == 1.0 && unit == null) "" else " für ${formatQuantity(quantity, unit)}"

/** Vergleichbar: pro Kilo, pro Liter oder pro Stück. */
private val Price.perUnit: String
    get() = when (unit) {
        null -> formatCents((amountCents / quantity).roundToInt())
        "kg", "g" -> formatCents((amountCents / quantity * if (unit == "g") 1000 else 1).roundToInt()) + "/kg"
        "l", "ml" -> formatCents((amountCents / quantity * if (unit == "ml") 1000 else 1).roundToInt()) + "/l"
        else -> text
    }

/** "1,19 € bei Rewe am 3.12.2026" */
fun Price.describe(data: AppData): String = listOfNotNull(text, data.chain(chainId)?.let { "bei ${it.name}" }, "am $day").joinToString(" ")

/** Das Sortiment einer Kette, wie es durch Einkäufe, Kassenzettel und eigene Eingaben entsteht. */
@Composable
fun AssortmentScreen(ui: Ui, data: AppData, chainId: String) {
    val chain = data.chain(chainId)
    if (chain == null) {
        LaunchedEffect(Unit) { ui.back() }
        return
    }
    var query by rememberSaveable { mutableStateOf("") }
    // Name des geöffneten Produkts, leer = neuer Preis
    var opened by rememberSaveable { mutableStateOf<String?>(null) }
    val all = data.assortment(chainId)
    val shown = normalize(query).let { q -> if (q.isEmpty()) all else all.filter { q in normalize(it.name) } }

    Column(Modifier.fillMaxSize().navigationBarsPadding().imePadding()) {
        HamsternTopBar("Sortiment", ui::back, chain.name)
        if (all.isEmpty()) {
            EmptyState(R.drawable.ic_coins, "Noch nichts bekannt", "Das Sortiment wächst mit jedem Einkauf und jedem Kassenzettel. Du kannst Preise auch selbst eintragen.", Modifier.weight(1f))
        } else {
            OutlinedTextField(query, { query = it.take(60) }, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), placeholder = { Text("Suchen") }, singleLine = true, shape = MaterialTheme.shapes.medium)
            LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(bottom = 16.dp)) {
                items(shown, key = { normalize(it.name) }) { entry ->
                    Row(
                        Modifier.fillMaxWidth().clickable(enabled = Feature.PRICES in data) { opened = entry.name }.heightIn(min = 60.dp).padding(horizontal = 16.dp, vertical = 6.dp),
                        Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
                    ) {
                        LookTile(data.products.exact(entry.name)?.look ?: Look(entry.categoryId), data.tree)
                        val latest = entry.prices.firstOrNull()
                        Column(Modifier.weight(1f)) {
                            Text(entry.name, style = MaterialTheme.typography.titleMedium)
                            if (Feature.PRICES in data) Text(latest?.let { "vom ${it.day}" } ?: "noch kein Preis", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (latest != null) Text(latest.perUnit, style = MaterialTheme.typography.titleMedium)
                    }
                }
            }
        }
        if (Feature.PRICES in data) MainButton("Preis eintragen", { opened = "" }, Modifier.fillMaxWidth().padding(16.dp), icon = R.drawable.ic_plus)
    }

    opened?.let { name ->
        PriceSheet(ui, data, all.firstOrNull { it.name == name } ?: Assorted("", null, emptyList()), chainId) { opened = null }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun PriceSheet(ui: Ui, data: AppData, entry: Assorted, chainId: String, onDismiss: () -> Unit) {
    val latest = entry.prices.firstOrNull()
    var name by rememberSaveable { mutableStateOf(entry.name) }
    var amount by rememberSaveable { mutableStateOf("") }
    var quantity by rememberSaveable { mutableStateOf(formatNumber(latest?.quantity?.takeIf { latest.unit != null } ?: 1.0)) }
    var unit by rememberSaveable { mutableStateOf(latest?.unit.takeIf { it in PRICE_UNITS }) }
    val cents = parseCents(amount)
    val count = parseQuantity(quantity)

    ModalBottomSheet(onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.imePadding().verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, bottom = 24.dp), Arrangement.spacedBy(12.dp)) {
            Text(entry.name.ifEmpty { "Preis eintragen" }, style = MaterialTheme.typography.titleLarge)
            if (entry.name.isEmpty()) {
                OutlinedTextField(name, { name = it.take(120) }, Modifier.fillMaxWidth(), label = { Text("Produkt, ohne Marke") }, singleLine = true, keyboardOptions = KeyboardOptions(KeyboardCapitalization.Sentences))
                val known = data.products.search(name, limit = 4).filter { normalize(it.name) != normalize(name) }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { known.forEach { p -> ToggleChip(p.name, false, { name = p.name }) } }
            }
            OfferComparison(data, null, entry.name)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    amount, { amount = it.take(9) }, Modifier.weight(1f), label = { Text("Preis") }, suffix = { Text("€") }, singleLine = true,
                    isError = amount.isNotBlank() && cents == null, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                )
                OutlinedTextField(
                    quantity, { quantity = it.take(8) }, Modifier.weight(1f), label = { Text("Für wie viel?") }, suffix = { Text(unit ?: "Stück") }, singleLine = true,
                    isError = count == null, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                )
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { PRICE_UNITS.forEach { u -> ToggleChip(u ?: "Stück", unit == u, { unit = u }) } }
            MainButton("Preis speichern", {
                if (cents != null && count != null) {
                    onDismiss()
                    ui.run { savePrices(listOf(PriceEntry(name.trim().replaceFirstChar { it.uppercase() }, cents, count, unit)), chainId, null) }
                }
            }, Modifier.fillMaxWidth(), enabled = name.isNotBlank() && cents != null && count != null && count > 0)

            if (entry.prices.isNotEmpty()) {
                Column {
                    Text("Bisherige Preise", style = MaterialTheme.typography.titleMedium)
                    entry.prices.take(20).forEach { p ->
                        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(p.text, style = MaterialTheme.typography.bodyLarge)
                                Text(listOfNotNull(p.day, data.store(p.storeId)?.name, p.rawText).joinToString(" · "), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            IconButton({
                                ui.run { setPriceDeleted(p.id, true) }
                                ui.message("Preis gelöscht", "Rückgängig") { setPriceDeleted(p.id, false) }
                            }) { Ic(R.drawable.ic_trash, "Preis ${p.text} löschen") }
                        }
                    }
                }
            }
        }
    }
}
