package app.hamstern.ui.lists

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.hamstern.R
import app.hamstern.data.AddResult
import app.hamstern.data.Look
import app.hamstern.data.look
import app.hamstern.data.AppData
import app.hamstern.data.Feature
import app.hamstern.data.Product
import app.hamstern.data.isOccasion
import app.hamstern.domain.formatNumber
import app.hamstern.domain.lastEntry
import app.hamstern.domain.normalize
import app.hamstern.domain.parseEntry
import app.hamstern.domain.sectionsByCategory
import app.hamstern.domain.splitEntries
import app.hamstern.ui.MAX_SHARED
import app.hamstern.ui.Routes
import app.hamstern.ui.Ui
import app.hamstern.ui.components.LookTile
import app.hamstern.ui.components.EmptyState
import app.hamstern.ui.components.HamsternTopBar
import app.hamstern.ui.components.Ic
import app.hamstern.ui.components.IconTile
import app.hamstern.ui.components.ItemRow
import app.hamstern.ui.components.NewItemSheet
import app.hamstern.ui.theme.neutralTint
import kotlinx.coroutines.flow.MutableStateFlow

private const val RECENT_LIMIT = 15

@Composable
fun ListScreen(ui: Ui, data: AppData, listId: String) {
    val list = data.lists.firstOrNull { it.id == listId }
    if (list == null) {
        LaunchedEffect(Unit) { ui.back() }
        return
    }
    var menu by remember { mutableStateOf(false) }
    var editing by rememberSaveable { mutableStateOf(false) }

    var moving by rememberSaveable { mutableStateOf<String?>(null) }

    val items = data.itemsFor(list)
    val costs = data.costs(items.filter { !it.item.checked }, list.defaultChainId)
    val sections = remember(items) { sectionsByCategory(items.filter { !it.item.checked }, data.tree) }
    val recent = remember(items) {
        val open = items.filter { !it.item.checked }.mapTo(mutableSetOf()) { normalize(it.item.name) }
        val checked = items.filter { it.item.checked }.sortedByDescending { it.item.checkedAt }
        // Bei einem Anlass zählt, was schon alles da ist. Eine Laden-Liste läuft dagegen ewig weiter und würde immer länger.
        if (list.isOccasion) checked
        else checked.distinctBy { normalize(it.item.name) }.filter { normalize(it.item.name) !in open }.take(RECENT_LIMIT)
    }

    Column(Modifier.fillMaxSize().navigationBarsPadding().imePadding()) {
        HamsternTopBar(list.name, ui::back, listOfNotNull(data.chain(list.defaultChainId)?.takeIf { it.name != list.name }?.let { "Für ${it.name}" }, costs.text).joinToString(" · ").ifEmpty { null }) {
            if (Feature.BARCODE in data) IconButton({ ui.nav.navigate(Routes.scan(listId)) }) { Ic(R.drawable.ic_barcode, "Barcode scannen") }
            Box {
                IconButton({ menu = true }) { Ic(R.drawable.ic_dots_vertical, "Mehr") }
                DropdownMenu(menu, { menu = false }) {
                    DropdownMenuItem({ Text("Liste bearbeiten") }, { menu = false; editing = true }, leadingIcon = { Ic(R.drawable.ic_pencil, null) })
                    if (Feature.TEMPLATES in data && items.isNotEmpty()) {
                        DropdownMenuItem({ Text("Als Vorlage speichern") }, { menu = false; ui.nav.navigate(Routes.templateEdit(null, listId)) }, leadingIcon = { Ic(R.drawable.ic_template, null) })
                    }
                    DropdownMenuItem({ Text("Liste löschen") }, {
                        menu = false
                        ui.run {
                            val moved = deleteList(listId)
                            ui.message("„${list.name}“ gelöscht", "Rückgängig") { restoreList(listId, moved) }
                        }
                    }, leadingIcon = { Ic(R.drawable.ic_trash, null) })
                }
            }
        }

        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(bottom = 16.dp)) {
            if (sections.isEmpty()) {
                item("empty") {
                    if (list.isOccasion && recent.isNotEmpty()) EmptyState(R.drawable.ic_circle_check, "Alles eingekauft", "Für „${list.name}“ ist alles da.")
                    else EmptyState(R.drawable.ic_basket, "Nichts auf der Liste", "Tippe unten ein, was fehlt, zum Beispiel „2x Hafermilch“.")
                }
            }
            sections.forEach { section ->
                item(section.key) { SectionHeader(section.title) }
                items(section.items, key = { it.item.id }) { row ->
                    ItemRow(row, data, onCheckedChange = { checked -> ui.check(row.item.id, row.item.name, checked) }, onClick = { ui.nav.navigate(Routes.item(row.item.id)) }, modifier = Modifier.animateItem(), listName = if (list.isOccasion) null else data.occasionOf(row.item), currentChainId = list.defaultChainId.takeIf { !row.item.onlyAtChain }, onMove = { moving = row.item.id })
                }
            }
            if (recent.isNotEmpty()) {
                item("recent") { SectionHeader("Eingekauft") }
                items(recent, key = { it.item.id }) { row ->
                    ItemRow(row, data, onCheckedChange = { ui.run { setChecked(row.item.id, it) } }, onClick = { ui.run { setChecked(row.item.id, false) } }, modifier = Modifier.animateItem())
                }
            }
        }
        QuickAdd(ui, data, listId, "Was fehlt?")
    }

    moving?.let { MoveSheet(ui, data, it) { moving = null } }
    if (editing) ListDialog(ui, list, { editing = false })
}

