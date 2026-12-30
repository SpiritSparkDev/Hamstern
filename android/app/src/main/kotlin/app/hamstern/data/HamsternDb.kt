package app.hamstern.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.TypeConverters
import androidx.room.Upsert
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

@Database(
    version = 8,
    entities = [
        Person::class, Household::class, HouseholdMember::class,
        Category::class, Chain::class, ChainCategory::class, Product::class, Barcode::class,
        ShoppingList::class, Item::class, ItemChain::class, ItemRequester::class,
        Store::class, StoreZone::class, Walk::class, WalkEvent::class,
        StoreLayout::class, LayoutZone::class, Receipt::class, Price::class,
        ShoppingTrip::class, Template::class, TemplateItem::class, Payment::class,
        Meal::class, MealItem::class,
    ],
)
@TypeConverters(Converters::class)
abstract class HamsternDb : RoomDatabase() {
    abstract fun dao(): HamsternDao
    abstract fun transferDao(): TransferDao

    companion object {
        fun open(context: Context): HamsternDb =
            Room.databaseBuilder(context, HamsternDb::class.java, "hamstern.db").addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8).build()

        /** Gerichte-Planer. */
        private val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE meal (id TEXT NOT NULL PRIMARY KEY, day TEXT NOT NULL, slot TEXT, name TEXT NOT NULL, servings INTEGER NOT NULL, " +
                        "created_by TEXT, created_at INTEGER NOT NULL, updated_at INTEGER NOT NULL, deleted_at INTEGER)",
                )
                db.execSQL(
                    "CREATE TABLE meal_item (meal_id TEXT NOT NULL, position INTEGER NOT NULL, name TEXT NOT NULL, quantity REAL, unit TEXT, item_id TEXT, " +
                        "item_created INTEGER NOT NULL, at_home INTEGER NOT NULL, PRIMARY KEY(meal_id, position))",
                )
                db.execSQL("CREATE INDEX index_meal_item_item_id ON meal_item (item_id)")
            }
        }

        /** Icon und Farbe für eigene Artikel. */
        private val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE product ADD COLUMN color INTEGER")
                db.execSQL("ALTER TABLE item ADD COLUMN icon TEXT")
                db.execSQL("ALTER TABLE item ADD COLUMN color INTEGER")
            }
        }

        /** Link am Artikel. */
        private val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) = db.execSQL("ALTER TABLE item ADD COLUMN url TEXT")
        }

        /** Laufende Einkäufe, Vorlagen und Abrechnung. */
        private val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE receipt ADD COLUMN other_cents INTEGER NOT NULL DEFAULT 0")
                db.execSQL(
                    "CREATE TABLE shopping_trip (id TEXT NOT NULL PRIMARY KEY, person_id TEXT, chain_id TEXT, store_id TEXT, started_at INTEGER NOT NULL, " +
                        "ended_at INTEGER, updated_at INTEGER NOT NULL, deleted_at INTEGER)",
                )
                db.execSQL(
                    "CREATE TABLE template (id TEXT NOT NULL PRIMARY KEY, name TEXT NOT NULL, servings INTEGER NOT NULL, visibility TEXT NOT NULL, " +
                        "created_by TEXT, updated_at INTEGER NOT NULL, deleted_at INTEGER)",
                )
                db.execSQL(
                    "CREATE TABLE template_item (template_id TEXT NOT NULL, position INTEGER NOT NULL, name TEXT NOT NULL, quantity REAL, unit TEXT, " +
                        "PRIMARY KEY(template_id, position))",
                )
                db.execSQL(
                    "CREATE TABLE payment (id TEXT NOT NULL PRIMARY KEY, from_person_id TEXT NOT NULL, to_person_id TEXT NOT NULL, amount_cents INTEGER NOT NULL, " +
                        "paid_at INTEGER NOT NULL, updated_at INTEGER NOT NULL, deleted_at INTEGER)",
                )
            }
        }

        /** Kassenzettel und Preise. */
        private val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE receipt (id TEXT NOT NULL PRIMARY KEY, person_id TEXT, chain_id TEXT, store_id TEXT, purchased_at INTEGER NOT NULL, " +
                        "total_cents INTEGER, source TEXT NOT NULL, updated_at INTEGER NOT NULL, deleted_at INTEGER)",
                )
                db.execSQL(
                    "CREATE TABLE price (id TEXT NOT NULL PRIMARY KEY, chain_id TEXT, store_id TEXT, product_id TEXT, name TEXT NOT NULL, item_id TEXT, " +
                        "receipt_id TEXT, raw_text TEXT, amount_cents INTEGER NOT NULL, quantity REAL NOT NULL, unit TEXT, observed_at INTEGER NOT NULL, " +
                        "added_by TEXT, updated_at INTEGER NOT NULL, deleted_at INTEGER)",
                )
                db.execSQL("CREATE INDEX index_price_chain_id ON price (chain_id)")
            }
        }

        private val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE item ADD COLUMN checked_chain_id TEXT")
                db.execSQL("UPDATE item SET checked_chain_id = (SELECT chain_id FROM store WHERE store.id = item.checked_store_id)")
            }
        }

        /** Topf für noch nicht verteilte Artikel. */
        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) =
                db.execSQL("ALTER TABLE shopping_list ADD COLUMN is_inbox INTEGER NOT NULL DEFAULT 0")
        }
    }
}

