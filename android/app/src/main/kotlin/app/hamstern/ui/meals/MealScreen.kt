package app.hamstern.ui.meals

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import app.hamstern.R
import app.hamstern.data.AppData
import app.hamstern.data.TemplateWithItems
import app.hamstern.data.look
import app.hamstern.domain.Ingredient
import app.hamstern.domain.IngredientState
import app.hamstern.domain.Slot
import app.hamstern.domain.UNIT_CHOICES
import app.hamstern.domain.formatNumber
import app.hamstern.domain.lastEntry
import app.hamstern.domain.mergeIngredients
import app.hamstern.domain.normalize
import app.hamstern.domain.parseDay
import app.hamstern.domain.parseEntry
import app.hamstern.domain.parseQuantity
import app.hamstern.domain.scaleQuantity
import app.hamstern.domain.splitEntries
import app.hamstern.ui.Ui
import app.hamstern.ui.components.HamsternTopBar
import app.hamstern.ui.components.Ic
import app.hamstern.ui.components.LookTile
import app.hamstern.ui.components.MainButton
import app.hamstern.ui.components.Panel
import app.hamstern.ui.components.SectionTitle
import app.hamstern.ui.components.Stepper
import app.hamstern.ui.components.ToggleChip
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

private val DAY = DateTimeFormatter.ofPattern("EEEE, d. MMMM", Locale.GERMAN)
private const val MAX_DISHES = 8

/** Zutaten, wie man sie zuletzt von Hand gesetzt hat. Umgerechnet wird immer von hier aus, sonst wüchse der Rundungsfehler. */
@Serializable
private data class Draft(val servings: Int, val rows: List<Ingredient>) {
    fun scaled(people: Int) = rows.map { it.copy(quantity = scaleQuantity(it.quantity, it.unit, servings, people)) }
}

private val DraftSaver = Saver<Draft, String>({ Json.encodeToString(Draft.serializer(), it) }, { Json.decodeFromString(Draft.serializer(), it) })

