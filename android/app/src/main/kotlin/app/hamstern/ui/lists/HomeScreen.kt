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
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.hamstern.R
import app.hamstern.data.AppData
import app.hamstern.data.Feature
import app.hamstern.data.ShoppingList
import app.hamstern.data.Visibility
import app.hamstern.data.joinNames
import app.hamstern.domain.Due
import app.hamstern.domain.dueItems
import app.hamstern.domain.formatCents
import app.hamstern.ui.Routes
import app.hamstern.ui.Ui
import app.hamstern.ui.components.ChainBadge
import app.hamstern.ui.components.EmptyState
import app.hamstern.ui.components.Ic
import app.hamstern.ui.components.ItemRow
import app.hamstern.ui.components.NameDialog
import app.hamstern.ui.components.Panel
import app.hamstern.ui.components.SectionTitle
import app.hamstern.ui.settings.ActionRow
import app.hamstern.ui.shop.JoinShopping
import java.time.Duration
import java.time.Instant
import java.time.LocalDate

@Composable
fun HomeScreen(ui: Ui, data: AppData) {
    var creating by rememberSaveable { mutableStateOf(false) }
    var moving by rememberSaveable { mutableStateOf<String?>(null) }
    val occasions = data.lists.filter { data.chain(it.defaultChainId) == null }
    val bought = data.items.filter { it.item.checked && it.item.listId == data.inbox?.id && it.item.checkedAt?.isAfter(Instant.now().minus(Duration.ofDays(1))) == true }
        .sortedByDescending { it.item.checkedAt }

    val snoozed by ui.repo.preferences.snoozed.collectAsStateWithLifecycle()
    val today = LocalDate.now()
    val due = remember(data, snoozed, today) { if (Feature.REGULAR in data) dueItems(data.items.map { it.item }, today, snoozed) else emptyList() }
    val mine = remember(data) {
        if (Feature.SETTLEMENT !in data) 0 else data.debts().sumOf { if (it.to == data.meId) it.cents else if (it.from == data.meId) -it.cents else 0 }
    }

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
            item { JoinShopping(ui, data) }
            if (Feature.ALL_ITEMS in data && data.openItems.isNotEmpty()) item {
                Panel(onClick = { ui.nav.navigate(Routes.ALL_ITEMS) }) {
                    Row(Modifier.padding(16.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
                        Ic(R.drawable.ic_list_details, null)
                        Column(Modifier.weight(1f)) {
                            Text("Alle Artikel", style = MaterialTheme.typography.titleMedium)
                            Text("Alles, was du brauchst, auf einen Blick", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Text("${data.openItems.size}", style = MaterialTheme.typography.headlineSmall)
                    }
                }
            }
            if (due.isNotEmpty()) item { DueSection(ui, due) }
            item {
                SectionTitle("Noch zu verteilen", Modifier.padding(top = 10.dp)) {
                    if (data.undistributed.isNotEmpty()) Button({ ui.nav.navigate(Routes.DISTRIBUTE) }, shape = MaterialTheme.shapes.small) { Text("Verteilen") }
                }
                if (data.undistributed.isEmpty()) {
                    Text(
                        if (data.openItems.isEmpty()) (if (Feature.AUTO_SHOPS in data) "Tippe unten alles ein, was du brauchst. Es kommt gleich in alle Läden, die es führen." else "Tippe unten alles ein, was du brauchst. Danach verteilst du es auf die Läden.") else "Alles verteilt. Was für welchen Laden ansteht, siehst du unter „Läden“.",
                        style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    Panel {
                        data.undistributed.forEach { row ->
                            key(row.item.id) {
                                ItemRow(row, data, { ui.check(row.item.id, row.item.name, it) }, { ui.nav.navigate(Routes.item(row.item.id)) }, onMove = { moving = row.item.id })
                            }
                        }
                    }
                }
            }
            if (Feature.OCCASIONS in data || occasions.isNotEmpty()) item {
                SectionTitle("Für Anlässe", Modifier.padding(top = 10.dp)) {
                    if (Feature.OCCASIONS in data) TextButton({ creating = true }) {
                        Ic(R.drawable.ic_plus, null, Modifier.size(18.dp))
                        Text("Neue Liste", Modifier.padding(start = 6.dp))
                    }
                }
                if (occasions.isEmpty()) {
                    Text(
                        "Geburtstag, Grillabend, Urlaub: Sammle auf einer eigenen Liste alles, was du dafür brauchst. So bleibt es vom normalen Einkauf getrennt.",
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            items(occasions, key = { it.id }) { list -> ListCard(list, data) { ui.nav.navigate(Routes.list(list.id)) } }
            if (Feature.MEALS in data) item { MealsCard(ui, data, today) }
            if (Feature.TEMPLATES in data) {
                item { Panel { ActionRow(R.drawable.ic_template, "Vorlagen und Rezepte", "Alle Zutaten auf einmal auf die Liste") { ui.nav.navigate(Routes.TEMPLATES) } } }
            }
            if (mine != 0) {
                item {
                    val text = if (mine > 0) "Du bekommst noch ${formatCents(mine)}" else "Du schuldest noch ${formatCents(-mine)}"
                    Panel { ActionRow(R.drawable.ic_coins, "Abrechnung", text) { ui.nav.navigate(Routes.SETTLEMENT) } }
                }
            }
            if (bought.isNotEmpty()) {
                item {
                    SectionTitle("Eingekauft", Modifier.padding(top = 10.dp))
                    Panel {
                        bought.forEach { row ->
                            key(row.item.id) { ItemRow(row, data, { ui.run { setChecked(row.item.id, it) } }, { ui.run { setChecked(row.item.id, false) } }) }
                        }
                    }
                }
            }
        }
        data.inbox?.let { QuickAdd(ui, data, it.id, "Was brauchst du?", withScan = true, focusRequest = ui.focusEntry) }
    }

    moving?.let { MoveSheet(ui, data, it) { moving = null } }
    if (creating) {
        ListDialog(ui, null, { creating = false }) { id -> ui.nav.navigate(Routes.list(id)) }
    }
}

private const val DUE_SHOWN = 3

/** Was nach dem eigenen Rhythmus wieder fällig ist. */
@Composable
private fun DueSection(ui: Ui, due: List<Due>) {
    var all by rememberSaveable { mutableStateOf(false) }
    SectionTitle("Wieder fällig?", Modifier.padding(top = 10.dp)) {
        if (due.size > DUE_SHOWN) TextButton({ all = !all }) { Text(if (all) "Weniger" else "Alle ${due.size}") }
    }
    Panel {
        (if (all) due else due.take(DUE_SHOWN)).forEach { d ->
            Row(Modifier.padding(start = 16.dp, end = 4.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(d.name, style = MaterialTheme.typography.bodyLarge)
                    Text(
                        "${if (d.everyDays == 1) "Etwa jeden Tag" else "Etwa alle ${d.everyDays} Tage"}, zuletzt ${if (d.daysAgo == 1) "gestern" else "vor ${d.daysAgo} Tagen"}",
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconButton({
                    // Eine halbe Runde Ruhe, dann darf er wieder fragen.
                    ui.repo.preferences.snooze(d.key, LocalDate.now().toEpochDay() + maxOf(2, d.everyDays / 2))
                    ui.message("${d.name} erst mal nicht", "Rückgängig") { preferences.snooze(d.key, null) }
                }) { Ic(R.drawable.ic_x, "${d.name} nicht vorschlagen") }
                IconButton({
                    ui.run {
                        val id = addDue(d.name) ?: return@run
                        ui.message("${d.name} steht wieder auf der Liste", "Rückgängig") { setItemDeleted(id, true) }
                    }
                }) { Ic(R.drawable.ic_plus, "${d.name} auf die Liste", tint = MaterialTheme.colorScheme.primary) }
            }
        }
    }
}

/** Der Tab „Läden“: eine Liste pro Laden. Wo noch etwas offen ist, steht oben. */
@Composable
fun ShopListsScreen(ui: Ui, data: AppData) {
    val shops = data.shopLists.sortedBy { list -> data.itemsFor(list).none { !it.item.checked } }
    LazyColumn(Modifier.fillMaxSize().statusBarsPadding(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item { Text("Läden", style = MaterialTheme.typography.headlineLarge) }
        if (shops.isEmpty()) {
            item { EmptyState(R.drawable.ic_building_store, "Noch keine Laden-Liste", "Sobald du einen Artikel einem Laden zuordnest, steht der Laden hier.") }
        }
        items(shops, key = { it.id }) { list -> ListCard(list, data) { ui.nav.navigate(Routes.list(list.id)) } }
        item {
            val parts = listOfNotNull("Filialen", "Laufwege".takeIf { Feature.ROUTE in data }, "Sortiment", "Preise".takeIf { Feature.PRICES in data })
            Panel(Modifier.padding(top = 10.dp)) { ActionRow(R.drawable.ic_settings, "Läden verwalten", joinNames(parts)) { ui.nav.navigate(Routes.STORE_ADMIN) } }
        }
    }
}

@Composable
private fun ListCard(list: ShoppingList, data: AppData, onClick: () -> Unit) {
    val open = data.itemsFor(list).filter { !it.item.checked }
    val costs = data.costs(open, list.defaultChainId)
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
                costs.text?.let { Text(it, style = MaterialTheme.typography.labelLarge) }
            }
            if (open.isNotEmpty()) Text("${open.size}", style = MaterialTheme.typography.headlineSmall)
            else Ic(R.drawable.ic_circle_check, null, tint = MaterialTheme.colorScheme.tertiary)
        }
    }
}

/** Was es heute gibt, und der Weg zum Planer. */
@Composable
private fun MealsCard(ui: Ui, data: AppData, today: LocalDate) {
    val names = data.plan.meals.filter { it.meal.day == today.toString() }.map { it.meal.name }
    Panel { ActionRow(R.drawable.ic_tools_kitchen_2, "Gerichte-Planer", if (names.isEmpty()) "Mahlzeiten planen und Zutaten einkaufen" else "Heute: ${joinNames(names)}") { ui.nav.navigate(Routes.MEALS) } }
}

@Composable
fun ListDialog(ui: Ui, list: ShoppingList?, onDismiss: () -> Unit, onSaved: (String) -> Unit = {}) {
    val chainId = list?.defaultChainId
    var private by rememberSaveable { mutableStateOf(list?.visibility == Visibility.PRIVATE) }
    NameDialog(
        title = if (list == null) "Neue Liste für einen Anlass" else "Liste bearbeiten",
        label = "Name",
        initial = list?.name.orEmpty(),
        confirm = if (list == null) "Anlegen" else "Speichern",
        onDismiss = onDismiss,
        onConfirm = { name ->
            onDismiss()
            ui.run { val id = saveList(list?.id, name, chainId, private); onSaved(id) }
        },
    ) {
        // Eine Liste, die jemand anderes angelegt hat, nimmt man ihm nicht einfach weg.
        if (list?.ownerId == null || list.ownerId == ui.repo.preferences.meId.value) Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Private Liste", style = MaterialTheme.typography.labelLarge)
                Text("Nur du siehst sie, nicht dein Haushalt", style = MaterialTheme.typography.bodySmall)
            }
            Spacer(Modifier)
            Switch(private, { private = it })
        }
    }
}
