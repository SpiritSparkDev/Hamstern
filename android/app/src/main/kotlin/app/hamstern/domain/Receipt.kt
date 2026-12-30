package app.hamstern.domain

import app.hamstern.data.Item
import app.hamstern.data.Price
import kotlinx.serialization.Serializable
import java.time.DateTimeException
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import kotlin.math.abs
import kotlin.math.roundToInt

data class ReceiptLine(val text: String, val amountCents: Int, val quantity: Double = 1.0, val unit: String? = null)

data class ParsedReceipt(
    val lines: List<ReceiptLine>,
    /** Pfand und Leergut, zählt für die Summe, ist aber kein Produkt. */
    val depositCents: Int,
    val totalCents: Int?,
    val purchasedAt: LocalDateTime?,
    val chainName: String?,
) {
    /** Stimmt die Summe der gelesenen Zeilen mit dem Zettel überein? Leer, wenn keine Summe gefunden wurde. */
    val complete: Boolean? get() = totalCents?.let { it == lines.sumOf(ReceiptLine::amountCents) + depositCents }
}

// In Preisen verwechselt die Texterkennung gern Buchstaben und Ziffern.
private const val DIGIT = "[0-9OolISB]"
private val PRICE_AT_END = Regex("""^(.*?)[\s.]*(?<![0-9,.])(-?\s?$DIGIT{1,4}\s?[.,]\s?$DIGIT{2})\s?(-)?\s*(?:€|EUR)?(?:\s+(?:[A-Z]{1,2}|\d{1,2}|\*|[A-Z]\s?\*|\d\s[A-Z]))?\s*$""")
private val NOISE_BEFORE = Regex("""^(?:[^\p{L}\d]+\s+)+""")
private val NOISE_BEHIND = Regex("""(?:\s+[.,:;|_~—–]+)+$""")
private val COUNTED = Regex("""(\d{1,3})\s*(?:Stk\.?|St\.?|Stück)?\s*[xX×*]\s*(?:EUR\s*)?(\d{1,4}\s?[.,]\s?\d{2})(?!\d)""")
private val COUNTED_BEHIND = Regex("""(\d{1,4}[.,]\d{2})\s*(?:€|EUR)?\s*[xX×*]\s*(\d{1,3})(?![\d.,])""")
private val WEIGHED = Regex("""(\d{1,3}[.,]\d{3})\s*kg\s*[xX×*]?\s*(\d{1,4}[.,]\d{2})?""", RegexOption.IGNORE_CASE)
private val DATE = Regex("""(?<!\d)(\d{1,2})\.(\d{1,2})\.(20\d{2}|\d{2})(?!\d)""")
private val TIME = Regex("""(?<![\d:.])([01]?\d|2[0-3]):([0-5]\d)(?::[0-5]\d)?(?![\d])""")

private val TOTAL_WORDS = listOf("summe", "zu zahlen", "gesamtbetrag", "gesamtsumme", "endsumme", "total", "gesamt")
private val SKIP_WORDS = listOf("zwischensumme", "mwst", "steuer", "netto umsatz", "bar ", "gegeben", "ruckgeld", "visa", "girocard", "mastercard", "karte", "payback", "coupon punkte", "posten")
private val DEPOSIT_WORDS = listOf("pfand", "leergut", "einweg", "mehrweg")
private val DISCOUNT_WORDS = listOf("rabatt", "nachlass", "preisvorteil", "coupon", "ersparnis", "aktion", "gutschein", "lidl plus")

private val CHAIN_NAMES = listOf("Simmel", "Rewe", "Edeka", "Lidl", "Globus", "Kaufland", "Netto", "Rossmann", "dm", "Asia-Markt")

/**
 * Liest den Text eines deutschen Kassenzettels. Die Ketten drucken verschieden, gemeinsam ist: Artikelname links, Betrag
 * rechts, Stückzahl oder Gewicht in derselben Zeile, der davor oder der danach, am Ende die Summe.
 */
