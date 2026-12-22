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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.hamstern.R
import app.hamstern.data.AppData
import app.hamstern.data.Placement
import app.hamstern.data.Repository
import app.hamstern.data.Target
import app.hamstern.ui.Routes
import app.hamstern.ui.Ui
import app.hamstern.ui.components.Ic
import app.hamstern.ui.components.ToggleChip

/** Wohin mit einem Artikel? Öffnet sich über die drei Punkte und beim Wischen, überall mit denselben Zielen. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun MoveSheet(ui: Ui, data: AppData, itemId: String, onDismiss: () -> Unit) {
    val row = data.items.firstOrNull { it.item.id == itemId }
    if (row == null) {
        LaunchedEffect(Unit) { onDismiss() }
        return
    }
    var creating by rememberSaveable { mutableStateOf(false) }
    val name = row.item.name
    val occasion = data.occasionOf(row.item)
    val (shops, occasions) = data.destinations().partition { it.isShop }

    fun move(text: String, action: suspend Repository.() -> List<Placement>) {
        onDismiss()
        ui.run {
            val before = action()
            ui.message(text, "Rückgängig") { undoDistribute(before) }
        }
    }

    if (creating) {
        ListDialog(ui, null, onDismiss = { creating = false }) { id ->
            move("$name verschoben") { distribute(listOf(itemId), Target.OfList(id)) }
        }
        return
    }

    ModalBottomSheet(onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, bottom = 24.dp), Arrangement.spacedBy(12.dp)) {
            Text(name, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge)
            Column {
                Text("In welchem Laden kaufen?", style = MaterialTheme.typography.titleMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    shops.forEach { d ->
                        val here = if (occasion != null) d.chainId in row.chainIds else d.listId == row.item.listId
                        ToggleChip(d.name, here, {
                            if (here) onDismiss() else move("$name jetzt bei „${d.name}“") {
                                if (occasion != null) assignShop(listOf(itemId), d.chainId!!) else distribute(listOf(itemId), d.target)
                            }
                        }, icon = R.drawable.ic_building_store)
                    }
                }
            }
            Column {
                Text("Für einen Anlass sammeln", style = MaterialTheme.typography.titleMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    occasions.forEach { d ->
                        val here = d.listId == row.item.listId
                        ToggleChip(d.name, here, {
                            if (here) onDismiss() else move("$name jetzt auf „${d.name}“") { distribute(listOf(itemId), d.target) }
                        }, icon = R.drawable.ic_list_check)
                    }
                    ToggleChip("Neuer Anlass", false, { creating = true }, icon = R.drawable.ic_plus)
                }
            }
            HorizontalDivider()
            Column {
                if (occasion != null) {
                    Action(R.drawable.ic_arrow_back_up, "Aus „$occasion“ herausnehmen") { move("$name gehört nicht mehr zu „$occasion“") { leaveOccasion(itemId) } }
                }
                data.inbox?.takeIf { it.id != row.item.listId && occasion == null }?.let { inbox ->
                    Action(R.drawable.ic_arrow_back_up, "Zurück zu „Noch zu verteilen“") { move("$name ist wieder unverteilt") { distribute(listOf(itemId), Target.OfList(inbox.id)) } }
                }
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
