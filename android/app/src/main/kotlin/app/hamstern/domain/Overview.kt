package app.hamstern.domain

import app.hamstern.data.ItemWithRefs
import kotlinx.serialization.Serializable
import java.time.Duration
import java.time.Instant

/** Wonach sich alle Artikel zusammen gruppieren lassen. Entspricht overview() in js/logic.js der Webseite. */
enum class Grouping(val title: String) {
    CATEGORY("Kategorie"),
    SUBCATEGORY("Unterkategorie"),
    PLACE("Laden oder Liste"),
    WISHER("Auf Wunsch von"),
    ADDER("Eingetragen von"),
    NONE("Ohne Gruppen"),
    ;

    val byPerson get() = this == WISHER || this == ADDER
}

enum class Sorting(val title: String) {
    NAME("Name"),
    CATEGORY("Kategorie"),
    NEWEST("Neueste zuerst"),
    OLDEST("Älteste zuerst"),
}

/** Bleibt auf diesem Handy gespeichert. Filter nicht, sonst fehlt beim nächsten Mal scheinbar etwas. */
@Serializable
data class OverviewStyle(val grouping: Grouping = Grouping.CATEGORY, val sorting: Sorting = Sorting.NAME)

/** Innerhalb einer Menge reicht ein Treffer, zusammen müssen alle passen. Leer = alles. */
@Serializable
data class OverviewFilter(
    val query: String = "",
    /** Läden, Anlässe oder [UNDISTRIBUTED]. */
    val places: Set<String> = emptySet(),
    /** Grobe oder mittlere Kategorien oder [NO_CATEGORY]. */
    val categories: Set<String> = emptySet(),
    /** Eingetragen von oder auf Wunsch von. */
    val persons: Set<String> = emptySet(),
    val bought: Boolean = false,
) {
    /** Ohne die Suche, die man ohnehin sieht. */
    val count get() = places.size + categories.size + persons.size + if (bought) 1 else 0
    val isActive get() = count > 0 || query.isNotBlank()
}

data class Named(val id: String, val name: String)
data class Choice(val id: String, val name: String, val count: Int)

const val UNDISTRIBUTED = "inbox"
private const val NOBODY = "nobody"
private val RECENT = Duration.ofDays(1)

data class Overview(
    /** Alles Offene, ohne Filter gezählt. */
    val total: Int,
    val open: List<ItemWithRefs>,
    /** Nach Laden gruppiert steht ein Artikel bei jedem Laden, in dem es ihn gibt. Ohne Gruppierung ist der Titel leer. */
    val groups: List<Section>,
    val bought: List<ItemWithRefs>,
    val places: List<Choice>,
    val categories: List<Choice>,
    val persons: List<Choice>,
)

