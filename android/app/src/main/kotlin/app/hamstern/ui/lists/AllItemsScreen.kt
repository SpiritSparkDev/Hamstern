package app.hamstern.ui.lists

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.hamstern.R
import app.hamstern.data.AppData
import app.hamstern.data.ItemWithRefs
import app.hamstern.data.isOccasion
import app.hamstern.domain.Choice
import app.hamstern.domain.Grouping
import app.hamstern.domain.Named
import app.hamstern.domain.Overview
import app.hamstern.domain.OverviewFilter
import app.hamstern.domain.OverviewStyle
import app.hamstern.domain.Sorting
import app.hamstern.domain.overview
import app.hamstern.ui.Routes
import app.hamstern.ui.Ui
import app.hamstern.ui.components.EmptyState
import app.hamstern.ui.components.HamsternTopBar
import app.hamstern.ui.components.Ic
import app.hamstern.ui.components.ItemRow
import app.hamstern.ui.components.MainButton
import app.hamstern.ui.components.ToggleChip
import kotlinx.serialization.json.Json
import java.time.Instant

private val FilterSaver = Saver<OverviewFilter, String>({ Json.encodeToString(it) }, { Json.decodeFromString(it) })

private fun AppData.overview(style: OverviewStyle, filter: OverviewFilter): Overview = overview(
    items, tree,
    chains.map { Named(it.id, it.name) } + lists.filter { it.isOccasion }.map { Named(it.id, it.name) },
    persons.map { Named(it.id, it.name) },
    { row -> placeOf(row).let { it.chainIds + setOfNotNull(it.occasionId) } },
    style, filter, Instant.now(),
)

/** Alles, was gerade gebraucht wird, egal für welchen Laden. */
@Composable
fun AllItemsScreen(ui: Ui, data: AppData) {
    val style by ui.repo.preferences.overviewStyle.collectAsStateWithLifecycle()
    var filter by rememberSaveable(stateSaver = FilterSaver) { mutableStateOf(OverviewFilter()) }
    var searching by rememberSaveable { mutableStateOf(false) }
    var filtering by rememberSaveable { mutableStateOf(false) }
    var moving by rememberSaveable { mutableStateOf<String?>(null) }
    val view = remember(data, style, filter) { data.overview(style, filter) }
    // Allein führen die Gruppen nach Personen zu nichts.
    val groupings = Grouping.entries.filter { data.persons.size > 1 || !it.byPerson || it == style.grouping }
    val costs = data.costs(view.open)
    val number = if (filter.isActive) "${view.open.size} von ${view.total} Artikeln" else if (view.total == 1) "1 Artikel" else "${view.total} Artikel"

    Column(Modifier.fillMaxSize().navigationBarsPadding().imePadding()) {
        HamsternTopBar("Alle Artikel", ui::back, listOfNotNull(number, costs.text).joinToString(" · ")) {
            IconButton({
                searching = !searching
                if (!searching) filter = filter.copy(query = "")
            }) { Ic(if (searching) R.drawable.ic_x else R.drawable.ic_search, if (searching) "Suche schließen" else "Suchen") }
        }
        if (searching) {
            val focus = remember { FocusRequester() }
            LaunchedEffect(Unit) { focus.requestFocus() }
            OutlinedTextField(
                filter.query, { filter = filter.copy(query = it.take(120)) }, Modifier.fillMaxWidth().padding(horizontal = 16.dp).focusRequester(focus),
                placeholder = { Text("In allen Artikeln suchen") }, singleLine = true, shape = MaterialTheme.shapes.medium,
            )
        }
        // Kurze Beschriftungen, damit alle drei nebeneinander passen. Das Menü sagt, worum es geht.
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            FilterChip(filter.count > 0, { filtering = true }, { Text(if (filter.count > 0) "Filter (${filter.count})" else "Filter") }, leadingIcon = { Ic(R.drawable.ic_filter, null, Modifier.size(18.dp)) })
            if (filter.count > 0) IconButton({ filter = OverviewFilter(query = filter.query) }) { Ic(R.drawable.ic_x, "Filter zurücksetzen", Modifier.size(20.dp)) }
            MenuChip(R.drawable.ic_layout_list, "Gruppieren", groupings, style.grouping, { it.title }) { ui.repo.preferences.setOverviewStyle(style.copy(grouping = it)) }
            MenuChip(R.drawable.ic_arrows_sort, "Sortieren", Sorting.entries, style.sorting, { it.title }) { ui.repo.preferences.setOverviewStyle(style.copy(sorting = it)) }
        }

        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(bottom = 16.dp)) {
            if (view.open.isEmpty() && view.bought.isEmpty()) {
                item("empty") {
                    if (view.total > 0) EmptyState(R.drawable.ic_filter, "Dazu passt nichts", "Ändere die Suche oder den Filter, um wieder alles zu sehen.")
                    else EmptyState(R.drawable.ic_basket, "Nichts auf der Liste", "Tippe unten ein, was fehlt, zum Beispiel „2x Hafermilch“.")
                }
            }
            @Composable
            fun Line(row: ItemWithRefs, modifier: Modifier, chainId: String?, inOccasion: Boolean) = ItemRow(
                row, data, { ui.check(row.item.id, row.item.name, it) }, { ui.nav.navigate(Routes.item(row.item.id)) }, modifier,
                listName = when {
                    style.grouping != Grouping.PLACE && row.item.listId == data.inbox?.id -> "noch zu verteilen"
                    inOccasion -> null
                    else -> data.occasionOf(row.item)
                },
                currentChainId = chainId.takeIf { !row.item.onlyAtChain }, onMove = if (row.item.checked) null else ({ moving = row.item.id }),
            )
            view.groups.forEach { section ->
                val chainId = section.key.takeIf { style.grouping == Grouping.PLACE && data.chain(it) != null }
                if (section.title.isNotEmpty()) item(section.key) { SectionHeader("${section.title} (${section.items.size})") }
                // Derselbe Artikel kann bei mehreren Läden stehen.
                items(section.items, key = { "${section.key} ${it.item.id}" }) { row -> Line(row, Modifier.animateItem(), chainId, row.item.listId == section.key) }
            }
            if (view.bought.isNotEmpty()) {
                item("bought") { SectionHeader("Eingekauft (${view.bought.size})") }
                items(view.bought, key = { "bought ${it.item.id}" }) { row -> Line(row, Modifier.animateItem(), null, false) }
            }
        }
        data.inbox?.let { QuickAdd(ui, data, it.id, "Was brauchst du?") }
    }

    moving?.let { MoveSheet(ui, data, it) { moving = null } }
    if (filtering) FilterSheet(view, filter, { filtering = false }) { filter = it }
}

