package app.hamstern.domain

import app.hamstern.data.Catalog
import app.hamstern.data.Item
import app.hamstern.data.ItemChain
import app.hamstern.data.ItemRequester
import app.hamstern.data.ItemWithRefs
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant

class OverviewTest {
    private val tree = CategoryTree(Catalog.categories)
    private val now = Instant.parse("2026-12-28T12:00:00Z")
    private val places = listOf("Lidl", "Rewe", "Party").map { Named(it, it) }
    private val persons = listOf("André", "Mia").map { Named(it, it) }

    private fun item(name: String, category: String?, age: Long, vararg at: String, by: String? = "André", wish: String? = null, checkedAgo: Long? = null) = ItemWithRefs(
        Item(
            name, "l", null, name, categoryId = category?.let(Catalog::categoryId), addedBy = by, checked = checkedAgo != null,
            checkedAt = checkedAgo?.let { now.minusSeconds(it * 3600) }, createdAt = now.minusSeconds(age), updatedAt = now,
        ),
        at.map { ItemChain(name, it) }, listOfNotNull(wish?.let { ItemRequester(name, it) }),
    )

    private val items = listOf(
        item("Milch", "Milch und Sahne", 40, "Rewe", "Lidl"), item("Äpfel", "Obst", 30, "Rewe", wish = "Mia"),
        item("Bier", "Bier, Wein und Spirituosen", 20, "Lidl", "Party", by = "Mia"), item("Dings", null, 10, by = null),
        item("Brot", "Brot und Brötchen", 50, "Rewe", checkedAgo = 2), item("Käse", "Käse", 60, "Rewe", checkedAgo = 30),
    )

    private fun view(style: OverviewStyle = OverviewStyle(), filter: OverviewFilter = OverviewFilter(), rows: List<ItemWithRefs> = items) =
        overview(rows, tree, places, persons, { it.chainIds }, style, filter, now)
    private fun groups(grouping: Grouping, sorting: Sorting = Sorting.NAME) = view(OverviewStyle(grouping, sorting)).groups.map { s -> s.title to s.items.map { it.item.name } }
    private fun only(filter: OverviewFilter) = view(filter = filter).open.map { it.item.name }

    @Test fun `gruppiert nach Kategorie, Laden und Person`() {
        assertEquals(listOf("Obst und Gemüse" to listOf("Äpfel"), "Kühlregal und Molkereiprodukte" to listOf("Milch"), "Getränke" to listOf("Bier"), "Ohne Kategorie" to listOf("Dings")), groups(Grouping.CATEGORY))
        assertEquals(listOf("Lidl" to listOf("Bier", "Milch"), "Rewe" to listOf("Äpfel", "Milch"), "Party" to listOf("Bier"), "Noch zu verteilen" to listOf("Dings")), groups(Grouping.PLACE))
        assertEquals(listOf("Mia" to listOf("Äpfel"), "Für alle" to listOf("Bier", "Dings", "Milch")), groups(Grouping.WISHER))
        assertEquals(listOf("André" to listOf("Äpfel", "Milch"), "Mia" to listOf("Bier"), "Unbekannt" to listOf("Dings")), groups(Grouping.ADDER))
    }

    @Test fun `sortiert nach Name, Kategorie und Alter`() {
        assertEquals(listOf("" to listOf("Äpfel", "Milch", "Bier", "Dings")), groups(Grouping.NONE, Sorting.CATEGORY))
        assertEquals(listOf("" to listOf("Dings", "Bier", "Äpfel", "Milch")), groups(Grouping.NONE, Sorting.NEWEST))
        assertEquals(listOf("" to listOf("Milch", "Äpfel", "Bier", "Dings")), groups(Grouping.NONE, Sorting.OLDEST))
    }

    @Test fun `filtert, und mehrere Filter gelten zusammen`() {
        assertEquals(listOf("Äpfel", "Milch"), only(OverviewFilter(places = setOf("Rewe"))))
        assertEquals(listOf("Rewe"), view(OverviewStyle(Grouping.PLACE), OverviewFilter(places = setOf("Rewe"))).groups.map { it.title })
        assertEquals(listOf("Äpfel", "Bier", "Milch"), only(OverviewFilter(places = setOf("Rewe", "Party"))))
        assertEquals(listOf("Bier"), only(OverviewFilter(places = setOf("Lidl"), categories = setOf(Catalog.categoryId("Getränke")))))
        assertEquals(listOf("Äpfel", "Bier", "Milch"), only(OverviewFilter(categories = setOf(Catalog.categoryId("Nahrungsmittel")))))
        assertEquals(listOf("Dings"), only(OverviewFilter(categories = setOf(NO_CATEGORY), places = setOf(UNDISTRIBUTED))))
        assertEquals(listOf("Äpfel", "Bier"), only(OverviewFilter(persons = setOf("Mia"))))
        assertEquals(listOf("Milch"), only(OverviewFilter(query = "MIL")))
    }

    @Test fun `Eingekauftes nur auf Wunsch und nur vom letzten Tag`() {
        assertEquals(emptyList<String>(), view().bought.map { it.item.name })
        assertEquals(listOf("Brot"), view(filter = OverviewFilter(bought = true)).bought.map { it.item.name })
        assertEquals(4, view(filter = OverviewFilter(bought = true)).total)
    }

    @Test fun `ein Filter bleibt abwählbar, auch wenn nichts mehr darunter fällt`() {
        val rest = items.filter { "Rewe" !in it.chainIds }
        assertEquals(Choice("Rewe", "Rewe", 0), view(filter = OverviewFilter(places = setOf("Rewe")), rows = rest).places.first { it.id == "Rewe" })
        assertEquals(listOf("Lidl", "Party", UNDISTRIBUTED), view(rows = rest).places.map { it.id })
    }
}
