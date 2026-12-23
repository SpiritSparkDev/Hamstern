package app.hamstern.ui.lists

import androidx.compose.foundation.clickable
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
import app.hamstern.data.Place
import app.hamstern.data.isOccasion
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
        Column {
            Text("Für einen Anlass sammeln", style = MaterialTheme.typography.titleMedium)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                data.lists.filter { it.isOccasion }.forEach { l ->
                    val on = l.id == place.occasionId
                    ToggleChip(l.name, on, { onChange(place.copy(occasionId = if (on) null else l.id)) }, icon = R.drawable.ic_list_check)
                }
                ToggleChip("Neuer Anlass", false, onNewOccasion, icon = R.drawable.ic_plus)
            }
        }
    }
}

val PlaceSaver = listSaver<Place, String>({ listOf(it.occasionId.orEmpty()) + it.chainIds }, { Place(it.first().ifEmpty { null }, it.drop(1).toSet()) })

/** Wohin mit einem Artikel? Öffnet sich über die drei Punkte und beim Wischen, überall mit denselben Zielen. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MoveSheet(ui: Ui, data: AppData, itemId: String, onDismiss: () -> Unit) {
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
            PlacePicker(data, place, { creating = true }) { place = it }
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
