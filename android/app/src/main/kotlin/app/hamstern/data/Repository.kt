package app.hamstern.data

import androidx.room.withTransaction
import app.hamstern.domain.Costs
import app.hamstern.domain.KnownHere
import app.hamstern.domain.PriceBook
import app.hamstern.domain.ShoppingFilter
import app.hamstern.domain.CategoryTree
import app.hamstern.domain.Layout
import app.hamstern.domain.PlacedZone
import app.hamstern.domain.ProductIndex
import app.hamstern.domain.buildLayout
import app.hamstern.domain.normalize
import app.hamstern.domain.parseEntry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.flowOn
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.UUID

/** Alles, was die Oberfläche anzeigt, in einem konsistenten Stand. */
class AppData(
    val meId: String?,
    val persons: List<Person>,
    val tree: CategoryTree,
    val chains: List<ChainWithCategories>,
    val products: ProductIndex,
    /** Topf für noch nicht verteilte Artikel. */
    val inbox: ShoppingList?,
    /** Alle Listen außer dem Topf. */
    val lists: List<ShoppingList>,
    val items: List<ItemWithRefs>,
    val stores: List<Store>,
    private val layoutInput: LayoutInput,
    offers: List<KnownOffer>,
    val prices: PriceBook,
) {
    private val offersByChain = offers.groupBy { it.chainId }
    private val knownAt = HashMap<String, KnownHere>()

    /** Was man bei dieser Kette laut früheren Listen und Einkäufen bekommt. */
    fun shoppingFilter(chainId: String?, categoryIds: Set<String> = emptySet()): ShoppingFilter {
        val chain = chain(chainId) ?: return ShoppingFilter(null, categoryIds)
        return ShoppingFilter(chain, categoryIds, knownAt.getOrPut(chain.id) { KnownHere.of(offersByChain[chain.id].orEmpty(), tree) })
    }

    val me: Person? = persons.firstOrNull { it.id == meId }
    val openItems: List<ItemWithRefs> = items.filter { !it.item.checked }

    /** Offene Artikel im Topf, neueste zuerst. */
    val undistributed: List<ItemWithRefs> = openItems.filter { it.item.listId == inbox?.id }.asReversed()

    /** Wo ein Artikel dieses Namens zuletzt stand. */
    val lastPlace: Map<String, Place> by lazy {
        // items ist nach Anlage sortiert, der letzte Eintrag gewinnt.
        items.filter { it.item.listId != inbox?.id }.associate { normalize(it.item.name) to placeOf(it) }
    }

    fun placeOf(row: ItemWithRefs) =
        Place(row.item.listId.takeIf { it in occasionIds }, row.chainIds + setOfNotNull(lists.firstOrNull { it.id == row.item.listId }?.defaultChainId))

    /** "Rewe und Lidl", mit Anlass "Silvester (Rewe)", oder leer, wenn nichts davon mehr existiert. */
    fun describe(place: Place): String {
        val shops = joinNames(chains.filter { it.id in place.chainIds }.map { it.name })
        val occasion = lists.firstOrNull { it.id == place.occasionId }?.name ?: return shops
        return if (shops.isEmpty()) occasion else "$occasion ($shops)"
    }

    /**
     * Was auf dieser Liste steht. Ein Artikel gehört zu genau einer Liste, erscheint aber bei jedem Laden, in dem es ihn
     * geben soll. Deshalb ist er nach dem Abhaken überall erledigt.
     */
    fun itemsFor(list: ShoppingList): List<ItemWithRefs> {
        val chainId = list.defaultChainId
        // Gibt es für eine Kette mehrere Listen, zeigt nur die erste auch Artikel von anderswo.
        if (chainId == null || lists.first { it.defaultChainId == chainId }.id != list.id) return items.filter { it.item.listId == list.id }
        val sameChain = lists.filter { it.defaultChainId == chainId }.mapTo(mutableSetOf()) { it.id }
        return items.filter { it.item.listId == list.id || (chainId in it.chainIds && it.item.listId !in sameChain && it.item.listId != inbox?.id) }
    }

    private val occasionIds = lists.filter { it.isOccasion }.mapTo(mutableSetOf()) { it.id }

    /** Name des Anlasses, zu dem ein Artikel gehört. */
    fun occasionOf(item: Item): String? = item.listId.takeIf { it in occasionIds }?.let { id -> lists.first { it.id == id }.name }

    /** Bei welcher Kette ein Artikel voraussichtlich gekauft wird. */
    fun likelyChain(row: ItemWithRefs): String? = lists.firstOrNull { it.id == row.item.listId }?.defaultChainId ?: row.chainIds.firstOrNull()

    /** Voraussichtliche Kosten. Ohne [chainId] zählt der Laden, für den der Artikel vorgesehen ist. */
    fun costs(rows: List<ItemWithRefs>, chainId: String? = null, storeId: String? = null): Costs {
        val byItem = rows.associateBy { it.item.id }
        return prices.costs(rows.map { it.item }, { chainId ?: likelyChain(byItem.getValue(it.id)) }, storeId)
    }

    /** Gekauftes ohne Preis, das zu einem Kassenzettel dieser Kette passt. */
    fun boughtWithoutPrice(chainId: String?, from: Instant, to: Instant): List<Item> = items.map { it.item }.filter { item ->
        val at = item.checkedAt
        item.checked && at != null && at in from..to && (chainId == null || item.checkedChainId == null || item.checkedChainId == chainId) &&
            prices.history(item.productId, item.name).none { it.itemId == item.id }
    }

    /** Was es bei dieser Kette gibt: alles, was dort schon gekauft oder mit einem Preis versehen wurde. */
    fun assortment(chainId: String): List<Assorted> {
        val byName = LinkedHashMap<String, Assorted>()
        prices.ofChain(chainId).forEach { p ->
            byName.merge(normalize(p.name), Assorted(p.name, products.exact(p.name)?.categoryId, listOf(p))) { a, b -> a.copy(prices = a.prices + b.prices) }
        }
        items.filter { it.item.checked && (it.item.checkedChainId ?: likelyChain(it)) == chainId }.forEach { row ->
            byName.getOrPut(normalize(row.item.name)) { Assorted(row.item.name, row.item.categoryId, emptyList()) }
        }
        return byName.values.sortedBy { normalize(it.name) }
    }

    fun person(id: String?) = persons.firstOrNull { it.id == id }
    fun chain(id: String?) = chains.firstOrNull { it.id == id }
    fun store(id: String?) = stores.firstOrNull { it.id == id }

    private val layouts = HashMap<String, Layout>()

    fun layout(storeId: String): Layout = layouts.getOrPut(storeId) {
        val walks = layoutInput.walks.filter { it.storeId == storeId }
        val custom = ownLayout(storeId)
        buildLayout(
            zones = layoutInput.zones.filter { it.storeId == storeId },
            walks = walks,
            events = layoutInput.events,
            custom = custom?.let { l -> layoutInput.layoutZones.filter { it.layoutId == l.id } },
        )
    }

    /** Anpassungen anderer Personen kommen beim Abgleich mit, gelten aber nur für sie. */
    private fun ownLayout(storeId: String) = layoutInput.layouts.firstOrNull { it.storeId == storeId && (it.ownerId == null || it.ownerId == meId) }

    fun isCustomized(storeId: String) = ownLayout(storeId) != null
}