@Dao
interface HamsternDao {
    /** Auch gelöschte Artikel zählen, solange sie gekauft wurden. */
    @Query(
        """
        SELECT i.name, i.product_id, i.category_id, c.chain_id FROM item i JOIN item_chain c ON c.item_id = i.id WHERE i.deleted_at IS NULL OR i.checked = 1
        UNION SELECT name, product_id, category_id, checked_chain_id AS chain_id FROM item WHERE checked_chain_id IS NOT NULL
        UNION SELECT p.name, p.product_id, x.category_id, p.chain_id FROM price p LEFT JOIN product x ON x.id = p.product_id
            WHERE p.chain_id IS NOT NULL AND p.deleted_at IS NULL
        """,
    )
    fun knownOffers(): Flow<List<KnownOffer>>

    // Beobachten: nur nicht gelöschte Zeilen
    @Query("SELECT * FROM person WHERE deleted_at IS NULL ORDER BY name COLLATE NOCASE") fun persons(): Flow<List<Person>>
    @Query("SELECT * FROM household WHERE deleted_at IS NULL ORDER BY id LIMIT 1") suspend fun household(): Household?
    @Query("SELECT * FROM category WHERE deleted_at IS NULL ORDER BY position") fun categories(): Flow<List<Category>>
    @Transaction @Query("SELECT * FROM chain WHERE deleted_at IS NULL ORDER BY name COLLATE NOCASE") fun chains(): Flow<List<ChainWithCategories>>
    @Query("SELECT * FROM product WHERE deleted_at IS NULL") fun products(): Flow<List<Product>>
    @Query("SELECT * FROM shopping_list WHERE deleted_at IS NULL ORDER BY created_at") fun lists(): Flow<List<ShoppingList>>
    @Transaction @Query("SELECT * FROM item WHERE deleted_at IS NULL ORDER BY created_at") fun items(): Flow<List<ItemWithRefs>>
    @Query("SELECT * FROM store WHERE deleted_at IS NULL ORDER BY name COLLATE NOCASE") fun stores(): Flow<List<Store>>
    @Query("SELECT * FROM store_zone WHERE deleted_at IS NULL") fun zones(): Flow<List<StoreZone>>
    @Query("SELECT * FROM walk WHERE deleted_at IS NULL ORDER BY started_at") fun walks(): Flow<List<Walk>>
    @Query("SELECT * FROM walk_event ORDER BY at") fun walkEvents(): Flow<List<WalkEvent>>
    @Query("SELECT * FROM store_layout WHERE deleted_at IS NULL") fun layouts(): Flow<List<StoreLayout>>
    @Query("SELECT * FROM layout_zone ORDER BY position") fun layoutZones(): Flow<List<LayoutZone>>

