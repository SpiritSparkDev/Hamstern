package app.hamstern.server.assistants

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.text.Normalizer
import java.util.Locale
import java.util.UUID

/*
 * Namen vergleichen und Kategorien raten wie in der App (android/.../domain/Text.kt). Beide Seiten müssen zum selben
 * Ergebnis kommen, sonst stünde "Milch" vom Assistenten doppelt neben "Milch" vom Handy.
 */

/** Vergleichsform: klein, ohne Umlaute und Akzente, Sonderzeichen als Leerzeichen. */
fun normalize(text: String): String {
    val folded = text.trim().lowercase(Locale.GERMAN).replace("ß", "ss")
    return Normalizer.normalize(folded, Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "").replace(Regex("[^a-z0-9]+"), " ").trim()
}

private val UNITS = mapOf(
    "g" to "g", "gramm" to "g", "kg" to "kg", "kilo" to "kg", "kilogramm" to "kg", "ml" to "ml", "milliliter" to "ml", "l" to "l", "liter" to "l",
    "stück" to "Stück", "stk" to "Stück", "packung" to "Packung", "packungen" to "Packung", "pck" to "Packung", "pack" to "Packung",
    "dose" to "Dose", "dosen" to "Dose", "flasche" to "Flasche", "flaschen" to "Flasche", "glas" to "Glas", "gläser" to "Glas",
    "kiste" to "Kiste", "kisten" to "Kiste", "kasten" to "Kasten", "kästen" to "Kasten", "beutel" to "Beutel", "becher" to "Becher",
    "bund" to "Bund", "tüte" to "Tüte", "tüten" to "Tüte", "rolle" to "Rolle", "rollen" to "Rolle", "tafel" to "Tafel", "tafeln" to "Tafel",
)

/** Schreibweise der App, Unbekanntes bleibt, wie es ist. */
fun normalizeUnit(unit: String): String = UNITS[unit.lowercase(Locale.GERMAN).trimEnd('.')] ?: unit

/** [stored]: steht in den Daten des Haushalts. Sonst ist es nur aus dem Startkatalog bekannt, und kein Artikel darf darauf verweisen. */
class KnownProduct(val id: UUID, val name: String, val categoryId: UUID?, val own: Boolean, val stored: Boolean = true, val icon: String? = null, val color: Int? = null)

/** Die Produkte aus dem Startkatalog. Geräte schicken davon nur mit, was benutzt oder geändert ist. */
val START_PRODUCTS: List<KnownProduct> by lazy {
    val text = KnownProduct::class.java.getResource("/web/catalog.json")!!.readText()
    Json.parseToJsonElement(text).jsonObject.getValue("product").jsonArray.map { it.jsonObject }.map { row ->
        fun field(name: String) = row.getValue(name).jsonPrimitive.content
        KnownProduct(UUID.fromString(field("id")), field("name"), UUID.fromString(field("category_id")), own = false, stored = false)
    }
}

/** Ein Laden aus dem Startkatalog mit den Bereichen, die er führt. */
class StartChain(val id: UUID, val name: String, val color: Int, val updatedAt: String, val categoryIds: List<UUID>)

val START_CHAINS: List<StartChain> by lazy {
    val root = Json.parseToJsonElement(KnownProduct::class.java.getResource("/web/catalog.json")!!.readText()).jsonObject
    fun rows(table: String) = root.getValue(table).jsonArray.map { row -> row.jsonObject.mapValues { it.value.jsonPrimitive.content } }
    val areas = rows("chain_category").groupBy({ it.getValue("chain_id") }, { UUID.fromString(it.getValue("category_id")) })
    rows("chain").map { StartChain(UUID.fromString(it.getValue("id")), it.getValue("name"), it.getValue("color").toInt(), it.getValue("updated_at"), areas[it.getValue("id")].orEmpty()) }
}

/** Was die Läden aus dem Startkatalog führen, angenommenes eingeschlossen: Kennung der Kette, dazu die Vergleichsformen der Namen. */
class Assortments(val byChain: Map<UUID, Set<String>>, private val aliases: Map<String, List<String>>) {
    /** Ketten, die einen Artikel führen. Leer bei Unbekanntem. */
    fun carriers(name: String): Set<UUID> {
        val key = normalize(name)
        val names = if (byChain.values.any { key in it }) listOf(key) else otherNames(key, aliases)
        return byChain.filterValues { stock -> names.any { it in stock } }.keys
    }
}

val START_ASSORTMENTS: Assortments by lazy {
    val root = Json.parseToJsonElement(KnownProduct::class.java.getResource("/web/sortiment.json")!!.readText()).jsonObject
    fun JsonElement.names() = jsonArray.map { normalize(it.jsonPrimitive.content) }
    Assortments(
        root.getValue("chains").jsonArray.map { it.jsonObject }.associate { shop ->
            UUID.fromString(shop.getValue("chain_id").jsonPrimitive.content) to (shop.getValue("found").names() + shop.getValue("assumed").names()).toSet()
        },
        root.getValue("aliases").jsonObject.entries.associate { (name, names) -> normalize(name) to names.names() },
    )
}

/**
 * Unter welchen Vergleichsformen ein Artikel im Sortiment stehen kann, wenn er dort nicht genau so heißt: laut [aliases]
 * ("Klopapier" ist Toilettenpapier), sonst als Einzahl oder Mehrzahl. Gleich in js/text.js der Webseite und domain/Text.kt der App.
 */
fun otherNames(key: String, aliases: Map<String, List<String>>): List<String> = aliases[key] ?: run {
    val ends = listOf("n", "en", "e", "s")
    (ends.map { key + it } + ends.filter(key::endsWith).map(key::removeSuffix)).filter { minOf(it.length, key.length) >= 4 }
}

class ProductIndex(products: List<KnownProduct>) {
    private val byKey = products.sortedByDescending { it.own }.map { normalize(it.name) to it }.distinctBy { it.first }

    fun exact(name: String): KnownProduct? = normalize(name).let { key -> byKey.firstOrNull { it.first == key }?.second }

    /** Deutsche Zusammensetzungen tragen die Bedeutung hinten ("Dinkelmehl" ist Mehl), deshalb zählt der längste passende Wortschluss. */
    fun guess(name: String): KnownProduct? {
        exact(name)?.let { return it }
        val words = normalize(name).split(' ')
        return byKey.filter { (key, _) -> key.length >= 3 && words.any { it == key || (key.length >= 4 && it.endsWith(key)) } }.maxByOrNull { it.first.length }?.second
    }
}
