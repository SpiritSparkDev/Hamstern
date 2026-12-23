package app.hamstern.ui.templates

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.hamstern.R
import app.hamstern.data.AppData
import app.hamstern.data.Visibility
import app.hamstern.data.isOccasion
import app.hamstern.domain.ParsedEntry
import app.hamstern.domain.formatNumber
import app.hamstern.domain.formatQuantity
import app.hamstern.domain.normalize
import app.hamstern.domain.parseEntry
import app.hamstern.domain.scaleQuantity
import app.hamstern.ui.Routes
import app.hamstern.ui.Ui
import app.hamstern.ui.components.CategoryTile
import app.hamstern.ui.components.EmptyState
import app.hamstern.ui.components.HamsternTopBar
import app.hamstern.ui.components.Ic
import app.hamstern.ui.components.MainButton
import app.hamstern.ui.components.Panel
import app.hamstern.ui.components.Stepper
import app.hamstern.ui.components.ToggleChip

private val SERVINGS = 1..50

@Composable
fun TemplatesScreen(ui: Ui, data: AppData) {
    Column(Modifier.fillMaxSize().navigationBarsPadding()) {
        HamsternTopBar("Vorlagen und Rezepte", ui::back)
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (data.more.templates.isEmpty()) item { EmptyState(R.drawable.ic_template, "Noch keine Vorlage", "Lege eine für alles an, was du öfter zusammen kaufst.") }
            items(data.more.templates, key = { it.template.id }) { t ->
                Panel(onClick = { ui.nav.navigate(Routes.template(t.template.id)) }) {
                    Row(Modifier.padding(16.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(t.template.name, style = MaterialTheme.typography.titleMedium)
                            Text(t.items.joinToString { it.name }, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        Ic(R.drawable.ic_chevron_right, null)
                    }
                }
            }
        }
        MainButton("Neue Vorlage", { ui.nav.navigate(Routes.templateEdit(null)) }, Modifier.fillMaxWidth().padding(16.dp), icon = R.drawable.ic_plus)
    }
}

private val IntSetSaver = listSaver<Set<Int>, Int>({ it.toList() }, { it.toSet() })

/** Personenzahl wählen, abwählen, was noch da ist, und alles auf die Liste. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TemplateScreen(ui: Ui, data: AppData, id: String) {
    val found = data.more.templates.firstOrNull { it.template.id == id }
    if (found == null) {
        LaunchedEffect(Unit) { ui.back() }
        return
    }
    val template = found.template
    var people by rememberSaveable { mutableIntStateOf(template.servings) }
    // Nach dem Bearbeiten stimmen die Positionen nicht mehr.
    var skipped by rememberSaveable(template.updatedAt.toEpochMilli(), stateSaver = IntSetSaver) { mutableStateOf(emptySet()) }
    var target by rememberSaveable { mutableStateOf<String?>(null) }
    val occasions = data.lists.filter { it.isOccasion }
    val list = occasions.firstOrNull { it.id == target } ?: data.inbox
    val chosen = found.items.filter { it.position !in skipped }.map { ParsedEntry(it.name, scaleQuantity(it.quantity, it.unit, template.servings, people), it.unit) }

    Column(Modifier.fillMaxSize().navigationBarsPadding()) {
        HamsternTopBar(template.name, ui::back) {
            IconButton({ ui.nav.navigate(Routes.templateEdit(id)) }) { Ic(R.drawable.ic_pencil, "Vorlage bearbeiten") }
            IconButton({
                ui.run { setTemplateDeleted(id, true) }
                ui.message("${template.name} gelöscht", "Rückgängig") { setTemplateDeleted(id, false) }
            }) { Ic(R.drawable.ic_trash, "Vorlage löschen") }
        }
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(bottom = 16.dp)) {
            item {
                Row(Modifier.padding(start = 16.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Für wie viele Personen?", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                    Stepper(people, "Personen", SERVINGS) { people = it }
                }
                Text("Nimm den Haken weg, wenn du etwas noch zu Hause hast.", Modifier.padding(horizontal = 16.dp, vertical = 4.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            items(found.items, key = { it.position }) { row ->
                val on = row.position !in skipped
                Row(
                    Modifier.fillMaxWidth().toggleable(on, role = Role.Checkbox) { skipped = if (it) skipped - row.position else skipped + row.position }.heightIn(min = 56.dp).padding(horizontal = 16.dp),
                    Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
                ) {
                    CategoryTile(data.products.guess(row.name)?.categoryId, data.tree)
                    Text(row.name, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                    formatQuantity(scaleQuantity(row.quantity, row.unit, template.servings, people), row.unit)?.let { Text(it, style = MaterialTheme.typography.bodyLarge) }
                    Checkbox(on, null)
                }
            }
            if (occasions.isNotEmpty()) {
                item {
                    Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                        Text("Auf welche Liste?", style = MaterialTheme.typography.titleMedium)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            ToggleChip("Noch zu verteilen", list?.isInbox == true, { target = null })
                            occasions.forEach { l -> ToggleChip(l.name, target == l.id, { target = l.id }) }
                        }
                    }
                }
            }
        }
        MainButton(if (chosen.size == 1) "1 Artikel auf die Liste" else "${chosen.size} Artikel auf die Liste", {
            list?.let { l ->
                ui.run {
                    addAll(l.id, chosen)
                    ui.message(if (l.isInbox) "${template.name} steht unter „Noch zu verteilen“" else "${template.name} steht auf „${l.name}“")
                }
                ui.nav.popBackStack(Routes.HOME, false)
            }
        }, Modifier.fillMaxWidth().padding(16.dp), enabled = chosen.isNotEmpty())
    }
}

/** Eine Zutat pro Zeile, so lässt sich ein Rezept auch einfach einfügen. */
@Composable
fun TemplateEditScreen(ui: Ui, data: AppData, id: String, listId: String) {
    val old = data.more.templates.firstOrNull { it.template.id == id }
    val list = data.lists.firstOrNull { it.id == listId }
    var name by rememberSaveable { mutableStateOf(old?.template?.name ?: list?.name.orEmpty()) }
    var servings by rememberSaveable { mutableIntStateOf(old?.template?.servings ?: 4) }
    var text by rememberSaveable {
        val rows = old?.items?.map { line(it.name, it.quantity, it.unit) }
            ?: list?.let { l -> data.itemsFor(l).map { it.item }.distinctBy { normalize(it.name) }.map { line(it.name, it.quantity, it.unit) } }
        mutableStateOf(rows.orEmpty().joinToString("\n"))
    }
    val entries = text.lines().map { it.trim().trimStart('-', '•', '*').trim() }.filter { it.isNotEmpty() }.map(::parseEntry)

    Column(Modifier.fillMaxSize().navigationBarsPadding().imePadding()) {
        HamsternTopBar(if (old == null) "Neue Vorlage" else "Vorlage bearbeiten", ui::back)
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp), Arrangement.spacedBy(16.dp)) {
            OutlinedTextField(name, { name = it.take(80) }, Modifier.fillMaxWidth(), label = { Text("Name") }, singleLine = true, keyboardOptions = KeyboardOptions(KeyboardCapitalization.Sentences))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Mengen gelten für so viele Personen", Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                Stepper(servings, "Personen", SERVINGS) { servings = it }
            }
            OutlinedTextField(
                text, { text = it.take(4000) }, Modifier.fillMaxWidth(), label = { Text("Zutaten") }, minLines = 6,
                placeholder = { Text("500 g Mehl\n1 l Milch\n6 Eier") }, supportingText = { Text("Eine pro Zeile, gern mit Menge") }, keyboardOptions = KeyboardOptions(KeyboardCapitalization.Sentences),
            )
        }
        MainButton("Speichern", {
            val visibility = if (list?.visibility == Visibility.PRIVATE) Visibility.PRIVATE else Visibility.HOUSEHOLD
            ui.run { saveTemplate(old?.template?.id, name, servings, entries.map { it.copy(name = it.name.take(120)) }, visibility) }
            ui.message("Vorlage gespeichert")
            ui.back()
        }, Modifier.fillMaxWidth().padding(16.dp), enabled = name.isNotBlank() && entries.isNotEmpty())
    }
}

/** So geschrieben, dass parseEntry es wieder versteht. */
private fun line(name: String, quantity: Double?, unit: String?) =
    if (quantity == null) name else "${formatNumber(quantity)} ${unit ?: "x"} $name"
