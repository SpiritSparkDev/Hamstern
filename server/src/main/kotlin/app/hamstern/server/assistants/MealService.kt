package app.hamstern.server.assistants

import app.hamstern.server.db.Db
import app.hamstern.server.db.exec
import app.hamstern.server.db.query
import app.hamstern.server.db.uuid
import app.hamstern.server.db.uuidOrNull
import app.hamstern.server.sync.SQL_NOW
import app.hamstern.server.sync.bumpRevision
import app.hamstern.server.sync.lockSpace
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID

/*
 * Gerichte-Planer für Assistenten. Dieselben Regeln wie js/meals.js der Webseite sowie domain/Meals.kt und
 * data/Repository.kt der App. Immer alle drei ändern.
 */

val SLOTS = mapOf("breakfast" to "Frühstück", "lunch" to "Mittagessen", "dinner" to "Abendessen", "snack" to "Zwischendurch")

/** [from] leer = heute. */
class Period(val from: LocalDate?, val days: Int)
class MealRef(val name: String, val day: LocalDate?)

/** [ingredients] leer (null) = aus dem gespeicherten Gericht oder unverändert. */
class NewMeal(val name: String, val day: LocalDate, val slot: String?, val servings: Int?, val ingredients: List<Ingredient>?, val saveAsDish: Boolean)
class MealChange(val name: String?, val day: LocalDate?, val slot: String?, val servings: Int?, val set: List<Ingredient>, val remove: List<String>)
class Ingredient(val name: String, val amount: Measure, val atHome: Boolean = false)

// --- Mengen -------------------------------------------------------------------------------------

class Measure(quantity: BigDecimal?, val unit: String?) {
    val quantity: BigDecimal? = quantity?.setScale(3, RoundingMode.HALF_UP)

    private val base: Pair<String?, BigDecimal> get() = when (unit) {
        "g", "ml" -> unit to BigDecimal.ONE
        "kg" -> "g" to THOUSAND
        "l" -> "ml" to THOUSAND
        "Stück" -> null to BigDecimal.ONE
        else -> unit to BigDecimal.ONE
    }

    fun isSameKind(other: Measure) = base.first == other.base.first
    fun isSame(other: Measure) = quantity == other.quantity && unit == other.unit

    private fun combine(other: Measure, sign: BigDecimal): Measure {
        val (kind, factor) = base
        val value = quantity!! * factor + sign * other.quantity!! * other.base.second
        val large = when (kind) { "g" -> "kg"; "ml" -> "l"; else -> null }
        return when {
            large == null -> Measure(value, unit ?: other.unit)
            value >= THOUSAND -> Measure(value.divide(THOUSAND), large)
            else -> Measure(value, kind)
        }
    }

    /** Was nicht zusammenpasst, lässt die erste Menge, wie sie ist. */
    operator fun plus(more: Measure): Measure = when {
        more.quantity == null -> this
        quantity == null -> more
        isSameKind(more) -> combine(more, BigDecimal.ONE)
        else -> this
    }

    /** Bleibt nichts übrig, ist die Menge leer. */
    operator fun minus(less: Measure): Measure =
        if (quantity == null || less.quantity == null || !isSameKind(less)) this
        else combine(less, BigDecimal.ONE.negate()).takeIf { it.quantity!!.signum() > 0 } ?: NOTHING

    /** Andere Personenzahl. Stückzahlen werden aufgerundet, halbe Eier gibt es nicht. */
    fun scale(from: Int, to: Int): Measure {
        if (quantity == null || from == to) return this
        val exact = quantity.toDouble() * to / from
        val next = when (unit) {
            "g", "ml" -> if (exact >= 50) Math.round(exact / 5) * 5.0 else maxOf(Math.round(exact).toDouble(), 1.0)
            "kg", "l" -> maxOf(Math.round(exact * 20) / 20.0, 0.05)
            else -> Math.ceil(exact - 1e-6)
        }
        return Measure(BigDecimal.valueOf(next), unit)
    }

    companion object {
        private val THOUSAND = BigDecimal(1000)
        val NOTHING = Measure(null, null)
    }
}

