package app.hamstern.ui.stores

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.hamstern.R
import app.hamstern.data.AppData
import app.hamstern.data.ChainWithCategories
import app.hamstern.data.Feature
import app.hamstern.data.Store
import app.hamstern.ui.Routes
import app.hamstern.ui.Ui
import app.hamstern.ui.components.CategoryTile
import app.hamstern.ui.components.ChainBadge
import app.hamstern.ui.components.HamsternTopBar
import app.hamstern.ui.components.Ic
import app.hamstern.ui.components.MainButton
import app.hamstern.ui.components.NameDialog
import app.hamstern.ui.components.Panel
import app.hamstern.ui.lists.StringSetSaver
import app.hamstern.ui.settings.ActionRow

@Composable
fun StoresScreen(ui: Ui, data: AppData) {
    var addingTo by rememberSaveable { mutableStateOf<String?>(null) }

    LazyColumn(Modifier.fillMaxSize().statusBarsPadding(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Läden", Modifier.weight(1f), style = MaterialTheme.typography.headlineLarge)
                TextButton({ ui.nav.navigate(Routes.chain(null)) }) {
                    Ic(R.drawable.ic_plus, null, Modifier.size(18.dp))
                    Text("Neue Kette", Modifier.padding(start = 6.dp))
                }
            }
        }
        if (Feature.RECEIPTS in data) item {
            Panel { ActionRow(R.drawable.ic_receipt, "Kassenzettel einlesen", "Übernimmt die Preise ins Sortiment des Ladens") { ui.nav.navigate(Routes.receiptSource(ending = false)) } }
        }
        items(data.chains, key = { it.id }) { chain ->
            val assortment = data.assortment(chain.id)
            Panel {
                Row(Modifier.padding(start = 16.dp, end = 4.dp, top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Row(Modifier.weight(1f), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                        ChainBadge(chain.chain)
                        Text("${chain.categoryIds.size} Bereiche", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    IconButton({ ui.nav.navigate(Routes.chain(chain.id)) }) { Ic(R.drawable.ic_pencil, "${chain.name} bearbeiten", Modifier.size(20.dp)) }
                }
                data.stores.filter { it.chainId == chain.id }.forEach { store -> StoreRow(data, store) { ui.nav.navigate(Routes.layout(store.id)) } }
                Row(Modifier.padding(start = 4.dp, bottom = 4.dp)) {
                    TextButton({ addingTo = chain.id }) {
                        Ic(R.drawable.ic_plus, null, Modifier.size(18.dp))
                        Text("Filiale", Modifier.padding(start = 6.dp))
                    }
                    TextButton({ ui.nav.navigate(Routes.assortment(chain.id)) }) {
                        Ic(R.drawable.ic_coins, null, Modifier.size(18.dp))
                        Text((if (Feature.PRICES in data) "Sortiment und Preise" else "Sortiment") + if (assortment.isEmpty()) "" else " (${assortment.size})", Modifier.padding(start = 6.dp))
                    }
                }
            }
        }
    }

    data.chain(addingTo)?.let { StoreDialog(ui, it, null, { addingTo = null }) }
}

@Composable
private fun StoreRow(data: AppData, store: Store, onClick: () -> Unit) {
    val walks = data.layout(store.id).walkCount
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 6.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Ic(R.drawable.ic_map_pin, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Column(Modifier.weight(1f)) {
            Text(store.name, style = MaterialTheme.typography.bodyLarge)
            val state = when (walks) {
                0 -> "Laufweg noch nicht aufgenommen"
                1 -> "Laufweg aus 1 Aufnahme"
                else -> "Laufweg aus $walks Aufnahmen"
            }
            val details = listOfNotNull(store.address, state.takeIf { Feature.ROUTE in data })
            if (details.isNotEmpty()) Text(details.joinToString(" · "), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Ic(R.drawable.ic_chevron_right, null)
    }
}

@Composable
fun StoreDialog(ui: Ui, chain: ChainWithCategories, store: Store?, onDismiss: () -> Unit, onSaved: (String) -> Unit = {}) {
    var address by rememberSaveable { mutableStateOf(store?.address.orEmpty()) }
    NameDialog(
        title = if (store == null) "Neue Filiale von ${chain.name}" else "Filiale bearbeiten",
        label = "Name",
        initial = store?.name ?: "${chain.name} ",
        onDismiss = onDismiss,
        onConfirm = { name ->
            onDismiss()
            ui.run { onSaved(saveStore(store?.id, chain.id, name, address)) }
        },
    ) {
        OutlinedTextField(address, { address = it.take(200) }, Modifier.fillMaxWidth(), label = { Text("Adresse (optional)") }, singleLine = true)
    }
}

/** Kette anlegen oder ihr Sortiment ändern. Das Sortiment steuert, was der Einkaufsmodus dort zeigt. */
@Composable
fun ChainScreen(ui: Ui, data: AppData, chainId: String?) {
    val chain = data.chain(chainId)
    var name by rememberSaveable { mutableStateOf(chain?.name.orEmpty()) }
    var categoryIds by rememberSaveable(stateSaver = StringSetSaver) { mutableStateOf(chain?.categoryIds.orEmpty()) }

    Column(Modifier.fillMaxSize().navigationBarsPadding().imePadding()) {
        HamsternTopBar(if (chain == null) "Neue Kette" else "Kette bearbeiten", ui::back) {
            if (chain != null) {
                IconButton({
                    ui.run { setChainDeleted(chain.id, true) }
                    ui.message("${chain.name} gelöscht", "Rückgängig") { setChainDeleted(chain.id, false) }
                    ui.back()
                }) { Ic(R.drawable.ic_trash, "Kette löschen") }
            }
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp)) {
            OutlinedTextField(name, { name = it.take(60) }, Modifier.fillMaxWidth(), label = { Text("Name") }, placeholder = { Text("Zum Beispiel dm") }, singleLine = true)
            Text("Was gibt es dort?", Modifier.padding(top = 20.dp, bottom = 4.dp), style = MaterialTheme.typography.titleMedium)
            data.tree.mids.forEach { mid ->
                val on = mid.id in categoryIds
                Row(
                    Modifier.fillMaxWidth().toggleable(on, role = Role.Checkbox) { categoryIds = if (it) categoryIds + mid.id else categoryIds - mid.id }.heightIn(min = 52.dp),
                    Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
                ) {
                    CategoryTile(mid.id, data.tree, size = 34.dp)
                    Text(mid.name, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                    Checkbox(on, null, Modifier.padding(end = 8.dp))
                }
            }
        }
        MainButton("Speichern", {
            ui.run { saveChain(chain?.id, name, categoryIds) }
            ui.back()
        }, Modifier.fillMaxWidth().padding(16.dp), enabled = name.isNotBlank() && categoryIds.isNotEmpty())
    }
}
