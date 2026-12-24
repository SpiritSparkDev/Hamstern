package app.hamstern.ui.stores

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.unit.dp
import app.hamstern.R
import app.hamstern.data.AppData
import app.hamstern.domain.PlacedZone
import app.hamstern.domain.iconName
import app.hamstern.ui.Ui
import app.hamstern.ui.components.CategoryTile
import app.hamstern.ui.components.EmptyState
import app.hamstern.ui.components.HamsternTopBar
import app.hamstern.ui.components.Ic
import app.hamstern.ui.components.Panel
import app.hamstern.ui.shop.ZoneDialog

@Composable
fun LayoutScreen(ui: Ui, data: AppData, storeId: String) {
    val store = data.store(storeId)
    val chain = data.chain(store?.chainId)
    if (store == null) {
        LaunchedEffect(Unit) { ui.back() }
        return
    }
    val layout = data.layout(storeId)
    val zones = layout.zones
    var menu by remember { mutableStateOf(false) }
    var editing by rememberSaveable { mutableStateOf(false) }
    var adding by rememberSaveable { mutableStateOf(false) }
    var renaming by rememberSaveable { mutableStateOf<String?>(null) }

    fun save(changed: List<PlacedZone>) = ui.run { saveLayout(storeId, changed) }
    fun move(from: Int, to: Int) = save(zones.toMutableList().apply { add(to, removeAt(from)) })

    Column(Modifier.fillMaxSize().navigationBarsPadding()) {
        HamsternTopBar(store.name, ui::back, store.address) {
            Box {
                IconButton({ menu = true }) { Ic(R.drawable.ic_dots_vertical, "Mehr") }
                DropdownMenu(menu, { menu = false }) {
                    if (chain != null) DropdownMenuItem({ Text("Filiale bearbeiten") }, { menu = false; editing = true }, leadingIcon = { Ic(R.drawable.ic_pencil, null) })
                    if (data.isCustomized(storeId) && layout.walkCount > 0) {
                        DropdownMenuItem({ Text("Gelernte Reihenfolge") }, {
                            menu = false
                            ui.run { resetLayout(storeId) }
                            ui.message("Eigene Anpassungen verworfen", "Rückgängig") { saveLayout(storeId, zones) }
                        }, leadingIcon = { Ic(R.drawable.ic_arrow_back_up, null) })
                    }
                    DropdownMenuItem({ Text("Filiale löschen") }, {
                        menu = false
                        ui.run { setStoreDeleted(storeId, true) }
                        ui.message("${store.name} gelöscht", "Rückgängig") { setStoreDeleted(storeId, false) }
                    }, leadingIcon = { Ic(R.drawable.ic_trash, null) })
                }
            }
        }
        LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (zones.isEmpty()) {
                item { EmptyState(R.drawable.ic_route, "Laufweg noch unbekannt", "Starte einen Einkauf in dieser Filiale und tippe unten auf „Aufnehmen“. Danach steht hier die Reihenfolge der Bereiche.") }
            } else {
                item {
                    Text(
                        "So läufst du durch den Laden. Die Einkaufsliste folgt dieser Reihenfolge.",
                        Modifier.padding(bottom = 4.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            itemsIndexed(zones, key = { _, z -> z.zone.id }) { i, z ->
                ZoneRow(
                    z, data, Modifier.animateItem(),
                    onUp = if (i > 0) { { move(i, i - 1) } } else null,
                    onDown = if (i < zones.lastIndex) { { move(i, i + 1) } } else null,
                    onToggleHidden = { save(zones.map { if (it.zone.id == z.zone.id) it.copy(hidden = !it.hidden) else it }) },
                    onEdit = { renaming = z.zone.id },
                )
            }
            item {
                TextButton({ adding = true }) {
                    Ic(R.drawable.ic_flag, null)
                    Text("Zwischenstopp einfügen", Modifier.padding(start = 8.dp))
                }
            }
        }
    }

    if (editing && chain != null) StoreDialog(ui, chain, store, { editing = false })
    if (adding) ZoneDialog(data, "Zwischenstopp", "Zum Beispiel Flaschenautomat", onDismiss = { adding = false }) { name, categoryId ->
        ui.run { addStopover(storeId, name, categoryId, zones) }
    }
    zones.firstOrNull { it.zone.id == renaming }?.zone?.let { zone ->
        ZoneDialog(data, "Bereich bearbeiten", "Name", zone.name, zone.categoryId, { renaming = null }) { name, categoryId ->
            ui.run { updateZone(zone, name, categoryId) }
        }
    }
}

@Composable
private fun ZoneRow(z: PlacedZone, data: AppData, modifier: Modifier, onUp: (() -> Unit)?, onDown: (() -> Unit)?, onToggleHidden: () -> Unit, onEdit: () -> Unit) {
    val name = z.zone.name
    Panel(modifier.alpha(if (z.hidden) 0.5f else 1f), onClick = onEdit) {
        Row(Modifier.padding(start = 12.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            CategoryTile(z.zone.categoryId, data.tree, size = 34.dp, icon = z.zone.iconName(data.tree))
            Column(Modifier.weight(1f).padding(start = 12.dp)) {
                Text(name, style = MaterialTheme.typography.bodyLarge)
                val hint = when {
                    z.hidden -> "ausgeblendet"
                    z.isStopover -> "Zwischenstopp"
                    else -> null
                }
                if (hint != null) Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            IconButton(onToggleHidden) { Ic(if (z.hidden) R.drawable.ic_eye_off else R.drawable.ic_eye, if (z.hidden) "$name einblenden" else "$name ausblenden") }
            IconButton({ onUp?.invoke() }, enabled = onUp != null) { Ic(R.drawable.ic_arrow_up, "$name nach vorn") }
            IconButton({ onDown?.invoke() }, enabled = onDown != null) { Ic(R.drawable.ic_arrow_down, "$name nach hinten") }
        }
    }
}