/** Zusammengezählt, je Art eine Menge: 500 g und 2 Stück bleiben zwei. */
private fun totals(amounts: List<Measure>): List<Measure> = amounts.filter { it.quantity != null }.fold(emptyList()) { sums, next ->
    val index = sums.indexOfFirst { it.isSameKind(next) }
    if (index < 0) sums + next else sums.mapIndexed { i, sum -> if (i == index) sum + next else sum }
}

private fun merge(all: List<Ingredient>): List<Ingredient> = all.fold(emptyList()) { merged, next ->
    val index = merged.indexOfFirst { normalize(it.name) == normalize(next.name) && (it.amount.quantity == null || next.amount.quantity == null || it.amount.isSameKind(next.amount)) }
    if (index < 0) merged + next else merged.mapIndexed { i, old -> if (i == index) Ingredient(old.name, old.amount + next.amount, old.atHome) else old }
}

private fun text(name: String, amount: Measure) = if (amount.quantity == null) name else "${amount(amount.quantity, amount.unit)} $name"

// --- Der Plan -----------------------------------------------------------------------------------

private val LONG_DAY = DateTimeFormatter.ofPattern("EEEE, d.M.yyyy", Locale.GERMAN)
private val SHORT_DAY = DateTimeFormatter.ofPattern("EE d.M.", Locale.GERMAN)

/** Alle Mahlzeiten eines Haushalts, während seine Daten gesperrt sind. */
internal class Plan(private val state: ListService.State) {
    class Entry(val name: String, val amount: Measure, val atHome: Boolean, val itemId: UUID?, val itemCreated: Boolean)
    class Meal(val id: UUID, var day: LocalDate, var slot: String?, var name: String, var servings: Int, var items: List<Entry>)
    class Item(val id: UUID, var amount: Measure, val checked: Boolean)
    class Dish(val id: UUID, val name: String, val servings: Int, val items: List<Ingredient>)
    class Wanted(val name: String, val uses: List<Pair<Meal, Entry>>)

    private val c = state.c
    private val space = state.space.id
    private val entries = c.query("SELECT meal_id, name, quantity, unit, at_home, item_id, item_created FROM meal_item WHERE space_id = ? ORDER BY meal_id, position", space) {
        it.uuid("meal_id") to Entry(it.getString("name"), Measure(it.getBigDecimal("quantity"), it.getString("unit")), it.getBoolean("at_home"), it.uuidOrNull("item_id"), it.getBoolean("item_created"))
    }.groupBy({ it.first }, { it.second })
    val meals = c.query(
        "SELECT id, day, slot, name, servings FROM meal WHERE space_id = ? AND deleted_at IS NULL " +
            "ORDER BY day, array_position(ARRAY['breakfast', 'lunch', 'dinner', 'snack'], slot::text) NULLS LAST, created_at, id", space,
    ) { Meal(it.uuid("id"), it.getObject("day", LocalDate::class.java), it.getString("slot"), it.getString("name"), it.getInt("servings"), entries[it.uuid("id")].orEmpty()) }.toMutableList()

    // Private Listen bleiben außen vor, auch wenn jemand eine Zutat dorthin verschoben hat.
    private val items = c.query(
        "SELECT i.id, i.quantity, i.unit, i.checked FROM item i JOIN shopping_list l ON l.space_id = i.space_id AND l.id = i.list_id AND l.visibility = 'household' AND l.deleted_at IS NULL " +
            "WHERE i.space_id = ? AND i.deleted_at IS NULL AND i.id IN (SELECT item_id FROM meal_item WHERE space_id = ?)", space, space,
    ) { Item(it.uuid("id"), Measure(it.getBigDecimal("quantity"), it.getString("unit")), it.getBoolean("checked")) }.associateByTo(mutableMapOf()) { it.id }

