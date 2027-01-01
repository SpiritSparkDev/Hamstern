package app.hamstern.data

import androidx.room.withTransaction
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import app.hamstern.domain.normalize
import java.security.MessageDigest
import java.time.Instant

/**
 * Alle Daten als JSON. Dasselbe Format dient als Datensicherung und als Übergabe an den Server:
 * jeder Schlüssel in [Tables] ist ein Tabellenname, jedes Feld ein Spaltenname.
 * Die Reihenfolge der Tabellen ist die Einfüge-Reihenfolge (Fremdschlüssel zuerst).
 */
@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class Export(
    @EncodeDefault val format: String = FORMAT,
    @EncodeDefault val version: Int = VERSION,
    @SerialName("exported_at") val exportedAt: Timestamp,
    /** Person, der dieses Gerät gehört. */
    @SerialName("me_id") val meId: String?,
    val tables: Tables,
    /** Nur beim Abgleich mit dem Server: Private Listen sind dabei und werden zurückerwartet. */
    val personal: Boolean = false,
) {
    companion object {
        const val FORMAT = "hamstern-export"
        const val VERSION = 1
    }
}

@Serializable
data class Tables(
    val person: List<Person> = emptyList(),
    val household: List<Household> = emptyList(),
    @SerialName("household_member") val householdMember: List<HouseholdMember> = emptyList(),
    val category: List<Category> = emptyList(),
    val chain: List<Chain> = emptyList(),
    @SerialName("chain_category") val chainCategory: List<ChainCategory> = emptyList(),
    val product: List<Product> = emptyList(),
    val barcode: List<Barcode> = emptyList(),
    val store: List<Store> = emptyList(),
    @SerialName("store_zone") val storeZone: List<StoreZone> = emptyList(),
    @SerialName("shopping_list") val shoppingList: List<ShoppingList> = emptyList(),
    val item: List<Item> = emptyList(),
    @SerialName("item_chain") val itemChain: List<ItemChain> = emptyList(),
    @SerialName("item_requester") val itemRequester: List<ItemRequester> = emptyList(),
    val walk: List<Walk> = emptyList(),
    @SerialName("walk_event") val walkEvent: List<WalkEvent> = emptyList(),
    @SerialName("store_layout") val storeLayout: List<StoreLayout> = emptyList(),
    @SerialName("layout_zone") val layoutZone: List<LayoutZone> = emptyList(),
    val receipt: List<Receipt> = emptyList(),
    val price: List<Price> = emptyList(),
    @SerialName("shopping_trip") val shoppingTrip: List<ShoppingTrip> = emptyList(),
    val template: List<Template> = emptyList(),
    @SerialName("template_item") val templateItem: List<TemplateItem> = emptyList(),
    val payment: List<Payment> = emptyList(),
    val meal: List<Meal> = emptyList(),
    @SerialName("meal_item") val mealItem: List<MealItem> = emptyList(),
)

fun Tables.sharedOnly(): Tables {
    val lists = shoppingList.filter { it.visibility == Visibility.HOUSEHOLD }
    val listIds = lists.mapTo(mutableSetOf()) { it.id }
    val (items, hidden) = item.partition { it.listId in listIds }
    val itemIds = items.mapTo(mutableSetOf()) { it.id }

    // Selbst angelegte Produkte können den Namen eines privaten Artikels verraten ("Ring für Mia").
    val sharedNames = items.mapTo(mutableSetOf()) { normalize(it.name) }
    val hiddenNames = hidden.mapTo(mutableSetOf()) { normalize(it.name) } - sharedNames
    // Der unveränderte Startkatalog steckt schon im Server. Ihn bei jedem Abgleich mitzuschicken, kostet nur Datenvolumen.
    val used = (items.mapNotNull { it.productId } + barcode.map { it.productId } + price.filter { it.itemId == null || it.itemId in itemIds }.mapNotNull { it.productId }).toSet()
    val products = product.filter { it.id in used || it !in Catalog.untouched }
        .filter { it.createdBy == null || normalize(it.name) !in hiddenNames }
    val productIds = products.mapTo(mutableSetOf()) { it.id }

    // Eine laufende Aufnahme gehört noch dem Gerät, auf dem sie läuft.
    val walks = walk.filter { it.endedAt != null }
    val templates = template.filter { it.visibility == Visibility.HOUSEHOLD }
    val templateIds = templates.mapTo(mutableSetOf()) { it.id }
    val walkIds = walks.mapTo(mutableSetOf()) { it.id }
    return copy(
        product = products,
        barcode = barcode.filter { it.productId in productIds },
        shoppingList = lists,
        item = items.map { if (it.productId == null || it.productId in productIds) it else it.copy(productId = null) },
        itemChain = itemChain.filter { it.itemId in itemIds },
        itemRequester = itemRequester.filter { it.itemId in itemIds },
        price = price.filter { it.itemId == null || it.itemId in itemIds }.filter { normalize(it.name) !in hiddenNames }
            .map { if (it.productId == null || it.productId in productIds) it else it.copy(productId = null) },
        template = templates,
        templateItem = templateItem.filter { it.templateId in templateIds },
        mealItem = mealItem.map { if (it.itemId == null || it.itemId in itemIds) it else it.copy(itemId = null) },
        walk = walks,
        walkEvent = walkEvent.filter { it.walkId in walkIds && (it.itemId == null || it.itemId in itemIds) },
    )
}

