package app.hamstern.ui.lists

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.hamstern.R
import app.hamstern.data.AppData
import app.hamstern.data.Feature
import app.hamstern.data.Place
import app.hamstern.data.Placement
import app.hamstern.data.isOccasion
import app.hamstern.domain.compare
import app.hamstern.ui.Routes
import app.hamstern.ui.Ui
import app.hamstern.ui.components.Ic
import app.hamstern.ui.components.MainButton
import app.hamstern.ui.components.ToggleChip

/** Läden zum An- und Abwählen, dazu höchstens ein Anlass. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PlacePicker(data: AppData, place: Place, onNewOccasion: () -> Unit, onChange: (Place) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Column {
            Text("In welchem Laden kaufen?", style = MaterialTheme.typography.titleMedium)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                data.chains.forEach { c ->
                    val on = c.id in place.chainIds
                    ToggleChip(c.name, on, { onChange(place.copy(chainIds = if (on) place.chainIds - c.id else place.chainIds + c.id)) }, icon = R.drawable.ic_building_store)
                }
            }
            if (place.chainIds.size > 1) {
                Text("Steht auf jeder dieser Listen. Einmal abgehakt, ist er überall erledigt.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (Feature.OCCASIONS in data || data.lists.any { it.isOccasion }) Column {
            Text("Für einen Anlass sammeln", style = MaterialTheme.typography.titleMedium)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                data.lists.filter { it.isOccasion }.forEach { l ->
                    val on = l.id == place.occasionId
                    ToggleChip(l.name, on, { onChange(place.copy(occasionId = if (on) null else l.id)) }, icon = R.drawable.ic_list_check)
                }
                if (Feature.OCCASIONS in data) ToggleChip("Neuer Anlass", false, onNewOccasion, icon = R.drawable.ic_plus)
            }
        }
    }
}

val PlaceSaver = listSaver<Place, String>({ listOf(it.occasionId.orEmpty()) + it.chainIds }, { Place(it.first().ifEmpty { null }, it.drop(1).toSet()) })

/** Wohin mit einem Artikel? Öffnet sich über die drei Punkte und beim Wischen, überall mit denselben Zielen. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MoveSheet(
    ui: Ui,
    data: AppData,
    itemId: String,
    /** Nur beim Einkaufen: der Artikel ist hier nicht zu bekommen. */
    onNotFound: (() -> Unit)? = null,
    onDismiss: () -> Unit,
) {
    val row = data.items.firstOrNull { it.item.id == itemId }
    if (row == null) {
        LaunchedEffect(Unit) { onDismiss() }
        return
    }
    var creating by rememberSaveable { mutableStateOf(false) }
    val current = data.placeOf(row)
    var place by rememberSaveable(stateSaver = PlaceSaver) { mutableStateOf(current) }
    val name = row.item.name

    if (creating) {
        ListDialog(ui, null, onDismiss = { creating = false }) { id -> place = place.copy(occasionId = id) }
        return
    }

    ModalBottomSheet(onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, bottom = 24.dp), Arrangement.spacedBy(12.dp)) {
            Text(name, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge)
            if (onNotFound != null) {
                MainButton("Gab's hier nicht", { onDismiss(); onNotFound() }, Modifier.fillMaxWidth(), icon = R.drawable.ic_shopping_cart_off)
                HorizontalDivider()
            }
            PlacePicker(data, place, { creating = true }) { place = it }
            OfferComparison(data, row.item.productId, name)
            MainButton(if (place.isEmpty && !current.isEmpty) "Zurück zu „Noch zu verteilen“" else "Übernehmen", {
                onDismiss()
                val target = place
                val where = data.describe(target)
                ui.run {
                    val before = assign(listOf(itemId), target)
                    val text = when {
                        target.isEmpty -> "$name ist wieder unverteilt"
                        // Ein eben erst angelegter Anlass kann hier noch fehlen.
                        where.isEmpty() -> "$name zugeordnet"
                        else -> "$name jetzt bei $where"
                    }
                    ui.message(text, "Rückgängig") { undoAssign(before) }
                }
            }, Modifier.fillMaxWidth(), enabled = place != current)
            HorizontalDivider()
            Column {
                Action(R.drawable.ic_pencil, "Bearbeiten") { onDismiss(); ui.nav.navigate(Routes.item(itemId)) }
                Action(R.drawable.ic_trash, "Löschen") {
                    onDismiss()
                    ui.run { setItemDeleted(itemId, true) }
                    ui.message("$name gelöscht", "Rückgängig") { setItemDeleted(itemId, false) }
                }
            }
        }
    }
}

@Composable
private fun Action(icon: Int, text: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).heightIn(min = 52.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
        Ic(icon, null)
        Text(text, style = MaterialTheme.typography.bodyLarge)
    }
}

/** Was der Artikel zuletzt in den Läden gekostet hat, günstigster zuerst. Erst ab zwei Läden gibt es etwas zu vergleichen. */
@Composable
fun OfferComparison(data: AppData, productId: String?, name: String) {
    if (Feature.CHEAPEST !in data) return
    val offers = data.prices.compare(productId, name).filter { data.chain(it.chainId) != null }
    if (offers.size < 2) return
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Ic(R.drawable.ic_tag, null, tint = MaterialTheme.colorScheme.tertiary)
        Column {
            val tied = offers.first().cents == offers.last().cents
            Text(if (tied) "Überall gleich teuer" else "Zuletzt am günstigsten bei ${data.chain(offers.first().chainId)?.name}", style = MaterialTheme.typography.titleSmall)
            Text(
                offers.joinToString(" · ") { "${data.chain(it.chainId)?.name} ${it.text}" },
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** Ausverkauft, und für keinen anderen Laden notiert: Wo dann? Bekannte Läden stehen oben. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NotFoundSheet(ui: Ui, data: AppData, before: Placement, hereId: String?, onDismiss: () -> Unit) {
    val row = data.items.firstOrNull { it.item.id == before.itemId } ?: return
    val name = row.item.name
    val offers = data.prices.compare(row.item.productId, name).associateBy { it.chainId }
    val shops = data.chains.filter { it.id != hereId }
        .map { it to data.shoppingFilter(it.id).known.same(row.item) }
        .sortedWith(compareBy({ !it.second }, { offers[it.first.id]?.cents ?: Int.MAX_VALUE }))
    ModalBottomSheet(onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, bottom = 24.dp)) {
            Text("$name woanders kaufen?", Modifier.semantics { heading() }.padding(bottom = 8.dp), style = MaterialTheme.typography.titleLarge)
            shops.forEach { (shop, known) ->
                val offer = offers[shop.id]?.takeIf { Feature.CHEAPEST in data }
                Row(
                    Modifier.fillMaxWidth().clickable {
                        onDismiss()
                        ui.run {
                            assign(listOf(before.itemId), Place(data.placeOf(row).occasionId, setOf(shop.id)))
                            ui.message("$name jetzt bei ${shop.name}", "Rückgängig") { undoNotFound(before) }
                        }
                    }.heightIn(min = 56.dp),
                    Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
                ) {
                    Box(Modifier.size(14.dp).background(Color(shop.chain.color), CircleShape))
                    Text(shop.name, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                    Text(
                        listOfNotNull("gab es dort schon".takeIf { known }, offer?.let { "zuletzt ${it.text}" }).joinToString(", "),
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            TextButton({
                onDismiss()
                ui.message("$name bleibt auf der Liste", "Rückgängig") { undoNotFound(before) }
            }) { Text("Später entscheiden") }
        }
    }
}