    fun dishes(): List<Dish> {
        val rows = c.query("SELECT template_id, name, quantity, unit FROM template_item WHERE space_id = ? ORDER BY template_id, position", space) {
            it.uuid("template_id") to Ingredient(it.getString("name"), Measure(it.getBigDecimal("quantity"), it.getString("unit")))
        }.groupBy({ it.first }, { it.second })
        return c.query("SELECT id, name, servings FROM template WHERE space_id = ? AND deleted_at IS NULL AND visibility = 'household' ORDER BY lower(name), id", space) {
            Dish(it.uuid("id"), it.getString("name"), it.getInt("servings"), rows[it.uuid("id")].orEmpty())
        }
    }

    fun itemOf(entry: Entry): Item? = entry.itemId?.let(items::get)
    fun isMissing(entry: Entry) = !entry.atHome && itemOf(entry) == null
    private fun needsOf(itemId: UUID) = meals.flatMap { meal -> meal.items.filter { it.itemId == itemId && !it.atHome }.map { meal to it } }

    /** Wofür jeder Artikel gebraucht wird, etwa "Lasagne (Mi. 30.12., 500 g) und Chili (Fr. 1.1., 1 kg)". */
    fun needs(): Map<UUID, String> = meals.flatMap { meal -> meal.items.filter { it.itemId != null && !it.atHome }.map { meal to it } }.groupBy { it.second.itemId!! }.mapValues { (_, uses) ->
        val names = uses.map { (meal, entry) -> "${meal.name} (${listOfNotNull(meal.day.format(SHORT_DAY), entry.amount.quantity?.takeIf { uses.size > 1 }?.let { amount(it, entry.amount.unit) }).joinToString()})" }
        if (names.size < 2) names.joinToString() else names.dropLast(1).joinToString() + " und " + names.last()
    }

    fun missingFor(meals: List<Meal>): List<Wanted> =
        meals.flatMap { meal -> meal.items.filter(::isMissing).map { meal to it } }.groupBy { normalize(it.second.name) }.values.map { Wanted(it.first().second.name, it) }

    // --- Ändern ---

    private fun putAmount(item: Item, amount: Measure) {
        if (item.amount.isSame(amount)) return
        item.amount = amount
        c.exec("UPDATE item SET quantity = ?, unit = ?, updated_at = $SQL_NOW WHERE space_id = ? AND id = ?", amount.quantity, amount.unit, space, item.id)
    }

    /** Was vom Artikel ohne diese Zutat bleibt. Ist das nichts, zählt, was die anderen brauchen, etwa bei einer anderen Einheit. */
    private fun without(item: Item, entry: Entry): Measure =
        (item.amount - entry.amount).let { rest -> if (rest.quantity == null) totals(needsOf(item.id).filter { it.second !== entry }.map { it.second.amount }).firstOrNull() ?: rest else rest }

    /** Eine Zutat fällt weg. Ihr Anteil am Artikel auch, und steht der nur ihretwegen da, verschwindet er ganz. */
    private fun release(entry: Entry) {
        if (entry.atHome) return
        val item = itemOf(entry)?.takeIf { !it.checked } ?: return
        if (entry.itemCreated && needsOf(item.id).none { it.second !== entry }) {
            c.exec("UPDATE item SET deleted_at = $SQL_NOW, updated_at = $SQL_NOW WHERE space_id = ? AND id = ?", space, item.id)
            items -= item.id
            state.open.removeAll { it.id == item.id }
        } else putAmount(item, without(item, entry))
    }

    /** Setzt die Zutaten neu. Steht eine schon auf der Einkaufsliste, ändert sich dort die Menge mit. Gekauftes bleibt gekauft. */
    fun setIngredients(meal: Meal, ingredients: List<Ingredient>) {
        val rest = meal.items.toMutableList()
        val next = merge(ingredients).map { wish ->
            val known = rest.firstOrNull { normalize(it.name) == normalize(wish.name) }?.also { rest.remove(it) }
            val row = Entry(wish.name, wish.amount, wish.atHome, null, false)
            val item = known?.let(::itemOf)
            when {
                known == null -> row
                wish.atHome -> row.also { release(known) }
                item == null -> row
                else -> {
                    if (!item.checked && !known.amount.isSame(wish.amount)) putAmount(item, without(item, known) + wish.amount)
                    Entry(wish.name, wish.amount, false, known.itemId, known.itemCreated)
                }
            }
        }
        rest.forEach(::release)
        meal.items = next
    }

