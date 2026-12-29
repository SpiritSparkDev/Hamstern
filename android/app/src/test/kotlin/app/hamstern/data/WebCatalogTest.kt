package app.hamstern.data

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

/** Die Webseite des Servers bringt dieselben Startdaten mit wie die App. Neu schreiben mit WRITE_WEB_CATALOG=1. */
class WebCatalogTest {
    @Serializable
    private data class Start(
        val category: List<Category>,
        val chain: List<Chain>,
        @kotlinx.serialization.SerialName("chain_category") val chainCategory: List<ChainCategory>,
        val product: List<Product>,
    )

    @Test
    fun `catalog of the website matches the app`() {
        val start = Start(Catalog.categories, Catalog.chains.map { it.first }, Catalog.chains.flatMap { it.second }, Catalog.products)
        val text = Json { encodeDefaults = true }.encodeToString(Start.serializer(), start).replace("},{", "},\n{") + "\n"
        val file = File("../../server/src/main/resources/web/catalog.json")
        if (System.getenv("WRITE_WEB_CATALOG") != null) file.writeText(text)
        assertEquals("Der Katalog hat sich geändert, siehe Kommentar oben", file.readText(), text)
    }

    @Test
    fun `assortments match the website and the catalog`() {
        val text = File("src/main/resources/sortiment.json").readText()
        assertEquals("Die Datei ist eine Kopie, bitte beide ändern", File("../../server/src/main/resources/web/sortiment.json").readText(), text)
        assertEquals(Catalog.chains.map { it.first.id }.toSet(), Assortments.start.byChain.keys)
        assertEquals(8, Assortments.start.carriers("Klopapier").size)
        assertEquals(6, Assortments.start.carriers("Tomate").size)
        assertEquals(setOf("dm", "Rossmann").map(Catalog::chainId).toSet(), Assortments.start.carriers("Wimpernserum"))
        assertEquals(emptySet<String>(), Assortments.start.carriers("Omas Kompott"))
    }
}
