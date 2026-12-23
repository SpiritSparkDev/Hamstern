package app.hamstern.domain

import app.hamstern.data.ChainWithCategories
import app.hamstern.data.Item
import app.hamstern.data.ItemWithRefs
import app.hamstern.data.KnownOffer
import app.hamstern.data.StoreZone

/** Was gerade eingekauft wird. chainId leer = irgendwo, nur nach Kategorie gefiltert. */
data class ShoppingFilter(
    val chain: ChainWithCategories?,
    /** Grobe oder mittlere Kategorien; leer = alles. */
    val categoryIds: Set<String> = emptySet(),
    val known: KnownHere = KnownHere(),
    /** Auch Artikel anbieten, die für einen anderen Laden notiert sind. */
    val otherShops: Boolean = true,
)

/** Was es bei einer Kette laut früheren Listen und Einkäufen gibt. */
class KnownHere(private val names: Set<String> = emptySet(), private val productIds: Set<String> = emptySet(), private val categoryIds: Set<String> = emptySet()) {
    fun same(item: Item) = item.productId in productIds || normalize(item.name) in names
    fun similar(item: Item) = item.categoryId in categoryIds

    companion object {
        fun of(offers: List<KnownOffer>, tree: CategoryTree) = KnownHere(
            offers.mapTo(mutableSetOf()) { normalize(it.name) },
            offers.mapNotNullTo(mutableSetOf()) { it.productId },
            // Nur die feinste Ebene: Joghurt ist Quark ähnlich, aber nicht allem aus dem Kühlregal.
            offers.mapNotNullTo(mutableSetOf()) { o -> o.categoryId?.takeIf { tree[it]?.level == 3 } },
        )
    }
}

enum class Fit {
    /** Für diese Kette notiert. */
    NOTED_HERE,

    /** Keinem Laden zugeordnet und hier zu bekommen. */
    AVAILABLE,

    /** Für einen anderen Laden notiert, aber genau das gab es hier schon. */
    ALSO_HERE,

    /** Für einen anderen Laden notiert, und Ähnliches gab es hier schon. */
    SIMILAR_HERE,

    /** Für einen anderen Laden notiert, und ob es das hier gibt, ist nicht bekannt. */
    UNKNOWN_HERE,

    /** Nur bei einer anderen Kette kaufen, oder Artikel anderer Läden sind abgeschaltet. */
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
    if (noted.isNotEmpty() && (item.item.onlyAtChain || !filter.otherShops)) return Fit.ONLY_ELSEWHERE

    if (filter.known.same(item.item)) return if (noted.isEmpty()) Fit.AVAILABLE else Fit.ALSO_HERE
    if (noted.isNotEmpty()) {
        if (filter.known.similar(item.item)) return Fit.SIMILAR_HERE
        val mid = tree.mid(categoryId)
        return if (mid == null || mid.id in chain.categoryIds) Fit.UNKNOWN_HERE else Fit.NOT_IN_RANGE
    }

    // Ohne Kategorie lässt sich nichts ausschließen. Lieber einmal zu viel zeigen als etwas vergessen.
    val mid = tree.mid(categoryId) ?: return Fit.AVAILABLE
    return if (mid.id in chain.categoryIds) Fit.AVAILABLE else Fit.NOT_IN_RANGE
}

/** Steht eigentlich für einen anderen Laden auf der Liste. */
val Fit.fromOtherShop get() = this == Fit.ALSO_HERE || this == Fit.SIMILAR_HERE || this == Fit.UNKNOWN_HERE

/** Wird beim Einkaufen ohne Nachfrage gezeigt. */
val Fit.isShown get() = this == Fit.NOTED_HERE || this == Fit.AVAILABLE || this == Fit.ALSO_HERE || this == Fit.SIMILAR_HERE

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
