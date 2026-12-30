package app.hamstern.data

import androidx.room.ColumnInfo
import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.Relation
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.time.Instant

/*
 * Die Tabellen entsprechen eins zu eins dem PostgreSQL-Schema des Servers
 * (server/src/main/resources/db/migration/V2__listen_und_laeden.sql): gleiche Tabellen- und Spaltennamen, UUIDs als IDs.
 * Die @SerialName-Werte sind deshalb immer der Spaltenname. Wer hier etwas ändert, ändert dort mit.
 *
 * Gelöscht wird nur über deleted_at, damit der Server Löschungen später mitbekommt.
 * Tabellen ohne updated_at gehören zu ihrer Elternzeile und werden mit ihr zusammen ersetzt.
 */

typealias Timestamp = @Serializable(with = InstantIsoSerializer::class) Instant

enum class Visibility {
    @SerialName("household") HOUSEHOLD,
    @SerialName("private") PRIVATE,
    @SerialName("invite") INVITE,
}

/** Eine Person, für die eingekauft wird. Ein Serverkonto wird später über user_id verknüpft. */
@Serializable
@Entity(tableName = "person")
data class Person(
    @PrimaryKey val id: String,
    @SerialName("user_id") @ColumnInfo("user_id") val userId: String? = null,
    val name: String,
    val color: Int,
    @SerialName("updated_at") @ColumnInfo("updated_at") val updatedAt: Timestamp,
    @SerialName("deleted_at") @ColumnInfo("deleted_at") val deletedAt: Timestamp? = null,
)

@Serializable
@Entity(tableName = "household")
data class Household(
    @PrimaryKey val id: String,
    val name: String,
    @SerialName("created_by") @ColumnInfo("created_by") val createdBy: String?,
    @SerialName("updated_at") @ColumnInfo("updated_at") val updatedAt: Timestamp,
    @SerialName("deleted_at") @ColumnInfo("deleted_at") val deletedAt: Timestamp? = null,
)

@Serializable
@Entity(tableName = "household_member", primaryKeys = ["household_id", "person_id"])
data class HouseholdMember(
    @SerialName("household_id") @ColumnInfo("household_id") val householdId: String,
    @SerialName("person_id") @ColumnInfo("person_id") val personId: String,
    /** "admin" (Verwalter) oder "member" (Mitglied). */
    val role: String,
    @SerialName("joined_at") @ColumnInfo("joined_at") val joinedAt: Timestamp,
)

@Serializable
@Entity(tableName = "category")
data class Category(
    @PrimaryKey val id: String,
    @SerialName("parent_id") @ColumnInfo("parent_id") val parentId: String?,
    /** 1 grob, 2 mittel (Bereich im Laden), 3 fein. */
    val level: Int,
    val name: String,
    val icon: String,
    val position: Int,
    @SerialName("updated_at") @ColumnInfo("updated_at") val updatedAt: Timestamp,
    @SerialName("deleted_at") @ColumnInfo("deleted_at") val deletedAt: Timestamp? = null,
)

@Serializable
@Entity(tableName = "chain")
data class Chain(
    @PrimaryKey val id: String,
    val name: String,
    val color: Int,
    @SerialName("created_by") @ColumnInfo("created_by") val createdBy: String?,
    @SerialName("updated_at") @ColumnInfo("updated_at") val updatedAt: Timestamp,
    @SerialName("deleted_at") @ColumnInfo("deleted_at") val deletedAt: Timestamp? = null,
)

/** Sortimentsprofil: welche mittleren Kategorien eine Kette führt. */
@Serializable
@Entity(tableName = "chain_category", primaryKeys = ["chain_id", "category_id"])
data class ChainCategory(
    @SerialName("chain_id") @ColumnInfo("chain_id") val chainId: String,
    @SerialName("category_id") @ColumnInfo("category_id") val categoryId: String,
)

@Serializable
@Entity(tableName = "product")
data class Product(
    @PrimaryKey val id: String,
    val name: String,
    @SerialName("category_id") @ColumnInfo("category_id") val categoryId: String?,
    /** Icon-Name; leer = Icon der Kategorie. */
    val icon: String? = null,
    /** Nummer in LocalTints; leer = Farbe der Kategorie. */
    val color: Int? = null,
    @SerialName("created_by") @ColumnInfo("created_by") val createdBy: String?,
    @SerialName("updated_at") @ColumnInfo("updated_at") val updatedAt: Timestamp,
    @SerialName("deleted_at") @ColumnInfo("deleted_at") val deletedAt: Timestamp? = null,
)

