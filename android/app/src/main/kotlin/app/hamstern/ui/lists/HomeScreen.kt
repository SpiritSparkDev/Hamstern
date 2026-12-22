package app.hamstern.ui.lists

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.hamstern.R
import app.hamstern.data.AppData
import app.hamstern.data.ShoppingList
import app.hamstern.data.Visibility
import app.hamstern.ui.Routes
import app.hamstern.ui.Ui
import app.hamstern.ui.components.ChainBadge
import app.hamstern.ui.components.Ic
import app.hamstern.ui.components.ItemRow
import app.hamstern.ui.components.NameDialog
import app.hamstern.ui.components.Panel
import app.hamstern.ui.components.SectionTitle

@Composable
fun HomeScreen(ui: Ui, data: AppData) {
    var creating by rememberSaveable { mutableStateOf(false) }
    val (shops, own) = data.lists.partition { data.chain(it.defaultChainId) != null }

    Column(Modifier.fillMaxSize().statusBarsPadding().imePadding()) {
        LazyColumn(
            Modifier.weight(1f),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Image(painterResource(R.drawable.hamster), null, Modifier.size(52.dp))
                    Text("Hamstern", Modifier.weight(1f).padding(start = 10.dp), style = MaterialTheme.typography.headlineLarge)
                    IconButton({ ui.nav.navigate(Routes.SETTINGS) }) { Ic(R.drawable.ic_settings, "Einstellungen") }
                }
            }
            item {
                SectionTitle("Noch zu verteilen", Modifier.padding(top = 10.dp)) {
                    if (data.undistributed.isNotEmpty()) Button({ ui.nav.navigate(Routes.DISTRIBUTE) }, shape = MaterialTheme.shapes.small) { Text("Verteilen") }
                }
                if (data.undistributed.isEmpty()) {
                    Text(
                        if (data.openItems.isEmpty()) "Tippe unten alles ein, was du brauchst. Danach verteilst du es auf die Läden." else "Alles verteilt. Was fehlt noch?",
                        style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    Panel {
                        data.undistributed.forEach { row ->
                            key(row.item.id) {
                                ItemRow(row, data, { ui.check(row.item.id, row.item.name, it) }, { ui.nav.navigate(Routes.item(row.item.id)) })
                            }
                        }
                    }
                }
            }
            if (shops.isNotEmpty()) {
                item { SectionTitle("Deine Läden", Modifier.padding(top = 10.dp)) }
                items(shops, key = { it.id }) { list -> ListCard(list, data) { ui.nav.navigate(Routes.list(list.id)) } }
            }
            if (own.isNotEmpty()) {
                item { SectionTitle("Eigene Listen", Modifier.padding(top = 10.dp)) }
                items(own, key = { it.id }) { list -> ListCard(list, data) { ui.nav.navigate(Routes.list(list.id)) } }
            }
            item {
                // Bewusst unauffällig: Für den Alltag reichen die Läden.
                TextButton({ creating = true }) {
                    Ic(R.drawable.ic_plus, null, Modifier.size(18.dp))
                    Text("Eigene Liste, etwa für eine Party", Modifier.padding(start = 6.dp))
                }
            }
        }
        data.inbox?.let { QuickAdd(ui, data, it.id, "Was brauchst du?", withScan = true) }
    }

    if (creating) {
        ListDialog(ui, null, { creating = false }) { id -> ui.nav.navigate(Routes.list(id)) }
    }
}

@Composable
private fun ListCard(list: ShoppingList, data: AppData, onClick: () -> Unit) {
    val open = data.openItems.filter { it.item.listId == list.id }
    Panel(onClick = onClick) {
        Row(Modifier.padding(16.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            Column(Modifier.weight(1f), Arrangement.spacedBy(4.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(list.name, Modifier.weight(1f, fill = false), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    // Bei "Rewe" für Rewe wäre das Etikett doppelt.
                    data.chain(list.defaultChainId)?.takeIf { it.name != list.name }?.let { ChainBadge(it.chain) }
                    if (list.visibility == Visibility.PRIVATE) {
                        Text("privat", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                Text(
                    if (open.isEmpty()) "Alles erledigt" else open.joinToString { it.item.name },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            if (open.isNotEmpty()) Text("${open.size}", style = MaterialTheme.typography.headlineSmall)
            else Ic(R.drawable.ic_circle_check, null, tint = MaterialTheme.colorScheme.tertiary)
        }
    }
}

@Composable
fun ListDialog(ui: Ui, list: ShoppingList?, onDismiss: () -> Unit, onSaved: (String) -> Unit = {}) {
    val chainId = list?.defaultChainId
    var private by rememberSaveable { mutableStateOf(list?.visibility == Visibility.PRIVATE) }
    NameDialog(
        title = if (list == null) "Eigene Liste" else "Liste bearbeiten",
        label = "Name",
        initial = list?.name.orEmpty(),
        confirm = if (list == null) "Anlegen" else "Speichern",
        onDismiss = onDismiss,
        onConfirm = { name ->
            onDismiss()
            ui.run { val id = saveList(list?.id, name, chainId, private); onSaved(id) }
        },
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Private Liste", style = MaterialTheme.typography.labelLarge)
                Text("Wird später nicht mit dem Haushalt geteilt", style = MaterialTheme.typography.bodySmall)
            }
            Spacer(Modifier)
            Switch(private, { private = it })
        }
    }
}
