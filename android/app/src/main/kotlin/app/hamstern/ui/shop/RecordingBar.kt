package app.hamstern.ui.shop

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.hamstern.R
import app.hamstern.data.AppData
import app.hamstern.data.ChainWithCategories
import app.hamstern.data.Repository
import app.hamstern.data.ShoppingSession
import app.hamstern.data.Store
import app.hamstern.domain.Layout
import app.hamstern.domain.iconName
import app.hamstern.domain.normalize
import app.hamstern.ui.Ui
import app.hamstern.ui.components.CategoryPickerSheet
import app.hamstern.ui.components.CategoryTile
import app.hamstern.ui.components.Ic
import app.hamstern.ui.components.NameDialog
import app.hamstern.ui.components.ToggleChip
import app.hamstern.ui.components.categoryIcon

/** Ein Bereich zum Antippen: schon bekannt oder aus den Kategorien vorgeschlagen. */
private class Choice(val name: String, val categoryId: String?, val icon: String, val zoneId: String?, val enter: suspend Repository.() -> Unit)

/**
 * Aufnahme des Laufwegs. Muss mit einer Hand im Gehen klappen: unten, große Knöpfe,
 * der wahrscheinlich nächste Bereich zuerst.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun RecordingBar(ui: Ui, data: AppData, session: ShoppingSession, store: Store, chain: ChainWithCategories, layout: Layout) {
    val recording = session.walkId != null
    var all by rememberSaveable { mutableStateOf(false) }
    var custom by rememberSaveable { mutableStateOf(false) }
    var discarding by rememberSaveable { mutableStateOf(false) }

    Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, shadowElevation = 8.dp) {
        if (!recording) {
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 6.dp, bottom = 6.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                Ic(R.drawable.ic_route, null)
                Text(
                    if (layout.walkCount == 0) "Laufweg noch nicht bekannt" else "Sortiert nach deinem Laufweg",
                    Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium,
                )
                TextButton({ ui.run { startRecording() } }) { Text("Aufnehmen") }
            }
            return@Surface
        }

        val known = layout.zones.map { z -> Choice(z.zone.name, z.zone.categoryId, z.zone.iconName(data.tree), z.zone.id) { enterZone(z.zone.id) } }
        val knownNames = known.mapTo(mutableSetOf()) { normalize(it.name) }
        val suggested = data.tree.mids.filter { it.id in chain.categoryIds && normalize(it.name) !in knownNames }
            .map { c -> Choice(c.name, c.id, c.icon, null) { enterZone(zoneForCategory(store.id, c)) } }
        val at = known.indexOfFirst { it.zoneId == session.currentZoneId }
        val next = (known.drop(at + 1) + suggested + known.take(maxOf(at, 0))).take(3)
        val here = known.getOrNull(at)

        Column(Modifier.padding(12.dp), Arrangement.spacedBy(8.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(12.dp).background(MaterialTheme.colorScheme.error, CircleShape))
                Column(Modifier.weight(1f)) {
                    Text(here?.let { "Du bist bei: ${it.name}" } ?: "Wo bist du gerade?", style = MaterialTheme.typography.titleMedium)
                    Text(if (here == null) "Tippe den ersten Bereich an" else "Hake hier ab, was du einpackst", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                TextButton({
                    if (session.currentZoneId == null) ui.run { finishRecording(save = false) } else discarding = true
                }) { Text("Beenden") }
            }
            next.forEach { c ->
                OutlinedButton({ ui.run(c.enter) }, Modifier.fillMaxWidth().heightIn(min = 52.dp), shape = MaterialTheme.shapes.medium, contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 10.dp)) {
                    CategoryTile(c.categoryId, data.tree, size = 32.dp, icon = c.icon)
                    Text(c.name, Modifier.weight(1f).padding(start = 12.dp), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            TextButton({ all = true }, Modifier.align(Alignment.CenterHorizontally)) { Text("Anderer Bereich") }
        }

        if (all) {
            ModalBottomSheet({ all = false }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
                Column(Modifier.verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, bottom = 32.dp), Arrangement.spacedBy(8.dp)) {
                    Text("Wo bist du gerade?", style = MaterialTheme.typography.titleLarge)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        (known + suggested).forEach { c ->
                            ToggleChip(c.name, c.zoneId != null && c.zoneId == session.currentZoneId, { all = false; ui.run(c.enter) }, icon = categoryIcon(c.icon))
                        }
                        ToggleChip("Eigener Bereich", false, { all = false; custom = true }, icon = R.drawable.ic_plus)
                    }
                }
            }
        }
    }

    if (custom) ZoneDialog(data, "Eigener Bereich", "Zum Beispiel Aktionsgang", onDismiss = { custom = false }) { name, categoryId ->
        ui.run { enterZone(createZone(store.id, name, categoryId)) }
    }
    if (discarding) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { discarding = false },
            title = { Text("Aufnahme beenden?") },
            text = { Text("Beim nächsten Einkauf in ${store.name} ist deine Liste nach diesem Laufweg sortiert.") },
            confirmButton = {
                TextButton({
                    discarding = false
                    ui.run { finishRecording(save = true) }
                    ui.message("Laufweg gespeichert")
                }) { Text("Speichern") }
            },
            dismissButton = { TextButton({ discarding = false; ui.run { finishRecording(save = false) } }) { Text("Verwerfen") } },
        )
    }
}

/** Bereich benennen und optional in den Kategoriebaum einordnen. */
@Composable
fun ZoneDialog(
    data: AppData, title: String, label: String, initialName: String = "", initialCategory: String? = null,
    onDismiss: () -> Unit, onConfirm: (String, String?) -> Unit,
) {
    var categoryId by rememberSaveable { mutableStateOf(initialCategory) }
    var picking by rememberSaveable { mutableStateOf(false) }
    NameDialog(title, label, initialName, onDismiss = onDismiss, onConfirm = { onDismiss(); onConfirm(it, categoryId) }) {
        Text("Was liegt dort hauptsächlich?", style = MaterialTheme.typography.labelLarge)
        OutlinedButton({ picking = true }, Modifier.fillMaxWidth()) { Text(data.tree[categoryId]?.name ?: "Keine feste Kategorie") }
    }
    if (picking) CategoryPickerSheet(data.tree, categoryId, { picking = false }, areasOnly = true) { categoryId = it; picking = false }
}