fun parseReceipt(text: String): ParsedReceipt {
    val lines = mutableListOf<ReceiptLine>()
    var deposit = 0
    var total: Int? = null
    var pending: Amount? = null

    for (raw in text.lines()) {
        // Flecken und Papierkanten liest die Texterkennung gern als einzelne Satzzeichen am Rand.
        val line = raw.replace(Regex("[\\s\\u00A0]+"), " ").trim().replace(NOISE_BEFORE, "").replace(NOISE_BEHIND, "")
        if (line.isEmpty()) continue
        val key = normalize(line)
        val match = PRICE_AT_END.matchEntire(line)
        val amount = match?.let { cents(it.groupValues[2], it.groupValues[3]) }
        val label = match?.groupValues?.get(1)?.trim().orEmpty()

        if (SKIP_WORDS.any { key.startsWith(it.trim()) || " $key ".contains(" $it") }) continue
        if (TOTAL_WORDS.any { key.startsWith(it) }) {
            if (amount != null) {
                total = amount
                break
            }
            continue
        }

        val measure = measureIn(line)
        // "2 Stk x 0,95" ist trotz der Buchstaben kein Artikel.
        val labelName = nameIn(label).takeIf { measure == null || nameIn(line) != null }
        if (measure != null && (amount == null || labelName == null)) {
            // Reine Mengenzeile: gehört zum Artikel davor, wenn die Rechnung aufgeht, sonst zum nächsten.
            val last = lines.lastOrNull()
            if (last != null && last.quantity == 1.0 && last.unit == null && measure.fits(last.amountCents)) {
                lines[lines.lastIndex] = last.copy(quantity = measure.quantity, unit = measure.unit)
            } else {
                pending = measure
            }
            continue
        }
        if (amount == null || labelName == null) continue

        when {
            DEPOSIT_WORDS.any { it in key } -> deposit += amount
            amount < 0 || DISCOUNT_WORDS.any { it in key } -> {
                // Ein Rabatt steht unter dem Artikel, für den er gilt.
                val last = lines.lastOrNull()
                val off = -abs(amount)
                if (last != null && last.amountCents + off > 0) lines[lines.lastIndex] = last.copy(amountCents = last.amountCents + off)
            }
            amount == 0 -> Unit
            else -> {
                val own = measure ?: pending?.takeIf { it.fits(amount) }
                lines += ReceiptLine(labelName, amount, own?.quantity ?: 1.0, own?.unit)
            }
        }
        pending = null
    }
    return ParsedReceipt(lines, deposit, total, dateIn(text), chainIn(text))
}

private class Amount(val quantity: Double, val unit: String?, val eachCents: Int?) {
    fun fits(totalCents: Int) = eachCents == null || abs((quantity * eachCents).roundToInt() - totalCents) <= 1
}

private fun measureIn(line: String): Amount? {
    WEIGHED.find(line)?.let { m ->
        return Amount(m.groupValues[1].replace(',', '.').toDouble(), "kg", m.groupValues[2].takeIf { it.isNotEmpty() }?.let { cents(it) })
            .takeIf { it.quantity > 0 }
    }
    COUNTED.find(line)?.let { m -> return Amount(m.groupValues[1].toDouble(), null, cents(m.groupValues[2])).takeIf { it.quantity > 0 } }
    COUNTED_BEHIND.find(line)?.let { m -> return Amount(m.groupValues[2].toDouble(), null, cents(m.groupValues[1])).takeIf { it.quantity > 0 } }
    return null
}

/** Artikelname ohne Mengenangaben, Artikelnummern und Einzelpreis, oder null, wenn kein Name übrig bleibt. */
private fun nameIn(label: String): String? {
    val name = label.replace(WEIGHED, " ").replace(COUNTED, " ").replace(COUNTED_BEHIND, " ")
        .replace(Regex("""^\d{4,14}\s+"""), "").replace(Regex("""\s(?:EUR/kg|€/kg|EUR|€)(?=\s|$)"""), " ")
        .replace(Regex("\\s+"), " ").trim(' ', '-', '*', '.', ':', '|')
    return name.takeIf { n -> n.count { it.isLetter() } >= 3 }
}

private fun cents(text: String, minusBehind: String = ""): Int {
    val digits = text.map { c ->
        when (c) {
            'O', 'o' -> '0'
            'l', 'I' -> '1'
            'S' -> '5'
            'B' -> '8'
            else -> c
        }
    }.filter { it.isDigit() }.joinToString("")
    val value = digits.toInt()
    return if (text.startsWith("-") || minusBehind.isNotEmpty()) -value else value
}

private fun dateIn(text: String): LocalDateTime? = DATE.findAll(text).firstNotNullOfOrNull { m ->
    val (day, month, year) = m.destructured
    val date = try {
        LocalDate.of(if (year.length == 2) 2000 + year.toInt() else year.toInt(), month.toInt(), day.toInt())
    } catch (_: DateTimeException) {
        return@firstNotNullOfOrNull null
    }
    // Die Uhrzeit steht in derselben Zeile oder kurz danach.
    val time = TIME.find(text.substring(m.range.last + 1).take(60)) ?: TIME.find(text.substring(0, m.range.first).takeLast(20))
    date.atTime(time?.let { LocalTime.of(it.groupValues[1].toInt(), it.groupValues[2].toInt()) } ?: LocalTime.NOON)
}

private fun chainIn(text: String): String? {
    val words = normalize(text).split(' ')
    // "Netto" steht als Wort für den Nettobetrag auf jedem Zettel, deshalb nur mit Zusatz oder ganz oben.
    val top = normalize(text.lines().filter { it.isNotBlank() }.take(4).joinToString(" ")).split(' ')
    return CHAIN_NAMES.firstOrNull { name ->
        when (val key = normalize(name)) {
            "netto" -> key in top || "netto marken" in normalize(text)
            // Zwei Buchstaben entstehen bei der Texterkennung auch aus Versehen.
            "dm" -> key in top || "dm drogerie" in normalize(text)
            // Ohne Bindestrich gelesen oder zusammengeschrieben.
            "asia markt" -> key in normalize(text) || "asiamarkt" in words
            else -> key in words
        }
    }
}

