package app.hamstern.ui.lists

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.hamstern.R
import app.hamstern.data.AppData
import app.hamstern.data.Feature
import app.hamstern.data.Item
import app.hamstern.data.ItemDraft
import app.hamstern.data.PriceEntry
import app.hamstern.domain.UNIT_CHOICES
import app.hamstern.domain.formatNumber
import app.hamstern.domain.formatQuantity
import app.hamstern.domain.hostOf
import app.hamstern.domain.isMeasured
import app.hamstern.domain.normalize
import app.hamstern.domain.parseCents
import app.hamstern.domain.parseQuantity
import app.hamstern.domain.parseUrl
import app.hamstern.ui.Routes
import app.hamstern.ui.Ui
import app.hamstern.ui.components.CategoryPickerSheet
import app.hamstern.ui.components.CategoryTile
import app.hamstern.ui.components.HamsternTopBar
import app.hamstern.ui.components.Ic
import app.hamstern.ui.components.MainButton
import app.hamstern.ui.components.Panel
import app.hamstern.ui.components.Stepper
import app.hamstern.ui.components.ToggleChip
import app.hamstern.ui.stores.describe
import kotlin.math.roundToInt

private val SharesSaver = listSaver<Map<String, Double>, String>({ m -> m.map { "${it.key} ${it.value}" } }, { l -> l.associate { it.substringBefore(' ') to it.substringAfter(' ').toDouble() } })