    // Einzelabfragen
    @Query("SELECT * FROM price WHERE deleted_at IS NULL ORDER BY observed_at") fun prices(): Flow<List<Price>>
    @Query("SELECT * FROM receipt WHERE deleted_at IS NULL ORDER BY purchased_at DESC") fun receipts(): Flow<List<Receipt>>
    @Query("SELECT * FROM receipt WHERE id = :id") suspend fun receipt(id: String): Receipt?
    @Query("SELECT * FROM price WHERE receipt_id = :receiptId") suspend fun pricesOf(receiptId: String): List<Price>
    @Query("SELECT * FROM shopping_trip WHERE ended_at IS NULL AND deleted_at IS NULL ORDER BY started_at DESC") fun openTrips(): Flow<List<ShoppingTrip>>
    @Query("SELECT * FROM shopping_trip WHERE id = :id") suspend fun trip(id: String): ShoppingTrip?
    @Transaction
    @Query("SELECT * FROM template WHERE deleted_at IS NULL ORDER BY name COLLATE NOCASE") fun templates(): Flow<List<TemplateWithItems>>
    @Query("SELECT * FROM template WHERE id = :id") suspend fun template(id: String): Template?
    @Transaction
    @Query("SELECT * FROM meal WHERE deleted_at IS NULL ORDER BY created_at, id") fun meals(): Flow<List<MealWithItems>>
    @Transaction
    @Query("SELECT * FROM meal WHERE id = :id") suspend fun meal(id: String): MealWithItems?
    @Query("SELECT i.* FROM meal_item i JOIN meal m ON m.id = i.meal_id WHERE i.item_id = :itemId AND i.at_home = 0 AND m.deleted_at IS NULL ORDER BY m.day, i.meal_id, i.position")
    suspend fun needsOf(itemId: String): List<MealItem>
    @Query("SELECT * FROM payment WHERE deleted_at IS NULL ORDER BY paid_at DESC") fun payments(): Flow<List<Payment>>
    @Query("SELECT * FROM household_member") fun members(): Flow<List<HouseholdMember>>
    @Query("SELECT * FROM payment WHERE id = :id") suspend fun payment(id: String): Payment?
    // Auch von gelöschten Artikeln: Wer sie wollte, zählt für die Abrechnung weiter.
    @Query("SELECT * FROM item_requester") fun requesters(): Flow<List<ItemRequester>>
    @Query("SELECT i.id FROM item i JOIN shopping_list l ON l.id = i.list_id WHERE l.visibility = 'private'") fun privateItems(): Flow<List<String>>
    @Query("SELECT * FROM price WHERE id = :id") suspend fun price(id: String): Price?
    @Query("SELECT COUNT(*) FROM receipt WHERE deleted_at IS NULL AND purchased_at = :at AND total_cents = :total AND chain_id IS :chainId")
    suspend fun countReceipts(chainId: String?, at: java.time.Instant, total: Int): Int
    @Query("SELECT * FROM person WHERE id = :id") suspend fun person(id: String): Person?
    @Query("SELECT * FROM shopping_list WHERE id = :id") suspend fun list(id: String): ShoppingList?
    @Query("SELECT * FROM shopping_list WHERE is_inbox = 1 AND deleted_at IS NULL ORDER BY created_at, id") suspend fun inboxes(): List<ShoppingList>
    @Query("SELECT * FROM item WHERE checked = 0 AND deleted_at IS NULL ORDER BY created_at") suspend fun openItems(): List<Item>
    @Query("SELECT i.* FROM item i JOIN item_chain c ON c.item_id = i.id WHERE c.chain_id = :chainId AND i.checked = 0 AND i.deleted_at IS NULL")
    suspend fun openItemsAt(chainId: String): List<Item>
    @Query("SELECT * FROM item WHERE list_id = :listId") suspend fun itemsOn(listId: String): List<Item>
    @Query("SELECT * FROM shopping_list WHERE default_chain_id = :chainId AND visibility = 'household' AND deleted_at IS NULL ORDER BY created_at LIMIT 1")
    suspend fun listForChain(chainId: String): ShoppingList?
    @Query("SELECT chain_id FROM item_chain WHERE item_id = :itemId") suspend fun chainsOf(itemId: String): List<String>
    @Query("SELECT * FROM item WHERE id = :id") suspend fun item(id: String): Item?
    @Query("SELECT * FROM item WHERE list_id = :listId AND deleted_at IS NULL") suspend fun itemsOf(listId: String): List<Item>
    @Query("SELECT * FROM store WHERE id = :id") suspend fun store(id: String): Store?
    @Query("SELECT * FROM chain WHERE id = :id") suspend fun chain(id: String): Chain?
    @Query("SELECT * FROM store_zone WHERE store_id = :storeId AND deleted_at IS NULL") suspend fun zonesOf(storeId: String): List<StoreZone>
    @Query("SELECT * FROM walk WHERE ended_at IS NULL AND deleted_at IS NULL") suspend fun openWalks(): List<Walk>
    @Query("SELECT * FROM walk_event WHERE walk_id = :walkId ORDER BY at") suspend fun eventsOf(walkId: String): List<WalkEvent>
    @Query("SELECT * FROM store_layout WHERE store_id = :storeId AND deleted_at IS NULL AND (owner_id IS NULL OR owner_id = :ownerId) LIMIT 1") suspend fun layoutOf(storeId: String, ownerId: String?): StoreLayout?
    @Query("SELECT p.* FROM product p JOIN barcode b ON b.product_id = p.id WHERE b.ean = :ean AND b.deleted_at IS NULL AND p.deleted_at IS NULL")
    suspend fun productForBarcode(ean: String): Product?
    @Query("SELECT b.ean, p.name, b.updated_at FROM barcode b JOIN product p ON p.id = b.product_id WHERE b.deleted_at IS NULL AND p.deleted_at IS NULL ORDER BY b.updated_at, b.ean")
    fun knownBarcodes(): Flow<List<KnownBarcode>>
    @Query("SELECT * FROM barcode WHERE ean = :ean") suspend fun barcode(ean: String): Barcode?