/** Eine Zeile zum Prüfen, bevor Preise gespeichert werden. */
@Serializable
data class ReviewLine(
    val id: Int,
    val rawText: String?,
    /** Leer = noch nicht zugeordnet. */
    val name: String?,
    val itemId: String?,
    val amountCents: Int?,
    val quantity: Double,
    val unit: String?,
)

/**
 * Ordnet die Zeilen des Kassenzettels den gekauften Artikeln zu. Zuerst zählt, was man früher bestätigt hat, dann die
 * Ähnlichkeit mit dem Einkauf, zuletzt der Produktkatalog. Gekauftes ohne Zeile kommt mit leerem Preis dazu.
 */
fun matchReceipt(lines: List<ReceiptLine>, bought: List<Item>, aliases: Map<String, Price>, products: ProductIndex): List<ReviewLine> {
    val left = bought.toMutableList()
    val chosen = arrayOfNulls<Item>(lines.size)
    lines.forEachIndexed { i, line ->
        val alias = aliases[normalize(line.text)] ?: return@forEachIndexed
        val item = left.firstOrNull { (it.productId != null && it.productId == alias.productId) || normalize(it.name) == normalize(alias.name) }
        if (item != null) {
            chosen[i] = item
            left -= item
        }
    }
    // Beste Paare zuerst, damit "Milch" nicht der Hafermilch die Zeile wegnimmt.
    lines.indices.filter { chosen[it] == null && normalize(lines[it].text) !in aliases }
        .flatMap { i -> left.map { Triple(i, it, similarity(lines[i].text, it.name)) } }
        .filter { it.third >= 0.6 }.sortedByDescending { it.third }
        .forEach { (i, item, _) ->
            if (chosen[i] == null && item in left) {
                chosen[i] = item
                left -= item
            }
        }
    val matched = lines.mapIndexed { i, line ->
        val name = chosen[i]?.name ?: aliases[normalize(line.text)]?.name ?: products.guess(line.text)?.name
        ReviewLine(i, line.text, name, chosen[i]?.id, line.amountCents, line.quantity, line.unit)
    }
    return matched + left.mapIndexed { i, item -> item.toReviewLine(lines.size + i) }
}

fun Item.toReviewLine(id: Int) = ReviewLine(id, null, name, this.id, null, quantity ?: 1.0, unit)

/** 0 bis 1: wie viel vom Artikelnamen in der abgekürzten Bon-Zeile wiederzufinden ist ("HAFERDR. BIO" und "Haferdrink"). */
fun similarity(receipt: String, name: String): Double {
    val there = normalize(receipt).split(' ').filter { it.length >= 2 }
    val wanted = normalize(name).split(' ').filter { it.length >= 2 }
    if (there.isEmpty() || wanted.isEmpty()) return 0.0
    val total = wanted.sumOf { it.length }
    val found = wanted.sumOf { w ->
        there.maxOf { t ->
            val prefix = w.commonPrefixWith(t).length
            when {
                t == w -> w.length.toDouble()
                // Abgekürzt: Das ganze Bon-Wort ist der Anfang. Ab vier Buchstaben fast so gut wie ausgeschrieben.
                prefix == t.length && prefix >= 4 -> w.length * 0.85
                prefix == t.length && prefix == 3 -> w.length * 0.6
                // Zusammengesetzt: "H-VOLLMILCH" enthält "milch", "Eier" steckt in "FREILANDEIER".
                w.length >= 4 && t.contains(w) -> w.length * 0.8
                // Mehrzahl und Tippfehler am Ende
                prefix >= 4 && prefix >= w.length - 2 -> w.length * 0.8
                else -> 0.0
            }
        }
    }
    return found / total
}

/** Fügt Stücke eines langen Zettels zusammen. Zeilen, die auf beiden Fotos zu sehen sind, zählen nur einmal. */
fun joinParts(parts: List<String>): String = parts.map { p -> p.lines().map { it.trim() }.filter { it.isNotEmpty() } }
    .reduceOrNull { above, below ->
        val overlap = (minOf(above.size, below.size) downTo 1).firstOrNull { n ->
            val same = above.takeLast(n).zip(below.take(n)).count { (a, b) -> sameLine(a, b) }
            // Bei wenigen Zeilen müssen alle passen, bei vielen darf sich die Texterkennung auch mal vertun.
            same == n || (n >= 4 && same >= n * 0.7)
        } ?: 0
        above + below.drop(overlap)
    }.orEmpty().joinToString("\n")

private fun sameLine(a: String, b: String): Boolean {
    val x = a.filter { it.isLetterOrDigit() }.lowercase()
    val y = b.filter { it.isLetterOrDigit() }.lowercase()
    return x == y || (minOf(x.length, y.length) >= 8 && abs(x.length - y.length) <= 1 && x.zip(y).count { (c, d) -> c != d } <= 2)
}