val StringSetSaver = listSaver<Set<String>, String>({ it.toList() }, { it.toSet() })

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ItemScreen(ui: Ui, data: AppData, itemId: String) {
    val row = data.items.firstOrNull { it.item.id == itemId }
    if (row == null) {
        LaunchedEffect(Unit) { ui.back() }
        return
    }
    val item = row.item
    var name by rememberSaveable { mutableStateOf(item.name) }
    var quantity by rememberSaveable { mutableStateOf(item.quantity?.let(::formatNumber).orEmpty()) }
    var unit by rememberSaveable { mutableStateOf(item.unit) }
    var note by rememberSaveable { mutableStateOf(item.note.orEmpty()) }
    var categoryId by rememberSaveable { mutableStateOf(item.categoryId) }
    var place by rememberSaveable(stateSaver = PlaceSaver) { mutableStateOf(data.placeOf(row)) }
    var creating by rememberSaveable { mutableStateOf(false) }
    var only by rememberSaveable { mutableStateOf(item.onlyAtChain) }
    var requesters by rememberSaveable(stateSaver = SharesSaver) { mutableStateOf(row.item.let { data.more.wishes.requesters[it.id] }.orEmpty().associate { it.personId to it.share }) }
    var picking by rememberSaveable { mutableStateOf(false) }

    var url by rememberSaveable { mutableStateOf(item.url.orEmpty()) }
    val urlValid = url.isBlank() || parseUrl(url) != null
    var price by rememberSaveable { mutableStateOf("") }

    val priceValid = price.isBlank() || parseCents(price) != null
    val quantityValid = quantity.isBlank() || parseQuantity(quantity) != null

    Column(Modifier.fillMaxSize().navigationBarsPadding().imePadding()) {
        HamsternTopBar("Artikel", ui::back) {
            IconButton({
                ui.run { setItemDeleted(itemId, true) }
                ui.message("${item.name} gelöscht", "Rückgängig") { setItemDeleted(itemId, false) }
            }) { Ic(R.drawable.ic_trash, "Artikel löschen") }
        }
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
            Arrangement.spacedBy(16.dp),
        ) {
            OutlinedTextField(name, { name = it.take(120) }, Modifier.fillMaxWidth(), label = { Text("Name") }, singleLine = true, keyboardOptions = KeyboardOptions(KeyboardCapitalization.Sentences))

            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                OutlinedTextField(
                    quantity, { quantity = it.take(8) }, Modifier.fillMaxWidth(), label = { Text("Menge") }, singleLine = true,
                    isError = !quantityValid, supportingText = if (quantityValid) null else { { Text("Bitte eine Zahl eingeben, zum Beispiel 1,5") } },
                    suffix = unit?.let { { Text(it) } }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    (UNIT_CHOICES + listOfNotNull(unit)).distinct().forEach { u -> ToggleChip(u, unit == u, { unit = if (unit == u) null else u }) }
                }
            }

            // Nach Gewicht gilt der Preis für die ganze Menge, sonst für ein Stück.
            val amount = parseQuantity(quantity) ?: 1.0
            val measured = isMeasured(unit)
            val last = data.prices.history(item.productId, name).firstOrNull()
            if (Feature.PRICES in data) OutlinedTextField(
                price, { price = it.take(9) }, Modifier.fillMaxWidth(),
                label = { Text(if (measured) "Preis für ${formatQuantity(amount, unit)}" else "Preis pro Stück oder Packung") },
                singleLine = true, isError = !priceValid, suffix = { Text("€") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                supportingText = when {
                    !priceValid -> { { Text("Bitte einen Betrag eingeben, zum Beispiel 1,19") } }
                    last != null -> { { Text("Zuletzt ${last.describe(data)}") } }
                    else -> null
                },
            )

            Panel {
                Row(Modifier.clickable { picking = true }.padding(12.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                    CategoryTile(categoryId, data.tree)
                    Column(Modifier.weight(1f)) {
                        Text(data.tree[categoryId]?.name ?: "Keine Kategorie", style = MaterialTheme.typography.titleMedium)
                        val parents = data.tree.path(categoryId).drop(1).reversed().joinToString(" › ") { it.name }
                        Text(parents.ifEmpty { "Antippen, um eine zu wählen" }, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Ic(R.drawable.ic_chevron_right, null)
                }
            }

            PlacePicker(data, place, { creating = true }) { place = it }
            OfferComparison(data, item.productId, name)
            if (place.chainIds.isNotEmpty()) {
                Row(
                    Modifier.fillMaxWidth().toggleable(only, role = Role.Switch, onValueChange = { only = it }).padding(vertical = 8.dp),
                    Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("Nur dort kaufen", style = MaterialTheme.typography.bodyLarge)
                        Text("In anderen Läden wird der Artikel ausgeblendet", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(only, null)
                }
            }

            if (Feature.REQUESTERS in data && data.persons.size > 1) {
                Column {
                    Text("Auf Wunsch von", style = MaterialTheme.typography.titleMedium)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        data.persons.forEach { p ->
                            ToggleChip(p.name, p.id in requesters, { requesters = if (p.id in requesters) requesters - p.id else requesters + (p.id to 1.0) })
                        }
                    }
                    if (Feature.SETTLEMENT in data && requesters.size > 1) {
                        Text("Wer zahlt wie viel davon?", Modifier.padding(top = 8.dp), style = MaterialTheme.typography.titleSmall)
                        val total = requesters.values.sum()
                        data.persons.filter { it.id in requesters }.forEach { p ->
                            val share = requesters.getValue(p.id)
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("${p.name}: ${(share / total * 100).roundToInt()} %", Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                                Stepper(share.roundToInt(), "Anteil von ${p.name}", 1..9) { requesters = requesters + (p.id to it.toDouble()) }
                            }
                        }
                    }
                }
            }

            if (Feature.BARCODE in data) Barcodes(ui, item)

            OutlinedTextField(note, { note = it.take(300) }, Modifier.fillMaxWidth(), label = { Text("Notiz") }, placeholder = { Text("Am liebsten die mit weniger Zucker") }, keyboardOptions = KeyboardOptions(KeyboardCapitalization.Sentences))

            if (Feature.LINKS in data) {
                val uris = LocalUriHandler.current
                OutlinedTextField(
                    url, { url = it.trim().take(2000) }, Modifier.fillMaxWidth(), label = { Text("Link") }, placeholder = { Text("Zum Beispiel zu Amazon") }, singleLine = true,
                    isError = !urlValid, supportingText = if (urlValid) null else { { Text("Das ist keine Web-Adresse") } }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                )
                parseUrl(url)?.let { link ->
                    OutlinedButton({ runCatching { uris.openUri(link) }.onFailure { ui.message("Dafür ist kein Browser eingerichtet") } }, Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium) {
                        Text("Bei ${hostOf(link)} öffnen")
                    }
                }
            }

            data.person(item.addedBy)?.let {
                Text("Eingetragen von ${if (it.id == data.meId) "dir" else it.name}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        MainButton("Speichern", {
            val draft = ItemDraft(name, parseQuantity(quantity), unit, categoryId, note, place, only, requesters, url = parseUrl(url))
            val entry = parseCents(price)?.let { cents ->
                PriceEntry(name, cents, if (isMeasured(unit)) parseQuantity(quantity) ?: 1.0 else 1.0, unit.takeIf(::isMeasured), itemId)
            }
            // Bei mehreren Läden ist offen, wo der Preis gilt.
            val chainId = place.chainIds.singleOrNull()
            ui.run {
                updateItem(itemId, draft)
                if (entry != null) savePrices(listOf(entry), chainId, null)
            }
            ui.back()
        }, Modifier.fillMaxWidth().padding(16.dp), enabled = name.isNotBlank() && quantityValid && priceValid && urlValid)
    }

    if (creating) ListDialog(ui, null, { creating = false }) { id -> place = place.copy(occasionId = id) }
    if (picking) CategoryPickerSheet(data.tree, categoryId, { picking = false }) { categoryId = it; picking = false }
}

/** Alle Barcodes, die für dieses Produkt stehen. Gleiches von verschiedenen Marken bleibt so ein Artikel. */
@Composable
private fun Barcodes(ui: Ui, item: Item) {
    val all by ui.repo.barcodes.collectAsStateWithLifecycle(emptyList())
    // Über den Namen, weil eine eigene Fassung eines Katalogprodukts eine andere ID hat.
    val codes = all.filter { normalize(it.name) == normalize(item.name) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Barcodes", style = MaterialTheme.typography.titleMedium)
        Text(
            if (codes.isEmpty()) "Noch keiner. Du kannst mehrere scannen, zum Beispiel von jeder Eigenmarke einen." else "Alle zählen als ${item.name}, egal von welcher Marke.",
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (codes.isNotEmpty()) {
            Panel {
                codes.forEach { code ->
                    Row(Modifier.padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(code.ean, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                        IconButton({
                            ui.run { setBarcodeDeleted(code.ean, true) }
                            ui.message("Barcode entfernt", "Rückgängig") { setBarcodeDeleted(code.ean, false) }
                        }) { Ic(R.drawable.ic_trash, "Barcode ${code.ean} entfernen") }
                    }
                }
            }
        }
        OutlinedButton({ ui.nav.navigate(Routes.scanFor(item.id)) }, Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium) {
            Ic(R.drawable.ic_barcode, null)
            Text(if (codes.isEmpty()) "Barcode scannen" else "Weiteren Barcode scannen", Modifier.padding(start = 10.dp))
        }
    }
}