/** Ein Produkt im Sortiment einer Kette, Preise neueste zuerst. */
data class Assorted(val name: String, val categoryId: String?, val prices: List<Price>)

class LayoutInput(
    val zones: List<StoreZone>,
    val walks: List<Walk>,
    val events: List<WalkEvent>,
    val layouts: List<StoreLayout>,
    val layoutZones: List<LayoutZone>,
)

/** Alle änderbaren Angaben zu einem Artikel. */
data class ItemDraft(
    val name: String,
    val quantity: Double? = null,
    val unit: String? = null,
    val categoryId: String? = null,
    val note: String? = null,
    /** Anlass und Läden, leer = bleibt, wie es ist. */
    val place: Place? = null,
    val onlyAtChain: Boolean = false,
    val requesterIds: Set<String> = emptySet(),
)

/** Wohin ein Artikel gehört: höchstens ein Anlass, beliebig viele Läden. Beides leer = noch nicht verteilt. */
data class Place(val occasionId: String? = null, val chainIds: Set<String> = emptySet()) {
    val isEmpty get() = occasionId == null && chainIds.isEmpty()
}

fun joinNames(names: List<String>): String = if (names.size < 2) names.joinToString() else names.dropLast(1).joinToString() + " und " + names.last()

/** Wo ein Artikel vor dem Verteilen stand, für "Rückgängig". */
data class Placement(val itemId: String, val listId: String, val chainIds: List<String>)

