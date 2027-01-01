package app.hamstern.server.sync

/** Verweis auf eine andere Tabelle. [required]: Ohne das Ziel ergibt die Zeile keinen Sinn und fällt weg. */
class Ref(val column: String, val table: String, val required: Boolean)

/** [parent]: Spalte, die auf die Elternzeile zeigt. Solche Tabellen werden mit ihr zusammen ersetzt. */
class SyncTable(val name: String, val keys: List<String>, val refs: List<Ref>, val parent: String? = null)

private fun must(column: String, table: String) = Ref(column, table, true)
private fun may(column: String, table: String) = Ref(column, table, false)
private fun table(name: String, vararg refs: Ref, key: String = "id") = SyncTable(name, listOf(key), refs.toList())
private fun children(name: String, parent: Ref, vararg refs: Ref, keys: List<String>) = SyncTable(name, keys, listOf(parent) + refs, parent.column)

/**
 * Alle Tabellen, die App und Server gemeinsam haben, Verweisziele zuerst. Die Namen stehen fest im Code und dürfen
 * deshalb in SQL eingesetzt werden.
 */
val SYNC_TABLES: List<SyncTable> = listOf(
    table("person"),
    table("household", may("created_by", "person")),
    // Mitglieder werden nur ergänzt, siehe SyncService.
    SyncTable("household_member", listOf("household_id", "person_id"), listOf(must("household_id", "household"), must("person_id", "person"))),
    table("category", must("parent_id", "category")),
    table("chain", may("created_by", "person")),
    children("chain_category", must("chain_id", "chain"), must("category_id", "category"), keys = listOf("chain_id", "category_id")),
    table("product", may("category_id", "category"), may("created_by", "person")),
    table("barcode", must("product_id", "product"), may("added_by", "person"), key = "ean"),
    table("store", must("chain_id", "chain"), may("created_by", "person")),
    table("store_zone", must("store_id", "store"), may("category_id", "category")),
    table("shopping_list", may("owner_id", "person"), may("household_id", "household"), may("default_chain_id", "chain")),
    table(
        "item", must("list_id", "shopping_list"), may("product_id", "product"), may("category_id", "category"), may("added_by", "person"),
        may("checked_by", "person"), may("checked_store_id", "store"), may("checked_chain_id", "chain"),
    ),
    children("item_chain", must("item_id", "item"), must("chain_id", "chain"), keys = listOf("item_id", "chain_id")),
    children("item_requester", must("item_id", "item"), must("person_id", "person"), keys = listOf("item_id", "person_id")),
    table("walk", must("store_id", "store"), may("person_id", "person")),
    children("walk_event", must("walk_id", "walk"), must("zone_id", "store_zone"), may("item_id", "item"), may("category_id", "category"), keys = listOf("id")),
    table("store_layout", must("store_id", "store"), may("owner_id", "person"), may("based_on_layout_id", "store_layout")),
    children("layout_zone", must("layout_id", "store_layout"), must("zone_id", "store_zone"), keys = listOf("layout_id", "zone_id")),
    table("receipt", may("person_id", "person"), may("chain_id", "chain"), may("store_id", "store")),
    table(
        "price", may("chain_id", "chain"), may("store_id", "store"), may("product_id", "product"), may("item_id", "item"),
        may("receipt_id", "receipt"), may("added_by", "person"),
    ),
    table("shopping_trip", may("person_id", "person"), may("chain_id", "chain"), may("store_id", "store")),
    table("template", may("created_by", "person")),
    children("template_item", must("template_id", "template"), keys = listOf("template_id", "position")),
    table("meal", may("created_by", "person")),
    children("meal_item", must("meal_id", "meal"), may("item_id", "item"), keys = listOf("meal_id", "position")),
    table("payment", must("from_person_id", "person"), must("to_person_id", "person")),
)
