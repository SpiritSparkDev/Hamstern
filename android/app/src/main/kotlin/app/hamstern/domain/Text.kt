package app.hamstern.domain

import app.hamstern.data.Product
import java.util.Locale

/** Vergleichsform: klein, ohne Umlaute und Akzente, Sonderzeichen als Leerzeichen. */
fun normalize(text: String): String {
    val folded = text.trim().lowercase(Locale.GERMAN).replace("ß", "ss")
    return java.text.Normalizer.normalize(folded, java.text.Normalizer.Form.NFD)
        .replace(Regex("\\p{M}+"), "")
        .replace(Regex("[^a-z0-9]+"), " ")
        .trim()
}

data class ParsedEntry(val name: String, val quantity: Double?, val unit: String?)

private val UNITS = mapOf(
    "g" to "g", "gramm" to "g", "kg" to "kg", "kilo" to "kg", "ml" to "ml", "l" to "l", "liter" to "l",
    "stück" to "Stück", "stk" to "Stück", "packung" to "Packung", "packungen" to "Packung", "pck" to "Packung",
    "pack" to "Packung", "dose" to "Dose", "dosen" to "Dose", "flasche" to "Flasche", "flaschen" to "Flasche",
    "glas" to "Glas", "gläser" to "Glas", "kiste" to "Kiste", "kisten" to "Kiste", "kasten" to "Kasten",
    "kästen" to "Kasten", "beutel" to "Beutel", "becher" to "Becher", "bund" to "Bund", "tüte" to "Tüte",
    "tüten" to "Tüte", "rolle" to "Rolle", "rollen" to "Rolle", "tafel" to "Tafel", "tafeln" to "Tafel",
)

/** Einheiten für die Auswahl im Artikel-Formular. */
val UNIT_CHOICES = listOf("Stück", "Packung", "g", "kg", "ml", "l", "Flasche", "Dose", "Glas", "Becher", "Beutel", "Bund", "Kasten")

private val LEADING = Regex("""^(\d{1,4}(?:[.,]\d{1,3})?)\s*(x\s+|×\s*)?(.+)$""", RegexOption.IGNORE_CASE)
private val TRAILING = Regex("""^(.+?)\s+(\d{1,4}(?:[.,]\d{1,3})?)\s*(x|×|[a-zäöüß]+)?$""", RegexOption.IGNORE_CASE)

/** Versteht "2 Milch", "2x Milch", "500g Mehl", "1,5 l Cola", "3 Dosen Mais" und "Milch 2x". */
fun parseEntry(input: String): ParsedEntry {
    val text = input.trim().replace(Regex("\\s+"), " ")
    LEADING.matchEntire(text)?.let { m ->
        val quantity = m.groupValues[1].toQuantity()
        val rest = m.groupValues[3]
        val word = rest.substringBefore(' ')
        val unit = UNITS[word.lowercase(Locale.GERMAN).trimEnd('.')]
        val name = if (unit != null) rest.substringAfter(' ', "").trim() else rest
        // "7up" ist ein Name, "500g Mehl" und "2 Milch" sind Mengen.
        val separated = unit != null || m.groupValues[2].isNotEmpty() || text.getOrNull(m.groupValues[1].length) == ' '
        if (separated && name.isNotEmpty() && quantity > 0) return ParsedEntry(name, quantity, unit)
    }
    TRAILING.matchEntire(text)?.let { m ->
        val quantity = m.groupValues[2].toQuantity()
        val suffix = m.groupValues[3].lowercase(Locale.GERMAN)
        val unit = UNITS[suffix]
        // Eine nackte Zahl am Ende gehört eher zum Namen ("Vitamin B 12").
        if (quantity > 0 && (unit != null || suffix == "x" || suffix == "×")) {
            return ParsedEntry(m.groupValues[1], quantity, unit)
        }
    }
    return ParsedEntry(text, null, null)
}

private fun String.toQuantity() = replace(',', '.').toDouble()

/** Höchstens drei Nachkommastellen, so genau speichert auch der Server. */
fun parseQuantity(text: String): Double? = text.trim().replace(',', '.').toDoubleOrNull()
    ?.takeIf { it.isFinite() }?.let { Math.round(it * 1000) / 1000.0 }?.takeIf { it > 0 && it < 100_000 }