/** Eine selbst angelegte Liste, etwa für eine Party. Ihre Artikel können trotzdem einem Laden zugeordnet sein. */
val ShoppingList.isOccasion get() = !isInbox && defaultChainId == null

/** Ein geprüfter Preis, bereit zum Speichern. */
data class PriceEntry(
    val name: String,
    val amountCents: Int,
    val quantity: Double = 1.0,
    val unit: String? = null,
    val itemId: String? = null,
    val rawText: String? = null,
)

sealed interface AddResult {
    data class Added(val itemId: String, val name: String) : AddResult
    data class AlreadyOnList(val itemId: String, val name: String) : AddResult

    /** Beim Eintippen in den Topf: steht schon offen auf einer anderen Liste. */
    data class OnOtherList(val name: String, val listName: String) : AddResult

    /** Beim Eintippen auf eine Laden-Liste: stand schon bei einem anderen Laden und gilt jetzt für beide. */
    data class Joined(val name: String, val before: Placement) : AddResult
}

class Repository(private val db: HamsternDb, val preferences: Preferences, scope: CoroutineScope) {
    private val dao = db.dao()
    private val transferDao = db.transferDao()
    val transfer = Transfer(db)

    private val base = combine(preferences.meId, dao.persons(), dao.categories(), dao.chains(), dao.products()) { me, persons, cats, chains, products ->
        Base(me, persons, CategoryTree(cats), chains, products)
    }
    private val layoutInput = combine(dao.zones(), dao.walks(), dao.walkEvents(), dao.layouts(), dao.layoutZones(), ::LayoutInput)
    private val shopping = combine(layoutInput, dao.knownOffers(), dao.prices()) { layout, offers, prices -> Triple(layout, offers, PriceBook(prices)) }

    val data: StateFlow<AppData?> = combine(base, dao.lists(), dao.items(), dao.stores(), shopping) { b, lists, items, stores, (layout, offers, prices) ->
        val listIds = lists.mapTo(mutableSetOf()) { it.id }
        AppData(
            meId = b.meId,
            persons = b.persons,
            tree = b.tree,
            chains = b.chains,
            products = ProductIndex(b.products, items.groupingBy { normalize(it.item.name) }.eachCount()),
            inbox = lists.firstOrNull { it.isInbox },
            lists = lists.filter { !it.isInbox },
            items = items.filter { it.item.listId in listIds },
            stores = stores,
            layoutInput = layout,
            offers = offers,
            prices = prices,
        )
    }.flowOn(Dispatchers.Default).stateIn(scope, SharingStarted.Eagerly, null)

    private class Base(
        val meId: String?,
        val persons: List<Person>,
        val tree: CategoryTree,
        val chains: List<ChainWithCategories>,
        val products: List<Product>,
    )

    /** Startdaten ergänzen. Läuft bei jedem Start, damit App-Updates neue Produkte mitbringen können. */
    suspend fun prepare() = db.withTransaction {
        dao.seedCategories(Catalog.categories)
        dao.seedProducts(Catalog.products)
        Catalog.chains.forEach { (chain, categories) ->
            if (dao.seedChain(chain) != -1L) dao.insertChainCategories(categories)
        }
        ensureInbox()
        // Aufnahmen ohne laufenden Einkauf (etwa aus einer Sicherung) können nicht fortgesetzt werden.
        dao.openWalks().filter { it.id != preferences.session.value?.walkId }.forEach {
            dao.put(it.copy(deletedAt = now(), updatedAt = now()))
        }
    }

    private suspend fun ensureInbox() {
        val household = dao.household() ?: return
        if (dao.inboxes().isEmpty()) {
            val now = now()
            dao.put(ShoppingList(newId(), "Noch zu verteilen", household.createdBy, Visibility.HOUSEHOLD, true, household.id, null, now, now))
        }
        joinDoubles(household)
    }

