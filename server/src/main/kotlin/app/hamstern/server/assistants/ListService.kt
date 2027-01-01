package app.hamstern.server.assistants

import app.hamstern.server.db.Db
import app.hamstern.server.db.exec
import app.hamstern.server.db.query
import app.hamstern.server.db.uuid
import app.hamstern.server.db.uuidOrNull
import app.hamstern.server.sync.LockedSpace
import app.hamstern.server.sync.SQL_NOW
import app.hamstern.server.sync.bumpRevision
import app.hamstern.server.sync.lockSpace
import java.math.BigDecimal
import java.sql.Connection
import java.util.UUID

/** Ein Wunsch vom Assistenten. [list]: Name eines Ladens oder einer Liste, leer = alle Läden, die ihn führen. */
class NewItem(val name: String, val quantity: BigDecimal?, val unit: String?, val note: String?, val list: String?)

/** Etwas, das der Assistent verstehen und dem Menschen weitergeben kann. */
class ToolException(override val message: String) : RuntimeException(message)

/**
 * Liest und ändert Listen für Assistenten. Verhält sich wie die Schnelleingabe der App (Repository.quickAdd): Was schon
 * offen auf einer Liste steht, kommt nicht noch einmal dazu, und Neues ohne Laden kommt in alle
 * Läden, die es führen. Private Listen bleiben für Assistenten unsichtbar.
 */
class ListService(private val db: Db) {
    internal class ListRow(val id: UUID, val name: String, val inbox: Boolean, val chainId: UUID?)
    internal class Chain(val id: UUID, val name: String)
    internal class OpenItem(val id: UUID, val name: String, var listId: UUID, var quantity: BigDecimal?, var unit: String?, val note: String?, val chainIds: MutableSet<UUID>, val onlyThere: Boolean)

    /** Ziel eines Artikels. [chain] gesetzt = Laden. */
    internal class Target(val list: ListRow, val chain: Chain?)

    internal class State(val c: Connection, val space: LockedSpace) {
        val chains = c.query("SELECT id, name FROM chain WHERE space_id = ? AND deleted_at IS NULL ORDER BY name", space.id) { Chain(it.uuid("id"), it.getString("name")) }.toMutableList()
        val lists = c.query(
            "SELECT id, name, is_inbox, default_chain_id FROM shopping_list WHERE space_id = ? AND visibility = 'household' AND deleted_at IS NULL ORDER BY created_at, id", space.id,
        ) { ListRow(it.uuid("id"), it.getString("name"), it.getBoolean("is_inbox"), it.uuidOrNull("default_chain_id")) }.toMutableList()
        val inbox = lists.firstOrNull { it.inbox } ?: throw ToolException(NOT_SYNCED)
        val open = c.query(
            "SELECT i.id, i.name, i.list_id, i.quantity, i.unit, i.note, i.only_at_chain, " +
                "ARRAY(SELECT chain_id FROM item_chain x WHERE x.space_id = i.space_id AND x.item_id = i.id) AS chains " +
                "FROM item i JOIN shopping_list l ON l.space_id = i.space_id AND l.id = i.list_id AND l.visibility = 'household' AND l.deleted_at IS NULL " +
                "WHERE i.space_id = ? AND NOT i.checked AND i.deleted_at IS NULL ORDER BY i.created_at, i.id", space.id,
        ) {
            OpenItem(
                it.uuid("id"), it.getString("name"), it.uuid("list_id"), it.getBigDecimal("quantity"), it.getString("unit"), it.getString("note"),
                (it.getArray("chains").array as Array<*>).mapTo(mutableSetOf()) { id -> id as UUID }, it.getBoolean("only_at_chain"),
            )
        }.toMutableList()

        fun list(id: UUID) = lists.first { it.id == id }

        /** Alle Orte, an denen ein Artikel steht: seine Liste und die Läden, für die er notiert ist. */
        fun places(item: OpenItem): List<String> {
            val list = list(item.listId)
            val shops = chains.filter { it.id in item.chainIds || it.id == list.chainId }.map { it.name }
            return if (list.chainId == null) listOf(list.name) + shops else shops.ifEmpty { listOf(list.name) }
        }

        private val noted by lazy {
            // Private Listen zählen nicht, sonst verriete die Verteilung, was andere im Haushalt dort notiert haben.
            c.query(
                "SELECT DISTINCT i.name, x.chain_id FROM item i JOIN item_chain x ON x.space_id = i.space_id AND x.item_id = i.id " +
                    "JOIN shopping_list l ON l.space_id = i.space_id AND l.id = i.list_id AND l.visibility = 'household' WHERE i.space_id = ? AND i.deleted_at IS NULL", space.id,
            ) {
                normalize(it.getString("name")) to it.uuid("chain_id")
            }.toSet()
        }