/** Ein Barcode mit dem Namen seines Produkts. Ein Produkt hat beliebig viele, etwa einen pro Marke. */
data class KnownBarcode(val ean: String, val name: String, @ColumnInfo("updated_at") val updatedAt: Timestamp)

@Serializable
@Entity(tableName = "barcode")
data class Barcode(
    @PrimaryKey val ean: String,
    @SerialName("product_id") @ColumnInfo("product_id") val productId: String,
    @SerialName("added_by") @ColumnInfo("added_by") val addedBy: String?,
    @SerialName("updated_at") @ColumnInfo("updated_at") val updatedAt: Timestamp,
    @SerialName("deleted_at") @ColumnInfo("deleted_at") val deletedAt: Timestamp? = null,
)

@Serializable
@Entity(tableName = "shopping_list")
data class ShoppingList(
    @PrimaryKey val id: String,
    val name: String,
    @SerialName("owner_id") @ColumnInfo("owner_id") val ownerId: String?,
    val visibility: Visibility,
    /** Der gemeinsame Topf für Artikel, die noch keiner Liste zugeteilt sind. Einer pro Haushalt. */
    @SerialName("is_inbox") @ColumnInfo("is_inbox", defaultValue = "0") val isInbox: Boolean = false,
    /** Nur bei visibility = household gesetzt. */
    @SerialName("household_id") @ColumnInfo("household_id") val householdId: String?,
    /** Kette, für die neue Artikel dieser Liste vorbelegt werden. */
    @SerialName("default_chain_id") @ColumnInfo("default_chain_id") val defaultChainId: String?,
    @SerialName("created_at") @ColumnInfo("created_at") val createdAt: Timestamp,
    @SerialName("updated_at") @ColumnInfo("updated_at") val updatedAt: Timestamp,
    @SerialName("deleted_at") @ColumnInfo("deleted_at") val deletedAt: Timestamp? = null,
)

@Serializable
@Entity(tableName = "item", indices = [Index("list_id")])
data class Item(
    @PrimaryKey val id: String,
    @SerialName("list_id") @ColumnInfo("list_id") val listId: String,
    @SerialName("product_id") @ColumnInfo("product_id") val productId: String?,
    val name: String,
    val quantity: Double? = null,
    val unit: String? = null,
    @SerialName("category_id") @ColumnInfo("category_id") val categoryId: String?,
    /** Selbst gewähltes Icon und Farbe, wie bei [Product]. Leer = wie die Kategorie. */
    val icon: String? = null,
    val color: Int? = null,
    val note: String? = null,
    /** Link zum Produkt in einem Online-Shop. */
    val url: String? = null,
    /** Nur bei den Ketten aus item_chain kaufen, nirgends sonst. */
    @SerialName("only_at_chain") @ColumnInfo("only_at_chain") val onlyAtChain: Boolean = false,
    @SerialName("added_by") @ColumnInfo("added_by") val addedBy: String?,
    val checked: Boolean = false,
    @SerialName("checked_by") @ColumnInfo("checked_by") val checkedBy: String? = null,
    @SerialName("checked_at") @ColumnInfo("checked_at") val checkedAt: Timestamp? = null,
    /** Filiale, in der abgehakt wurde, soweit bekannt (Grundlage für spätere Preise). */
    @SerialName("checked_store_id") @ColumnInfo("checked_store_id") val checkedStoreId: String? = null,
    /** Kette, bei der abgehakt wurde. Auch ohne Filiale bekannt, daraus lernt die App, was es wo gibt. */
    @SerialName("checked_chain_id") @ColumnInfo("checked_chain_id") val checkedChainId: String? = null,
    @SerialName("created_at") @ColumnInfo("created_at") val createdAt: Timestamp,
    @SerialName("updated_at") @ColumnInfo("updated_at") val updatedAt: Timestamp,
    @SerialName("deleted_at") @ColumnInfo("deleted_at") val deletedAt: Timestamp? = null,
)

@Serializable
@Entity(tableName = "item_chain", primaryKeys = ["item_id", "chain_id"])
data class ItemChain(
    @SerialName("item_id") @ColumnInfo("item_id") val itemId: String,
    @SerialName("chain_id") @ColumnInfo("chain_id") val chainId: String,
)