    fun save(meal: Meal) {
        c.exec(
            "INSERT INTO meal (space_id, id, day, slot, name, servings, created_by, created_at, updated_at) VALUES (?, ?, ?, ?, ?, ?, ?, $SQL_NOW, $SQL_NOW) " +
                "ON CONFLICT (space_id, id) DO UPDATE SET day = excluded.day, slot = excluded.slot, name = excluded.name, servings = excluded.servings, updated_at = excluded.updated_at",
            space, meal.id, meal.day, meal.slot, meal.name, meal.servings, state.space.personId,
        )
        c.exec("DELETE FROM meal_item WHERE space_id = ? AND meal_id = ?", space, meal.id)
        meal.items.forEachIndexed { i, entry ->
            c.exec(
                "INSERT INTO meal_item (space_id, meal_id, position, name, quantity, unit, item_id, item_created, at_home) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)",
                space, meal.id, i, entry.name, entry.amount.quantity, entry.amount.unit, entry.itemId, entry.itemCreated, entry.atHome,
            )
        }
    }

    fun delete(meal: Meal) {
        // Zuerst streichen, dann zählt sie bei "wofür noch" nicht mehr mit.
        meals -= meal
        c.exec("UPDATE meal SET deleted_at = $SQL_NOW, updated_at = $SQL_NOW WHERE space_id = ? AND id = ?", space, meal.id)
        meal.items.forEach(::release)
    }

    /** Setzt Zutaten auf die Einkaufsliste, jede einmal mit der ganzen Menge. Gibt sie als Text zurück. */
    fun shop(lists: ListService, wanted: List<Wanted>, atHome: List<Wanted>): List<String> {
        val links = HashMap<Entry, Entry>()
        val products by lazy { lists.products(c, space) }
        val lines = wanted.map { want ->
            val (open, isNew) = lists.findOrCreate(state, products, want.name)
            val item = items.getOrPut(open.id) { Item(open.id, Measure(open.quantity, open.unit), false) }
            val needs = needsOf(item.id)
            val created = isNew || (needs.isNotEmpty() && needs.all { it.second.itemCreated })
            putAmount(item, want.uses.fold(item.amount) { sum, use -> sum + use.second.amount })
            want.uses.forEach { (_, entry) -> links[entry] = Entry(entry.name, entry.amount, false, item.id, created) }
            text(open.name, item.amount)
        }
        atHome.flatMap { it.uses }.forEach { (_, entry) -> links[entry] = Entry(entry.name, entry.amount, true, null, false) }
        (wanted + atHome).flatMap { want -> want.uses.map { it.first } }.distinct().forEach { meal ->
            meal.items = meal.items.map { links[it] ?: it }
            save(meal)
        }
        return lines
    }

    /** Gibt es den Namen schon, gilt die neue Fassung. */
    fun saveDish(meal: Meal) {
        val id = dishes().firstOrNull { normalize(it.name) == normalize(meal.name) }?.id ?: UUID.randomUUID()
        c.exec(
            "INSERT INTO template (space_id, id, name, servings, visibility, created_by, updated_at) VALUES (?, ?, ?, ?, 'household', ?, $SQL_NOW) " +
                "ON CONFLICT (space_id, id) DO UPDATE SET name = excluded.name, servings = excluded.servings, updated_at = excluded.updated_at",
            space, id, meal.name, meal.servings, state.space.personId,
        )
        c.exec("DELETE FROM template_item WHERE space_id = ? AND template_id = ?", space, id)
        meal.items.forEachIndexed { i, entry ->
            c.exec("INSERT INTO template_item (space_id, template_id, position, name, quantity, unit) VALUES (?, ?, ?, ?, ?, ?)", space, id, i, entry.name, entry.amount.quantity, entry.amount.unit)
        }
    }
}

// --- Werkzeuge ----------------------------------------------------------------------------------