/** Alles, was gebraucht wird, egal für welchen Laden. [placesOf] nennt Läden und Anlass eines Artikels, bei Unverteiltem nichts. */
fun overview(
    items: List<ItemWithRefs>,
    tree: CategoryTree,
    places: List<Named>,
    persons: List<Named>,
    placesOf: (ItemWithRefs) -> Set<String>,
    style: OverviewStyle,
    filter: OverviewFilter,
    now: Instant,
): Overview {
    val allPlaces = places + Named(UNDISTRIBUTED, "Noch zu verteilen")
    val placeIds = places.mapTo(mutableSetOf()) { it.id }
    val personIds = persons.mapTo(mutableSetOf()) { it.id }
    val recent = items.filter { !it.item.checked || (filter.bought && it.item.checkedAt?.isAfter(now - RECENT) == true) }

    val placesBy = recent.associate { it.item.id to placesOf(it).filterTo(mutableSetOf()) { id -> id in placeIds }.ifEmpty { setOf(UNDISTRIBUTED) } }
    fun placesOfRow(row: ItemWithRefs) = placesBy.getValue(row.item.id)
    fun categoriesOf(row: ItemWithRefs) = tree.path(row.item.categoryId).filter { it.level < 3 }.mapTo(mutableSetOf()) { it.id }.ifEmpty { setOf(NO_CATEGORY) }
    fun wishersOf(row: ItemWithRefs) = row.requesterIds.filterTo(mutableSetOf()) { it in personIds }
    fun personsOf(row: ItemWithRefs) = wishersOf(row) + setOfNotNull(row.item.addedBy?.takeIf { it in personIds })

    val query = normalize(filter.query)
    fun Set<String>.fits(found: Set<String>) = isEmpty() || any { it in found }
    val shown = recent.filter { row ->
        (query.isEmpty() || query in normalize("${row.item.name} ${row.item.note.orEmpty()}")) &&
            filter.places.fits(placesOfRow(row)) && filter.categories.fits(categoriesOf(row)) && filter.persons.fits(personsOf(row))
    }.sortedWith(order(style.sorting, tree))
    val open = shown.filter { !it.item.checked }

    // Ausgewähltes bleibt stehen, auch wenn gerade nichts mehr darunter fällt. Sonst ließe es sich nicht abwählen.
    fun choices(all: List<Named>, selected: Set<String>, of: (ItemWithRefs) -> Set<String>): List<Choice> {
        val counts = recent.flatMap(of).groupingBy { it }.eachCount()
        return all.map { Choice(it.id, it.name, counts[it.id] ?: 0) }.filter { it.count > 0 || it.id in selected }
    }

    fun sections(all: List<Named>, icon: (String) -> String = { "package" }, of: (ItemWithRefs) -> Set<String>): List<Section> {
        val byKey = open.flatMap { row -> of(row).map { it to row } }.groupBy({ it.first }, { it.second })
        return all.mapNotNull { (id, name) -> byKey[id]?.let { Section(id, name, icon(id), tree[id]?.id, it) } }
    }
    val categories = tree.all.sortedBy { it.position }.map { Named(it.id, it.name) } + Named(NO_CATEGORY, "Ohne Kategorie")
    val categoryIcon = { id: String -> tree[id]?.icon ?: "package" }
    val groups = when (style.grouping) {
        Grouping.CATEGORY -> sections(categories, categoryIcon) { setOf((tree.mid(it.item.categoryId) ?: tree[it.item.categoryId])?.id ?: NO_CATEGORY) }
        Grouping.SUBCATEGORY -> sections(categories, categoryIcon) { setOf(tree[it.item.categoryId]?.id ?: NO_CATEGORY) }
        // Wer nur Lidl sehen will, braucht nicht noch einmal dieselben Artikel unter Rewe.
        Grouping.PLACE -> sections(allPlaces.filter { filter.places.isEmpty() || it.id in filter.places }, of = ::placesOfRow)
        Grouping.WISHER -> sections(persons + Named(NOBODY, "Für alle")) { row -> wishersOf(row).ifEmpty { setOf(NOBODY) } }
        Grouping.ADDER -> sections(persons + Named(NOBODY, "Unbekannt")) { row -> setOf(row.item.addedBy?.takeIf { it in personIds } ?: NOBODY) }
        Grouping.NONE -> if (open.isEmpty()) emptyList() else listOf(Section("all", "", "package", null, open))
    }

    return Overview(
        recent.count { !it.item.checked }, open, groups,
        shown.filter { it.item.checked }.sortedByDescending { it.item.checkedAt },
        choices(allPlaces, filter.places, ::placesOfRow),
        choices(categories.filter { (tree[it.id]?.level ?: 1) < 3 }, filter.categories, ::categoriesOf),
        if (persons.size > 1) choices(persons, filter.persons, ::personsOf) else emptyList(),
    )
}

private fun order(sorting: Sorting, tree: CategoryTree): Comparator<ItemWithRefs> {
    val byName = compareBy<ItemWithRefs> { normalize(it.item.name) }
    return when (sorting) {
        Sorting.NAME -> byName
        Sorting.CATEGORY -> compareBy<ItemWithRefs> { tree[it.item.categoryId]?.position ?: Int.MAX_VALUE }.then(byName)
        Sorting.NEWEST -> compareByDescending<ItemWithRefs> { it.item.createdAt }.then(byName)
        Sorting.OLDEST -> compareBy<ItemWithRefs> { it.item.createdAt }.then(byName)
    }
}
