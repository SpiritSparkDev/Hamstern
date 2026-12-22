package app.hamstern.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File

@RunWith(AndroidJUnit4::class)
@Config(sdk = [36], application = android.app.Application::class)
class RepositoryTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val databases = mutableListOf<HamsternDb>()
    private lateinit var repo: Repository

    private fun device(): Repository {
        context.getSharedPreferences("hamstern", Context.MODE_PRIVATE).edit().clear().commit()
        val db = Room.inMemoryDatabaseBuilder(context, HamsternDb::class.java).build().also(databases::add)
        return Repository(db, Preferences(context), scope)
    }

    @Before fun setUp() = runBlocking {
        repo = device()
        repo.prepare()
        repo.createMe("André")
    }

    @After fun tearDown() {
        scope.cancel()
        databases.forEach { it.close() }
    }

    /** Wartet, bis der beobachtete Stand die Bedingung erfüllt. */
    private suspend fun Repository.state(condition: (AppData) -> Boolean): AppData =
        withTimeout(10_000) { data.first { it != null && condition(it) }!! }

    private suspend fun newList(name: String = "Wocheneinkauf", chain: String? = null): String {
        repo.state { it.tree.mids.isNotEmpty() && it.chains.size == 5 && it.products.exact("Milch") != null }
        return repo.saveList(null, name, chain?.let(Catalog::chainId), private = false)
    }

    @Test fun `Schnelleingabe ergänzt Kategorie, Menge und Kette der Liste`() = runBlocking {
        val list = newList(chain = "Rewe")
        repo.quickAdd(list, "2x hafermilch")
        val row = repo.state { it.items.isNotEmpty() }.items.single()
        assertEquals("Hafermilch", row.item.name)
        assertEquals(2.0, row.item.quantity)
        assertEquals(Catalog.categoryId("Vegane Alternativen"), row.item.categoryId)
        assertEquals(setOf(Catalog.chainId("Rewe")), row.chainIds)
        assertNotNull(row.item.productId)
    }

    @Test fun `doppelte Artikel landen nicht zweimal auf der Liste`() = runBlocking {
        val list = newList()
        repo.quickAdd(list, "Milch")
        assertTrue(repo.quickAdd(list, "3 milch") is AddResult.AlreadyOnList)
        assertEquals(3.0, repo.state { it.items.singleOrNull()?.item?.quantity != null }.items.single().item.quantity)
    }

    @Test fun `selbst gewählte Kategorie wird für das nächste Mal gelernt`() = runBlocking {
        val list = newList()
        val added = repo.quickAdd(list, "Frobelwerk") as AddResult.Added
        repo.state { it.items.isNotEmpty() }
        val tofu = Catalog.categoryId("Vegane Alternativen")
        repo.updateItem(added.itemId, ItemDraft("Frobelwerk", categoryId = tofu))
        repo.state { it.products.exact("Frobelwerk") != null }
        repo.setItemDeleted(added.itemId, true)
        repo.quickAdd(list, "frobelwerk")
        assertEquals(tofu, repo.state { d -> d.items.any { it.item.id != added.itemId } }.items.single().item.categoryId)
    }

    @Test fun `Aufnahme lernt, wo Artikel liegen`() = runBlocking {
        val list = newList()
        val store = repo.saveStore(null, Catalog.chainId("Lidl"), "Lidl Bahnhof", null)
        val eggs = (repo.quickAdd(list, "Eier") as AddResult.Added).itemId
        val tree = repo.state { it.items.isNotEmpty() }.tree
        repo.startShopping(Catalog.chainId("Lidl"), store, emptySet())
        repo.startRecording()
        repo.enterZone(repo.zoneForCategory(store, tree.mids.first { it.name == "Getränke" }))
        repo.enterZone(repo.zoneForCategory(store, tree.mids.first { it.name == "Backwaren und Frühstück" }))
        repo.setChecked(eggs, true)
        repo.finishShopping()

        val layout = repo.state { it.layout(store).walkCount == 1 }.layout(store)
        assertEquals(listOf("Getränke", "Backwaren und Frühstück"), layout.zones.map { it.zone.name })
        assertEquals("Backwaren und Frühstück", layout.zoneFor(Catalog.categoryId("Butter und Eier"), tree)?.name)
        assertEquals(null, repo.preferences.session.value)
    }

    @Test fun `Aufnahme ohne Bereiche wird verworfen`() = runBlocking {
        newList()
        val store = repo.saveStore(null, Catalog.chainId("Lidl"), "Lidl", null)
        repo.startShopping(Catalog.chainId("Lidl"), store, emptySet())
        repo.startRecording()
        assertEquals(0, repo.finishRecording(save = true))
        assertEquals(0, repo.state { it.stores.isNotEmpty() }.layout(store).walkCount)
    }

    @Test fun `Sicherung stellt auf neuem Gerät alles wieder her und passt ins Server-Schema`() = runBlocking {
        fillEverything()
        val json = repo.export()
        // docs/schema/check.sh spielt diese Datei in ein echtes PostgreSQL ein.
        File("build/hamstern-export.json").apply { parentFile!!.mkdirs() }.writeText(json)

        val other = device()
        other.import(json)
        val again = other.export()
        fun tables(text: String) = other.transfer.parse(text).tables
        assertEquals(tables(json).copyForCompare(), tables(again).copyForCompare())
        assertEquals("André", other.state { it.me != null }.me?.name)
    }

    @Test fun `beim Einspielen gewinnt die jüngere Änderung`() = runBlocking {
        val list = newList()
        val milk = (repo.quickAdd(list, "Milch") as AddResult.Added).itemId
        val old = repo.export()
        Thread.sleep(5)
        repo.setChecked(milk, true)
        val new = repo.export()

        repo.import(old)
        assertTrue("alte Sicherung überschreibt nichts Neueres", repo.state { it.items.isNotEmpty() }.items.single().item.checked)

        val other = device()
        other.import(old)
        assertFalse(other.state { it.items.isNotEmpty() }.items.single().item.checked)
        other.import(new)
        assertTrue(other.state { it.items.singleOrNull()?.item?.checked == true }.items.single().item.checked)
    }

    @Test fun `fremde Dateien werden abgelehnt`() = runBlocking {
        listOf("kein json", "{}", """{"format":"etwas","exported_at":"2026-01-01T00:00:00Z","me_id":null,"tables":{}}""").forEach {
            assertThrows(ImportException::class.java) { runBlocking { repo.import(it) } }
        }
        Unit
    }

    /** Mindestens eine Zeile in jeder Tabelle, auch Gelöschtes. */
    private suspend fun fillEverything() {
        val list = newList(chain = "Lidl")
        repo.saveList(null, "Geschenke", null, private = true)
        repo.addPerson("Mia")
        val data = repo.state { it.persons.size == 2 }
        val milk = (repo.quickAdd(list, "1,5 l Milch") as AddResult.Added).itemId
        val gone = (repo.quickAdd(list, "Chips") as AddResult.Added).itemId
        repo.setItemDeleted(gone, true)
        repo.updateItem(
            milk,
            ItemDraft("Milch", 1.5, "l", Catalog.categoryId("Milch und Sahne"), "Die \"gute\" mit Komma, bitte\nund Zeilenumbruch", setOf(Catalog.chainId("Lidl")), true, data.persons.map { it.id }.toSet()),
        )
        repo.assignBarcode("4000521006112", repo.createProduct("Puddingpulver", Catalog.categoryId("Backzutaten")))
        repo.saveChain(null, "Media Markt", setOf(Catalog.categoryId("Elektronik")))
        val store = repo.saveStore(null, Catalog.chainId("Lidl"), "Lidl Bahnhof", "Hauptstraße 12")
        repo.startShopping(Catalog.chainId("Lidl"), store, emptySet())
        repo.startRecording()
        repo.enterZone(repo.zoneForCategory(store, data.tree.mids.first { it.name == "Kühlregal und Molkereiprodukte" }))
        repo.setChecked(milk, true)
        repo.enterZone(repo.createZone(store, "Aktionsgang", null))
        repo.finishShopping()
        val zones = repo.state { it.layout(store).walkCount == 1 }.layout(store).zones
        repo.addStopover(store, "Flaschenautomat", null, zones.reversed())
    }

    private fun Tables.copyForCompare() = listOf(
        person, household, householdMember, category, chain, chainCategory, product, barcode, store, storeZone,
        shoppingList, item, itemChain, itemRequester, walk, walkEvent, storeLayout, layoutZone,
    ).map { rows ->
        assertTrue("jede Tabelle ist gefüllt", rows.isNotEmpty())
        rows.toSet()
    }
}