    /**
     * Zwei Geräte bringen beim Abgleich je einen Haushalt, einen Topf und eigene Laden-Listen mit. Hier wird daraus einer.
     * Die Auswahl hängt nur von den Daten ab, damit beide Geräte unabhängig zum selben Ergebnis kommen.
     */
    private suspend fun joinDoubles(household: Household) {
        val now = now()
        val households = transferDao.households().filter { it.deletedAt == null }
        val members = transferDao.householdMembers()
        households.filter { it.id != household.id }.forEach { extra ->
            members.filter { it.householdId == extra.id && members.none { m -> m.householdId == household.id && m.personId == it.personId } }
                .forEach { dao.put(it.copy(householdId = household.id)) }
            dao.put(extra.copy(deletedAt = now, updatedAt = now))
        }

        val lists = transferDao.lists().filter { it.deletedAt == null && it.visibility == Visibility.HOUSEHOLD }
            .sortedWith(compareBy({ it.createdAt }, { it.id }))
        val doubles = lists.filter { it.isInbox || it.defaultChainId != null }
            .groupBy { if (it.isInbox) "" else "${it.defaultChainId} ${normalize(it.name)}" }.values
        doubles.forEach { same ->
            same.drop(1).forEach { extra ->
                dao.itemsOn(extra.id).forEach { dao.put(it.copy(listId = same.first().id, updatedAt = now)) }
                dao.put(extra.copy(householdId = household.id, deletedAt = now, updatedAt = now))
            }
        }
        lists.filter { it.householdId != household.id && dao.list(it.id)?.deletedAt == null }
            .forEach { dao.put(it.copy(householdId = household.id, updatedAt = now)) }
    }

    // --- Personen -------------------------------------------------------------------------------

    suspend fun createMe(name: String) {
        val id = newId()
        db.withTransaction {
            val now = now()
            dao.put(Person(id, name = name.trim(), color = 0, updatedAt = now))
            val household = Household(newId(), "Mein Haushalt", id, now)
            dao.put(household)
            dao.put(HouseholdMember(household.id, id, "admin", now))
            ensureInbox()
        }
        preferences.setMe(id)
    }

    suspend fun addPerson(name: String) = db.withTransaction {
        val id = newId()
        dao.put(Person(id, name = name.trim(), color = data.value?.persons.orEmpty().size, updatedAt = now()))
        dao.household()?.let { dao.put(HouseholdMember(it.id, id, "member", now())) }
    }

    suspend fun renamePerson(id: String, name: String) {
        dao.person(id)?.let { dao.put(it.copy(name = name.trim(), updatedAt = now())) }
    }

    suspend fun deletePerson(id: String) {
        if (id == preferences.meId.value) return
        dao.person(id)?.let { dao.put(it.copy(deletedAt = now(), updatedAt = now())) }
    }

    // --- Listen ---------------------------------------------------------------------------------

    suspend fun saveList(id: String?, name: String, defaultChainId: String?, private: Boolean): String = db.withTransaction {
        val now = now()
        val household = if (private) null else dao.household()?.id
        val visibility = if (private) Visibility.PRIVATE else Visibility.HOUSEHOLD
        val old = id?.let { dao.list(it) }
        val list = old?.copy(name = name.trim(), defaultChainId = defaultChainId, visibility = visibility, householdId = household, updatedAt = now)
            ?: ShoppingList(newId(), name.trim(), preferences.meId.value, visibility, householdId = household, defaultChainId = defaultChainId, createdAt = now, updatedAt = now)
        dao.put(list)
        list.id
    }

    /**
     * Löscht eine Liste. Artikel, die es auch in einem anderen Laden geben soll, bleiben dort stehen.
     * Gibt zurück, was dafür verschoben wurde.
     */
    suspend fun deleteList(id: String): List<Placement> = db.withTransaction {
        val list = dao.list(id) ?: return@withTransaction emptyList()
        dao.put(list.copy(deletedAt = now(), updatedAt = now()))
        val chainId = list.defaultChainId ?: return@withTransaction emptyList()
        dao.openItemsAt(chainId).mapNotNull { item ->
            val occasion = dao.list(item.listId)?.takeIf { it.isOccasion }
            val rest = dao.chainsOf(item.id).toSet() - chainId
            if (occasion == null && rest.isEmpty()) null else assign(item, Place(occasion?.id, rest))
        }
    }

    suspend fun restoreList(id: String, moved: List<Placement>) = db.withTransaction {
        dao.list(id)?.let { dao.put(it.copy(deletedAt = null, updatedAt = now())) }
        undoAssign(moved)
    }

    // --- Artikel --------------------------------------------------------------------------------

    /** Schnelleingabe: "2x Hafermilch". Menge, Kategorie und Kette werden soweit möglich ergänzt. */
    suspend fun quickAdd(listId: String, text: String, evenIfElsewhere: Boolean = false): AddResult? {
        val parsed = parseEntry(text)
        if (parsed.name.isBlank()) return null
        if (!evenIfElsewhere) elsewhere(listId, parsed.name)?.let { return it }
        val guess = data.value?.products?.guess(parsed.name)
        return add(listId, parsed.name.replaceFirstChar { it.uppercase() }, guess, parsed.quantity, parsed.unit)
    }