        /** Läden, die einen Artikel laut Sortiment führen oder für die er schon einmal notiert war. */
        fun carriers(name: String): List<Chain> {
            val key = normalize(name)
            if (key.isEmpty()) return emptyList()
            val known = START_ASSORTMENTS.carriers(name)
            return chains.filter { it.id in known || (key to it.id) in noted }
        }

        fun shopList(chain: Chain) = lists.firstOrNull { it.chainId == chain.id } ?: createShopList(chain)

        fun find(name: String): Target? {
            val key = normalize(name)
            chains.firstOrNull { normalize(it.name) == key }?.let { chain ->
                return Target(shopList(chain), chain)
            }
            val list = lists.firstOrNull { normalize(it.name) == key } ?: return startChain(key)?.let { Target(shopList(it), it) }
            return Target(list, chains.firstOrNull { it.id == list.chainId })
        }

        /** Ein neuer Laden aus dem Startkatalog, den noch kein Gerät dieses Haushalts angelegt hat. Gelöschtes bleibt gelöscht. */
        private fun startChain(key: String): Chain? {
            val start = START_CHAINS.firstOrNull { normalize(it.name) == key } ?: return null
            // Dieselbe Zeile wie von App und Webseite, mit dem alten Datum: Jede echte Änderung gewinnt.
            if (c.exec("INSERT INTO chain (space_id, id, name, color, updated_at) VALUES (?, ?, ?, ?, ?::timestamptz) ON CONFLICT DO NOTHING", space.id, start.id, start.name, start.color, start.updatedAt) == 0) return null
            start.categoryIds.forEach {
                c.exec("INSERT INTO chain_category (space_id, chain_id, category_id) SELECT ?, ?, id FROM category WHERE space_id = ? AND id = ?", space.id, start.id, space.id, it)
            }
            return Chain(start.id, start.name).also { chains += it }
        }

        /** Jeder Laden bekommt beim ersten Artikel eine eigene Liste, wie in der App. */
        private fun createShopList(chain: Chain): ListRow {
            val list = ListRow(UUID.randomUUID(), chain.name, false, chain.id)
            c.exec(
                "INSERT INTO shopping_list (space_id, id, name, owner_id, visibility, household_id, default_chain_id, created_at, updated_at) VALUES (?, ?, ?, ?, 'household', " +
                    "(SELECT id FROM household WHERE space_id = ? AND deleted_at IS NULL ORDER BY id LIMIT 1), ?, $NOW, $NOW)",
                space.id, list.id, list.name, space.personId, space.id, chain.id,
            )
            lists += list
            return list
        }
    }

    suspend fun add(userId: UUID, items: List<NewItem>): String = db.sql {
        val space = lockSpace(userId)
        val state = State(this, space)
        val products = products(this, space.id)
        val private = query("SELECT name FROM shopping_list WHERE space_id = ? AND owner_user_id = ? AND deleted_at IS NULL", space.id, userId) { normalize(it.getString("name")) }.toSet()
        val lines = items.map { item ->
            val target = item.list?.let { state.find(it) }
            // Sonst stünde ein Geschenk plötzlich im gemeinsamen Topf.
            if (target == null && item.list != null && normalize(item.list) in private) {
                return@map "„${item.name}“ nicht eingetragen: „${item.list}“ ist eine private Liste, darauf haben Assistenten keinen Zugriff."
            }
            val line = addOne(state, products, item, target ?: Target(state.inbox, null))
            if (item.list != null && target == null) "$line Eine Liste „${item.list}“ gibt es nicht. Vorhanden: ${names(state)}." else line
        }
        bumpRevision(space.id)
        lines.joinToString("\n")
    }

    /** Was der Haushalt kennt, ergänzt um den Startkatalog. Gelöschtes bleibt gelöscht. */
    internal fun products(c: Connection, space: UUID): ProductIndex {
        val deleted = mutableSetOf<UUID>()
        val own = c.query("SELECT id, name, category_id, icon, color, created_by, deleted_at FROM product WHERE space_id = ?", space) {
            if (it.getObject("deleted_at") != null) deleted += it.uuid("id")
            KnownProduct(it.uuid("id"), it.getString("name"), it.uuidOrNull("category_id"), it.uuidOrNull("created_by") != null, icon = it.getString("icon"), color = it.getObject("color") as Int?)
        }.filter { it.id !in deleted }
        val categories = c.query("SELECT id FROM category WHERE space_id = ?", space) { it.uuid("id") }.toSet()
        return ProductIndex(own + START_PRODUCTS.filter { it.id !in deleted && it.categoryId in categories })
    }