    @Upsert suspend fun put(row: Person)
    @Upsert suspend fun put(row: Household)
    @Upsert suspend fun put(row: HouseholdMember)
    @Upsert suspend fun put(row: Chain)
    @Upsert suspend fun put(row: Product)
    @Upsert suspend fun put(row: Barcode)
    @Upsert suspend fun put(row: ShoppingList)
    @Upsert suspend fun put(row: Item)
    @Upsert suspend fun put(row: Store)
    @Upsert suspend fun put(row: StoreZone)
    @Upsert suspend fun put(row: Walk)
    @Upsert suspend fun put(row: WalkEvent)
    @Upsert suspend fun put(row: StoreLayout)
    @Upsert suspend fun put(row: Receipt)
    @Upsert suspend fun put(row: Price)
    @Upsert suspend fun put(row: ShoppingTrip)
    @Upsert suspend fun put(row: Template)
    @Upsert suspend fun put(row: Payment)
    @Upsert suspend fun put(row: Meal)
    @Insert suspend fun insertMealItems(rows: List<MealItem>)
    @Query("DELETE FROM meal_item WHERE meal_id = :mealId") suspend fun clearMealItems(mealId: String)
    @Insert suspend fun insertTemplateItems(rows: List<TemplateItem>)
    @Query("DELETE FROM template_item WHERE template_id = :templateId") suspend fun clearTemplateItems(templateId: String)
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun seedTemplate(row: Template): Long

    @Insert suspend fun insertChainCategories(rows: List<ChainCategory>)
    @Query("DELETE FROM chain_category WHERE chain_id = :chainId") suspend fun clearChainCategories(chainId: String)
    @Insert suspend fun insertItemChains(rows: List<ItemChain>)
    @Query("DELETE FROM item_chain WHERE item_id = :itemId") suspend fun clearItemChains(itemId: String)
    @Insert suspend fun insertItemRequesters(rows: List<ItemRequester>)
    @Query("DELETE FROM item_requester WHERE item_id = :itemId") suspend fun clearItemRequesters(itemId: String)
    @Query("DELETE FROM walk_event WHERE walk_id = :walkId AND item_id = :itemId") suspend fun removeWalkItem(walkId: String, itemId: String)
    @Query("DELETE FROM walk_event WHERE walk_id = :walkId") suspend fun clearWalkEvents(walkId: String)
    @Insert suspend fun insertLayoutZones(rows: List<LayoutZone>)
    @Query("DELETE FROM layout_zone WHERE layout_id = :layoutId") suspend fun clearLayoutZones(layoutId: String)

    // Startdaten: vorhandene Zeilen nie überschreiben
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun seedCategories(rows: List<Category>)
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun seedChain(row: Chain): Long
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun seedProducts(rows: List<Product>)
}