/**
 * Was der Server bekommt: das Gemeinsame und dazu die eigenen privaten Listen. Die sieht dort nur das eigene Konto.
 * Private Artikel verweisen nur auf Produkte, die ohnehin geteilt sind, denn Produkte sehen alle im Haushalt.
 */
fun Tables.forServer(): Tables {
    val shared = sharedOnly()
    val lists = shoppingList.filter { it.visibility == Visibility.PRIVATE }
    val listIds = lists.mapTo(mutableSetOf()) { it.id }
    val productIds = shared.product.mapTo(mutableSetOf()) { it.id }
    val items = item.filter { it.listId in listIds }.map { if (it.productId == null || it.productId in productIds) it else it.copy(productId = null) }
    val itemIds = items.mapTo(mutableSetOf()) { it.id }
    return shared.copy(
        shoppingList = shared.shoppingList + lists,
        item = shared.item + items,
        itemChain = shared.itemChain + itemChain.filter { it.itemId in itemIds },
        itemRequester = shared.itemRequester + itemRequester.filter { it.itemId in itemIds },
    )
}

class ImportException(message: String, cause: Throwable? = null) : Exception(message, cause)

class Transfer(private val db: HamsternDb) {
    private val dao = db.transferDao()
    private val compactJson = Json { encodeDefaults = true }
    private val json = Json { encodeDefaults = true; ignoreUnknownKeys = true; prettyPrint = true }

    suspend fun export(meId: String?): String {
        val tables = db.withTransaction { readAll() }
        return json.encodeToString(Export.serializer(), Export(exportedAt = Instant.now(), meId = meId, tables = tables))
    }

    /** Nur, was der Haushalt sehen darf. Für andere Handys: Private Listen sind nicht dabei. */
    suspend fun exportShared(meId: String?): String {
        val tables = db.withTransaction { readAll() }.sharedOnly()
        return compactJson.encodeToString(Export.serializer(), Export(exportedAt = Instant.now(), meId = meId, tables = tables))
    }

    /** Für den eigenen Server, mit den privaten Listen. */
    suspend fun exportForServer(meId: String?): String {
        val tables = db.withTransaction { readAll() }.forServer()
        return compactJson.encodeToString(Export.serializer(), Export(exportedAt = Instant.now(), meId = meId, tables = tables, personal = true))
    }

    suspend fun serverFingerprint(): String = hash(db.withTransaction { readAll() }.forServer())

    /** Ändert sich nur, wenn sich an den Daten etwas geändert hat. */
    suspend fun fingerprint(): String = hash(db.withTransaction { readAll() })

    /** Ändert sich nur, wenn sich an den gemeinsamen Daten etwas geändert hat. */
    suspend fun sharedFingerprint(): String = hash(db.withTransaction { readAll() }.sharedOnly())

