package app.hamstern.domain

import app.hamstern.data.Catalog
import app.hamstern.data.ChainWithCategories
import app.hamstern.data.Item
import app.hamstern.data.ItemChain
import app.hamstern.data.ItemWithRefs
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant

class ShoppingTest {
    private val tree = CategoryTree(Catalog.categories)
    private val chains = Catalog.chains.associate { (c, cats) -> c.name to ChainWithCategories(c, cats) }
    private val lidl = chains.getValue("Lidl")

    private fun item(name: String, category: String?, chain: String? = null, only: Boolean = false) = ItemWithRefs(
        Item(name, "l", null, name, categoryId = category?.let(Catalog::categoryId), onlyAtChain = only, addedBy = null, createdAt = Instant.EPOCH, updatedAt = Instant.EPOCH),
        listOfNotNull(chain?.let { ItemChain(name, Catalog.chainId(it)) }), emptyList(),
    )

    @Test fun `im Lidl erscheinen auch Lebensmittel, die für Rewe notiert sind`() {
        assertEquals(Fit.AVAILABLE, fit(item("Milch", "Milch und Sahne", "Rewe"), ShoppingFilter(lidl), tree))
        assertEquals(Fit.NOTED_HERE, fit(item("Milch", "Milch und Sahne", "Lidl"), ShoppingFilter(lidl), tree))
    }

    @Test fun `nur bei Rewe bleibt im Lidl ausgeblendet`() {
        val item = item("Eigenmarke", "Käse", "Rewe", only = true)
        assertEquals(Fit.ONLY_ELSEWHERE, fit(item, ShoppingFilter(lidl), tree))
        assertEquals(Fit.NOTED_HERE, fit(item, ShoppingFilter(chains["Rewe"]), tree))
    }

    @Test fun `was eine Kette nicht führt, fehlt dort, außer es ist dafür notiert`() {
        assertEquals(Fit.NOT_IN_RANGE, fit(item("Ladekabel", "Kabel und Zubehör"), ShoppingFilter(lidl), tree))
        assertEquals(Fit.NOTED_HERE, fit(item("Ladekabel", "Kabel und Zubehör", "Lidl"), ShoppingFilter(lidl), tree))
    }

    @Test fun `ohne Kategorie wird nichts vergessen`() {
        assertEquals(Fit.AVAILABLE, fit(item("Dings", null), ShoppingFilter(lidl), tree))
    }

    @Test fun `Kategorie-Filter wirkt auf grober und mittlerer Ebene`() {
        val food = setOf(Catalog.categoryId("Nahrungsmittel"))
        assertEquals(Fit.AVAILABLE, fit(item("Milch", "Milch und Sahne"), ShoppingFilter(null, food), tree))
        assertEquals(Fit.FILTERED, fit(item("Seife", "Körperpflege"), ShoppingFilter(null, food), tree))
        val electronics = setOf(Catalog.categoryId("Elektronik"))
        assertEquals(Fit.AVAILABLE, fit(item("Kabel", "Kabel und Zubehör"), ShoppingFilter(null, electronics), tree))
        assertEquals(Fit.FILTERED, fit(item("Milch", "Milch und Sahne"), ShoppingFilter(null, electronics), tree))
    }

    @Test fun `Startkatalog ist vollständig und eindeutig`() {
        assertEquals(Catalog.categories.size, Catalog.categories.distinctBy { it.id }.size)
        assertEquals(Catalog.products.size, Catalog.products.distinctBy { it.id }.size)
        Catalog.products.forEach { p -> assertEquals(p.name, 3, tree[p.categoryId]?.level) }
    }
}
