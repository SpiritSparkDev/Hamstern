package app.hamstern.ui.lists

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import app.hamstern.data.look
import app.hamstern.data.AppData
import app.hamstern.data.Place
import app.hamstern.data.Placement
import app.hamstern.data.Repository
import app.hamstern.domain.formatQuantity
import app.hamstern.domain.normalize
import app.hamstern.ui.Ui
import app.hamstern.ui.components.LookTile
import app.hamstern.ui.components.HamsternTopBar
import app.hamstern.ui.components.MainButton

/** Was gerade verteilt wurde und wie es vorher war. */
private class Done(val text: String, val before: List<Placement>)

/** Artikel antippen, dann Läden und Anlass wählen. */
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
    var place by rememberSaveable(stateSaver = PlaceSaver) { mutableStateOf(Place()) }
    val known = open.mapNotNull { row -> data.lastPlace[normalize(row.item.name)]?.takeIf { data.describe(it).isNotEmpty() }?.let { row.item.id to it } }

    // Die Rückmeldung steht im Feld selbst: Die übliche Meldung würde die Läden verdecken.
    var done by remember { mutableStateOf<Done?>(null) }

    fun send(text: String, amount: Int, move: suspend Repository.() -> List<Placement>) {
        val last = amount == open.size
        picked = emptySet()
        ui.run {
            val before = move()
            // Nach dem letzten Artikel schließt sich die Seite, dann übernimmt die übliche Meldung.
            if (last) ui.message(text, "Rückgängig") { undoAssign(before) } else done = Done(text, before)
        }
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
                                known.groupBy({ it.second }, { it.first }).flatMap { (place, ids) -> assign(ids, place) }
                            }
                        },
                        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), icon = R.drawable.ic_arrow_back_up,
                    )
                }
            }
            items(open, key = { it.item.id }) { row ->
                val on = row.item.id in picked
                val last = data.lastPlace[normalize(row.item.name)]?.let(data::describe)?.ifEmpty { null }
                Row(
                    Modifier.animateItem().fillMaxWidth()
                        .toggleable(on, role = Role.Checkbox) { picked = if (it) picked + row.item.id else picked - row.item.id }
                        .heightIn(min = 60.dp).padding(start = 16.dp, end = 20.dp),
                    Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
                ) {
                    LookTile(row.item.look, data.tree)
                    Column(Modifier.weight(1f)) {
                        Text(row.item.name, style = MaterialTheme.typography.titleMedium)
                        val details = listOfNotNull(formatQuantity(row.item.quantity, row.item.unit), last?.let { "zuletzt $it" })
                        if (details.isNotEmpty()) Text(details.joinToString(" · "), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Checkbox(on, null)
                }
            }
        }
        Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, shadowElevation = 8.dp) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), Arrangement.spacedBy(4.dp)) {
                val feedback = done.takeIf { selected.isEmpty() }
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        feedback?.text ?: if (selected.isEmpty()) "Tippe an, was zusammengehört" else "${count(selected.size)}: wohin damit?",
                        Modifier.weight(1f), style = MaterialTheme.typography.titleMedium,
                    )
                    if (feedback != null) {
                        TextButton({ done = null; ui.run { undoAssign(feedback.before) } }) { Text("Rückgängig") }
                    }
                }
                PlacePicker(data, place, { creating = true }) { place = it }
                val target = data.describe(place)
                MainButton("${count(selected.size)} verteilen", {
                    val (ids, to) = selected to place
                    place = Place()
                    send("${count(ids.size)} auf ${target.ifEmpty { "die neue Liste" }}", ids.size) { assign(ids, to) }
                }, Modifier.fillMaxWidth().padding(top = 8.dp), enabled = selected.isNotEmpty() && !place.isEmpty)
            }
        }
    }

    if (creating) ListDialog(ui, null, { creating = false }) { id -> place = place.copy(occasionId = id) }
}

private fun count(n: Int) = if (n == 1) "1 Artikel" else "$n Artikel"
