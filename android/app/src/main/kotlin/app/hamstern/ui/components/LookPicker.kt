package app.hamstern.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.hamstern.R
import app.hamstern.data.Look
import app.hamstern.domain.CategoryTree

val LookSaver = listSaver<Look, String?>({ listOf(it.categoryId, it.icon, it.color?.toString()) }, { Look(it[0], it[1], it[2]?.toInt()) })

/** Zwei Zeilen, eine für die Kategorie, eine für Icon und Farbe. Jede öffnet ihre Auswahl. */
@Composable
fun LookPanel(look: Look, tree: CategoryTree, onChange: (Look) -> Unit) {
    var pickingCategory by rememberSaveable { mutableStateOf(false) }
    var pickingLook by rememberSaveable { mutableStateOf(false) }
    Panel {
        PanelRow({ pickingCategory = true }) {
            CategoryTile(look.categoryId, tree)
            Column(Modifier.weight(1f)) {
                Text(tree[look.categoryId]?.name ?: "Keine Kategorie", style = MaterialTheme.typography.titleMedium)
                val parents = tree.path(look.categoryId).drop(1).reversed().joinToString(" › ") { it.name }
                Text(parents.ifEmpty { "Antippen, um eine zu wählen" }, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        PanelRow({ pickingLook = true }) {
            LookTile(look, tree)
            Column(Modifier.weight(1f)) {
                Text("Icon und Farbe", style = MaterialTheme.typography.titleMedium)
                val chosen = look.icon != null || look.color != null
                Text(if (chosen) "Selbst gewählt" else "Wie die Kategorie", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
    if (pickingCategory) CategoryPickerSheet(tree, look.categoryId, { pickingCategory = false }) { onChange(look.copy(categoryId = it)); pickingCategory = false }
    if (pickingLook) LookSheet(look, tree, { pickingLook = false }, onChange)
}

@Composable
private fun PanelRow(onClick: () -> Unit, content: @Composable RowScope.() -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(12.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        content()
        Ic(R.drawable.ic_chevron_right, null)
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun LookSheet(look: Look, tree: CategoryTree, onDismiss: () -> Unit, onChange: (Look) -> Unit) {
    ModalBottomSheet(onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        // Vorschau und Knopf bleiben stehen, während man durch die Icons scrollt.
        Row(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 8.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            LookTile(look, tree, size = 52.dp)
            Text("Icon und Farbe", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
        }
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp), Arrangement.spacedBy(8.dp)) {
            Heading("Farbe")
            ToggleChip("Farbe der Kategorie", look.color == null, { onChange(look.copy(color = null)) })
            FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                LOOK_COLORS.forEachIndexed { i, name ->
                    val tint = lookTint(i)
                    Box(
                        Modifier.size(48.dp).clip(CircleShape).selectable(look.color == i, role = Role.RadioButton) { onChange(look.copy(color = i)) }.semantics { contentDescription = name },
                        Alignment.Center,
                    ) {
                        Box(
                            Modifier.size(40.dp).background(tint.background, CircleShape).border(2.dp, if (look.color == i) MaterialTheme.colorScheme.onSurface else Color.Transparent, CircleShape).padding(8.dp),
                            Alignment.Center,
                        ) {
                            if (look.color == i) Ic(R.drawable.ic_check, null, tint = tint.icon) else Box(Modifier.size(16.dp).background(tint.icon, CircleShape))
                        }
                    }
                }
            }
            Heading("Icon")
            ToggleChip("Icon der Kategorie", look.icon == null, { onChange(look.copy(icon = null)) })
            val tint = look.color?.let { lookTint(it) } ?: tintFor(look.categoryId, tree)
            LOOK_ICONS.forEach { (group, icons) ->
                Text(group, Modifier.padding(top = 4.dp).semantics { heading() }, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    icons.forEach { icon ->
                        val on = look.icon == icon.id
                        val shape = MaterialTheme.shapes.medium
                        Box(
                            Modifier.size(48.dp).clip(shape).border(2.dp, if (on) MaterialTheme.colorScheme.onSurface else Color.Transparent, shape)
                                .selectable(on, role = Role.RadioButton) { onChange(look.copy(icon = icon.id)) }.semantics { contentDescription = icon.name },
                            Alignment.Center,
                        ) { IconTile(icon.drawable, tint, size = 42.dp) }
                    }
                }
            }
        }
        MainButton("Fertig", onDismiss, Modifier.fillMaxWidth().padding(16.dp))
    }
}

@Composable
private fun Heading(text: String) = Text(text, Modifier.padding(top = 8.dp).semantics { heading() }, style = MaterialTheme.typography.titleMedium)

/** Ein Artikel, den Hamstern noch nicht kennt, gleich mit Kategorie, Icon und Farbe. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NewItemSheet(name: String, start: Look, tree: CategoryTree, onDismiss: () -> Unit, onSave: (Look) -> Unit) {
    var look by rememberSaveable(stateSaver = LookSaver) { mutableStateOf(start) }
    ModalBottomSheet(onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 24.dp), Arrangement.spacedBy(16.dp)) {
            Text("„$name“ neu anlegen", style = MaterialTheme.typography.titleLarge)
            LookPanel(look, tree) { look = it }
            Text("Hamstern merkt sich das für das nächste Mal.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            MainButton("Eintragen", { onSave(look) }, Modifier.fillMaxWidth())
        }
    }
}
