package app.hamstern.ui.meals

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.hamstern.R
import app.hamstern.data.AppData
import app.hamstern.data.Feature
import app.hamstern.data.ItemWithRefs
import app.hamstern.data.MealWithItems
import app.hamstern.data.look
import app.hamstern.domain.IngredientState
import app.hamstern.domain.Slot
import app.hamstern.domain.amount
import app.hamstern.domain.describeNeeds
import app.hamstern.domain.shortDay
import app.hamstern.domain.stepAmount
import app.hamstern.domain.totalText
import app.hamstern.ui.Routes
import app.hamstern.ui.Ui
import app.hamstern.ui.components.HamsternTopBar
import app.hamstern.ui.components.Ic
import app.hamstern.ui.components.LookTile
import app.hamstern.ui.components.MainButton
import app.hamstern.ui.settings.ActionRow
import app.hamstern.ui.components.Panel
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

private const val DAYS = 7
private val LONG_DAY = DateTimeFormatter.ofPattern("EEEE, d. MMMM", Locale.GERMAN)
val DAY_AND_MONTH: DateTimeFormatter = DateTimeFormatter.ofPattern("d. MMMM", Locale.GERMAN)
private val SHORT_DAY = DateTimeFormatter.ofPattern("d. MMM", Locale.GERMAN)

fun ingredients(count: Int) = if (count == 1) "1 Zutat" else "$count Zutaten"

/** Sieben Tage mit ihren Mahlzeiten. */
@Composable
fun MealsScreen(ui: Ui, data: AppData) {
    // Abstand statt Datum, damit "heute" nach Mitternacht stimmt.
    var offset by rememberSaveable { mutableIntStateOf(0) }
    var shopping by rememberSaveable { mutableStateOf(false) }
    val today = LocalDate.now()
    val days = List(DAYS) { today.plusDays(offset + it.toLong()) }
    val byDay = data.plan.meals.groupBy { it.meal.day }
    // Was gestern gekocht wurde, muss niemand mehr einkaufen.
    val ahead = days.filter { it >= today }.flatMap { byDay[it.toString()].orEmpty() }
    val missing = remember(data, offset, today) { data.plan.missingFor(ahead) }

    Column(Modifier.fillMaxSize().navigationBarsPadding()) {
        HamsternTopBar("Gerichte-Planer", ui::back, "${days.first().format(SHORT_DAY)} bis ${days.last().format(SHORT_DAY)}") {
            if (offset != 0) TextButton({ offset = 0 }) { Text("Heute") }
            IconButton({ offset -= DAYS }) { Ic(R.drawable.ic_chevron_right, "Sieben Tage zurück", Modifier.rotate(180f)) }
            IconButton({ offset += DAYS }) { Ic(R.drawable.ic_chevron_right, "Sieben Tage weiter") }
        }
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            items(days, key = { it.toString() }) { day -> DayPanel(ui, data, day, today, byDay[day.toString()].orEmpty()) }
            if (Feature.TEMPLATES in data) item("dishes") {
                Panel { ActionRow(R.drawable.ic_template, "Gespeicherte Gerichte", "Vorlagen und Rezepte ansehen und ändern") { ui.nav.navigate(Routes.TEMPLATES) } }
            }
        }
        if (missing.isNotEmpty()) MainButton("${ingredients(missing.size)} einkaufen", { shopping = true }, Modifier.fillMaxWidth().padding(16.dp), icon = R.drawable.ic_basket)
    }
    if (shopping) ShopForSheet(ui, data, ahead) { shopping = false }
}

