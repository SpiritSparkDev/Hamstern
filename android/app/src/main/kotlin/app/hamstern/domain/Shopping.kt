package app.hamstern.domain

import app.hamstern.data.ChainWithCategories
import app.hamstern.data.ItemWithRefs
import app.hamstern.data.StoreZone

/** Was gerade eingekauft wird. chainId leer = irgendwo, nur nach Kategorie gefiltert. */
data class ShoppingFilter(
    val chain: ChainWithCategories?,
    /** Grobe oder mittlere Kategorien; leer = alles. */
    val categoryIds: Set<String> = emptySet(),
)

enum class Fit {
    /** Für diese Kette notiert. */
    NOTED_HERE,

    /** Ohne Kette oder für andere notiert, aber hier zu bekommen. */
    AVAILABLE,

    /** Nur bei einer anderen Kette kaufen. */
    ONLY_ELSEWHERE,

    /** Diese Kette führt die Warengruppe nicht. */
    NOT_IN_RANGE,

    /** Vom Kategorie-Filter ausgeblendet. */
    FILTERED,
}

fun fit(item: ItemWithRefs, filter: ShoppingFilter, tree: CategoryTree): Fit {
    val categoryId = item.item.categoryId
    if (filter.categoryIds.isNotEmpty() && tree.path(categoryId).none { it.id in filter.categoryIds }) return Fit.FILTERED

    val chain = filter.chain ?: return Fit.AVAILABLE
    val noted = item.chainIds
    if (chain.id in noted) return Fit.NOTED_HERE
    if (item.item.onlyAtChain && noted.isNotEmpty()) return Fit.ONLY_ELSEWHERE

    // Ohne Kategorie lässt sich nichts ausschließen. Lieber einmal zu viel zeigen als etwas vergessen.
    val mid = tree.mid(categoryId) ?: return Fit.AVAILABLE
    return if (mid.id in chain.categoryIds) Fit.AVAILABLE else Fit.NOT_IN_RANGE
}

data class Section(
    val key: String,
    val title: String,
    val icon: String,
    val categoryId: String?,
    val items: List<ItemWithRefs>,
    /** Zwischenstopp ohne eigene Artikel, etwa der Flaschenautomat. */
    val isStopover: Boolean = false,
)

const val UNASSIGNED = "unassigned"
const val NO_CATEGORY = "no-category"

/** Ohne Laden-Layout: nach Bereich, in der Reihenfolge des Kategoriebaums. */
fun sectionsByCategory(items: List<ItemWithRefs>, tree: CategoryTree): List<Section> {
    val groups = items.groupBy { tree.mid(it.item.categoryId) }
    return tree.mids.mapNotNull { mid -> groups[mid]?.let { Section(mid.id, mid.name, mid.icon, mid.id, it.sortedForDisplay(tree)) } } +
        listOfNotNull(groups[null]?.let { Section(NO_CATEGORY, "Ohne Kategorie", "package", null, it.sortedForDisplay(tree)) })
}

/** Mit Laden-Layout: nach Bereichen im Laufweg, Unbekanntes zum Schluss. */
fun sectionsByLayout(items: List<ItemWithRefs>, layout: Layout, tree: CategoryTree): List<Section> {
    val zoneOf = items.groupBy { layout.zoneFor(it.item.categoryId, tree) }
    val route = layout.zones.filter { !it.hidden }.mapNotNull { z ->
        val found = zoneOf[z.zone].orEmpty()
        if (found.isEmpty() && !z.isStopover) return@mapNotNull null
        Section(z.zone.id, z.zone.name, z.zone.iconName(tree), z.zone.categoryId, found.sortedForDisplay(tree), found.isEmpty())
    }
    val onRoute = layout.zones.filter { !it.hidden }.mapTo(mutableSetOf()) { it.zone }
    val rest = zoneOf.filterKeys { it == null || it !in onRoute }.values.flatten()
    return if (rest.isEmpty()) route
    else route + Section(UNASSIGNED, "Noch nicht zugeordnet", "package", null, rest.sortedForDisplay(tree))
}

fun StoreZone.iconName(tree: CategoryTree): String = tree[categoryId]?.icon ?: "map-pin"

private fun List<ItemWithRefs>.sortedForDisplay(tree: CategoryTree) =
    sortedWith(compareBy({ tree[it.item.categoryId]?.position ?: Int.MAX_VALUE }, { normalize(it.item.name) }))
