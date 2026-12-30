package app.hamstern.domain

import app.hamstern.data.Item
import app.hamstern.data.ItemWithRefs
import app.hamstern.data.Meal
import app.hamstern.data.MealItem
import app.hamstern.data.MealWithItems
import app.hamstern.data.joinNames
import kotlinx.serialization.Serializable
import java.time.LocalDate
import java.time.format.TextStyle
import java.util.Locale

/*
 * Regeln des Gerichte-Planers ohne Datenbank. Entspricht js/meals.js der Webseite und
 * assistants/MealService.kt des Servers, immer alle ändern.
 */

/** Wann am Tag. Von jedem darf ein Tag beliebig viele haben. */
enum class Slot(val id: String, val title: String) {
    BREAKFAST("breakfast", "Frühstück"),
    LUNCH("lunch", "Mittagessen"),
    DINNER("dinner", "Abendessen"),
    SNACK("snack", "Zwischendurch"),
    ;

    companion object {
        fun of(id: String?): Slot? = entries.firstOrNull { it.id == id }
    }
}

// --- Mengen -------------------------------------------------------------------------------------

data class Measure(val quantity: Double? = null, val unit: String? = null) {
    val text: String? get() = if (quantity == null) null else formatQuantity(quantity, unit)
}

val Item.amount get() = Measure(quantity, unit)
val MealItem.amount get() = Measure(quantity, unit)

private fun measure(unit: String?): Pair<String?, Double> = when (unit) {
    "g" -> "g" to 1.0
    "kg" -> "g" to 1000.0
    "ml" -> "ml" to 1.0
    "l" -> "ml" to 1000.0
    "Stück" -> null to 1.0
    else -> unit to 1.0
}

private fun rounded(value: Double) = Math.round(value * 1000) / 1000.0

/** Lässt sich zusammenzählen: 500 g und 1 kg ja, 500 g und 2 Stück nicht. */
fun isSameKind(a: Measure, b: Measure) = measure(a.unit).first == measure(b.unit).first

private fun combine(a: Measure, b: Measure, sign: Int): Measure {
    val (base, factor) = measure(a.unit)
    val value = a.quantity!! * factor + sign * b.quantity!! * measure(b.unit).second
    val large = when (base) { "g" -> "kg"; "ml" -> "l"; else -> null }
    return when {
        large == null -> Measure(rounded(value), a.unit ?: b.unit)
        value >= 1000 -> Measure(rounded(value / 1000), large)
        else -> Measure(rounded(value), base)
    }
}

/** Zählt zusammen. Was nicht zusammenpasst, lässt die erste Menge, wie sie ist. */
operator fun Measure.plus(more: Measure): Measure = when {
    more.quantity == null -> this
    quantity == null -> more
    isSameKind(this, more) -> combine(this, more, 1)
    else -> this
}

/** Zieht ab. Bleibt nichts übrig, ist die Menge leer. */
operator fun Measure.minus(less: Measure): Measure =
    if (quantity == null || less.quantity == null || !isSameKind(this, less)) this
    else combine(this, less, -1).takeIf { it.quantity!! > 0 } ?: Measure()

/** Zusammengezählt, je Art eine Menge: 500 g und 2 Stück bleiben zwei. */
fun totals(amounts: List<Measure>): List<Measure> = amounts.filter { it.quantity != null }.fold(emptyList()) { sums, amount ->
    val index = sums.indexOfFirst { isSameKind(it, amount) }
    if (index < 0) sums + amount else sums.mapIndexed { i, sum -> if (i == index) sum + amount else sum }
}

fun totalText(amounts: List<Measure>): String? = totals(amounts).joinToString(" + ") { it.text.orEmpty() }.ifEmpty { null }

/** Eine Zutat beim Bearbeiten. */
@Serializable
data class Ingredient(val name: String, val quantity: Double? = null, val unit: String? = null, val atHome: Boolean = false) {
    val amount get() = Measure(quantity, unit)
}

private val STEPS = mapOf("g" to 50.0, "ml" to 50.0, "kg" to 0.5, "l" to 0.5)

/** Die nächste Menge beim Antippen von + (1) oder − (-1), wie stepQuantity in js/text.js. Weniger als ein Schritt geht nicht. */
fun stepAmount(quantity: Double?, unit: String?, direction: Int): Double? {
    val step = STEPS[unit] ?: 1.0
    val next = rounded((quantity ?: if (unit in STEPS) 0.0 else 1.0) + direction * step)
    return if (next >= step && next < 100_000) next else quantity
}

