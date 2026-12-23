package app.hamstern.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.hamstern.domain.Fit
import app.hamstern.domain.fit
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

    @Test fun `aus dem Topf auf Läden verteilen, rückgängig und Merken`() = runBlocking {
        val wocheneinkauf = newList()
        val inbox = repo.state { it.inbox != null }.inbox!!.id
        val milk = (repo.quickAdd(inbox, "2x Milch") as AddResult.Added).itemId
        val bread = (repo.quickAdd(inbox, "Brot") as AddResult.Added).itemId
        assertEquals(2, repo.state { it.undistributed.size == 2 }.undistributed.size)

        // Die Liste für Rewe entsteht beim ersten Verteilen, danach wird sie wiederverwendet.
        val rewe = Catalog.chainId("Rewe")
        val before = repo.assign(listOf(milk), Place(chainIds = setOf(rewe)))
        repo.assign(listOf(bread), Place(chainIds = setOf(rewe)))
        var data = repo.state { it.undistributed.isEmpty() && it.lists.size == 2 }
        val reweList = data.lists.single { it.defaultChainId == rewe }
        assertEquals("Rewe", reweList.name)
        assertTrue(data.items.all { it.item.listId == reweList.id && it.chainIds == setOf(rewe) })
        assertEquals(2.0, data.items.single { it.item.id == milk }.item.quantity)
        assertEquals(Place(chainIds = setOf(rewe)), data.lastPlace["milch"])

        // Steht schon woanders: nachfragen statt doppelt eintragen.
        assertEquals(AddResult.OnOtherList("Milch", "Rewe"), repo.quickAdd(inbox, "Milch"))

        repo.undoAssign(before)
        data = repo.state { it.undistributed.size == 1 }
        assertEquals(emptySet<String>(), data.undistributed.single().chainIds)

        // Für einen Anlass bleibt der Laden gemerkt, und der Artikel erscheint an beiden Stellen.
        repo.assign(listOf(bread), Place(wocheneinkauf, setOf(rewe)))
        data = repo.state { d -> d.items.any { it.item.listId == wocheneinkauf } }
        assertEquals(setOf(rewe), data.items.single { it.item.id == bread }.chainIds)
        assertEquals(listOf(bread), data.itemsFor(data.lists.single { it.id == wocheneinkauf }).map { it.item.id })
        assertEquals(listOf(bread), data.itemsFor(data.lists.single { it.id == reweList.id }).map { it.item.id })

        // Anderer Laden: Der Artikel bleibt beim Anlass.
        val lidl = Catalog.chainId("Lidl")
        repo.assign(listOf(bread), Place(wocheneinkauf, setOf(lidl)))
        data = repo.state { d -> d.lists.any { it.defaultChainId == lidl } && d.items.any { it.chainIds == setOf(lidl) } }
        assertEquals(wocheneinkauf, data.items.single { it.item.id == bread }.item.listId)
        repo.assign(listOf(bread), Place(chainIds = setOf(lidl)))
        data = repo.state { d -> d.items.none { it.item.listId == wocheneinkauf } }
        assertEquals("Lidl", data.lists.single { l -> l.id == data.items.single { it.item.id == bread }.item.listId }.name)
    }

    @Test fun `ein Artikel in mehreren Läden ist nach einmal Abhaken überall erledigt`() = runBlocking {
        val rewe = Catalog.chainId("Rewe")
        val lidl = Catalog.chainId("Lidl")
        newList()
        val inbox = repo.state { it.inbox != null }.inbox!!.id
        val milk = (repo.quickAdd(inbox, "Milch") as AddResult.Added).itemId
        repo.assign(listOf(milk), Place(chainIds = setOf(rewe, lidl)))
        fun AppData.on(chain: String) = lists.single { it.defaultChainId == chain }.let(::itemsFor).filter { !it.item.checked }.map { it.item.name }
        var data = repo.state { it.openItems.singleOrNull()?.chainIds?.size == 2 && it.lists.size == 3 }
        assertEquals(listOf("Milch") to listOf("Milch"), data.on(rewe) to data.on(lidl))
        assertEquals(Fit.NOTED_HERE, fit(data.openItems.single(), data.shoppingFilter(lidl), data.tree))
        assertEquals("Lidl und Rewe", data.describe(data.placeOf(data.openItems.single())))

        repo.setChecked(milk, true)
        data = repo.state { it.openItems.isEmpty() }
        assertEquals(emptyList<String>() to emptyList<String>(), data.on(rewe) to data.on(lidl))
        repo.setChecked(milk, false)

        // Dasselbe auf einer Laden-Liste eintippen ergänzt den Laden, statt es doppelt einzutragen.
        repo.quickAdd(data.lists.single { it.defaultChainId == rewe }.id, "Brot")
        val joined = repo.quickAdd(data.lists.single { it.defaultChainId == lidl }.id, "Brot") as AddResult.Joined
        data = repo.state { d -> d.openItems.size == 2 && d.openItems.all { it.chainIds == setOf(rewe, lidl) } }
        assertEquals(listOf("Milch", "Brot"), data.on(lidl))
        repo.undoAssign(listOf(joined.before))
        repo.state { d -> d.on(lidl) == listOf("Milch") }

        // Eine gelöschte Liste nimmt nur mit, was es sonst nirgends geben soll.
        val reweList = data.lists.single { it.defaultChainId == rewe }.id
        val moved = repo.deleteList(reweList)
        data = repo.state { d -> d.lists.none { it.id == reweList } && d.openItems.singleOrNull()?.chainIds == setOf(lidl) }
        assertEquals(listOf("Milch"), data.on(lidl))
        repo.restoreList(reweList, moved)
        data = repo.state { d -> d.openItems.size == 2 && d.openItems.any { it.chainIds.size == 2 } }
        assertEquals(listOf("Milch", "Brot") to listOf("Milch"), data.on(rewe) to data.on(lidl))

        repo.assign(listOf(milk), Place())
        assertEquals("Milch", repo.state { it.undistributed.isNotEmpty() }.undistributed.single().item.name)
    }

    @Test fun `Kassenzettel füllt Sortiment und Preise, aber nur einmal`() = runBlocking {
        newList()
        val rewe = Catalog.chainId("Rewe")
        val at = java.time.Instant.parse("2026-12-22T13:35:00Z")
        val entries = listOf(PriceEntry("Hafermilch", 190, 2.0, rawText = "HAFERDR."), PriceEntry("Zimtsterne", 249, rawText = "ZIMTST."))
        assertTrue(repo.saveReceipt(ReceiptSource.PHOTO, rewe, null, at, 439, entries))
        assertFalse(repo.saveReceipt(ReceiptSource.PDF, rewe, null, at, 439, entries))
        val data = repo.state { it.prices.ofChain(rewe).size == 2 && it.products.exact("Zimtsterne") != null }
        assertEquals("Hafermilch", data.prices.aliases(rewe).getValue("haferdr").name)
        val inbox = data.inbox!!.id
        repo.quickAdd(inbox, "Hafermilch")
        val open = repo.state { it.openItems.size == 1 }
        assertEquals(95, open.costs(open.openItems, rewe).cents)
    }

    @Test fun `zwei Töpfe werden beim Einspielen zusammengelegt`() = runBlocking {
        newList()
        repo.quickAdd(repo.state { it.inbox != null }.inbox!!.id, "Milch")
        val json = repo.export()
        val other = device()
        other.prepare()
        other.createMe("Mia")
        other.quickAdd(other.state { it.inbox != null && it.products.exact("Brot") != null }.inbox!!.id, "Brot")
        other.import(json)
        val data = other.state { it.undistributed.size == 2 }
        assertEquals(setOf("Milch", "Brot"), data.undistributed.map { it.item.name }.toSet())
        assertTrue(data.lists.none { it.isInbox })
    }

    @Test fun `Daten aus Version 1 überstehen das Update`() = runBlocking {
        val schema = org.json.JSONObject(File("schemas/app.hamstern.data.HamsternDb/1.json").readText()).getJSONObject("database")
        val file = context.getDatabasePath("hamstern.db").apply { parentFile!!.mkdirs(); delete() }
        android.database.sqlite.SQLiteDatabase.openOrCreateDatabase(file, null).use { old ->
            val entities = schema.getJSONArray("entities")
            for (n in 0 until entities.length()) {
                val entity = entities.getJSONObject(n)
                fun create(sql: String) = old.execSQL(sql.replace("\${TABLE_NAME}", entity.getString("tableName")))
                create(entity.getString("createSql"))
                entity.optJSONArray("indices")?.let { for (i in 0 until it.length()) create(it.getJSONObject(i).getString("createSql")) }
            }
            val setup = schema.getJSONArray("setupQueries")
            for (n in 0 until setup.length()) old.execSQL(setup.getString(n))
            old.execSQL("INSERT INTO shopping_list (id, name, visibility, created_at, updated_at) VALUES ('l1', 'Alt', 'private', 1, 1)")
            old.version = 1
        }
        val db = HamsternDb.open(context).also(databases::add)
        val list = db.dao().list("l1")!!
        assertEquals("Alt", list.name)
        assertFalse(list.isInbox)
    }

    @Test fun `die App merkt sich, was es bei welcher Kette gab`() = runBlocking {
        newList()
        val inbox = repo.state { it.inbox != null }.inbox!!.id
        val lidl = Catalog.chainId("Lidl")
        val butter = (repo.quickAdd(inbox, "Butter") as AddResult.Added).itemId
        repo.assign(listOf(butter), Place(chainIds = setOf(Catalog.chainId("Rewe"))))
        fun AppData.butterAtLidl() = fit(openItems.single { it.item.id == butter }, shoppingFilter(lidl), tree)
        assertEquals(Fit.UNKNOWN_HERE, repo.state { d -> d.items.singleOrNull()?.chainIds?.size == 1 }.butterAtLidl())

        // Ohne Filiale im Lidl gekauft, später gelöscht: Das Wissen bleibt.
        val old = (repo.quickAdd(inbox, "Butter", evenIfElsewhere = true) as AddResult.Added).itemId
        repo.startShopping(lidl, null, emptySet())
        repo.setChecked(old, true)
        repo.finishShopping()
        repo.setItemDeleted(old, true)
        assertEquals(Fit.ALSO_HERE, repo.state { d -> d.items.size == 1 && d.butterAtLidl() != Fit.UNKNOWN_HERE }.butterAtLidl())
    }

    @Test fun `zwei Geräte kommen zum selben Stand, Privates bleibt privat`() = runBlocking {
        newList()
        val rewe = Place(chainIds = setOf(Catalog.chainId("Rewe")))
        val milk = (repo.quickAdd(repo.state { it.inbox != null }.inbox!!.id, "Milch") as AddResult.Added).itemId
        repo.assign(listOf(milk), rewe)
        val secret = repo.saveList(null, "Geschenke", null, private = true)
        val ring = (repo.quickAdd(secret, "Verlobungsring") as AddResult.Added).itemId
        repo.updateItem(ring, ItemDraft("Verlobungsring", categoryId = Catalog.categoryId("Kabel und Zubehör")))

        val other = device()
        other.prepare()
        other.createMe("Mia")
        val bread = (other.quickAdd(other.state { it.inbox != null && it.products.exact("Brot") != null }.inbox!!.id, "Brot") as AddResult.Added).itemId
        other.assign(listOf(bread), rewe)

        repo.savePrices(listOf(PriceEntry("Verlobungsring", 99900, itemId = ring)), null, null)
        repo.savePrices(listOf(PriceEntry("Milch", 109, itemId = milk)), Catalog.chainId("Rewe"), null)
        assertFalse(repo.exportShared().contains("verlobung", ignoreCase = true) || repo.exportShared().contains("Geschenke"))
        repeat(3) {
            val (a, b) = repo.exportShared() to other.exportShared()
            assertEquals("Mia", repo.mergeShared(b)?.name)
            assertEquals("André", other.mergeShared(a)?.name)
        }
        assertEquals(repo.transfer.parse(repo.exportShared()).tables.sets(), repo.transfer.parse(other.exportShared()).tables.sets())
        val fingerprint = repo.sharedFingerprint()
        repo.mergeShared(other.exportShared())
        assertEquals("ein weiterer Abgleich ändert nichts mehr", fingerprint, repo.sharedFingerprint())

        val data = other.state { it.items.size == 2 && it.persons.size == 2 }
        assertEquals("aus zwei Rewe-Listen wird eine", listOf("Wocheneinkauf", "Rewe"), data.lists.map { it.name })
        assertEquals("Mia", data.me?.name)
        assertEquals(2, repo.state { it.lists.size == 3 && it.persons.size == 2 }.openItems.count { it.item.listId != secret })

        // Wer drüben entfernt wird, behält auf dem eigenen Gerät sein Profil.
        repo.deletePerson(data.meId!!)
        other.mergeShared(repo.exportShared())
        assertEquals("Mia", other.state { it.me != null }.me?.name)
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
            ItemDraft("Milch", 1.5, "l", Catalog.categoryId("Milch und Sahne"), "Die \"gute\" mit Komma, bitte\nund Zeilenumbruch", Place(chainIds = setOf(Catalog.chainId("Lidl"))), true, data.persons.map { it.id }.toSet()),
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
        repo.saveReceipt(ReceiptSource.PDF, Catalog.chainId("Lidl"), store, java.time.Instant.parse("2026-12-22T13:35:12.345Z"), 159, listOf(PriceEntry("Milch", 159, 1.5, "l", milk, "VOLLMILCH")))
        repo.addStopover(store, "Flaschenautomat", null, zones.reversed())
    }

    private fun Tables.copyForCompare() = sets().onEach { assertTrue("jede Tabelle ist gefüllt", it.isNotEmpty()) }

    private fun Tables.sets() = listOf(
        person, household, householdMember, category, chain, chainCategory, product, barcode, store, storeZone,
        shoppingList, item, itemChain, itemRequester, walk, walkEvent, storeLayout, layoutZone, receipt, price,
    ).map { it.toSet() }
}
