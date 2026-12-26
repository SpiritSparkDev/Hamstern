package app.hamstern.domain

import app.hamstern.data.LayoutZone
import app.hamstern.data.StoreZone
import app.hamstern.data.Walk
import app.hamstern.data.WalkEvent

data class PlacedZone(
    val zone: StoreZone,
    val hidden: Boolean = false,
    val isStopover: Boolean = false,
    /** In wie vielen Aufnahmen der Bereich vorkam. */
    val seenCount: Int = 0,
)

/** Laufweg einer Filiale: Bereiche in Reihenfolge plus gelernte Zuordnung feine Kategorie -> Bereich. */
class Layout(
    val zones: List<PlacedZone>,
    private val learned: Map<String, Map<String, Int>>,
    val walkCount: Int,
) {
    private val byId = zones.associate { it.zone.id to it.zone }

    fun zoneFor(categoryId: String?, tree: CategoryTree): StoreZone? {
        if (categoryId == null) return null
        // 1. Dort, wo diese Kategorie hier am häufigsten abgehakt wurde.
        best(learned[categoryId])?.let { return it }
        // 2. Ein Bereich, der genau dieser oder einer übergeordneten Kategorie zugeordnet ist.
        for (c in tree.path(categoryId)) {
            zones.firstOrNull { it.zone.categoryId == c.id && !it.hidden && c.level > 1 }?.let { return it.zone }
        }
        // 3. Dort, wo verwandte Kategorien lagen.
        val mid = tree.mid(categoryId) ?: return null
        val siblings = (tree.childrenOf(mid.id).map { it.id } + mid.id).mapNotNull(learned::get)
        return best(siblings.flatMap { it.entries }.groupBy({ it.key }, { it.value }).mapValues { it.value.sum() })
    }

    private fun best(counts: Map<String, Int>?): StoreZone? =
        counts?.entries?.filter { it.key in byId }?.maxByOrNull { it.value }?.let { byId[it.key] }
}

/**
 * Baut das Layout aus allen beendeten Aufnahmen. [custom] ist die eigene Anpassung: ihre Reihenfolge
 * gilt fest, neu gelernte Bereiche werden dort eingefügt, wo sie laut Aufnahmen hingehören.
 */
fun buildLayout(zones: List<StoreZone>, walks: List<Walk>, events: List<WalkEvent>, custom: List<LayoutZone>?): Layout {
    val zoneIds = zones.mapTo(mutableSetOf()) { it.id }
    val finished = walks.filter { it.endedAt != null }.mapTo(mutableSetOf()) { it.id }
    val used = events.filter { it.walkId in finished && it.zoneId in zoneIds }

    // Pro Aufnahme zählt der erste Besuch jedes Bereichs.
    val routes = used.groupBy { it.walkId }.values.map { list -> list.sortedBy { it.at }.map { it.zoneId }.distinct() }
    val learned = used.filter { it.itemId != null && it.categoryId != null }
        .groupBy { it.categoryId!! }
        .mapValues { (_, l) -> l.groupingBy { it.zoneId }.eachCount() }
    val seen = routes.flatten().groupingBy { it }.eachCount()

    val byId = zones.associateBy { it.id }
    val learnedOrder = orderFromRoutes(routes)
    val adjustments = custom.orEmpty().associateBy { it.zoneId }

    val order = if (custom == null) learnedOrder else {
        val fixed = custom.sortedBy { it.position }.map { it.zoneId }.filter { it in byId }.toMutableList()
        learnedOrder.filter { it !in fixed }.forEach { new ->
            val before = learnedOrder.subList(0, learnedOrder.indexOf(new)).lastOrNull { it in fixed }
            fixed.add(if (before == null) 0 else fixed.indexOf(before) + 1, new)
        }
        fixed
    }
    // Von Hand angelegte Bereiche ohne Aufnahme stehen hinten.
    val all = order + zones.map { it.id }.filter { it !in order }

    return Layout(
        zones = all.map { id ->
            val a = adjustments[id]
            PlacedZone(byId.getValue(id), a?.hidden ?: false, a?.isStopover ?: false, seen[id] ?: 0)
        },
        learned = learned,
        walkCount = routes.size,
    )
}

/**
 * Gemeinsame Reihenfolge aus mehreren Laufwegen. Ein reiner Mittelwert der Positionen kippt, sobald
 * ein kurzer Einkauf nur hintere Bereiche enthält. Deshalb zählt paarweise, was öfter zuerst kam;
 * der Mittelwert liefert nur die Startreihenfolge.
 */
internal fun orderFromRoutes(routes: List<List<String>>): List<String> {
    val ids = routes.flatten().distinct()
    val before = HashMap<Pair<String, String>, Int>()
    routes.forEach { r ->
        for (i in r.indices) for (j in i + 1 until r.size) before.merge(r[i] to r[j], 1, Int::plus)
    }
    fun average(id: String) = routes.filter { id in it }.map { it.indexOf(id).toDouble() / maxOf(1, it.size - 1) }.average()
    val order = ids.sortedBy(::average).toMutableList()

    // Kosten davon, dass a direkt oder indirekt vor b steht: Aufnahmen, in denen b zuerst kam.
    fun conflict(a: String, b: String) = (before[b to a] ?: 0) - (before[a to b] ?: 0)

    // Jeder Umzug senkt die Gesamtkosten, die Schleife endet also immer.
    var improved = true
    while (improved) {
        improved = false
        for (id in order.toList()) {
            val from = order.indexOf(id)
            order.removeAt(from)
            fun cost(at: Int) = order.withIndex().sumOf { (i, other) -> if (i < at) conflict(other, id) else conflict(id, other) }
            val current = cost(from)
            val best = (0..order.size).minWith(compareBy({ cost(it) }, { kotlin.math.abs(it - from) }))
            if (cost(best) < current) {
                order.add(best, id)
                improved = true
            } else {
                order.add(from, id)
            }
        }
    }
    return order
}