@Composable
private fun DayPanel(ui: Ui, data: AppData, day: LocalDate, today: LocalDate, meals: List<MealWithItems>) {
    Surface(
        Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = if (day == today) BorderStroke(2.dp, MaterialTheme.colorScheme.primaryContainer) else null,
    ) {
        Column(Modifier.padding(bottom = if (meals.isEmpty()) 0.dp else 6.dp)) {
            Row(Modifier.padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(if (day == today) "Heute, ${day.format(DAY_AND_MONTH)}" else day.format(LONG_DAY), Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.titleMedium)
                IconButton({ ui.nav.navigate(Routes.meal(null, day.toString())) }) { Ic(R.drawable.ic_plus, "Mahlzeit am ${day.format(LONG_DAY)} planen") }
            }
            meals.forEach { m ->
                Row(
                    Modifier.fillMaxWidth().clickable { ui.nav.navigate(Routes.meal(m.meal.id, m.meal.day)) }.heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 6.dp),
                    Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Slot.of(m.meal.slot)?.let { Text(it.title, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                        Text(m.meal.name, style = MaterialTheme.typography.bodyLarge)
                        Text(status(data, m), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Ic(R.drawable.ic_chevron_right, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

private fun status(data: AppData, meal: MealWithItems): String {
    val states = meal.items.map(data.plan::stateOf)
    val missing = states.count { it == IngredientState.MISSING }
    return when {
        states.isEmpty() -> "Noch keine Zutaten"
        missing > 0 -> "$missing von ${ingredients(states.size)} noch nicht auf der Einkaufsliste"
        IngredientState.ON_LIST in states -> "${ingredients(states.size)}, alles auf der Einkaufsliste"
        else -> "${ingredients(states.size)}, alles da"
    }
}

/** Was auf die Einkaufsliste soll. Gleiche Zutaten stehen einmal da, mit der ganzen Menge. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ShopForSheet(ui: Ui, data: AppData, meals: List<MealWithItems>, onDismiss: () -> Unit) {
    val today = LocalDate.now()
    // Festgehalten, sonst leert sich die Liste noch vor dem Schließen.
    val wanted = remember { data.plan.missingFor(meals) }
    var home by remember { mutableStateOf(emptySet<String>()) }
    val chosen = wanted.filter { it.name !in home }
    ModalBottomSheet(onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.navigationBarsPadding()) {
            Text("Zutaten einkaufen", Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.titleLarge)
            Text("Nimm den Haken weg, wenn noch genug zu Hause ist.", Modifier.padding(horizontal = 16.dp, vertical = 4.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            LazyColumn(Modifier.weight(1f, fill = false)) {
                items(wanted, key = { it.name }) { want ->
                    val on = want.name !in home
                    Row(
                        Modifier.fillMaxWidth().toggleable(on, role = Role.Checkbox) { home = if (it) home - want.name else home + want.name }.heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 6.dp),
                        Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
                    ) {
                        LookTile(data.products.guess(want.name)?.look, data.tree)
                        Column(Modifier.weight(1f)) {
                            Text(want.name, style = MaterialTheme.typography.bodyLarge)
                            Text("Für ${describeNeeds(want.uses, today)}", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            want.item?.let {
                                val amount = it.amount.text?.let { a -> " mit $a" }.orEmpty()
                                Text("Steht schon$amount auf der Liste${if (want.total != null) ", das kommt dazu" else ""}", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        want.total?.let { Text(it, style = MaterialTheme.typography.bodyLarge) }
                        Checkbox(on, null)
                    }
                }
            }
            MainButton(if (chosen.isEmpty()) "Alles zu Hause" else "${ingredients(chosen.size)} eintragen", {
                ui.run { shopFor(chosen, wanted - chosen.toSet()) }
                ui.message(if (chosen.isEmpty()) "Als vorhanden vermerkt" else "${ingredients(chosen.size)} auf die Einkaufsliste gesetzt")
                onDismiss()
            }, Modifier.fillMaxWidth().padding(16.dp))
        }
    }
}

/** Jede Mahlzeit, die diesen Artikel braucht, mit ihrer Menge. */
@Composable
fun NeedsList(data: AppData, itemId: String) {
    val needs = data.plan.needsOf(itemId)
    val today = LocalDate.now()
    @Composable fun Line(text: String, amount: String, strong: Boolean = false) = Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        val style = if (strong) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodyLarge
        Text(text, Modifier.weight(1f), style = style)
        Text(amount, style = style)
    }
    Column {
        needs.forEach { (meal, entry) -> Line("${meal.name}, ${shortDay(meal.day, today)}", entry.amount.text ?: "ohne Menge") }
        if (needs.size > 1) totalText(needs.map { it.entry.amount })?.let { Line("Zusammen", it, strong = true) }
    }
}

/** Im Laden: Wofür ist das alles, und wie viel nehme ich? Geändert wird sofort. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NeedsSheet(ui: Ui, data: AppData, row: ItemWithRefs, onDismiss: () -> Unit) {
    val item = row.item
    ModalBottomSheet(onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.navigationBarsPadding().padding(start = 16.dp, end = 16.dp, bottom = 24.dp), Arrangement.spacedBy(12.dp)) {
            Text("${item.name} gebraucht für", style = MaterialTheme.typography.titleLarge)
            NeedsList(data, item.id)
            Panel {
                Row(Modifier.padding(start = 16.dp, end = 4.dp).heightIn(min = 60.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Einkaufen", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                    val less = stepAmount(item.quantity, item.unit, -1)
                    val more = stepAmount(item.quantity, item.unit, 1)
                    IconButton({ ui.run { setQuantity(item.id, less) } }, enabled = less != item.quantity) { Ic(R.drawable.ic_minus, "Weniger") }
                    Text(item.amount.text ?: "ohne Menge", style = MaterialTheme.typography.titleLarge)
                    IconButton({ ui.run { setQuantity(item.id, more) } }, enabled = more != item.quantity) { Ic(R.drawable.ic_plus, "Mehr") }
                }
            }
            MainButton("Fertig", onDismiss, Modifier.fillMaxWidth())
        }
    }
}