/** "Auf Wunsch von", mit Kostenanteil (gleiche Werte = gleiche Teile). */
@Serializable
@Entity(tableName = "item_requester", primaryKeys = ["item_id", "person_id"])
data class ItemRequester(
    @SerialName("item_id") @ColumnInfo("item_id") val itemId: String,
    @SerialName("person_id") @ColumnInfo("person_id") val personId: String,
    val share: Double = 1.0,
)

@Serializable
@Entity(tableName = "store")
data class Store(
    @PrimaryKey val id: String,
    @SerialName("chain_id") @ColumnInfo("chain_id") val chainId: String,
    val name: String,
    val address: String? = null,
    @SerialName("created_by") @ColumnInfo("created_by") val createdBy: String?,
    @SerialName("updated_at") @ColumnInfo("updated_at") val updatedAt: Timestamp,
    @SerialName("deleted_at") @ColumnInfo("deleted_at") val deletedAt: Timestamp? = null,
)

/** Ein Bereich einer Filiale, aus einer Kategorie vorgeschlagen oder frei benannt. */
@Serializable
@Entity(tableName = "store_zone", indices = [Index("store_id")])
data class StoreZone(
    @PrimaryKey val id: String,
    @SerialName("store_id") @ColumnInfo("store_id") val storeId: String,
    val name: String,
    @SerialName("category_id") @ColumnInfo("category_id") val categoryId: String?,
    @SerialName("updated_at") @ColumnInfo("updated_at") val updatedAt: Timestamp,
    @SerialName("deleted_at") @ColumnInfo("deleted_at") val deletedAt: Timestamp? = null,
)

/** Eine Aufnahme. ended_at leer = läuft gerade. */
@Serializable
@Entity(tableName = "walk", indices = [Index("store_id")])
data class Walk(
    @PrimaryKey val id: String,
    @SerialName("store_id") @ColumnInfo("store_id") val storeId: String,
    @SerialName("person_id") @ColumnInfo("person_id") val personId: String?,
    @SerialName("started_at") @ColumnInfo("started_at") val startedAt: Timestamp,
    @SerialName("ended_at") @ColumnInfo("ended_at") val endedAt: Timestamp?,
    @SerialName("updated_at") @ColumnInfo("updated_at") val updatedAt: Timestamp,
    @SerialName("deleted_at") @ColumnInfo("deleted_at") val deletedAt: Timestamp? = null,
)

/** Bereich betreten (item_id leer) oder Artikel in diesem Bereich abgehakt. */
@Serializable
@Entity(tableName = "walk_event", indices = [Index("walk_id")])
data class WalkEvent(
    @PrimaryKey val id: String,
    @SerialName("walk_id") @ColumnInfo("walk_id") val walkId: String,
    @SerialName("zone_id") @ColumnInfo("zone_id") val zoneId: String,
    @SerialName("item_id") @ColumnInfo("item_id") val itemId: String? = null,
    /** Kategorie des Artikels zum Zeitpunkt des Abhakens. */
    @SerialName("category_id") @ColumnInfo("category_id") val categoryId: String? = null,
    val at: Timestamp,
)

/** Eigene Anpassung eines Laden-Layouts. owner_id leer = gemeinsames Layout (rechnet später der Server). */
@Serializable
@Entity(tableName = "store_layout", indices = [Index("store_id")])
data class StoreLayout(
    @PrimaryKey val id: String,
    @SerialName("store_id") @ColumnInfo("store_id") val storeId: String,
    @SerialName("owner_id") @ColumnInfo("owner_id") val ownerId: String?,
    @SerialName("based_on_layout_id") @ColumnInfo("based_on_layout_id") val basedOnLayoutId: String? = null,
    @SerialName("updated_at") @ColumnInfo("updated_at") val updatedAt: Timestamp,
    @SerialName("deleted_at") @ColumnInfo("deleted_at") val deletedAt: Timestamp? = null,
)

@Serializable
@Entity(tableName = "layout_zone", primaryKeys = ["layout_id", "zone_id"])
data class LayoutZone(
    @SerialName("layout_id") @ColumnInfo("layout_id") val layoutId: String,
    @SerialName("zone_id") @ColumnInfo("zone_id") val zoneId: String,
    val position: Int,
    val hidden: Boolean = false,
    @SerialName("is_stopover") @ColumnInfo("is_stopover") val isStopover: Boolean = false,
)

data class ItemWithRefs(
    @Embedded val item: Item,
    @Relation(parentColumn = "id", entityColumn = "item_id") val chains: List<ItemChain>,
    @Relation(parentColumn = "id", entityColumn = "item_id") val requesters: List<ItemRequester>,
) {
    val chainIds: Set<String> get() = chains.mapTo(mutableSetOf()) { it.chainId }
    val requesterIds: Set<String> get() = requesters.mapTo(mutableSetOf()) { it.personId }
}