    private fun Connection.addOne(state: State, products: ProductIndex, wish: NewItem, target: Target): String {
        val key = normalize(wish.name)
        val chain = target.chain
        val same = state.open.filter { normalize(it.name) == key }
        val here = when {
            chain != null -> same.firstOrNull { it.listId == target.list.id } ?: same.firstOrNull { chain.id in it.chainIds }
            target.list.inbox -> same.firstOrNull { !isOccasion(state, it) }
            else -> same.firstOrNull { it.listId == target.list.id }
        }
        if (here != null) {
            val changed = update(state, here, wish)
            return "„${here.name}“ steht schon auf ${place(state, here)}" + if (changed) ", jetzt mit ${amount(here.quantity, here.unit)}." else "."
        }
        if (chain != null) {
            // Noch nicht verteilt: Dann ist genau dieser Artikel gemeint, und er kommt jetzt zu seinem Laden.
            same.firstOrNull { state.list(it.listId).inbox }?.let {
                exec("UPDATE item SET list_id = ?, updated_at = $NOW WHERE space_id = ? AND id = ?", target.list.id, state.space.id, it.id)
                addChain(state, it, chain)
                it.listId = target.list.id
                update(state, it, wish)
                return "„${it.name}“ war noch nicht verteilt und steht jetzt auf ${place(state, it)}."
            }
            // Ohne eigene Menge reicht es, den Artikel in einem der beiden Läden zu bekommen.
            same.firstOrNull { wish.quantity == null && !it.onlyThere && !isOccasion(state, it) }?.let {
                exec("UPDATE item SET updated_at = $NOW WHERE space_id = ? AND id = ?", state.space.id, it.id)
                addChain(state, it, chain)
                update(state, it, wish)
                return "„${it.name}“ stand schon auf einer Liste und ist jetzt auf ${place(state, it)}."
            }
        }
        val item = create(state, products, wish, target)
        return "„${describe(item)}“ eingetragen auf ${place(state, item)}."
    }

    /** Was für einen Anlass gesammelt wird, bleibt getrennt vom übrigen Einkauf. */
    internal fun isOccasion(state: State, item: OpenItem) = state.list(item.listId).let { !it.inbox && it.chainId == null }

    /** Zutat aus dem Gerichte-Planer: der offene Artikel, zu dem sie gehört, sonst ein neuer in allen Läden, die ihn führen. true = neu. */
    internal fun findOrCreate(state: State, products: ProductIndex, name: String): Pair<OpenItem, Boolean> =
        state.open.firstOrNull { normalize(it.name) == normalize(name) && !isOccasion(state, it) }?.let { it to false }
            ?: (state.c.create(state, products, NewItem(name, null, null, null, null), Target(state.inbox, null)) to true)

    private fun Connection.create(state: State, products: ProductIndex, wish: NewItem, target: Target): OpenItem {
        val key = normalize(wish.name)
        val chain = target.chain
        val name = wish.name.replaceFirstChar { it.uppercase() }
        val product = products.guess(name)
        val shops = if (wish.list == null) state.carriers(name) else listOfNotNull(chain)
        val lists = shops.map { state.shopList(it) }
        val item = OpenItem(UUID.randomUUID(), name, (if (wish.list == null) lists.firstOrNull() else null)?.id ?: target.list.id, wish.quantity, wish.unit, wish.note, mutableSetOf(), false)
        exec(
            "INSERT INTO item (space_id, id, list_id, product_id, name, quantity, unit, category_id, icon, color, note, added_by, created_at, updated_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, $NOW, $NOW)",
            // Nur verknüpfen, wenn es wirklich dieses Produkt ist, nicht bloß eine Vermutung zur Kategorie.
            state.space.id, item.id, item.listId, product?.takeIf { it.stored && normalize(it.name) == key }?.id, name, wish.quantity, wish.unit, product?.categoryId, product?.icon, product?.color, wish.note, state.space.personId,
        )
        shops.forEach { addChain(state, item, it) }
        state.open += item
        return item
    }

    private fun Connection.addChain(state: State, item: OpenItem, chain: Chain) {
        if (item.chainIds.add(chain.id)) exec("INSERT INTO item_chain (space_id, item_id, chain_id) VALUES (?, ?, ?)", state.space.id, item.id, chain.id)
    }