/** Eine Mahlzeit planen oder ändern. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MealScreen(ui: Ui, data: AppData, id: String, day: String) {
    val old = data.plan.meals.firstOrNull { it.meal.id == id }
    if (old == null && id != "new") {
        LaunchedEffect(Unit) { ui.back() }
        return
    }
    var name by rememberSaveable { mutableStateOf(old?.meal?.name.orEmpty()) }
    var date by rememberSaveable { mutableStateOf(old?.meal?.day ?: day) }
    var slot by rememberSaveable { mutableStateOf(old?.meal?.slot) }
    var people by rememberSaveable { mutableIntStateOf(old?.meal?.servings ?: 4) }
    var draft by rememberSaveable(stateSaver = DraftSaver) {
        mutableStateOf(Draft(people, old?.items.orEmpty().map { Ingredient(it.name, it.quantity, it.unit, it.atHome) }))
    }
    var text by rememberSaveable { mutableStateOf("") }
    var keep by rememberSaveable { mutableStateOf(false) }
    var editing by rememberSaveable { mutableStateOf<Int?>(null) }
    val rows = draft.scaled(people)
    fun change(next: List<Ingredient>) { draft = Draft(people, next) }

    val dishes = data.more.templates
    val known = dishes.any { normalize(it.template.name) == normalize(name) }
    fun fill(dish: TemplateWithItems) {
        name = dish.template.name
        draft = Draft(dish.template.servings, dish.items.map { Ingredient(it.name, it.quantity, it.unit) })
    }
    fun typed(entry: String) = splitEntries(entry).map(::parseEntry).filter { it.name.isNotBlank() }.map { Ingredient(it.name.replaceFirstChar { c -> c.uppercase() }.take(120), it.quantity, it.unit) }
    fun add(entry: String) {
        change(mergeIngredients(rows + typed(entry)))
        text = ""
    }

    Column(Modifier.fillMaxSize().navigationBarsPadding().imePadding()) {
        HamsternTopBar(if (old == null) "Mahlzeit planen" else "Mahlzeit bearbeiten", ui::back) {
            if (old != null) IconButton({
                ui.run {
                    val undo = deleteMeal(id) ?: return@run
                    ui.message("${old.meal.name} gelöscht", "Rückgängig") { undoPlan(undo) }
                }
            }) { Ic(R.drawable.ic_trash, "Mahlzeit löschen") }
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp), Arrangement.spacedBy(14.dp)) {
            OutlinedTextField(name, { name = it.take(80) }, Modifier.fillMaxWidth(), label = { Text("Was gibt es?") }, singleLine = true, keyboardOptions = KeyboardOptions(KeyboardCapitalization.Sentences))
            // Wer schon Zutaten hat, will sie nicht aus Versehen ersetzen.
            val hits = if (rows.isNotEmpty()) emptyList() else dishes.filter { normalize(name) in normalize(it.template.name) }.take(MAX_DISHES)
            if (hits.isNotEmpty()) Column {
                Text("Gespeicherte Gerichte", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { hits.forEach { ToggleChip(it.template.name, false, { fill(it) }) } }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(parseDay(date)?.let { if (it == LocalDate.now()) "Heute, ${it.format(DAY_AND_MONTH)}" else it.format(DAY) } ?: date, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                fun move(days: Long) { parseDay(date)?.let { date = it.plusDays(days).toString() } }
                IconButton({ move(-1) }) { Ic(R.drawable.ic_minus, "Einen Tag früher") }
                IconButton({ move(1) }) { Ic(R.drawable.ic_plus, "Einen Tag später") }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Slot.entries.forEach { s -> ToggleChip(s.title, slot == s.id, { slot = if (slot == s.id) null else s.id }) }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Für wie viele Personen?", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                Stepper(people, "Personen", 1..50) { people = it }
            }

            Column {
                SectionTitle("Zutaten")
                EntryField(data, text, { text = it }, ::add)
            }
            if (rows.isNotEmpty()) Panel {
                rows.forEachIndexed { index, row -> IngredientRow(data, row, old?.items?.firstOrNull { normalize(it.name) == normalize(row.name) }?.let(data.plan::stateOf)) { editing = index } }
            }
            Row(Modifier.fillMaxWidth().toggleable(keep, role = Role.Checkbox) { keep = it }.heightIn(min = 48.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                Checkbox(keep, null)
                Text(if (known) "Gespeichertes Gericht mit diesem Stand überschreiben" else "Als Gericht speichern, um es wieder zu planen", style = MaterialTheme.typography.bodyLarge)
            }
        }
        MainButton("Speichern", {
            // Getippt, aber nicht mit + übernommen: Das war trotzdem gemeint.
            val all = mergeIngredients(rows + typed(text))
            ui.run {
                saveMeal(old?.meal?.id, date, slot, name, people, all)
                if (keep) saveDish(name, people, all)
            }
            ui.back()
        }, Modifier.fillMaxWidth().padding(16.dp), enabled = name.isNotBlank())
    }

    editing?.let { index ->
        val row = rows.getOrNull(index) ?: return@let
        IngredientDialog(row, { editing = null }, { change(rows.filterIndexed { i, _ -> i != index }); editing = null }) { next ->
            change(rows.mapIndexed { i, r -> if (i == index) next else r })
            editing = null
        }
    }
}

/** Eingabe mit Vorschlägen aus allen bekannten Produkten. Mehrere auf einmal gehen mit Komma. */
@Composable
private fun EntryField(data: AppData, text: String, onText: (String) -> Unit, onAdd: (String) -> Unit) {
    val last = remember(text) { lastEntry(text) }
    val parsed = remember(last) { parseEntry(last) }
    val hits = remember(last, data) { data.products.search(parsed.name, limit = 4) }
    Column {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                text, { onText(it.take(600)) }, Modifier.weight(1f), placeholder = { Text("500 g Hackfleisch") }, singleLine = true, shape = MaterialTheme.shapes.medium,
                keyboardOptions = KeyboardOptions(KeyboardCapitalization.Sentences, imeAction = ImeAction.Done), keyboardActions = KeyboardActions(onDone = { onAdd(text) }),
            )
            FilledIconButton({ onAdd(text) }, Modifier.heightIn(min = 52.dp), enabled = text.isNotBlank(), shape = MaterialTheme.shapes.medium) { Ic(R.drawable.ic_plus, "Zutat hinzufügen") }
        }
        hits.forEach { product ->
            Row(
                Modifier.fillMaxWidth().clickable {
                    val amount = parsed.quantity?.let { "${formatNumber(it)} ${parsed.unit ?: "x"} " }.orEmpty()
                    onAdd(text.removeSuffix(last) + amount + product.name)
                }.heightIn(min = 48.dp).padding(horizontal = 4.dp),
                Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
            ) {
                LookTile(product.look, data.tree, size = 32.dp)
                Text(product.name, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                Text(data.tree.mid(product.categoryId)?.name.orEmpty(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (hits.isNotEmpty()) HorizontalDivider()
    }
}

@Composable
private fun IngredientRow(data: AppData, row: Ingredient, state: IngredientState?, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClickLabel = "Bearbeiten", onClick = onClick).heightIn(min = 56.dp).padding(horizontal = 12.dp, vertical = 6.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        LookTile(data.products.guess(row.name)?.look, data.tree)
        Column(Modifier.weight(1f)) {
            Text(row.name, style = MaterialTheme.typography.bodyLarge)
            val note = if (row.atHome) "zu Hause" else when (state) {
                IngredientState.ON_LIST -> "auf der Einkaufsliste"
                IngredientState.BOUGHT -> "eingekauft"
                else -> null
            }
            if (note != null) Text(note, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        row.amount.text?.let { Text(it, style = MaterialTheme.typography.bodyLarge) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun IngredientDialog(row: Ingredient, onDismiss: () -> Unit, onRemove: () -> Unit, onSave: (Ingredient) -> Unit) {
    var quantity by rememberSaveable { mutableStateOf(row.quantity?.let(::formatNumber).orEmpty()) }
    var unit by rememberSaveable { mutableStateOf(row.unit) }
    var home by rememberSaveable { mutableStateOf(row.atHome) }
    val valid = quantity.isBlank() || parseQuantity(quantity) != null
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.padding(horizontal = 24.dp),
        // Wie NameDialog: Mit der Standardbreite misst Compose ein Fenster mit Textfeld in den Tests endlos neu.
        properties = DialogProperties(usePlatformDefaultWidth = false),
        title = { Text(row.name) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    quantity, { quantity = it.take(8) }, Modifier.fillMaxWidth(), label = { Text("Menge") }, singleLine = true, isError = !valid,
                    suffix = unit?.let { { Text(it) } }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    (UNIT_CHOICES + listOfNotNull(unit)).distinct().forEach { u -> ToggleChip(u, unit == u, { unit = if (unit == u) null else u }) }
                }
                Row(Modifier.fillMaxWidth().toggleable(home, role = Role.Checkbox) { home = it }.heightIn(min = 48.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                    Checkbox(home, null)
                    Text("Ist noch zu Hause", style = MaterialTheme.typography.bodyLarge)
                }
            }
        },
        confirmButton = { TextButton({ onSave(row.copy(quantity = parseQuantity(quantity), unit = unit, atHome = home)) }, enabled = valid) { Text("Übernehmen") } },
        dismissButton = { TextButton(onRemove) { Text("Entfernen") } },
    )
}