    suspend fun addProduct(listId: String, product: Product, quantity: Double? = null, unit: String? = null): AddResult =
        add(listId, product.name, product, quantity, unit)

    /** Nur beim Topf: Wer "Milch" eintippt, soll erfahren, dass sie schon auf der Rewe-Liste steht. */
    fun elsewhere(listId: String, name: String): AddResult.OnOtherList? {
        val data = data.value ?: return null
        if (listId != data.inbox?.id) return null
        val key = normalize(name)
        val row = data.openItems.firstOrNull { it.item.listId != listId && normalize(it.item.name) == key } ?: return null
        val list = data.lists.firstOrNull { it.id == row.item.listId } ?: return null
        return AddResult.OnOtherList(row.item.name, list.name)
    }

    /** Ordnet Artikel einem Anlass und beliebig vielen Läden zu. Gibt zurück, wo sie vorher standen. */
    suspend fun assign(itemIds: Collection<String>, place: Place): List<Placement> = db.withTransaction {
        itemIds.mapNotNull { id -> dao.item(id)?.let { assign(it, place) } }
    }

    private suspend fun assign(item: Item, place: Place): Placement {
        val before = Placement(item.id, item.listId, dao.chainsOf(item.id))
        // Jeder Laden bekommt eine Liste, damit er auf der Startseite auftaucht.
        val shops = place.chainIds.mapNotNull { shopList(it) }
        val home = place.occasionId
            // Bleibt möglichst, wo er ist, sonst würde der Abgleich unnötig viel übertragen.
            ?: dao.list(item.listId)?.takeIf { it.deletedAt == null && it.defaultChainId in place.chainIds }?.id
            ?: shops.firstOrNull()?.id ?: dao.inboxes().firstOrNull()?.id ?: item.listId
        place(item, home, place.chainIds)
        return before
    }

    private suspend fun shopList(chainId: String): ShoppingList? =
        dao.listForChain(chainId) ?: dao.chain(chainId)?.let { dao.list(saveList(null, it.name, it.id, private = false)) }

    private suspend fun place(item: Item, listId: String, chainIds: Collection<String>) {
        dao.put(item.copy(listId = listId, onlyAtChain = item.onlyAtChain && chainIds.isNotEmpty(), updatedAt = now()))
        dao.clearItemChains(item.id)
        dao.insertItemChains(chainIds.map { ItemChain(item.id, it) })
    }

    suspend fun undoAssign(placements: List<Placement>) = db.withTransaction {
        placements.forEach { p -> dao.item(p.itemId)?.let { place(it, p.listId, p.chainIds) } }
    }

    private suspend fun add(listId: String, name: String, product: Product?, quantity: Double?, unit: String?): AddResult = db.withTransaction {
        val key = normalize(name)
        val chainId = dao.list(listId)?.defaultChainId
        // Dasselbe bei einem anderen Laden (Anlässe zählen nicht, dort soll es getrennt bleiben).
        val elsewhere = if (chainId == null) emptyList() else dao.openItems().filter { it.listId != listId && normalize(it.name) == key && dao.list(it.listId)?.let { l -> l.deletedAt == null && l.defaultChainId != null } == true }
        val existing = dao.itemsOf(listId).firstOrNull { !it.checked && normalize(it.name) == key } ?: elsewhere.firstOrNull { chainId in dao.chainsOf(it.id) }
        if (existing != null) {
            if (quantity != null) dao.put(existing.copy(quantity = quantity, unit = unit, updatedAt = now()))
            return@withTransaction AddResult.AlreadyOnList(existing.id, existing.name)
        }
        // Mit eigener Menge ist wohl ein zweiter Einkauf gemeint, ohne reicht es, ihn hier oder dort zu bekommen.
        elsewhere.firstOrNull()?.takeIf { quantity == null && !it.onlyAtChain }?.let {
            return@withTransaction AddResult.Joined(it.name, assign(it, Place(chainIds = dao.chainsOf(it.id).toSet() + chainId!!)))
        }
        val now = now()
        val item = Item(
            id = newId(),
            listId = listId,
            // Nur verknüpfen, wenn es wirklich dieses Produkt ist, nicht bloß eine Vermutung zur Kategorie.
            productId = product?.takeIf { normalize(it.name) == key }?.id,
            name = name,
            quantity = quantity,
            unit = unit,
            categoryId = product?.categoryId,
            addedBy = preferences.meId.value,
            createdAt = now,
            updatedAt = now,
        )
        dao.put(item)
        dao.list(listId)?.defaultChainId?.let { dao.insertItemChains(listOf(ItemChain(item.id, it))) }
        AddResult.Added(item.id, name)
    }