fun Ui.check(id: String, name: String, checked: Boolean) {
    run { setChecked(id, checked) }
    if (checked) message("$name abgehakt", "Rückgängig") { setChecked(id, false) }
}

@Composable
fun SectionHeader(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 18.dp, bottom = 4.dp).semantics { heading() },
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
fun QuickAdd(ui: Ui, data: AppData, listId: String, placeholder: String, withScan: Boolean = false, focusRequest: MutableStateFlow<Boolean>? = null) {
    var field by rememberSaveable(stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue()) }
    val text = field.text
    val multi = Feature.MULTI_ENTRY in data
    // Vorschläge gelten für das, was gerade getippt wird, also den letzten Teil.
    val last = remember(text, multi) { if (multi) lastEntry(text) else text }
    val parsed = remember(last) { parseEntry(last) }
    val suggestions = remember(last, data) { data.products.search(parsed.name, limit = 4) }
    val newName = remember(last, data) {
        parsed.name.trim().replaceFirstChar { it.uppercase() }.takeIf { it.length > 1 && data.products.exact(it) == null }
    }
    var creating by rememberSaveable { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    if (focusRequest != null) {
        val requested by focusRequest.collectAsStateWithLifecycle()
        LaunchedEffect(requested) {
            if (!requested) return@LaunchedEffect
            focusRequest.value = false
            focus.requestFocus()
        }
    }

    fun report(result: AddResult?, entry: String, look: Look? = null) {
        when (result) {
            is AddResult.AlreadyOnList -> ui.message("${result.name} steht schon auf der Liste")
            is AddResult.OnOtherList -> ui.message("${result.name} steht schon auf „${result.listName}“", "Trotzdem") { if (look == null) quickAdd(listId, entry, evenIfElsewhere = true) else addWithLook(listId, entry, look, evenIfElsewhere = true) }
            is AddResult.Joined -> ui.message("${result.name} steht schon bei einem anderen Laden und gilt jetzt für beide", "Rückgängig") { undoAssign(listOf(result.before)) }
            is AddResult.Added -> if (result.shops.isNotEmpty()) ui.message("${result.name} steht jetzt auf ${result.shops}", "Rückgängig") { setItemDeleted(result.itemId, true) }
            null -> Unit
        }
    }
    fun submit() {
        val entries = if (multi) splitEntries(text) else listOf(text).filter { it.isNotBlank() }
        if (entries.isEmpty()) return
        field = TextFieldValue()
        ui.run {
            if (entries.size == 1) return@run report(quickAdd(listId, entries[0]), entries[0])
            val (added, existing) = addMany(listId, entries)
            ui.message(addedMessage(added, existing))
        }
    }
    fun pick(product: Product) {
        val entry = listOfNotNull(parsed.quantity?.let { formatNumber(it) + (parsed.unit?.let { u -> " $u" } ?: "x") }, product.name).joinToString(" ")
        val before = text.removeSuffix(last)
        if (before.isNotBlank()) {
            // Mitten in einer Aufzählung: ergänzen und weiterschreiben lassen.
            field = "$before$entry, ".let { TextFieldValue(it, TextRange(it.length)) }
            return
        }
        field = TextFieldValue()
        ui.run { report(elsewhere(listId, product.name, parsed.quantity) ?: addProduct(listId, product, parsed.quantity, parsed.unit), entry) }
    }

    Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, shadowElevation = 8.dp) {
        Column {
            if (newName != null) {
                Row(
                    Modifier.fillMaxWidth().clickable { creating = true }.heightIn(min = 48.dp).padding(horizontal = 16.dp, vertical = 4.dp),
                    Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
                ) {
                    IconTile(R.drawable.ic_plus, neutralTint(), size = 32.dp)
                    Column(Modifier.weight(1f)) {
                        Text("„$newName“ neu anlegen", style = MaterialTheme.typography.bodyLarge)
                        Text("mit Kategorie, Icon und Farbe", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            suggestions.forEach { product ->
                Row(
                    Modifier.fillMaxWidth().clickable { pick(product) }.heightIn(min = 48.dp).padding(horizontal = 16.dp, vertical = 4.dp),
                    Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
                ) {
                    LookTile(product.look, data.tree, size = 32.dp)
                    Text(product.name, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                    Text(data.tree.mid(product.categoryId)?.name.orEmpty(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (newName != null || suggestions.isNotEmpty()) HorizontalDivider()
            Row(Modifier.padding(12.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                OutlinedTextField(
                    field, {
                        // Eine eingefügte Liste mit mehreren Zeilen braucht die Vorschau, hier passt nur eine hinein.
                        if (withScan && Feature.SHARED_LIST in data && '\n' in it.text.trim()) ui.sharedText.value = it.text.take(MAX_SHARED)
                        else if (it.text.length <= if (multi) 600 else 120) field = it
                    }, Modifier.weight(1f).focusRequester(focus),
                    placeholder = { Text(placeholder) }, singleLine = true, shape = MaterialTheme.shapes.medium,
                    keyboardOptions = KeyboardOptions(KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { submit() }),
                    trailingIcon = if (!withScan || Feature.BARCODE !in data) null else {
                        { IconButton({ ui.nav.navigate(Routes.scan(listId)) }) { Ic(R.drawable.ic_barcode, "Barcode scannen") } }
                    },
                )
                FilledIconButton({ submit() }, Modifier.heightIn(min = 52.dp), enabled = text.isNotBlank(), shape = MaterialTheme.shapes.medium) {
                    Ic(R.drawable.ic_plus, "Hinzufügen")
                }
            }
        }
    }

    if (creating && newName != null) {
        NewItemSheet(newName, remember(newName) { data.products.guess(newName)?.look ?: Look() }, data.tree, { creating = false }) { look ->
            creating = false
            val entry = last
            // Was in einer Aufzählung davor steht, ist noch nicht eingetragen und bleibt stehen.
            field = text.removeSuffix(last).let { TextFieldValue(it, TextRange(it.length)) }
            ui.run { report(addWithLook(listId, entry, look), entry, look) }
        }
    }
}
