package app.hamstern.ui.shop

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.hamstern.R
import app.hamstern.data.AppData
import app.hamstern.data.Feature
import app.hamstern.data.ShoppingTrip
import app.hamstern.domain.Fit
import app.hamstern.domain.ShoppingFilter
import app.hamstern.domain.fit
import app.hamstern.domain.fromOtherShop
import app.hamstern.domain.isShown
import app.hamstern.ui.Routes
import app.hamstern.ui.Ui
import app.hamstern.ui.components.Avatar
import app.hamstern.ui.components.HamsternTopBar
import app.hamstern.ui.components.MainButton
import app.hamstern.ui.components.Panel
import app.hamstern.ui.components.ToggleChip
import app.hamstern.ui.components.categoryIcon
import app.hamstern.ui.lists.StringSetSaver
import app.hamstern.ui.stores.StoreDialog
import java.time.Instant

private fun AppData.rows(filter: ShoppingFilter) = openItems.filter { fit(it, filter, tree).isShown }
private fun AppData.fits(filter: ShoppingFilter): List<Fit> = openItems.map { fit(it, filter, tree) }.filter { it.isShown }

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ShopStartScreen(ui: Ui, data: AppData) {
    var chosen by rememberSaveable { mutableStateOf(false) }
    var chainId by rememberSaveable { mutableStateOf<String?>(null) }
    var storeId by rememberSaveable { mutableStateOf<String?>(null) }
    var categoryIds by rememberSaveable(stateSaver = StringSetSaver) { mutableStateOf(emptySet()) }
    var addingStore by rememberSaveable { mutableStateOf(false) }

    val chain = data.chain(chainId)
    val stores = data.stores.filter { it.chainId == chainId }
    val rows = data.rows(data.shoppingFilter(chainId, categoryIds))
    val count = rows.size
    val costs = data.costs(rows, chainId, storeId)

    fun choose(id: String?) {
        chosen = true
        if (id != chainId) {
            chainId = id
            // Wer nur eine Filiale kennt, meint meistens die.
            storeId = data.stores.filter { it.chainId == id }.singleOrNull()?.id
        }
    }

    Column(Modifier.fillMaxSize()) {
        HamsternTopBar("Wo kaufst du ein?")
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
            Arrangement.spacedBy(24.dp),
        ) {
            JoinShopping(ui, data)
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                val tiles = data.chains.map { it.id to it.name } + (null to "Woanders")
                tiles.chunked(2).forEach { pair ->
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        pair.forEach { (id, name) ->
                            val c = data.chain(id)
                            ChainTile(
                                name, c?.let { Color(it.chain.color) }, data.fits(data.shoppingFilter(id)),
                                chosen && chainId == id, Modifier.weight(1f),
                            ) { choose(id) }
                        }
                        if (pair.size == 1) Box(Modifier.weight(1f))
                    }
                }
            }

            if (chosen && chain != null && (Feature.ROUTE in data || stores.isNotEmpty())) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Welche Filiale?", style = MaterialTheme.typography.titleMedium)
                    if (Feature.ROUTE in data) Text("Mit Filiale lernt Hamstern den Laufweg und sortiert die Liste danach.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        stores.forEach { s -> ToggleChip(s.name, storeId == s.id, { storeId = if (storeId == s.id) null else s.id }) }
                        ToggleChip("Neue Filiale", false, { addingStore = true }, icon = R.drawable.ic_plus)
                    }
                }
            }

            if (chosen) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Was suchst du?", style = MaterialTheme.typography.titleMedium)
                    CategoryFilter(data, categoryIds, chain?.categoryIds) { categoryIds = it }
                }
            }
        }
        if (chosen) costs.text?.let { Text("Voraussichtlich $it", Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp), style = MaterialTheme.typography.titleMedium) }
        MainButton(
            when {
                !chosen -> "Laden auswählen"
                count == 1 -> "Los, 1 Artikel"
                else -> "Los, $count Artikel"
            },
            {
                ui.shop(chainId, storeId, categoryIds)
            },
            Modifier.fillMaxWidth().padding(16.dp), enabled = chosen,
        )
    }

    if (addingStore && chain != null) {
        StoreDialog(ui, chain, null, { addingStore = false }) { storeId = it }
    }
}

private fun Ui.shop(chainId: String?, storeId: String?, categoryIds: Set<String> = emptySet(), joining: ShoppingTrip? = null) {
    run { startShopping(chainId, storeId, categoryIds, joining) }
    nav.navigate(Routes.SHOP) { popUpTo(Routes.HOME) }
}

/** Wer gerade unterwegs ist. Ein Tipp, und beide kaufen aus demselben Wagen. */
@Composable
fun JoinShopping(ui: Ui, data: AppData) {
    // Wer schon einkauft, soll seinen Einkauf nicht aus Versehen ersetzen.
    if (ui.repo.preferences.session.collectAsStateWithLifecycle().value != null) return
    data.othersShopping(Instant.now()).distinctBy { it.personId }.forEach { trip ->
        val person = data.person(trip.personId) ?: return@forEach
        val shop = data.store(trip.storeId)?.name ?: data.chain(trip.chainId)?.name
        Panel {
            Row(Modifier.padding(12.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                Avatar(person, size = 36.dp)
                Text("${person.name} kauft gerade ein" + if (shop == null) "" else ": $shop", Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                if (trip.chainId != null) Button({ ui.shop(trip.chainId, trip.storeId, joining = trip) }, shape = MaterialTheme.shapes.small) { Text("Mit einkaufen") }
            }
        }
    }
}

@Composable
private fun ChainTile(name: String, color: Color?, fits: List<Fit>, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Surface(
        onClick, modifier.heightIn(min = 76.dp).semantics { role = Role.RadioButton; this.selected = selected },
        shape = MaterialTheme.shapes.medium,
        color = if (selected) scheme.secondaryContainer else scheme.surfaceContainerLow,
        border = if (selected) BorderStroke(2.dp, scheme.primary) else null,
    ) {
        Row(Modifier.padding(14.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            Box(Modifier.size(14.dp).background(color ?: scheme.outline, CircleShape))
            Column {
                Text(name, style = MaterialTheme.typography.titleMedium, maxLines = 1)
                val others = fits.count { it.fromOtherShop }
                Text("${fits.size} Artikel", style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant)
                if (others > 0) Text("davon $others von anderen", style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
            }
        }
    }
}

/** "Nur Lebensmittel" oder einzelne Bereiche. Nichts gewählt heißt alles. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CategoryFilter(data: AppData, selected: Set<String>, range: Set<String>?, onChange: (Set<String>) -> Unit) {
    val tree = data.tree
    val inRange = tree.mids.filter { range == null || it.id in range }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ToggleChip("Alles", selected.isEmpty(), { onChange(emptySet()) })
        tree.coarse.forEach { c ->
            ToggleChip(c.name, c.id in selected, {
                // Grob und fein schließen sich aus, sonst wäre unklar, was gilt.
                onChange(if (c.id in selected) emptySet() else setOf(c.id))
            })
        }
        inRange.forEach { mid ->
            ToggleChip(mid.name, mid.id in selected, {
                val mids = selected.filterTo(mutableSetOf()) { id -> tree[id]?.level == 2 }
                onChange(if (mid.id in mids) mids - mid.id else mids + mid.id)
            }, icon = categoryIcon(mid.icon))
        }
    }
}