    suspend fun updateItem(id: String, draft: ItemDraft) = db.withTransaction {
        val old = dao.item(id) ?: return@withTransaction
        val name = draft.name.trim()
        val product = learnCategory(name, draft.categoryId, old)
        dao.put(
            old.copy(
                name = name,
                productId = product?.id,
                quantity = draft.quantity,
                unit = draft.unit,
                categoryId = draft.categoryId,
                note = draft.note?.trim()?.ifEmpty { null },
                onlyAtChain = draft.onlyAtChain,
                updatedAt = now(),
            ),
        )
        // Setzt auch "nur dort" zurück, wenn kein Laden übrig ist.
        dao.item(id)?.let { place(it, it.listId, dao.chainsOf(id)); if (draft.place != null) assign(it, draft.place) }
        dao.clearItemRequesters(id)
        dao.insertItemRequesters(draft.requesterIds.map { ItemRequester(id, it) })
    }

    /** Merkt sich eine selbst gewählte Kategorie als eigenes Produkt, damit sie nächstes Mal stimmt. */
    private suspend fun learnCategory(name: String, categoryId: String?, old: Item): Product? {
        val known = data.value?.products?.exact(name)
        if (categoryId == null || known?.categoryId == categoryId) return known
        if (categoryId == old.categoryId && normalize(name) == normalize(old.name)) return known
        val product = if (known?.createdBy != null) known.copy(categoryId = categoryId, updatedAt = now())
        else newProduct(name, categoryId)
        dao.put(product)
        return product
    }

    private fun newProduct(name: String, categoryId: String?) =
        Product(newId(), name.trim(), categoryId, createdBy = preferences.meId.value, updatedAt = now())

    suspend fun setItemDeleted(id: String, deleted: Boolean) {
        dao.item(id)?.let { dao.put(it.copy(deletedAt = if (deleted) now() else null, updatedAt = now())) }
    }

    suspend fun setChecked(id: String, checked: Boolean) = db.withTransaction {
        val item = dao.item(id) ?: return@withTransaction
        val now = now()
        val session = preferences.session.value
        dao.put(
            item.copy(
                checked = checked,
                checkedBy = if (checked) preferences.meId.value else null,
                checkedAt = if (checked) now else null,
                checkedStoreId = if (checked) session?.storeId else null,
                checkedChainId = if (checked) session?.chainId else null,
                updatedAt = now,
            ),
        )
        val walkId = session?.walkId ?: return@withTransaction
        dao.removeWalkItem(walkId, id)
        if (checked && session.currentZoneId != null) {
            dao.put(WalkEvent(newId(), walkId, session.currentZoneId, id, item.categoryId, now))
        }
    }

    // --- Preise ---------------------------------------------------------------------------------

    /** Speichert Preise. Unbekannte Produkte kommen dabei in den Katalog, so wächst das Sortiment des Ladens. */
    suspend fun savePrices(entries: List<PriceEntry>, chainId: String?, storeId: String?, at: Instant? = null, receiptId: String? = null) = db.withTransaction {
        val now = now()
        // Frisch lesen: Der angezeigte Stand hinkt kurz hinterher, und dann gäbe es Produkte doppelt.
        val products = ProductIndex(transferDao.products().filter { it.deletedAt == null })
        val created = mutableListOf<Product>()
        entries.forEach { e ->
            val item = e.itemId?.let { dao.item(it) }
            val product = products.exact(e.name) ?: created.firstOrNull { normalize(it.name) == normalize(e.name) }
                ?: newProduct(e.name, item?.categoryId ?: products.guess(e.name)?.categoryId).also { dao.put(it); created += it }
            dao.put(
                Price(
                    newId(), chainId, storeId, product.id, e.name.trim(), e.itemId, receiptId, e.rawText?.take(120), e.amountCents,
                    e.quantity, e.unit, at ?: now, preferences.meId.value, now,
                ),
            )
        }
    }