    private fun hash(tables: Tables): String {
        val text = compactJson.encodeToString(Tables.serializer(), tables)
        return MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }
    }

    fun parse(text: String): Export {
        val export = try {
            json.decodeFromString(Export.serializer(), text)
        } catch (e: IllegalArgumentException) {
            throw ImportException("Die Datei ist keine Hamstern-Sicherung.", e)
        } catch (e: java.time.format.DateTimeParseException) {
            throw ImportException("Die Datei ist beschädigt.", e)
        }
        if (export.format != Export.FORMAT) throw ImportException("Die Datei ist keine Hamstern-Sicherung.")
        if (export.version > Export.VERSION) {
            throw ImportException("Die Sicherung stammt aus einer neueren App-Version. Bitte zuerst die App aktualisieren.")
        }
        return export
    }

    /** Führt [incoming] mit dem Bestand zusammen. Pro Zeile gewinnt die jüngste Änderung (updated_at). */
    suspend fun merge(incoming: Tables) = db.withTransaction {
        val old = readAll()
        val i = incoming

        dao.putPersons(newer(old.person, i.person, { it.id }, { it.updatedAt }))

        val households = newer(old.household, i.household, { it.id }, { it.updatedAt })
        dao.putHouseholds(households)
        // Mitglieder nur ergänzen: zwei Geräte können unabhängig Personen angelegt haben.
        dao.putHouseholdMembers(i.householdMember)

        dao.putCategories(newer(old.category, i.category, { it.id }, { it.updatedAt }))

        val chains = newer(old.chain, i.chain, { it.id }, { it.updatedAt })
        dao.putChains(chains)
        replaceChildren(chains, { it.id }, i.chainCategory, { it.chainId }, db.dao()::clearChainCategories, dao::putChainCategories)

        dao.putProducts(newer(old.product, i.product, { it.id }, { it.updatedAt }))
        dao.putBarcodes(newer(old.barcode, i.barcode, { it.ean }, { it.updatedAt }))
        dao.putStores(newer(old.store, i.store, { it.id }, { it.updatedAt }))
        dao.putZones(newer(old.storeZone, i.storeZone, { it.id }, { it.updatedAt }))
        dao.putLists(newer(old.shoppingList, i.shoppingList, { it.id }, { it.updatedAt }))

        val items = newer(old.item, i.item, { it.id }, { it.updatedAt })
        dao.putItems(items)
        replaceChildren(items, { it.id }, i.itemChain, { it.itemId }, db.dao()::clearItemChains, dao::putItemChains)
        replaceChildren(items, { it.id }, i.itemRequester, { it.itemId }, db.dao()::clearItemRequesters, dao::putItemRequesters)

        val walks = newer(old.walk, i.walk, { it.id }, { it.updatedAt })
        dao.putWalks(walks)
        replaceChildren(walks, { it.id }, i.walkEvent, { it.walkId }, db.dao()::clearWalkEvents, dao::putWalkEvents)

        val layouts = newer(old.storeLayout, i.storeLayout, { it.id }, { it.updatedAt })
        dao.putLayouts(layouts)
        replaceChildren(layouts, { it.id }, i.layoutZone, { it.layoutId }, db.dao()::clearLayoutZones, dao::putLayoutZones)

        dao.putReceipts(newer(old.receipt, i.receipt, { it.id }, { it.updatedAt }))
        dao.putPrices(newer(old.price, i.price, { it.id }, { it.updatedAt }))

        dao.putTrips(newer(old.shoppingTrip, i.shoppingTrip, { it.id }, { it.updatedAt }))
        val templates = newer(old.template, i.template, { it.id }, { it.updatedAt })
        dao.putTemplates(templates)
        replaceChildren(templates, { it.id }, i.templateItem, { it.templateId }, db.dao()::clearTemplateItems, dao::putTemplateItems)
        val meals = newer(old.meal, i.meal, { it.id }, { it.updatedAt })
        dao.putMeals(meals)
        replaceChildren(meals, { it.id }, i.mealItem, { it.mealId }, db.dao()::clearMealItems, dao::putMealItems)
        dao.putPayments(newer(old.payment, i.payment, { it.id }, { it.updatedAt }))
    }

    private fun <T> newer(old: List<T>, new: List<T>, id: (T) -> String, updatedAt: (T) -> Instant): List<T> {
        val known = old.associateBy(id)
        return new.filter { row -> known[id(row)]?.let { updatedAt(row) > updatedAt(it) } ?: true }
    }

    private suspend fun <P, C> replaceChildren(
        parents: List<P>,
        parentId: (P) -> String,
        children: List<C>,
        childParentId: (C) -> String,
        clear: suspend (String) -> Unit,
        put: suspend (List<C>) -> Unit,
    ) {
        val ids = parents.mapTo(mutableSetOf(), parentId)
        ids.forEach { clear(it) }
        put(children.filter { childParentId(it) in ids })
    }

    private suspend fun readAll() = Tables(
        person = dao.persons(),
        household = dao.households(),
        householdMember = dao.householdMembers(),
        category = dao.categories(),
        chain = dao.chains(),
        chainCategory = dao.chainCategories(),
        product = dao.products(),
        barcode = dao.barcodes(),
        store = dao.stores(),
        storeZone = dao.zones(),
        shoppingList = dao.lists(),
        item = dao.items(),
        itemChain = dao.itemChains(),
        itemRequester = dao.itemRequesters(),
        walk = dao.walks(),
        walkEvent = dao.walkEvents(),
        storeLayout = dao.layouts(),
        layoutZone = dao.layoutZones(),
        receipt = dao.receipts(),
        price = dao.prices(),
        shoppingTrip = dao.trips(),
        template = dao.templates(),
        templateItem = dao.templateItems(),
        payment = dao.payments(),
        meal = dao.meals(),
        mealItem = dao.mealItems(),
    )
}
