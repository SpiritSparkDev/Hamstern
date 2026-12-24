package app.hamstern.domain

import app.hamstern.data.Catalog
import app.hamstern.data.LayoutZone
import app.hamstern.data.StoreZone
import app.hamstern.data.Walk
import app.hamstern.data.WalkEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Instant

class LayoutTest {
    private val tree = CategoryTree(Catalog.categories)
    private val now = Instant.parse("2026-12-22T10:00:00Z")
    private fun zone(id: String, category: String? = null) = StoreZone(id, "s", id, category?.let(Catalog::categoryId), now)
    private fun walk(id: String, ended: Boolean = true) = Walk(id, "s", null, now, if (ended) now else null, now)
    private fun route(walk: String, vararg zones: String) =
        zones.mapIndexed { i, z -> WalkEvent("$walk-$i", walk, z, at = now.plusSeconds(i.toLong())) }

    private fun Layout.ids() = zones.map { it.zone.id }

    @Test fun `eine Aufnahme ergibt die Reihenfolge der ersten Besuche`() {
        val l = buildLayout(listOf(zone("c"), zone("a"), zone("b")), listOf(walk("w")), route("w", "a", "b", "a", "c"), null)
        assertEquals(listOf("a", "b", "c"), l.ids())
    }

    @Test fun `ein kurzer Einkauf hinten im Laden wirft die Reihenfolge nicht um`() {
        assertEquals(
            listOf("a", "b", "c", "d", "e"),
            orderFromRoutes(listOf(listOf("a", "b", "c", "d", "e"), listOf("d", "e"), listOf("d", "e"), listOf("c", "d"))),
        )
    }

    @Test fun `die Mehrheit der Aufnahmen entscheidet`() {
        assertEquals(listOf("a", "b", "c"), orderFromRoutes(listOf(listOf("b", "a", "c"), listOf("a", "b", "c"), listOf("a", "b", "c"))))
    }

    @Test fun `widersprüchliche Aufnahmen enden trotzdem`() {
        val order = orderFromRoutes(listOf(listOf("a", "b"), listOf("b", "c"), listOf("c", "a")))
        assertEquals(setOf("a", "b", "c"), order.toSet())
    }

    @Test fun `laufende Aufnahmen zählen noch nicht`() {
        val l = buildLayout(listOf(zone("a"), zone("b")), listOf(walk("w", ended = false)), route("w", "b", "a"), null)
        assertEquals(0, l.walkCount)
        assertEquals(listOf("a", "b"), l.ids())
    }

    @Test fun `eigene Reihenfolge bleibt, Neues wird passend einsortiert`() {
        val zones = listOf("a", "b", "c", "neu").map { zone(it) }
        val custom = listOf("c", "a", "b").mapIndexed { i, z -> LayoutZone("l", z, i) }
        val l = buildLayout(zones, listOf(walk("w")), route("w", "a", "neu", "b", "c"), custom)
        assertEquals(listOf("c", "a", "neu", "b"), l.ids())
    }

    @Test fun `gelernte Zuordnung schlägt die Vermutung aus der Kategorie`() {
        val eggs = Catalog.categoryId("Butter und Eier")
        val zones = listOf(zone("Kühlregal", "Kühlregal und Molkereiprodukte"), zone("Brot", "Backwaren und Frühstück"))
        val seen = WalkEvent("e", "w", "Brot", "item", eggs, now)
        val before = buildLayout(zones, emptyList(), emptyList(), null)
        assertEquals("Kühlregal", before.zoneFor(eggs, tree)?.id)
        val after = buildLayout(zones, listOf(walk("w")), route("w", "Kühlregal", "Brot") + seen, null)
        assertEquals("Brot", after.zoneFor(eggs, tree)?.id)
        // Milch wurde dort nie gefunden und bleibt im Kühlregal.
        assertEquals("Kühlregal", after.zoneFor(Catalog.categoryId("Milch und Sahne"), tree)?.id)
        assertNull(after.zoneFor(Catalog.categoryId("Kabel und Zubehör"), tree))
    }
}
