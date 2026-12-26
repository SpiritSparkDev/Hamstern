package app.hamstern.domain

import org.junit.Assert.assertEquals
import org.junit.Test

class SharedListTest {
    private fun likely(text: String) = parseSharedList(text).filter { it.likely }.map { it.entry.toText() }

    @Test fun `Aufzählung eines Assistenten mit Drumherum`() {
        val text = """
            Klar, hier ist deine Einkaufsliste:

            ## Kühlregal
            - **Milch** (2 Liter)
            - 6 Eier
            * Butter – 250 g
            **Obst**
            • [ ] Bananen: 5 Stück
            1. Äpfel
            ☐ Tomaten, gehackt
            - Joghurt (ohne Zucker)

            Soll ich noch etwas ergänzen?
        """.trimIndent()
        assertEquals(listOf("2 l Milch", "6 x Eier", "250 g Butter", "5 Stück Bananen", "Äpfel", "Tomaten, gehackt", "Joghurt (ohne Zucker)"), likely(text))
        assertEquals("nichts verschwindet stillschweigend", listOf("Obst", "Soll ich noch etwas ergänzen?"), parseSharedList(text).filter { !it.likely }.map { it.entry.name })
    }

    @Test fun `Bildchen, verschachtelte Punkte und Tabellen`() {
        val emoji = "### 🥦 Gemüse\n- 🍅 Tomaten (500 g)\n\n**🥛 Kühlregal**\n*   **Milch:** 2 Liter\n    *   Käse"
        assertEquals(listOf("500 g Tomaten", "2 l Milch", "Käse"), likely(emoji))
        val table = "Hier die Liste:\n\n| Artikel | Menge |\n|---|:---:|\n| 🥚 Eier | 10 Stück |\n| Mehl | 1 kg |\n| Salz | etwas |\n\nViel Spaß!"
        assertEquals(listOf("10 Stück Eier", "1 kg Mehl", "Salz"), likely(table))
    }

    @Test fun `geteiltes Produkt mit Link`() {
        assertEquals(SharedLink("Wasserfilter Kartusche, 6er", "https://amzn.eu/d/abc"), parseSharedLink("Wasserfilter Kartusche, 6er https://amzn.eu/d/abc"))
        assertEquals(SharedLink("", "https://www.amazon.de/dp/B0"), parseSharedLink("https://www.amazon.de/dp/B0"))
        assertEquals(null, parseSharedLink("- Milch\n- Brot\n- Eier\nhttps://example.org"))
        assertEquals("https://amazon.de/dp/B0", parseUrl("amazon.de/dp/B0"))
        assertEquals("amazon.de", hostOf("https://www.amazon.de/dp/B0"))
        listOf("javascript:alert(1)", "intent://x.y#Intent;end", "file:///a.b", "Milch", "").forEach { assertEquals(it, null, parseUrl(it)) }
        assertEquals(true, isChatLink("https://claude.ai/share/123"))
    }

    @Test fun `diktierter Satz`() {
        assertEquals(listOf("2 l Milch", "6 x Eier", "Brot", "0,5 kg Hackfleisch"), likely("Ich brauche noch zwei Liter Milch, sechs Eier, Brot und ein halbes Kilo Hackfleisch."))
        assertEquals(listOf("Milch", "Eier", "Brot"), likely("Einkaufsliste: Milch, Eier und Brot"))
        assertEquals(listOf("Salz und Pfeffer"), likely("Salz und Pfeffer"))
    }

    @Test fun `eine Zeile pro Artikel`() {
        assertEquals(listOf("Milch", "3 Packung Nudeln", "1,5 l Cola"), likely("Milch\n3 Packungen Nudeln\n\n1,5 l Cola\n"))
        assertEquals(listOf("7up", "Einweghandschuhe"), likely("- 7up\n- Einweghandschuhe"))
        assertEquals(emptyList<String>(), likely("https://example.org/liste\n---\n"))
    }
}