data class ChainWithCategories(
    @Embedded val chain: Chain,
    @Relation(parentColumn = "id", entityColumn = "chain_id") val categories: List<ChainCategory>,
) {
    val id get() = chain.id
    val name get() = chain.name
    val categoryIds: Set<String> get() = categories.mapTo(mutableSetOf()) { it.categoryId }
}

enum class ReceiptSource {
    @SerialName("pdf") PDF,
    @SerialName("photo") PHOTO,

    /** Kein Zettel: Preise nach dem Einkauf selbst eingetippt. */
    @SerialName("manual") MANUAL,
}

/** Ein eingelesener Kassenzettel. Das Bild selbst wird nicht aufbewahrt. */
@Serializable
@Entity(tableName = "receipt")
data class Receipt(
    @PrimaryKey val id: String,
    /** Wer bezahlt hat. */
    @SerialName("person_id") @ColumnInfo("person_id") val personId: String?,
    @SerialName("chain_id") @ColumnInfo("chain_id") val chainId: String?,
    @SerialName("store_id") @ColumnInfo("store_id") val storeId: String?,
    @SerialName("purchased_at") @ColumnInfo("purchased_at") val purchasedAt: Timestamp,
    @SerialName("total_cents") @ColumnInfo("total_cents") val totalCents: Int?,
    /** Teil der Summe, der keinem Produkt zugeordnet ist, etwa Pfand. Zählt bei der Abrechnung für alle. */
    @SerialName("other_cents") @ColumnInfo("other_cents", defaultValue = "0") val otherCents: Int = 0,
    val source: ReceiptSource,
    @SerialName("updated_at") @ColumnInfo("updated_at") val updatedAt: Timestamp,
    @SerialName("deleted_at") @ColumnInfo("deleted_at") val deletedAt: Timestamp? = null,
)

/**
 * Was etwas zu einem Zeitpunkt gekostet hat, vom Kassenzettel oder von Hand. Alle Zeilen einer Kette zusammen sind ihr
 * Sortiment mit Preisverlauf, und raw_text merkt sich, wie das Produkt dort auf dem Kassenzettel heißt.
 */
@Serializable
@Entity(tableName = "price", indices = [Index("chain_id")])
data class Price(
    @PrimaryKey val id: String,
    /** Leer = Preis ohne Angabe, wo er gilt. */
    @SerialName("chain_id") @ColumnInfo("chain_id") val chainId: String?,
    @SerialName("store_id") @ColumnInfo("store_id") val storeId: String?,
    @SerialName("product_id") @ColumnInfo("product_id") val productId: String?,
    val name: String,
    @SerialName("item_id") @ColumnInfo("item_id") val itemId: String? = null,
    @SerialName("receipt_id") @ColumnInfo("receipt_id") val receiptId: String? = null,
    @SerialName("raw_text") @ColumnInfo("raw_text") val rawText: String? = null,
    /** Bezahlter Betrag für die ganze Menge. */
    @SerialName("amount_cents") @ColumnInfo("amount_cents") val amountCents: Int,
    val quantity: Double,
    /** Leer = Stück. */
    val unit: String? = null,
    @SerialName("observed_at") @ColumnInfo("observed_at") val observedAt: Timestamp,
    @SerialName("added_by") @ColumnInfo("added_by") val addedBy: String?,
    @SerialName("updated_at") @ColumnInfo("updated_at") val updatedAt: Timestamp,
    @SerialName("deleted_at") @ColumnInfo("deleted_at") val deletedAt: Timestamp? = null,
)

/** Dieser Artikel stand schon einmal für diese Kette auf der Liste oder wurde dort gekauft. */
data class KnownOffer(
    val name: String,
    @ColumnInfo("product_id") val productId: String?,
    @ColumnInfo("category_id") val categoryId: String?,
    @ColumnInfo("chain_id") val chainId: String,
)

/** Ein Einkauf, der gerade läuft oder gelaufen ist, damit andere ihn sehen. ended_at leer = läuft. */
@Serializable
@Entity(tableName = "shopping_trip")
data class ShoppingTrip(
    @PrimaryKey val id: String,
    @SerialName("person_id") @ColumnInfo("person_id") val personId: String?,
    @SerialName("chain_id") @ColumnInfo("chain_id") val chainId: String?,
    @SerialName("store_id") @ColumnInfo("store_id") val storeId: String?,
    @SerialName("started_at") @ColumnInfo("started_at") val startedAt: Timestamp,
    @SerialName("ended_at") @ColumnInfo("ended_at") val endedAt: Timestamp? = null,
    @SerialName("updated_at") @ColumnInfo("updated_at") val updatedAt: Timestamp,
    @SerialName("deleted_at") @ColumnInfo("deleted_at") val deletedAt: Timestamp? = null,
)