/** Zeigt die aktuelle Wahl und öffnet beim Antippen alle Möglichkeiten. */
@Composable
private fun <T> MenuChip(icon: Int, label: String, choices: List<T>, selected: T, title: (T) -> String, onSelect: (T) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        FilterChip(false, { open = true }, { Text(title(selected)) }, leadingIcon = { Ic(icon, label, Modifier.size(18.dp)) })
        DropdownMenu(open, { open = false }) {
            Text(label, Modifier.padding(horizontal = 12.dp, vertical = 8.dp), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            choices.forEach { choice ->
                DropdownMenuItem({ Text(title(choice)) }, { open = false; onSelect(choice) }, trailingIcon = if (choice == selected) ({ Ic(R.drawable.ic_check, "Ausgewählt") }) else null)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FilterSheet(view: Overview, filter: OverviewFilter, onDismiss: () -> Unit, onChange: (OverviewFilter) -> Unit) {
    fun Set<String>.toggle(id: String) = if (id in this) this - id else this + id
    ModalBottomSheet(onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, bottom = 24.dp), Arrangement.spacedBy(12.dp)) {
            Text("Was willst du sehen?", Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge)
            Choices("Läden und Listen", view.places, filter.places) { onChange(filter.copy(places = filter.places.toggle(it))) }
            Choices("Kategorien", view.categories, filter.categories) { onChange(filter.copy(categories = filter.categories.toggle(it))) }
            Choices("Von oder für", view.persons, filter.persons) { onChange(filter.copy(persons = filter.persons.toggle(it))) }
            ToggleChip("Auch Eingekauftes der letzten 24 Stunden", filter.bought, { onChange(filter.copy(bought = !filter.bought)) })
            MainButton(if (view.open.size == 1) "1 Artikel anzeigen" else "${view.open.size} Artikel anzeigen", onDismiss, Modifier.fillMaxWidth())
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Choices(title: String, choices: List<Choice>, selected: Set<String>, onToggle: (String) -> Unit) {
    if (choices.isEmpty()) return
    Column {
        Text(title, style = MaterialTheme.typography.titleMedium)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            choices.forEach { ToggleChip("${it.name} (${it.count})", it.id in selected, { onToggle(it.id) }) }
        }
    }
}