    /** Speichert einen Kassenzettel mit seinen Preisen. false = genau dieser wurde schon eingelesen. */
    suspend fun saveReceipt(source: ReceiptSource, chainId: String?, storeId: String?, purchasedAt: Instant, totalCents: Int?, entries: List<PriceEntry>): Boolean = db.withTransaction {
        val at = purchasedAt.truncatedTo(ChronoUnit.MILLIS)
        if (totalCents != null && dao.countReceipts(chainId, at, totalCents) > 0) return@withTransaction false
        val receipt = Receipt(newId(), preferences.meId.value, chainId, storeId, at, totalCents, source, now())
        dao.put(receipt)
        savePrices(entries, chainId, storeId, at, receipt.id)
        true
    }

    suspend fun setPriceDeleted(id: String, deleted: Boolean) {
        dao.price(id)?.let { dao.put(it.copy(deletedAt = if (deleted) now() else null, updatedAt = now())) }
    }

    // --- Barcodes -------------------------------------------------------------------------------

    suspend fun productForBarcode(ean: String): Product? = dao.productForBarcode(ean)

    suspend fun assignBarcode(ean: String, product: Product) =
        dao.put(Barcode(ean, product.id, preferences.meId.value, now()))

    suspend fun createProduct(name: String, categoryId: String?): Product = newProduct(name, categoryId).also { dao.put(it) }

    // --- Ketten und Filialen --------------------------------------------------------------------

    suspend fun saveChain(id: String?, name: String, categoryIds: Set<String>) = db.withTransaction {
        val old = id?.let { dao.chain(it) }
        val chain = old?.copy(name = name.trim(), updatedAt = now())
            ?: Chain(newId(), name.trim(), CHAIN_COLORS[data.value?.chains.orEmpty().size % CHAIN_COLORS.size], preferences.meId.value, now())
        dao.put(chain)
        dao.clearChainCategories(chain.id)
        dao.insertChainCategories(categoryIds.map { ChainCategory(chain.id, it) })
    }

    suspend fun setChainDeleted(id: String, deleted: Boolean) {
        dao.chain(id)?.let { dao.put(it.copy(deletedAt = if (deleted) now() else null, updatedAt = now())) }
    }

    suspend fun saveStore(id: String?, chainId: String, name: String, address: String?): String {
        val old = id?.let { dao.store(it) }
        val cleanAddress = address?.trim()?.ifEmpty { null }
        val store = old?.copy(chainId = chainId, name = name.trim(), address = cleanAddress, updatedAt = now())
            ?: Store(newId(), chainId, name.trim(), cleanAddress, preferences.meId.value, now())
        dao.put(store)
        return store.id
    }

    suspend fun setStoreDeleted(id: String, deleted: Boolean) {
        dao.store(id)?.let { dao.put(it.copy(deletedAt = if (deleted) now() else null, updatedAt = now())) }
    }

    // --- Einkauf und Aufnahme -------------------------------------------------------------------

    fun startShopping(chainId: String?, storeId: String?, categoryIds: Set<String>) =
        preferences.setSession(ShoppingSession(now(), chainId, storeId, categoryIds))

    fun updateSession(change: (ShoppingSession) -> ShoppingSession) {
        preferences.session.value?.let { preferences.setSession(change(it)) }
    }

    suspend fun finishShopping() {
        if (preferences.session.value?.walkId != null) finishRecording(save = true)
        preferences.setSession(null)
    }

    suspend fun startRecording() {
        val session = preferences.session.value ?: return
        val storeId = session.storeId ?: return
        if (session.walkId != null) return
        val now = now()
        val walk = Walk(newId(), storeId, preferences.meId.value, now, null, now)
        dao.put(walk)
        preferences.setSession(session.copy(walkId = walk.id, currentZoneId = null))
    }

    /** Gibt zurück, wie viele Bereiche gespeichert wurden (0 = Aufnahme verworfen). */
    suspend fun finishRecording(save: Boolean): Int {
        val session = preferences.session.value ?: return 0
        val walkId = session.walkId ?: return 0
        val zones = db.withTransaction {
            val walk = dao.openWalks().firstOrNull { it.id == walkId } ?: return@withTransaction 0
            val count = dao.eventsOf(walkId).distinctBy { it.zoneId }.size
            val keep = save && count > 0
            val now = now()
            dao.put(walk.copy(endedAt = now, updatedAt = now, deletedAt = if (keep) null else now))
            if (keep) count else 0
        }
        preferences.setSession(session.copy(walkId = null, currentZoneId = null))
        return zones
    }