/** Ganze Tabellen lesen und schreiben, für Export, Import und später den Abgleich mit dem Server. */
@Dao
interface TransferDao {
    @Query("SELECT * FROM person") suspend fun persons(): List<Person>
    @Query("SELECT * FROM household") suspend fun households(): List<Household>
    @Query("SELECT * FROM household_member") suspend fun householdMembers(): List<HouseholdMember>
    @Query("SELECT * FROM category ORDER BY level, position") suspend fun categories(): List<Category>
    @Query("SELECT * FROM chain") suspend fun chains(): List<Chain>
    @Query("SELECT * FROM chain_category") suspend fun chainCategories(): List<ChainCategory>
    @Query("SELECT * FROM product") suspend fun products(): List<Product>
    @Query("SELECT * FROM barcode") suspend fun barcodes(): List<Barcode>
    @Query("SELECT * FROM shopping_list") suspend fun lists(): List<ShoppingList>
    @Query("SELECT * FROM item") suspend fun items(): List<Item>
    @Query("SELECT * FROM item_chain") suspend fun itemChains(): List<ItemChain>
    @Query("SELECT * FROM item_requester") suspend fun itemRequesters(): List<ItemRequester>
    @Query("SELECT * FROM store") suspend fun stores(): List<Store>
    @Query("SELECT * FROM store_zone") suspend fun zones(): List<StoreZone>
    @Query("SELECT * FROM walk") suspend fun walks(): List<Walk>
    @Query("SELECT * FROM walk_event") suspend fun walkEvents(): List<WalkEvent>
    @Query("SELECT * FROM store_layout") suspend fun layouts(): List<StoreLayout>
    @Query("SELECT * FROM layout_zone") suspend fun layoutZones(): List<LayoutZone>

    @Query("SELECT * FROM receipt") suspend fun receipts(): List<Receipt>
    @Query("SELECT * FROM price") suspend fun prices(): List<Price>
    @Query("SELECT * FROM shopping_trip") suspend fun trips(): List<ShoppingTrip>
    @Query("SELECT * FROM template") suspend fun templates(): List<Template>
    @Query("SELECT * FROM template_item") suspend fun templateItems(): List<TemplateItem>
    @Query("SELECT * FROM payment") suspend fun payments(): List<Payment>
    @Query("SELECT * FROM meal") suspend fun meals(): List<Meal>
    @Query("SELECT * FROM meal_item") suspend fun mealItems(): List<MealItem>
    @Upsert suspend fun putPersons(rows: List<Person>)
    @Upsert suspend fun putHouseholds(rows: List<Household>)
    @Upsert suspend fun putHouseholdMembers(rows: List<HouseholdMember>)
    @Upsert suspend fun putCategories(rows: List<Category>)
    @Upsert suspend fun putChains(rows: List<Chain>)
    @Upsert suspend fun putChainCategories(rows: List<ChainCategory>)
    @Upsert suspend fun putProducts(rows: List<Product>)
    @Upsert suspend fun putBarcodes(rows: List<Barcode>)
    @Upsert suspend fun putLists(rows: List<ShoppingList>)
    @Upsert suspend fun putItems(rows: List<Item>)
    @Upsert suspend fun putItemChains(rows: List<ItemChain>)
    @Upsert suspend fun putItemRequesters(rows: List<ItemRequester>)
    @Upsert suspend fun putStores(rows: List<Store>)
    @Upsert suspend fun putZones(rows: List<StoreZone>)
    @Upsert suspend fun putWalks(rows: List<Walk>)
    @Upsert suspend fun putWalkEvents(rows: List<WalkEvent>)
    @Upsert suspend fun putTrips(rows: List<ShoppingTrip>)
    @Upsert suspend fun putTemplates(rows: List<Template>)
    @Upsert suspend fun putTemplateItems(rows: List<TemplateItem>)
    @Upsert suspend fun putMeals(rows: List<Meal>)
    @Upsert suspend fun putMealItems(rows: List<MealItem>)
    @Upsert suspend fun putPayments(rows: List<Payment>)
    @Upsert suspend fun putReceipts(rows: List<Receipt>)
    @Upsert suspend fun putPrices(rows: List<Price>)
    @Upsert suspend fun putLayouts(rows: List<StoreLayout>)
    @Upsert suspend fun putLayoutZones(rows: List<LayoutZone>)
}
