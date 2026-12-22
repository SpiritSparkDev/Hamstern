package app.hamstern.ui.lists

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.hamstern.R
import app.hamstern.data.AppData
import app.hamstern.data.Placement
import app.hamstern.data.Repository
import app.hamstern.data.Target
import app.hamstern.domain.formatQuantity
import app.hamstern.domain.normalize
import app.hamstern.ui.Ui
import app.hamstern.ui.components.CategoryTile
import app.hamstern.ui.components.HamsternTopBar
import app.hamstern.ui.components.Ic
import app.hamstern.ui.components.MainButton

class Destination(val name: String, val chainId: String?, val listId: String?) {
    val isShop get() = chainId != null
    val target get() = if (listId != null) Target.OfList(listId) else Target.OfChain(chainId!!)
}

/** Anlässe zuerst, dann die Läden in fester Reihenfolge, damit beim Verteilen kein Knopf springt. */
fun AppData.destinations(): List<Destination> {
    val (shops, occasions) = lists.partition { chain(it.defaultChainId) != null }
    val listsByChain = shops.groupBy { it.defaultChainId }
    return occasions.map { Destination(it.name, null, it.id) } + chains.flatMap { chain ->
        listsByChain[chain.id]?.map { Destination(it.name, chain.id, it.id) } ?: listOf(Destination(chain.name, chain.id, null))
    }
}

/** Was gerade verteilt wurde und wie es vorher war. */
private class Done(val text: String, val before: List<Placement>)

/** Artikel antippen, dann antippen, wohin sie sollen. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DistributeScreen(ui: Ui, data: AppData) {
    val open = data.undistributed
    if (open.isEmpty()) {
        LaunchedEffect(Unit) { ui.back() }
        return
    }
    var picked by rememberSaveable(stateSaver = StringSetSaver) { mutableStateOf(emptySet()) }
    var creating by rememberSaveable { mutableStateOf(false) }
    val selected = open.map { it.item.id }.filter { it in picked }
    val known = open.mapNotNull { row -> data.lastList[normalize(row.item.name)]?.let { row.item.id to it } }

    val destinations = data.destinations()

    // Die Rückmeldung steht im Feld selbst: Die übliche Meldung würde die Läden verdecken.
    var done by remember { mutableStateOf<Done?>(null) }

    fun send(text: String, amount: Int, move: suspend Repository.() -> List<Placement>) {
        val last = amount == open.size
        picked = emptySet()
        ui.run {
            val before = move()
            // Nach dem letzten Artikel schließt sich die Seite, dann übernimmt die übliche Meldung.
            if (last) ui.message(text, "Rückgängig") { undoDistribute(before) } else done = Done(text, before)
        }
    }
    fun sendTo(name: String, target: Target) {
        val ids = selected
        send("${count(ids.size)} auf „$name“", ids.size) { distribute(ids, target) }
    }

    Column(Modifier.fillMaxSize().navigationBarsPadding()) {
        HamsternTopBar("Verteilen", ui::back) {
            val all = selected.size == open.size
            TextButton({ picked = if (all) emptySet() else open.mapTo(mutableSetOf()) { it.item.id } }) { Text(if (all) "Keine" else "Alle") }
        }
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(bottom = 16.dp)) {
            if (known.isNotEmpty()) {
                item("known") {
                    MainButton(
                        "Wie beim letzten Mal (${known.size})",
                        {
                            send("${count(known.size)} verteilt", known.size) {
                                known.groupBy({ it.second.id }, { it.first }).flatMap { (list, ids) -> distribute(ids, Target.OfList(list)) }
                            }
                        },
                        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), icon = R.drawable.ic_arrow_back_up,
                    )
                }
            }
            items(open, key = { it.item.id }) { row ->
                val on = row.item.id in picked
                val last = data.lastList[normalize(row.item.name)]
                Row(
                    Modifier.animateItem().fillMaxWidth()
                        .toggleable(on, role = Role.Checkbox) { picked = if (it) picked + row.item.id else picked - row.item.id }
                        .heightIn(min = 60.dp).padding(start = 16.dp, end = 20.dp),
                    Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
                ) {
                    CategoryTile(row.item.categoryId, data.tree)
                    Column(Modifier.weight(1f)) {
                        Text(row.item.name, style = MaterialTheme.typography.titleMedium)
                        val details = listOfNotNull(formatQuantity(row.item.quantity, row.item.unit), last?.let { "zuletzt ${it.name}" })
                        if (details.isNotEmpty()) Text(details.joinToString(" · "), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Checkbox(on, null)
                }
            }
        }
        Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, shadowElevation = 8.dp) {
            Column(Modifier.fillMaxWidth().padding(16.dp), Arrangement.spacedBy(4.dp)) {
                val feedback = done.takeIf { selected.isEmpty() }
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        feedback?.text ?: if (selected.isEmpty()) "Tippe an, was zusammengehört" else "${count(selected.size)}: wohin damit?",
                        Modifier.weight(1f), style = MaterialTheme.typography.titleMedium,
                    )
                    if (feedback != null) {
                        TextButton({ done = null; ui.run { undoDistribute(feedback.before) } }) { Text("Rückgängig") }
                    }
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    destinations.forEach { d ->
                        OutlinedButton({ sendTo(d.name, d.target) }, enabled = selected.isNotEmpty(), shape = MaterialTheme.shapes.small) {
                            Ic(if (d.isShop) R.drawable.ic_building_store else R.drawable.ic_list_check, null, Modifier.padding(end = 8.dp))
                            Text(d.name, color = MaterialTheme.colorScheme.onSurface.copy(alpha = if (selected.isEmpty()) 0.4f else 1f))
                        }
                    }
                    TextButton({ creating = true }, enabled = selected.isNotEmpty()) { Text("Neuer Anlass") }
                }
            }
        }
    }

    if (creating) {
        ListDialog(ui, null, { creating = false }) { id ->
            val ids = selected
            send("${count(ids.size)} verteilt", ids.size) { distribute(ids, Target.OfList(id)) }
        }
    }
}

private fun count(n: Int) = if (n == 1) "1 Artikel" else "$n Artikel"
