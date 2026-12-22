package app.hamstern.data

import androidx.room.withTransaction
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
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
)

class ImportException(message: String, cause: Throwable? = null) : Exception(message, cause)

class Transfer(private val db: HamsternDb) {
    private val dao = db.transferDao()
    private val json = Json { encodeDefaults = true; ignoreUnknownKeys = true; prettyPrint = true }

    suspend fun export(meId: String?): String {
        val tables = db.withTransaction { readAll() }
        return json.encodeToString(Export.serializer(), Export(exportedAt = Instant.now(), meId = meId, tables = tables))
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
    )
}