/** Dieselbe Zutat zweimal in einer Mahlzeit wird zu einer, wenn sich die Mengen zusammenzählen lassen. */
fun mergeIngredients(all: List<Ingredient>): List<Ingredient> = all.fold(emptyList()) { merged, next ->
    val index = merged.indexOfFirst { normalize(it.name) == normalize(next.name) && (it.quantity == null || next.quantity == null || isSameKind(it.amount, next.amount)) }
    if (index < 0) merged + next
    else merged.mapIndexed { i, old -> if (i == index) (old.amount + next.amount).let { old.copy(quantity = it.quantity, unit = it.unit) } else old }
}

// --- Tage ---------------------------------------------------------------------------------------

fun LocalDate.shortWeekday(): String = dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.GERMAN).trimEnd('.')

/** Kurz für Hinweise: "heute", "morgen", "Fr" und ab einer Woche "Fr 9.1." */
fun shortDay(day: String, today: LocalDate): String {
    val date = parseDay(day) ?: return day
    return when {
        date == today -> "heute"
        date == today.plusDays(1) -> "morgen"
        date == today.minusDays(1) -> "gestern"
        date > today && date < today.plusDays(7) -> date.shortWeekday()
        else -> "${date.shortWeekday()} ${date.dayOfMonth}.${date.monthValue}."
    }
}

fun parseDay(day: String): LocalDate? = runCatching { LocalDate.parse(day) }.getOrNull()

// --- Nachsehen ----------------------------------------------------------------------------------

/** Eine Mahlzeit, die eine Zutat braucht. */
data class Need(val meal: Meal, val entry: MealItem)

enum class IngredientState { MISSING, ON_LIST, BOUGHT, AT_HOME }

/** Was noch auf die Einkaufsliste muss, jede Zutat einmal. [item]: steht dort schon offen, die Menge kommt dazu. */
data class Wanted(val name: String, val uses: List<Need>, val item: Item?) {
    val total get() = totalText(uses.map { it.entry.amount })
}

/** Alle geplanten Mahlzeiten und wofür die Artikel der Einkaufsliste gebraucht werden. */
class MealPlan(meals: List<MealWithItems>, private val items: List<ItemWithRefs>, private val canJoin: (Item) -> Boolean) {
    /** Nach Tag, Tageszeit und Anlage. */
    val meals: List<MealWithItems> = meals.sortedWith(
        compareBy({ it.meal.day }, { Slot.of(it.meal.slot)?.ordinal ?: Slot.entries.size }, { it.meal.createdAt }, { it.meal.id }),
    )

    private val needs: Map<String, List<Need>> = this.meals.flatMap { m -> m.items.filter { it.itemId != null && !it.atHome }.map { Need(m.meal, it) } }.groupBy { it.entry.itemId!! }
    private val byId by lazy { items.associate { it.item.id to it.item } }

    fun needsOf(itemId: String): List<Need> = needs[itemId].orEmpty()

    /** "Lasagne (heute, 500 g) und Suppe (Fr, 200 g)", oder null. Bei nur einer Mahlzeit steht die Menge schon am Artikel. */
    fun describe(itemId: String, today: LocalDate = LocalDate.now()): String? = needsOf(itemId).takeIf { it.isNotEmpty() }?.let { describeNeeds(it, today) }

    fun stateOf(entry: MealItem): IngredientState {
        if (entry.atHome) return IngredientState.AT_HOME
        val item = entry.itemId?.let(byId::get) ?: return IngredientState.MISSING
        return if (item.checked) IngredientState.BOUGHT else IngredientState.ON_LIST
    }

    /** Was für diese Mahlzeiten noch fehlt, jede Zutat einmal. */
    fun missingFor(meals: List<MealWithItems>): List<Wanted> =
        meals.flatMap { m -> m.items.filter { stateOf(it) == IngredientState.MISSING }.map { Need(m.meal, it) } }
            .groupBy { normalize(it.entry.name) }
            .map { (key, uses) -> Wanted(uses.first().entry.name, uses, items.firstOrNull { !it.item.checked && normalize(it.item.name) == key && canJoin(it.item) }?.item) }
}

fun describeNeeds(needs: List<Need>, today: LocalDate): String = joinNames(
    needs.map { (meal, entry) -> "${meal.name} (${listOfNotNull(shortDay(meal.day, today), if (needs.size > 1) entry.amount.text else null).joinToString()})" },
)