/** Vorlage oder Rezept: mehrere Artikel, die zusammen auf die Liste kommen. */
@Serializable
@Entity(tableName = "template")
data class Template(
    @PrimaryKey val id: String,
    val name: String,
    /** Für so viele Personen gelten die Mengen. */
    val servings: Int,
    val visibility: Visibility = Visibility.HOUSEHOLD,
    @SerialName("created_by") @ColumnInfo("created_by") val createdBy: String?,
    @SerialName("updated_at") @ColumnInfo("updated_at") val updatedAt: Timestamp,
    @SerialName("deleted_at") @ColumnInfo("deleted_at") val deletedAt: Timestamp? = null,
)

@Serializable
@Entity(tableName = "template_item", primaryKeys = ["template_id", "position"])
data class TemplateItem(
    @SerialName("template_id") @ColumnInfo("template_id") val templateId: String,
    val position: Int,
    val name: String,
    val quantity: Double? = null,
    val unit: String? = null,
)

data class TemplateWithItems(
    @Embedded val template: Template,
    @Relation(parentColumn = "id", entityColumn = "template_id") val rows: List<TemplateItem>,
) {
    val items get() = rows.sortedBy { it.position }
}

/** Eine geplante Mahlzeit. Ein Tag hat beliebig viele. */
@Serializable
@Entity(tableName = "meal")
data class Meal(
    @PrimaryKey val id: String,
    /** "2026-12-30", in der Zeitzone des Geräts. */
    val day: String,
    /** Kennung aus [app.hamstern.domain.Slot] oder leer. */
    val slot: String? = null,
    val name: String,
    /** Für so viele Personen gelten die Mengen. */
    val servings: Int,
    @SerialName("created_by") @ColumnInfo("created_by") val createdBy: String?,
    @SerialName("created_at") @ColumnInfo("created_at") val createdAt: Timestamp,
    @SerialName("updated_at") @ColumnInfo("updated_at") val updatedAt: Timestamp,
    @SerialName("deleted_at") @ColumnInfo("deleted_at") val deletedAt: Timestamp? = null,
)

@Serializable
@Entity(tableName = "meal_item", primaryKeys = ["meal_id", "position"], indices = [Index("item_id")])
data class MealItem(
    @SerialName("meal_id") @ColumnInfo("meal_id") val mealId: String,
    val position: Int,
    val name: String,
    val quantity: Double? = null,
    val unit: String? = null,
    /** Artikel auf der Einkaufsliste. Brauchen mehrere Mahlzeiten dasselbe, zeigen sie auf denselben. */
    @SerialName("item_id") @ColumnInfo("item_id") val itemId: String? = null,
    /** Der Artikel steht nur wegen des Planers auf der Liste und darf mit der letzten Mahlzeit verschwinden. */
    @SerialName("item_created") @ColumnInfo("item_created") val itemCreated: Boolean = false,
    /** Ist schon da und muss nicht gekauft werden. */
    @SerialName("at_home") @ColumnInfo("at_home") val atHome: Boolean = false,
)

data class MealWithItems(
    @Embedded val meal: Meal,
    @Relation(parentColumn = "id", entityColumn = "meal_id") val rows: List<MealItem>,
) {
    val items get() = rows.sortedBy { it.position }
}

/** Jemand hat Schulden aus der Abrechnung beglichen. */
@Serializable
@Entity(tableName = "payment")
data class Payment(
    @PrimaryKey val id: String,
    @SerialName("from_person_id") @ColumnInfo("from_person_id") val fromPersonId: String,
    @SerialName("to_person_id") @ColumnInfo("to_person_id") val toPersonId: String,
    @SerialName("amount_cents") @ColumnInfo("amount_cents") val amountCents: Int,
    @SerialName("paid_at") @ColumnInfo("paid_at") val paidAt: Timestamp,
    @SerialName("updated_at") @ColumnInfo("updated_at") val updatedAt: Timestamp,
    @SerialName("deleted_at") @ColumnInfo("deleted_at") val deletedAt: Timestamp? = null,
)