    suspend fun enterZone(zoneId: String) {
        val session = preferences.session.value ?: return
        val walkId = session.walkId ?: return
        if (session.currentZoneId == zoneId) return
        dao.put(WalkEvent(newId(), walkId, zoneId, at = now()))
        preferences.setSession(session.copy(currentZoneId = zoneId))
    }

    /** Bereich zu einer mittleren Kategorie holen oder anlegen. */
    suspend fun zoneForCategory(storeId: String, category: Category): String = db.withTransaction {
        dao.zonesOf(storeId).firstOrNull { it.categoryId == category.id && normalize(it.name) == normalize(category.name) }?.id
            ?: createZone(storeId, category.name, category.id)
    }

    suspend fun createZone(storeId: String, name: String, categoryId: String?): String {
        val zone = StoreZone(newId(), storeId, name.trim(), categoryId, now())
        dao.put(zone)
        return zone.id
    }

    suspend fun updateZone(zone: StoreZone, name: String, categoryId: String?) =
        dao.put(zone.copy(name = name.trim(), categoryId = categoryId, updatedAt = now()))

    /** Speichert Reihenfolge, Ausblendungen und Zwischenstopps als eigene Kopie des Layouts. */
    suspend fun saveLayout(storeId: String, zones: List<PlacedZone>) = db.withTransaction {
        val layout = dao.layoutOf(storeId, preferences.meId.value)?.copy(updatedAt = now())
            ?: StoreLayout(newId(), storeId, preferences.meId.value, updatedAt = now())
        dao.put(layout)
        dao.clearLayoutZones(layout.id)
        dao.insertLayoutZones(zones.mapIndexed { i, z -> LayoutZone(layout.id, z.zone.id, i, z.hidden, z.isStopover) })
    }

    suspend fun addStopover(storeId: String, name: String, categoryId: String?, current: List<PlacedZone>) = db.withTransaction {
        val id = createZone(storeId, name, categoryId)
        val zone = dao.zonesOf(storeId).first { it.id == id }
        saveLayout(storeId, current + PlacedZone(zone, isStopover = true))
    }

    suspend fun resetLayout(storeId: String) {
        dao.layoutOf(storeId, preferences.meId.value)?.let { dao.put(it.copy(deletedAt = now(), updatedAt = now())) }
    }

    // --- Sicherung ------------------------------------------------------------------------------

    suspend fun export(): String = transfer.export(preferences.meId.value)

    /** Führt eine Sicherung ein. Auf einem frischen Gerät wird auch die eigene Person übernommen. */
    suspend fun import(text: String) {
        val export = transfer.parse(text)
        val fresh = preferences.meId.value == null
        val me = export.meId?.takeIf { id -> export.tables.person.any { it.id == id && it.deletedAt == null } }
        if (fresh && me == null) throw ImportException("Die Sicherung enthält kein Profil.")
        transfer.merge(export.tables)
        prepare()
        if (fresh) preferences.setMe(me!!)
    }

    // --- Abgleich von Gerät zu Gerät --------------------------------------------------------------

    suspend fun exportShared(): String = transfer.exportShared(preferences.meId.value)

    suspend fun sharedFingerprint(): String = transfer.sharedFingerprint()

    /** Übernimmt die Daten eines anderen Geräts. Gibt zurück, wem es gehört. */
    suspend fun mergeShared(text: String): Person? {
        val export = transfer.parse(text)
        db.withTransaction {
            transfer.merge(export.tables)
            ensureInbox()
            // Hat mich jemand auf dem anderen Gerät entfernt, bin ich hier trotzdem noch da.
            preferences.meId.value?.let { dao.person(it) }?.takeIf { it.deletedAt != null }?.let { dao.put(it.copy(deletedAt = null, updatedAt = now())) }
        }
        return export.tables.person.firstOrNull { it.id == export.meId }
    }

    private fun newId() = UUID.randomUUID().toString()

    /** Auf Millisekunden gekürzt, so genau speichert die Datenbank. */
    private fun now(): Instant = Instant.now().truncatedTo(ChronoUnit.MILLIS)

    private companion object {
        val CHAIN_COLORS = listOf(0xFF7A4FBF, 0xFFD9622B, 0xFF1F8A8A, 0xFFB83280, 0xFF5B6B2F, 0xFF3D5A80).map { it.toInt() }
    }
}
