package app.hamstern.domain

import app.hamstern.data.Catalog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TextTest {
    private val index = ProductIndex(Catalog.products)

    @Test fun `Schnelleingabe erkennt Mengen`() {
        assertEquals(ParsedEntry("Milch", 2.0, null), parseEntry("2 Milch"))
        assertEquals(ParsedEntry("Milch", 2.0, null), parseEntry(" 2x  Milch "))
        assertEquals(ParsedEntry("Mehl", 500.0, "g"), parseEntry("500g Mehl"))
        assertEquals(ParsedEntry("Cola", 1.5, "l"), parseEntry("1,5 l Cola"))
        assertEquals(ParsedEntry("Mais", 3.0, "Dose"), parseEntry("3 Dosen Mais"))
        assertEquals(ParsedEntry("Milch", 2.0, null), parseEntry("Milch 2x"))
        assertEquals(ParsedEntry("Kartoffeln", 2.0, "kg"), parseEntry("Kartoffeln 2 kg"))
    }

    @Test fun `Zahlen im Namen bleiben im Namen`() {
        assertEquals(ParsedEntry("7up", null, null), parseEntry("7up"))
        assertEquals(ParsedEntry("Vitamin B 12", null, null), parseEntry("Vitamin B 12"))
        assertEquals(ParsedEntry("Papiertaschentücher", null, null), parseEntry("Papiertaschentücher"))
    }

    @Test fun `Mengen werden deutsch geschrieben`() {
        assertEquals("2×", formatQuantity(2.0, null))
        assertEquals("1,5 l", formatQuantity(1.5, "l"))
        assertEquals("3 Dosen", formatQuantity(3.0, "Dose"))
        assertEquals("1 Dose", formatQuantity(1.0, "Dose"))
        assertNull(formatQuantity(null, null))
    }

    @Test fun `Suche ignoriert Umlaute und Groß-Kleinschreibung`() {
        assertEquals("Äpfel", index.search("apf").first().name)
        assertEquals("Käse", index.search("KÄSE").first().name)
        assertEquals("Papiertaschentücher", index.search("taschent").first().name)
    }

    @Test fun `Zusammengesetzte Wörter erben die Kategorie des Grundworts`() {
        assertEquals("Mehl", index.guess("Kastanienmehl")?.name)
        assertEquals("Schokolade", index.guess("Himbeerschokolade")?.name)
        assertEquals("Milch", index.guess("Weide Milch")?.name)
        // "Reis" endet auf "Eis", ist aber keins.
        assertEquals("Reis", index.guess("Basmati Reis")?.name)
        assertNull(index.guess("Kolbenhalter"))
    }
}