/** Liest und ändert den Gerichte-Planer für Assistenten. */
class MealService(private val db: Db, private val lists: ListService) {
    // Der Server läuft in UTC, "heute" meint aber den Tag der Leute.
    private fun today() = LocalDate.now(ZoneId.of("Europe/Berlin"))

    private suspend fun <T> plan(userId: UUID, changes: Boolean = true, block: Plan.() -> T): T = db.sql {
        val space = lockSpace(userId)
        Plan(ListService.State(this, space)).block().also { if (changes) bumpRevision(space.id) }
    }

    private fun title(meal: Plan.Meal) = "„${meal.name}“ am ${meal.day.format(LONG_DAY)}${meal.slot?.let { " (${SLOTS[it] ?: it})" }.orEmpty()}"
    private fun Plan.describe(meal: Plan.Meal): String = "${title(meal)}, ${if (meal.servings == 1) "1 Person" else "${meal.servings} Personen"}: " + meal.items.joinToString { entry ->
        val item = itemOf(entry)
        text(entry.name, entry.amount) + when { entry.atHome -> " (zu Hause)"; item == null -> " (fehlt noch)"; item.checked -> " (gekauft)"; else -> " (auf der Einkaufsliste)" }
    }.ifEmpty { "noch keine Zutaten" }

    private fun Plan.within(period: Period): List<Plan.Meal> {
        val from = period.from ?: today()
        return meals.filter { it.day >= from && it.day < from.plusDays(period.days.toLong()) }
    }

    /** Die gemeinte Mahlzeit. Ohne Tag zählt das Kommende vor dem Vergangenen. */
    private fun Plan.find(ref: MealRef): Plan.Meal {
        val named = meals.filter { normalize(it.name) == normalize(ref.name) }
        val hits = if (ref.day != null) named.filter { it.day == ref.day } else named.filter { it.day >= today() }.ifEmpty { named.takeLast(1) }
        if (hits.isEmpty()) throw ToolException("„${ref.name}“ ist ${ref.day?.let { "am ${it.format(LONG_DAY)} " }.orEmpty()}nicht geplant." + (named.ifEmpty { null }?.let { " Geplant ist: ${it.joinToString("; ", transform = ::title)}." }.orEmpty()))
        if (hits.size > 1 && ref.day == null) throw ToolException("„${ref.name}“ ist mehrmals geplant: ${hits.joinToString("; ", transform = ::title)}. Bitte den Tag dazusagen.")
        return hits.first()
    }

    private fun Plan.note(meals: List<Plan.Meal>): String? = missingFor(meals).size.takeIf { it > 0 }?.let { "Noch nicht auf der Einkaufsliste: ${missingFor(meals).joinToString { want -> want.name }}. Mit shop_meals kommen sie dorthin." }

    suspend fun show(userId: UUID, period: Period): String = plan(userId, changes = false) {
        val from = period.from ?: today()
        val shown = within(period)
        listOf(
            "Heute ist ${today().format(LONG_DAY)} (${today()}).",
            "Geplant ab ${from.format(LONG_DAY)}, ${period.days} Tage:\n" + shown.joinToString("\n") { "- ${it.day}: ${describe(it)}" }.ifEmpty { "  nichts" },
            "Gespeicherte Gerichte:\n" + dishes().joinToString("\n") { dish -> "- ${dish.name} (für ${dish.servings}): ${dish.items.joinToString { text(it.name, it.amount) }}" }.ifEmpty { "  keine" },
        ).joinToString("\n\n")
    }

