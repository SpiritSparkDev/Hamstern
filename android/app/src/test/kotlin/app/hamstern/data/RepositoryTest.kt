package app.hamstern.data

import java.io.IOException
import java.time.LocalDate
import java.time.Duration
import java.time.Instant
import app.hamstern.domain.Debt
import app.hamstern.domain.ParsedEntry
import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.hamstern.domain.Fit
import app.hamstern.domain.fit
import app.hamstern.domain.Measure
import app.hamstern.domain.Ingredient
import app.hamstern.domain.IngredientState
import app.hamstern.domain.amount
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

    /** [stock]: was die Läden führen. Ohne Angabe nichts, dann wartet Neues im Topf aufs Verteilen von Hand. */
    private fun device(stock: Assortments = Assortments(emptyMap())): Repository {
        context.getSharedPreferences("hamstern", Context.MODE_PRIVATE).edit().clear().commit()
        val db = Room.inMemoryDatabaseBuilder(context, HamsternDb::class.java).build().also(databases::add)
        return Repository(db, Preferences(context), scope, stock)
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
        repo.state { it.tree.mids.isNotEmpty() && it.chains.size == Catalog.chains.size && it.products.exact("Milch") != null }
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

    @Test fun `Icon und Farbe gelten gleich beim Eintragen und beim nächsten Mal`() = runBlocking {
        val list = newList()
        val look = Look(Catalog.categoryId("Haushalt und Hygiene"), "hammer", 3)
        val added = repo.addWithLook(list, "2x fugenkratzer", look) as AddResult.Added
        val item = repo.state { it.products.exact("Fugenkratzer") != null && it.items.any { row -> row.item.icon != null } }.items.single().item
        assertEquals(look, item.look)
        assertEquals(2.0, item.quantity)

        // Steht es schon da, bekommt es das neue Aussehen, ohne ein zweites Mal zu erscheinen.
        assertTrue(repo.addWithLook(list, "Fugenkratzer", look.copy(icon = "tool")) is AddResult.AlreadyOnList)
        repo.state { it.products.exact("Fugenkratzer")?.icon == "tool" }
        repo.setItemDeleted(added.itemId, true)
        repo.quickAdd(list, "Fugenkratzer")
        val again = repo.state { d -> d.items.any { it.item.id != added.itemId } }.items.single().item
        assertEquals(look.copy(icon = "tool"), again.look)

        // Zurück auf das Aussehen der Kategorie, auch für das nächste Mal.
        repo.updateItem(again.id, ItemDraft("Fugenkratzer", categoryId = look.categoryId))
        assertEquals(Look(look.categoryId), repo.state { it.products.exact("Fugenkratzer")?.icon == null }.products.exact("Fugenkratzer")?.look)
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

        // Aufnahme, Bereiche und Artikel kommen aus getrennten Abfragen. Kurz kann die Aufnahme schon da sein, der Rest noch nicht.
        val eggShelf = Catalog.categoryId("Butter und Eier")
        val layout = repo.state { data -> data.layout(store).let { it.walkCount == 1 && it.zones.size == 2 && it.zoneFor(eggShelf, tree) != null } }.layout(store)
        assertEquals(listOf("Getränke", "Backwaren und Frühstück"), layout.zones.map { it.zone.name })
        assertEquals("Backwaren und Frühstück", layout.zoneFor(eggShelf, tree)?.name)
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

    @Test fun `Private Laden-Listen bleiben beim Verteilen außen vor`() = runBlocking {
        val (rewe, lidl) = listOf("Rewe", "Lidl").map(Catalog::chainId)
        repo = device(Assortments(mapOf(rewe to setOf("milch"))))
        repo.prepare()
        repo.createMe("André")
        val inbox = repo.state { it.inbox != null }.inbox!!.id
        val own = repo.saveList(null, "Meins bei Lidl", lidl, private = true)
        val secret = repo.quickAdd(own, "Milch") as AddResult.Added
        repo.state { it.openItems.size == 1 }

        // Die Milch auf der privaten Liste sieht im Haushalt sonst niemand, also kommt sie noch einmal zu den Läden.
        assertTrue(repo.quickAdd(inbox, "2 Milch") is AddResult.Added)
        val data = repo.state { it.openItems.size == 2 }
        assertEquals(null, data.openItems.single { it.item.id == secret.itemId }.item.quantity)
        assertTrue(rewe in data.openItems.single { it.item.id != secret.itemId }.chainIds)

        // Und umgekehrt ändert ein Eintrag auf der privaten Liste nichts am gemeinsamen Artikel.
        val mine = repo.saveList(null, "Meins bei Rewe", rewe, private = true)
        assertTrue(repo.quickAdd(mine, "Milch") is AddResult.Added)
        repo.state { it.openItems.size == 3 }
        Unit
    }

    @Test fun `Neues kommt gleich in alle Läden, die es führen`() = runBlocking {
        val (rewe, lidl, netto) = listOf("Rewe", "Lidl", "Netto").map(Catalog::chainId)
        repo = device(Assortments(mapOf(rewe to setOf("milch", "gin"), lidl to setOf("milch"))))
        repo.prepare()
        repo.createMe("André")
        val party = newList("Party")
        val inbox = repo.state { it.inbox != null }.inbox!!.id
        val milk = repo.quickAdd(inbox, "2x Milch") as AddResult.Added
        assertEquals("Lidl und Rewe", milk.shops)
        var data = repo.state { it.openItems.size == 1 && it.shopLists.size == 2 }
        assertEquals(setOf(rewe, lidl), data.openItems.single().chainIds)
        assertTrue(data.undistributed.isEmpty())

        // Noch einmal: nachfragen, mit Menge nur die Menge ändern.
        assertEquals(AddResult.OnOtherList(data.openItems.single().item.id, "Milch", "Lidl und Rewe"), repo.quickAdd(inbox, "Milch"))
        assertTrue(repo.quickAdd(inbox, "3 Milch") is AddResult.AlreadyOnList)
        data = repo.state { it.openItems.single().item.quantity == 3.0 }
        assertTrue(repo.quickAdd(inbox, "3 Milch", evenIfElsewhere = true) is AddResult.Added)
        repo.state { it.openItems.size == 2 }

        // Wer Laden oder Anlass nennt, meint nur diesen.
        val nettoList = repo.saveList(null, "Netto", netto, private = false)
        val gin = repo.quickAdd(nettoList, "Gin") as AddResult.Added
        val forParty = repo.quickAdd(party, "Gin") as AddResult.Added
        data = repo.state { it.openItems.size == 4 }
        assertEquals(setOf(netto), data.items.single { it.item.id == gin.itemId }.chainIds)
        assertEquals(emptySet<String>(), data.items.single { it.item.id == forParty.itemId }.chainIds)

        // Unbekanntes wartet, bis es einmal zugeteilt war.
        val own = repo.quickAdd(inbox, "Omas Kompott") as AddResult.Added
        assertEquals("", own.shops)
        repo.state { it.undistributed.singleOrNull()?.item?.id == own.itemId }
        repo.assign(listOf(own.itemId), Place(chainIds = setOf(netto)))
        repo.setChecked(own.itemId, true)
        repo.state { d -> d.items.any { it.item.id == own.itemId && it.item.checked } && netto in d.carriers("Omas Kompott") }
        assertEquals("Netto", (repo.quickAdd(inbox, "Omas Kompott") as AddResult.Added).shops)

        // Abgeschaltet bleibt alles beim Verteilen von Hand.
        repo.preferences.setFeatures(listOf(Feature.AUTO_SHOPS), false)
        repo.state { Feature.AUTO_SHOPS !in it }
        assertEquals("", (repo.quickAdd(inbox, "Milch", evenIfElsewhere = true) as AddResult.Added).shops)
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
        assertEquals(AddResult.OnOtherList(milk, "Milch", "Rewe"), repo.quickAdd(inbox, "Milch"))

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

    @Test fun `vom Startkatalog geht nur mit, was benutzt ist`() = runBlocking {
        val list = newList()
        repo.quickAdd(list, "Milch")
        repo.state { it.items.isNotEmpty() }
        assertEquals(listOf("Milch"), repo.transfer.parse(repo.exportShared()).tables.product.map { it.name })
        assertEquals("Die Sicherung ist vollständig", Catalog.products.size, repo.transfer.parse(repo.export()).tables.product.size)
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

    @Test fun `zusammen einkaufen und abrechnen über zwei Geräte`() = runBlocking {
        newList()
        val rewe = Catalog.chainId("Rewe")
        val inbox = repo.state { it.inbox != null }.inbox!!.id
        val ids = listOf("Milch", "Brot").map { (repo.quickAdd(inbox, it) as AddResult.Added).itemId }
        repo.assign(ids, Place(chainIds = setOf(rewe)))

        val other = device()
        other.prepare()
        other.createMe("Mia")
        suspend fun sync() = repeat(2) {
            val (a, b) = repo.exportShared() to other.exportShared()
            repo.mergeShared(b)
            other.mergeShared(a)
        }
        repo.startShopping(rewe, null, emptySet())
        repo.setChecked(ids[0], true)
        sync()

        val seen = other.state { d -> d.persons.size == 2 && d.othersShopping(Instant.now()).isNotEmpty() && d.items.size == 2 }
        val trip = seen.othersShopping(Instant.now()).single()
        assertEquals("André", seen.person(trip.personId)?.name)
        other.startShopping(rewe, null, emptySet(), joining = trip)
        other.setChecked(ids[1], true)
        assertEquals(setOf("Milch", "Brot"), other.state { d -> d.items.all { it.item.checked } }.cart(other.preferences.session.value!!).map { it.item.name }.toSet())
        other.finishShopping()
        sync()
        assertEquals(2, repo.state { d -> d.items.all { it.item.checked } }.cart(repo.preferences.session.value!!).size)

        // Mia wollte das Brot allein, der Rest und das Pfand gehen durch zwei.
        val mia = repo.state { it.persons.size == 2 }.persons.single { it.name == "Mia" }.id
        repo.updateItem(ids[1], ItemDraft("Brot", requesters = mapOf(mia to 1.0)))
        repo.saveReceipt(ReceiptSource.MANUAL, rewe, null, Instant.now(), 524, listOf(PriceEntry("Milch", 200, itemId = ids[0]), PriceEntry("Brot", 300, itemId = ids[1])))
        repo.finishShopping()
        sync()
        val debt = repo.state { it.debts().isNotEmpty() && it.more.trips.isEmpty() }.debts().single()
        assertEquals(mia to 300 + 100 + 12, debt.from to debt.cents)
        assertEquals(listOf(debt), other.state { it.debts().isNotEmpty() }.debts())
        other.pay(debt)
        sync()
        repo.state { it.more.payments.isNotEmpty() && it.debts().isEmpty() }
        Unit
    }

    @Test fun `ausverkauft wandert der Artikel weiter und kommt mit Rückgängig zurück`() = runBlocking {
        newList()
        val (lidl, rewe) = Catalog.chainId("Lidl") to Catalog.chainId("Rewe")
        val milk = (repo.quickAdd(repo.state { it.inbox != null }.inbox!!.id, "Milch") as AddResult.Added).itemId
        repo.assign(listOf(milk), Place(chainIds = setOf(lidl, rewe)))
        repo.startShopping(lidl, null, emptySet())
        val before = repo.notFound(milk)!!
        assertEquals(setOf(rewe), repo.state { it.openItems.singleOrNull()?.chainIds?.size == 1 }.openItems.single().chainIds)
        assertEquals(setOf(milk), repo.preferences.session.value?.notFound)
        repo.undoNotFound(before)
        repo.state { it.openItems.singleOrNull()?.chainIds == setOf(lidl, rewe) }
        assertTrue(repo.preferences.session.value!!.notFound.isEmpty())
    }

    @Test fun `ein Produkt hat Barcodes von mehreren Marken`() = runBlocking {
        val list = newList()
        val (lidl, rewe, wrong) = listOf("4000000000017", "4000000000024", "4000000000031")
        val id = (repo.quickAdd(list, "Mineralwasser") as AddResult.Added).itemId
        fun AppData.water() = items.single { it.item.id == id }.item
        val water = repo.state { it.items.size == 1 }.water()
        repo.attachBarcode(lidl, water)
        repo.attachBarcode(rewe, water)
        assertEquals(listOf("Mineralwasser", "Mineralwasser"), repo.barcodes.first { it.size == 2 }.map { it.name })

        // Andere Kategorie macht daraus ein eigenes Produkt. Die alten Barcodes führen dann dorthin.
        val drinks = Catalog.categoryId("Saft und Limonade")
        repo.updateItem(id, ItemDraft("Mineralwasser", categoryId = drinks))
        repo.state { it.products.exact("Mineralwasser")?.categoryId == drinks }
        assertEquals(drinks, repo.productForBarcode(lidl)?.categoryId)
        assertTrue(repo.addProduct(list, repo.productForBarcode(rewe)!!) is AddResult.AlreadyOnList)

        // Falsch zugeordnet: umhängen, entfernen, zurückholen
        repo.assignBarcode(wrong, repo.state { it.products.exact("Cola") != null }.products.exact("Cola")!!)
        repo.attachBarcode(wrong, water)
        assertEquals("Mineralwasser", repo.productForBarcode(wrong)?.name)
        repo.setBarcodeDeleted(wrong, true)
        assertEquals(null, repo.productForBarcode(wrong))
        repo.setBarcodeDeleted(wrong, false)
        assertEquals("Mineralwasser", repo.productForBarcode(wrong)?.name)
    }

    @Test fun `Vorlage addiert zu dem, was schon auf der Liste steht`() = runBlocking {
        newList()
        val inbox = repo.state { it.inbox != null && it.more.templates.size == 3 }.inbox!!.id
        val milk = (repo.quickAdd(inbox, "1 l Milch") as AddResult.Added).itemId
        repo.assign(listOf(milk), Place(chainIds = setOf(Catalog.chainId("Rewe"))))
        repo.addAll(inbox, listOf(ParsedEntry("Milch", 0.5, "l"), ParsedEntry("Mehl", 500.0, "g")))
        val items = repo.state { it.openItems.size == 2 && it.openItems.any { row -> row.item.quantity == 1.5 } }.openItems
        assertEquals(milk, items.single { it.item.name == "Milch" }.item.id)
        assertEquals(Catalog.categoryId("Backzutaten"), items.single { it.item.name == "Mehl" }.item.categoryId)
        assertEquals(2 to listOf("Milch"), repo.addMany(inbox, listOf("2 Gurken", "Milch", "Reis")))
    }

    @Test fun `früher Gekauftes bleibt als Kauf stehen, wenn es wieder auf die Liste kommt`() = runBlocking {
        val list = newList()
        val old = (repo.quickAdd(list, "2 Milch") as AddResult.Added).itemId
        repo.setChecked(old, true)
        // Gerade erst abgehakt: nur verklickt, kein zweiter Kauf.
        repo.setChecked(old, false)
        assertEquals(1, repo.state { it.openItems.size == 1 }.items.size)
        repo.setChecked(old, true)
        val bought = databases[0].dao().item(old)!!
        databases[0].dao().put(bought.copy(checkedAt = Instant.now().minus(Duration.ofDays(6))))
        repo.setChecked(old, false)
        val data = repo.state { it.items.size == 2 && it.openItems.size == 1 }
        assertEquals(2.0, data.openItems.single().item.quantity!!, 0.0)
        assertTrue(data.items.single { it.item.id == old }.item.checked)
    }

    @Test fun `Sicherung täglich, höchstens sieben, und nur bei Änderungen`() = runBlocking {
        val list = newList()
        val files = linkedMapOf<String, String>()
        var full = false
        var n = 0
        val store = object : BackupStore {
            override fun write(name: String, text: String): String {
                if (full) throw IOException()
                return "$name#${n++}".also { files[it] = text }
            }
            override fun delete(place: String) { files.remove(place) }
        }
        var day = LocalDate.of(2026, 12, 1)
        val backup = AutoBackup(repo, store) { day }
        backup.run()
        backup.run()
        assertEquals("ohne Änderung keine zweite Datei", 1, n)
        repeat(10) {
            repo.quickAdd(list, "Artikel $it")
            day = day.plusDays(1)
            backup.run()
        }
        repo.quickAdd(list, "Noch einer")
        backup.run()
        assertEquals(7, files.size)
        assertEquals("hamstern-2026-12-11.json", files.keys.last().substringBefore('#'))
        assertTrue(files.values.last().contains("Noch einer"))

        full = true
        repo.quickAdd(list, "Zu viel")
        backup.run()
        assertTrue(repo.preferences.backup.value.failed)
        assertEquals("alte Sicherungen bleiben", 7, files.size)
        full = false
        repo.preferences.setFeatures(listOf(Feature.BACKUP), false)
        backup.run()
        assertEquals(7, files.size)
        assertTrue(repo.preferences.backup.value.failed)
    }

    @Test fun `fremde Dateien werden abgelehnt`() = runBlocking {
        listOf("kein json", "{}", """{"format":"etwas","exported_at":"2026-01-01T00:00:00Z","me_id":null,"tables":{}}""").forEach {
            assertThrows(ImportException::class.java) { runBlocking { repo.import(it) } }
        }
        Unit
    }

    // --- Gerichte-Planer, dieselben Fälle wie in logic.test.mjs der Webseite ---

    /** Setzt alles, was der Planer noch vermisst, auf die Liste. */
    private suspend fun Repository.shop() {
        shopFor(state { it.plan.missingFor(it.plan.meals).isNotEmpty() }.let { it.plan.missingFor(it.plan.meals) })
        state { it.plan.missingFor(it.plan.meals).isEmpty() }
    }
    private fun AppData.amountOf(name: String) = items.firstOrNull { it.item.name == name }?.item?.amount
    private suspend fun ready() = repo.state { it.inbox != null && it.products.exact("Milch") != null }

    @Test fun `Gleiche Zutaten stehen einmal auf der Liste und ändern sich mit dem Plan`() = runBlocking {
        ready()
        val lasagne = repo.saveMeal(null, "2026-12-30", "dinner", "Lasagne", 4, listOf(Ingredient("Hackfleisch", 500.0, "g"), Ingredient("Salz")))
        val chili = repo.saveMeal(null, "2027-01-01", "dinner", "Chili", 4, listOf(Ingredient("Hackfleisch", 400.0, "g"), Ingredient("Mais", 2.0, null)))
        repo.state { it.plan.meals.size == 2 }
        repo.shop()
        val meat = repo.state { it.amountOf("Hackfleisch") == Measure(900.0, "g") && it.items.size == 3 }
        val id = meat.items.first { it.item.name == "Hackfleisch" }.item.id
        assertEquals("Lasagne (heute, 500 g) und Chili (Fr, 400 g)", meat.plan.describe(id, LocalDate.of(2026, 12, 30)))

        repo.saveMeal(chili, "2027-01-01", "dinner", "Chili", 4, listOf(Ingredient("Hackfleisch", 600.0, "g")))
        repo.state { it.amountOf("Hackfleisch") == Measure(1.1, "kg") && it.amountOf("Mais") == null }

        val undo = repo.deleteMeal(lasagne)!!
        repo.state { it.amountOf("Hackfleisch") == Measure(600.0, "g") && it.amountOf("Salz") == null && it.plan.meals.size == 1 }
        repo.undoPlan(undo)
        repo.state { it.amountOf("Hackfleisch") == Measure(1.1, "kg") && it.amountOf("Salz") != null && it.plan.needsOf(id).size == 2 }
        Unit
    }

    @Test fun `Was vorher auf der Liste stand, bleibt ohne den Plan stehen`() = runBlocking {
        val inbox = ready().inbox!!.id
        repo.quickAdd(inbox, "1 l Milch")
        repo.state { it.items.size == 1 }
        val meal = repo.saveMeal(null, "2026-12-30", null, "Pfannkuchen", 4, listOf(Ingredient("Milch", 500.0, "ml"), Ingredient("Eier", 2.0)))
        val wanted = repo.state { it.plan.meals.isNotEmpty() }.let { it.plan.missingFor(it.plan.meals) }
        assertEquals(listOf("Milch", null), wanted.map { it.item?.name })
        repo.shop()
        repo.state { it.amountOf("Milch") == Measure(1.5, "l") && it.amountOf("Eier") == Measure(2.0) }
        repo.deleteMeal(meal)
        repo.state { it.amountOf("Milch") == Measure(1.0, "l") && it.amountOf("Eier") == null }
        Unit
    }

    @Test fun `Gekauftes bleibt gekauft und Vorhandenes kommt nicht auf die Liste`() = runBlocking {
        ready()
        val id = repo.saveMeal(null, "2026-12-30", "dinner", "Lasagne", 4, listOf(Ingredient("Hackfleisch", 500.0, "g"), Ingredient("Salz")))
        val (meat, salt) = repo.state { it.plan.meals.isNotEmpty() }.let { it.plan.missingFor(it.plan.meals) }
        repo.shopFor(listOf(meat), listOf(salt))
        val data = repo.state { it.items.size == 1 && it.plan.missingFor(it.plan.meals).isEmpty() }
        assertEquals(listOf(IngredientState.ON_LIST, IngredientState.AT_HOME), data.plan.meals.single().items.map(data.plan::stateOf))
        repo.setChecked(data.items.single().item.id, true)
        repo.saveMeal(id, "2026-12-30", "dinner", "Lasagne", 4, listOf(Ingredient("Hackfleisch", 700.0, "g")))
        val after = repo.state { it.plan.meals.single().items.size == 1 }
        assertEquals(IngredientState.BOUGHT, after.plan.stateOf(after.plan.meals.single().items.single()))
        assertEquals(Measure(500.0, "g"), after.amountOf("Hackfleisch"))
    }

    @Test fun `Gerichte gibt es je Namen einmal, und abgeschaltet verschwindet der Planer`() = runBlocking {
        ready()
        // Neben den drei Beispielen der App.
        fun AppData.lasagne() = more.templates.filter { it.template.name.equals("Lasagne", ignoreCase = true) }
        repo.saveDish("Lasagne", 4, listOf(Ingredient("Hackfleisch", 500.0, "g"), Ingredient("Hackfleisch", 250.0, "g")))
        assertEquals(750.0, repo.state { it.lasagne().isNotEmpty() }.lasagne().single().items.single().quantity)
        repo.saveDish("lasagne", 2, listOf(Ingredient("Hackfleisch", 300.0, "g")))
        assertEquals(300.0, repo.state { it.lasagne().single().template.servings == 2 }.lasagne().single().items.single().quantity)
        repo.saveMeal(null, "2026-12-30", null, "Lasagne", 2, emptyList())
        repo.state { it.plan.meals.size == 1 }
        repo.preferences.setFeatures(listOf(Feature.MEALS), false)
        repo.state { it.plan.meals.isEmpty() }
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
            ItemDraft("Milch", 1.5, "l", Catalog.categoryId("Milch und Sahne"), "Die \"gute\" mit Komma, bitte\nund Zeilenumbruch", Place(chainIds = setOf(Catalog.chainId("Lidl"))), true, data.persons.associate { it.id to 1.0 }, "https://example.org/milch?a=1&b=2"),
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
        repo.saveTemplate(null, "Waffeln", 2, listOf(ParsedEntry("mehl", 250.0, "g"), ParsedEntry("Eier", 3.0, null)))
        repo.saveMeal(null, "2026-12-24", "dinner", "Raclette", 4, listOf(Ingredient("Käse", 800.0, "g"), Ingredient("Salz", atHome = true)))
        repo.shop()
        repo.pay(Debt(data.persons[0].id, data.persons[1].id, 250))
        repo.addStopover(store, "Flaschenautomat", null, zones.reversed())
    }

    private fun Tables.copyForCompare() = sets().onEach { assertTrue("jede Tabelle ist gefüllt", it.isNotEmpty()) }

    private fun Tables.sets() = listOf(
        person, household, householdMember, category, chain, chainCategory, product, barcode, store, storeZone,
        shoppingList, item, itemChain, itemRequester, walk, walkEvent, storeLayout, layoutZone, receipt, price,
        shoppingTrip, template, templateItem, payment, meal, mealItem,
    ).map { it.toSet() }
}
