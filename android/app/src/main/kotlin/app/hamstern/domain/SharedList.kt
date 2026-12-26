package app.hamstern.domain

/** Ein Eintrag aus geteiltem Text. [likely] = wahrscheinlich ein Artikel, sonst eher eine Überschrift oder Floskel. */
data class SharedEntry(val entry: ParsedEntry, val likely: Boolean)

private const val MAX_ENTRIES = 200

// Assistenten setzen gern ein Bildchen davor.
private val PICTURE = Regex("""^[\p{So}\p{Sk}\uFE0F\u200D\s]+""")
private val TABLE_RULE = Regex("""^\|?[\s:|\-]*-{2,}[\s:|\-]*$""")

private val BULLET = Regex("""^(?:[\-*•–—▪◦·+]\s+|\d{1,3}[.)]\s+)?(?:\[[ xX]?\]\s*|[☐☑✅✓□]\s*)?""")
private val QUANTITY_ONLY = Regex("""(?:ca\.?\s*)?(\d{1,4}(?:[.,]\d{1,3})?)\s*(x|×|\p{L}+\.?)?""", RegexOption.IGNORE_CASE)
private val IN_BRACKETS = Regex("""^(.+?)\s*\(([^()]+)\)$""")
private val WITH_DASH = Regex("""^(.+?)\s+[\-–—]\s+(.+)$""")
private val OPENING = Regex("""^(?:ich brauche|wir brauchen|ich möchte|kaufe?|besorge?|bitte)\s+(?:noch\s+|bitte\s+)*""", RegexOption.IGNORE_CASE)
private val AND = Regex("""\s+und\s+""", RegexOption.IGNORE_CASE)

private val NUMBERS = listOf(
    "ein halbes" to "0,5", "ein halber" to "0,5", "eine halbe" to "0,5", "einen halben" to "0,5", "anderthalb" to "1,5", "eineinhalb" to "1,5",
    "ein" to "1", "eine" to "1", "einen" to "1", "zwei" to "2", "drei" to "3", "vier" to "4", "fünf" to "5", "sechs" to "6", "sieben" to "7",
    "acht" to "8", "neun" to "9", "zehn" to "10", "elf" to "11", "zwölf" to "12",
).toMap()
private val NUMBER_WORD = Regex("""(^|[,;:]\s*|\sund\s+)(${NUMBERS.keys.sortedByDescending { it.length }.joinToString("|")})(?=\s)""", RegexOption.IGNORE_CASE)

/**
 * Zerlegt eine Liste, wie KI-Assistenten und Notiz-Apps sie schreiben: Aufzählungszeichen, Nummern, Kästchen, Fettdruck,
 * Mengen vorn, in Klammern oder nach einem Doppelpunkt, oder einfach ein diktierter Satz. Zeilen ohne Aufzählungszeichen
 * sind in einer Aufzählung meist Überschriften. Sie kommen mit, aber als unwahrscheinlich.
 */
fun parseSharedList(text: String): List<SharedEntry> {
    val lines = text.lines().map { it.replace("**", "").replace("__", "").replace("`", "").trim() }.filter { it.isNotEmpty() }
    parseTable(lines).takeIf { it.isNotEmpty() }?.let { return it }
    val bulleted = lines.map { line -> BULLET.find(line)?.value.orEmpty().isNotEmpty() }
    val isList = bulleted.count { it } >= 2 || (bulleted.any { it } && lines.size > 1)
    return lines.zip(bulleted).flatMap { (line, bullet) ->
        if (line.startsWith("#") || line.startsWith("http") || line.none { it.isLetter() }) return@flatMap emptyList()
        val content = line.substring(BULLET.find(line)!!.value.length).replace(PICTURE, "")
        entriesOf(content, single = bullet).map { SharedEntry(it, bullet || !isList) }
    }.take(MAX_ENTRIES)
}

/** Tabelle mit Artikel und Menge, in beliebiger Reihenfolge der Spalten. */
private fun parseTable(lines: List<String>): List<SharedEntry> {
    val rule = lines.indexOfFirst { '|' in it && TABLE_RULE.matches(it) }
    if (rule < 1) return emptyList()
    return lines.drop(rule + 1).takeWhile { '|' in it }.mapNotNull { row ->
        val cells = row.trim('|', ' ').split('|').map { it.trim().replace(PICTURE, "") }.filter { it.isNotEmpty() }
        val amount = cells.firstOrNull { QUANTITY_ONLY.matches(it) }
        val name = cells.firstOrNull { it != amount && it.any(Char::isLetter) } ?: return@mapNotNull null
        SharedEntry(amount?.let { withAmount(name, it) } ?: parse(name), true)
    }.take(MAX_ENTRIES)
}

private fun entriesOf(line: String, single: Boolean): List<ParsedEntry> = rawEntries(line, single).map(::parse).filter { it.name.any(Char::isLetter) }

private fun rawEntries(line: String, single: Boolean): List<String> {
    val rest = line.substringAfter(':', "").trim()
    // "Hier ist deine Liste:" kündigt nur an.
    if (line.endsWith(':')) return emptyList()
    if (rest.isNotEmpty() && QUANTITY_ONLY.matches(rest)) return listOf(line)
    // "Gemüse: Tomaten, Gurke" sind die beiden hinten.
    if (rest.isNotEmpty()) return splitSentence(rest)
    return if (single) listOf(line) else splitSentence(line)
}

private fun splitSentence(text: String): List<String> {
    val digits = numbersToDigits(text.replace(OPENING, "").trimEnd('.', '!'))
    val parts = splitEntries(digits)
    // "Milch, Eier und Brot" sind drei. "Salz und Pfeffer" allein bleibt zusammen.
    return if (parts.size < 2) parts else parts.dropLast(1) + parts.last().split(AND)
}

private fun numbersToDigits(text: String) = NUMBER_WORD.replace(text) { m -> m.groupValues[1] + NUMBERS.getValue(m.groupValues[2].lowercase()) }

private fun parse(raw: String): ParsedEntry {
    val text = numbersToDigits(raw.trim().trimEnd('.', ','))
    for (pattern in listOf(IN_BRACKETS, WITH_DASH)) {
        val (name, amount) = pattern.matchEntire(text)?.destructured ?: continue
        withAmount(name, amount)?.let { return it }
    }
    if (':' in text) withAmount(text.substringBefore(':').trim(), text.substringAfter(':').trim())?.let { return it }
    return parseEntry(text).let { it.copy(name = it.name.take(120)) }
}

/** "Eier" und "10 Stück" zusammen, wenn das zweite wirklich eine Menge ist. */
private fun withAmount(name: String, amount: String): ParsedEntry? {
    val m = QUANTITY_ONLY.matchEntire(amount) ?: return null
    // Über die normale Eingabe, damit dieselben Einheiten gelten.
    return parseEntry("${m.groupValues[1]} ${m.groupValues[2]} $name".replace(Regex("\\s+"), " ")).takeIf { it.quantity != null && it.name == name }
}

/** So geschrieben, dass [parseEntry] es wieder versteht. */
fun ParsedEntry.toText() = if (quantity == null) name else "${formatNumber(quantity)} ${unit ?: "x"} $name"