    suspend fun plan(userId: UUID, wishes: List<NewMeal>, shop: Boolean): String = plan(userId) {
        val planned = mutableListOf<Plan.Meal>()
        val lines = wishes.map { wish ->
            val old = meals.firstOrNull { it.day == wish.day && normalize(it.name) == normalize(wish.name) && (wish.slot == null || it.slot == null || it.slot == wish.slot) }
            val dish = if (wish.ingredients == null && old == null) dishes().firstOrNull { normalize(it.name) == normalize(wish.name) } else null
            val meal = old ?: Plan.Meal(UUID.randomUUID(), wish.day, wish.slot, dish?.name ?: wish.name.replaceFirstChar(Char::uppercase), wish.servings ?: dish?.servings ?: DEFAULT_SERVINGS, emptyList()).also { meals += it }
            wish.slot?.let { meal.slot = it }
            val people = wish.servings ?: meal.servings
            val ingredients = wish.ingredients ?: dish?.items?.map { Ingredient(it.name, it.amount.scale(dish.servings, people)) } ?: scaled(meal, people)
            meal.servings = people
            setIngredients(meal, ingredients)
            save(meal)
            if (wish.saveAsDish) saveDish(meal)
            planned += meal
            (if (old == null) "Geplant: " else "War schon geplant, jetzt: ") + describe(meal) + (if (dish != null) " Zutaten aus dem gespeicherten Gericht." else "") + if (wish.saveAsDish) " Als Gericht gespeichert." else ""
        }
        val added = if (shop) shop(lists, missingFor(planned.distinct()), emptyList()) else emptyList()
        (lines + listOfNotNull(if (added.isEmpty()) note(planned.distinct()) else "Jetzt auf der Einkaufsliste: ${added.joinToString()}.")).joinToString("\n")
    }

    private fun scaled(meal: Plan.Meal, people: Int) = meal.items.map { Ingredient(it.name, it.amount.scale(meal.servings, people), it.atHome) }

    suspend fun change(userId: UUID, ref: MealRef, change: MealChange): String = plan(userId) {
        val meal = find(ref)
        val people = change.servings ?: meal.servings
        val set = change.set.associateBy { normalize(it.name) }
        val drop = change.remove.map(::normalize).toSet()
        val old = scaled(meal, people)
        val unknown = change.remove.filter { name -> old.none { normalize(it.name) == normalize(name) } }
        // Eine neu genannte Zutat ohne Menge soll die bekannte Menge nicht löschen.
        val kept = old.filter { normalize(it.name) !in drop }.map { row -> set[normalize(row.name)]?.let { Ingredient(row.name, if (it.amount.quantity == null) row.amount else it.amount, it.atHome) } ?: row }
        val new = change.set.filter { wish -> old.none { normalize(it.name) == normalize(wish.name) && normalize(it.name) !in drop } }
        change.name?.let { meal.name = it }
        change.day?.let { meal.day = it }
        change.slot?.let { meal.slot = it }
        meal.servings = people
        setIngredients(meal, kept + new)
        save(meal)
        listOfNotNull("Geändert: ${describe(meal)}", unknown.ifEmpty { null }?.let { "Nicht in der Mahlzeit: ${it.joinToString()}." }, note(listOf(meal))).joinToString("\n")
    }

    suspend fun remove(userId: UUID, refs: List<MealRef>): String = plan(userId) {
        refs.joinToString("\n") { ref ->
            try {
                find(ref).let { delete(it); "Gestrichen: ${title(it)}." }
            } catch (e: ToolException) {
                e.message
            }
        }
    }

    suspend fun shop(userId: UUID, period: Period, names: List<String>, atHome: List<String>): String = plan(userId) {
        val keys = names.map(::normalize).toSet()
        val chosen = within(period).filter { keys.isEmpty() || normalize(it.name) in keys }
        val unknown = names.filter { name -> chosen.none { normalize(it.name) == normalize(name) } }
        val home = atHome.map(::normalize).toSet()
        val (have, buy) = missingFor(chosen).partition { normalize(it.name) in home }
        val added = shop(lists, buy, have)
        listOfNotNull(
            when {
                added.isNotEmpty() -> "Jetzt auf der Einkaufsliste: ${added.joinToString()}."
                chosen.isEmpty() -> "In diesem Zeitraum ist nichts Passendes geplant."
                else -> "Es fehlt nichts mehr auf der Einkaufsliste."
            },
            have.ifEmpty { null }?.let { "Als vorhanden vermerkt: ${it.joinToString { want -> want.name }}." },
            unknown.ifEmpty { null }?.let { "In diesem Zeitraum nicht geplant: ${it.joinToString()}." },
        ).joinToString("\n")
    }

    private companion object {
        const val DEFAULT_SERVINGS = 4
    }
}
