package app.hamstern.domain

import app.hamstern.data.Item
import app.hamstern.data.Price
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/** Geschätzter Preis eines Artikels. */
data class Estimate(val cents: Int, val price: Price)

/** Voraussichtliche Kosten mehrerer Artikel. */
data class Costs(val cents: Int, val known: Int, val unknown: Int) {
    val text: String?
        get() = if (known == 0) null
        else "ca. ${formatCents(cents)}" + if (unknown > 0) ", $unknown ohne Preis" else ""
}

/** Alle bekannten Preise. Schätzt, was ein Artikel in einem Laden kostet. */
class PriceBook(val all: List<Price>) {
    // Neueste zuerst
    private val sorted = all.sortedByDescending { it.observedAt }
    private val byName = sorted.groupBy { normalize(it.name) }
    private val byProduct = sorted.filter { it.productId != null }.groupBy { it.productId!! }

    fun history(productId: String?, name: String): List<Price> =
        (productId?.let { byProduct[it] }.orEmpty() + byName[normalize(name)].orEmpty()).distinctBy { it.id }.sortedByDescending { it.observedAt }

    fun ofChain(chainId: String): List<Price> = sorted.filter { it.chainId == chainId }

    /** Preis aus derselben Filiale vor derselben Kette vor irgendwo, jeweils der neueste. */
    fun estimate(item: Item, chainId: String?, storeId: String? = null): Estimate? {
        val best = history(item.productId, item.name).sortedBy {
            when {
                storeId != null && it.storeId == storeId -> 0
                chainId != null && it.chainId == chainId -> 1
                else -> 2
            }
        }
        return best.firstNotNullOfOrNull { p -> scale(p, item.quantity, item.unit)?.let { Estimate(it, p) } }
    }

    fun costs(items: List<Item>, chainId: (Item) -> String?, storeId: String? = null): Costs {
        val found = items.mapNotNull { estimate(it, chainId(it), storeId)?.cents }
        return Costs(found.sum(), found.size, items.size - found.size)
    }

    /** Wie das Produkt auf den Kassenzetteln dieser Kette heißt, zum Wiedererkennen. */
    fun aliases(chainId: String): Map<String, Price> =
        ofChain(chainId).filter { it.rawText != null }.asReversed().associateBy { normalize(it.rawText!!) }
}

private val MASS = mapOf("g" to 1.0, "kg" to 1000.0)
private val VOLUME = mapOf("ml" to 1.0, "l" to 1000.0)

fun isMeasured(unit: String?) = unit in MASS || unit in VOLUME

/** Rechnet einen Preis auf die gewünschte Menge um, oder null, wenn sich beides nicht vergleichen lässt. */
private fun scale(price: Price, quantity: Double?, unit: String?): Int? {
    val wanted = quantity ?: 1.0
    for (dimension in listOf(MASS, VOLUME)) {
        val from = dimension[price.unit] ?: continue
        val to = dimension[unit]
        if (to != null) return (price.amountCents * (wanted * to) / (price.quantity * from)).roundToInt()
        // Nach Gewicht bezahlt, aber nach Stück gewünscht ("3 Äpfel"): Der letzte Betrag ist die beste Schätzung.
        return if (isMeasured(unit)) null else price.amountCents
    }
    // Nach Packung bezahlt, aber nach Gewicht gewünscht: eine Packung annehmen.
    if (isMeasured(unit)) return (price.amountCents / price.quantity).roundToInt()
    return (price.amountCents / price.quantity * wanted).roundToInt()
}

fun formatCents(cents: Int): String =
    (if (cents < 0) "-" else "") + String.format(Locale.GERMAN, "%,d,%02d €", abs(cents) / 100, abs(cents) % 100)

/** Versteht "1,19", "1.19", "1,5", "2" und ein Eurozeichen. */
fun parseCents(text: String): Int? {
    val value = text.replace("€", "").trim().replace(',', '.')
    if (!Regex("""\d{1,5}(\.\d{0,2})?""").matches(value)) return null
    return (value.toDouble() * 100).roundToInt().takeIf { it > 0 }
}

/** Zuletzt bezahlter Preis bei einer Kette, umgerechnet auf ein Kilo, einen Liter oder ein Stück (unit leer). */
data class Offer(val chainId: String, val cents: Int, val unit: String?, val price: Price) {
    val text get() = formatCents(cents) + if (unit == null) "" else " pro $unit"
}

fun Price.perUnit(): Pair<Int, String?> {
    for ((dimension, base) in listOf(MASS to "kg", VOLUME to "l")) {
        val factor = dimension[unit] ?: continue
        return (amountCents / (quantity * factor) * 1000).roundToInt() to base
    }
    return (amountCents / quantity).roundToInt() to null
}

/** Vergleicht den jeweils neuesten Preis jeder Kette, günstigste zuerst. Nur, was sich wirklich vergleichen lässt. */
fun PriceBook.compare(productId: String?, name: String): List<Offer> {
    val offers = history(productId, name).filter { it.chainId != null }.distinctBy { it.chainId }
        .map { p -> p.perUnit().let { (cents, unit) -> Offer(p.chainId!!, cents, unit, p) } }
    // Kilopreis und Stückpreis nebeneinander sagen nichts. Es zählt die Angabe, die die meisten Läden haben.
    return offers.groupBy { it.unit }.values.maxByOrNull { it.size }.orEmpty().sortedBy { it.cents }
}

/** Günstigstes Angebot, wenn es bei einer anderen Kette als [chainId] weniger kostet als dort. */
fun PriceBook.cheaperThan(chainId: String, productId: String?, name: String): Offer? {
    val offers = compare(productId, name)
    val here = offers.firstOrNull { it.chainId == chainId } ?: return null
    return offers.first().takeIf { it.cents < here.cents }
}