fun formatNumber(value: Double): String =
    if (value % 1.0 == 0.0) value.toLong().toString()
    else java.math.BigDecimal.valueOf(value).setScale(3, java.math.RoundingMode.HALF_UP).stripTrailingZeros().toPlainString().replace('.', ',')

private val PLURALS = mapOf(
    "Packung" to "Packungen", "Dose" to "Dosen", "Flasche" to "Flaschen", "Glas" to "Gläser",
    "Kiste" to "Kisten", "Kasten" to "Kästen", "Tüte" to "Tüten", "Rolle" to "Rollen", "Tafel" to "Tafeln",
)

fun formatQuantity(quantity: Double?, unit: String?): String? = when {
    quantity == null -> unit
    unit == null -> "${formatNumber(quantity)}×"
    else -> "${formatNumber(quantity)} ${if (quantity > 1) PLURALS[unit] ?: unit else unit}"
}

/** Produktsuche und Kategorie-Vorschlag über alle bekannten Produkte. */
class ProductIndex(products: List<Product>, private val usage: Map<String, Int> = emptyMap()) {
    private class Entry(val product: Product, val key: String)

    // Eigene Produkte schlagen gleichnamige aus dem Startkatalog.
    private val entries = products.sortedBy { it.createdBy == null }
        .map { Entry(it, normalize(it.name)) }
        .distinctBy { it.key }
    private val byKey = entries.associateBy { it.key }

    fun exact(name: String): Product? = byKey[normalize(name)]?.product

    fun search(query: String, limit: Int = 8): List<Product> {
        val q = normalize(query)
        if (q.isEmpty()) return emptyList()
        return entries.mapNotNull { e ->
            val rank = when {
                e.key == q -> 0
                e.key.startsWith(q) -> 1
                e.key.contains(" $q") -> 2
                q.length >= 3 && e.key.contains(q) -> 3
                else -> return@mapNotNull null
            }
            e to rank
        }.sortedWith(
            compareBy<Pair<Entry, Int>>({ it.second }, { -(usage[it.first.key] ?: 0) }, { it.first.key.length }, { it.first.key }),
        ).take(limit).map { it.first.product }
    }

    /**
     * Bestes bekanntes Produkt für freien Text. Deutsche Zusammensetzungen tragen die Bedeutung
     * hinten ("Dinkelmehl" ist Mehl), deshalb zählt der längste passende Wortschluss.
     */
    fun guess(name: String): Product? {
        exact(name)?.let { return it }
        val words = normalize(name).split(' ')
        return entries.filter { e -> e.key.length >= 3 && words.any { it == e.key || (e.key.length >= 4 && it.endsWith(e.key)) } }
            .maxByOrNull { it.key.length }?.product
    }
}

// Kommas in Zahlen ("1,5 l") trennen nicht.
private val SEPARATORS = Regex("""\s*(?:(?<!\d),|,(?!\d)|[;\n]|\s+und\s+(?=\d))\s*""", RegexOption.IGNORE_CASE)

/** Teilt "2 l Milch, 6 Eier und 3 Zwiebeln" in einzelne Einträge. "Salz und Pfeffer" bleibt zusammen. */
fun splitEntries(input: String): List<String> = input.split(SEPARATORS).map { it.trim() }.filter { it.isNotEmpty() }

/** Der Teil, an dem gerade geschrieben wird. */
fun lastEntry(input: String): String = input.substring(SEPARATORS.findAll(input).lastOrNull()?.range?.last?.plus(1) ?: 0)

/**
 * Unter welchen Vergleichsformen ein Artikel im Sortiment stehen kann, wenn er dort nicht genau so heißt: laut [aliases]
 * ("Klopapier" ist Toilettenpapier), sonst als Einzahl oder Mehrzahl. Gleich in js/text.js der Webseite und Text.kt des Servers.
 */
fun otherNames(key: String, aliases: Map<String, List<String>>): List<String> = aliases[key] ?: run {
    val ends = listOf("n", "en", "e", "s")
    (ends.map { key + it } + ends.filter(key::endsWith).map(key::removeSuffix)).filter { minOf(it.length, key.length) >= 4 }
}