    private fun Connection.update(state: State, item: OpenItem, wish: NewItem): Boolean {
        val newAmount = wish.quantity != null && (item.quantity?.compareTo(wish.quantity) != 0 || item.unit != wish.unit)
        if (newAmount) {
            item.quantity = wish.quantity
            item.unit = wish.unit
        }
        if (newAmount || wish.note != null) {
            exec(
                "UPDATE item SET quantity = ?, unit = ?, note = coalesce(?, note), updated_at = $NOW WHERE space_id = ? AND id = ?",
                item.quantity, item.unit, wish.note, state.space.id, item.id,
            )
        }
        return newAmount
    }

    suspend fun show(userId: UUID): String = db.sql {
        val state = State(this, lockSpace(userId))
        val needs = Plan(state).needs()
        val sections = state.lists.map { list ->
            // Ein Artikel gehört zu einer Liste, erscheint aber bei jedem Laden, in dem es ihn geben soll.
            val rows = state.open.filter { it.listId == list.id || (list.chainId != null && list.chainId in it.chainIds) }
            val kind = when { list.inbox -> " (keinem Laden zugeteilt)"; list.chainId != null -> " (Laden)"; else -> " (Anlass)" }
            "${list.name}$kind:\n" + if (rows.isEmpty()) "  nichts offen" else rows.joinToString("\n") { "- ${describe(it)}${it.note?.let { n -> " [$n]" }.orEmpty()}${needs[it.id]?.let { n -> " (für $n)" }.orEmpty()}" }
        }
        (sections + "Bekannte Läden: ${state.chains.joinToString { it.name }}").joinToString("\n\n")
    }

    suspend fun remove(userId: UUID, names: List<String>, list: String?): String = db.sql {
        val space = lockSpace(userId)
        val state = State(this, space)
        val listKey = list?.let(::normalize)
        val lines = names.map { name ->
            val key = normalize(name)
            val hits = state.open.filter { normalize(it.name) == key && (listKey == null || state.places(it).any { p -> normalize(p) == listKey }) }
            when (hits.size) {
                0 -> "„$name“ steht ${if (list == null) "auf keiner Liste" else "nicht auf „$list“"}."
                1 -> {
                    val item = hits.single()
                    val chain = state.chains.firstOrNull { normalize(it.name) == listKey }
                    if (chain != null && removeFromShop(state, item, chain)) return@map "„${item.name}“ entfernt von „${chain.name}“, steht weiter auf ${place(state, item)}."
                    val where = place(state, item)
                    exec("UPDATE item SET deleted_at = $NOW, updated_at = $NOW WHERE space_id = ? AND id = ?", space.id, item.id)
                    state.open -= item
                    "„${item.name}“ entfernt von $where."
                }
                else -> "„$name“ steht mehrmals da: ${hits.joinToString("; ") { place(state, it) }}. Nichts entfernt, bitte die Liste dazusagen."
            }
        }
        bumpRevision(space.id)
        lines.joinToString("\n")
    }

    /** Nimmt einen Artikel nur aus einem Laden. false, wenn er sonst nirgends steht. */
    private fun Connection.removeFromShop(state: State, item: OpenItem, chain: Chain): Boolean {
        val list = state.list(item.listId)
        val rest = state.chains.filter { it.id in item.chainIds && it.id != chain.id }
        if (list.chainId == chain.id || list.inbox) item.listId = state.shopList(rest.firstOrNull() ?: return false).id
        item.chainIds -= chain.id
        exec("DELETE FROM item_chain WHERE space_id = ? AND item_id = ? AND chain_id = ?", state.space.id, item.id, chain.id)
        exec("UPDATE item SET list_id = ?, updated_at = $NOW WHERE space_id = ? AND id = ?", item.listId, state.space.id, item.id)
        return true
    }

    private fun place(state: State, item: OpenItem): String {
        val names = state.places(item).map { "„$it“" }
        return if (names.size < 2) names.joinToString() else names.dropLast(1).joinToString() + " und " + names.last()
    }
    private fun names(state: State) = (state.chains.map { it.name } + state.lists.filter { it.chainId == null }.map { it.name }).joinToString()
    private fun describe(item: OpenItem) = if (item.quantity == null) item.name else "${amount(item.quantity, item.unit)} ${item.name}"

    private companion object {
        const val NOW = SQL_NOW
        const val NOT_SYNCED =
            "Hamstern kennt noch keine Listen. Öffne die Hamstern-App, melde dich unter Einstellungen, „Eigener Server“ an und warte den ersten Abgleich ab."
    }
}

internal fun amount(quantity: BigDecimal?, unit: String?): String {
    val number = (quantity ?: BigDecimal.ONE).stripTrailingZeros().toPlainString().replace('.', ',')
    return if (unit == null) "$number×" else "$number $unit"
}
