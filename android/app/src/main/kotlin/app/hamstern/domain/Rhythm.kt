package app.hamstern.domain

import app.hamstern.data.Item
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import kotlin.math.ceil

/** Wird regelmäßig gekauft und ist wieder fällig. */
data class Due(val name: String, val everyDays: Int, val daysAgo: Int) {
    val key get() = normalize(name)
}

private const val MIN_PURCHASES = 3
private const val RECENT_GAPS = 8

/**
 * Was nach dem bisherigen Rhythmus wieder fällig ist. Der Rhythmus ist der Median der letzten Abstände, damit ein Urlaub
 * oder ein Großeinkauf ihn nicht verschiebt. Was lange niemand mehr gekauft hat, wird nicht ewig vorgeschlagen.
 */
fun dueItems(items: List<Item>, today: LocalDate, snoozed: Map<String, Long> = emptyMap(), zone: ZoneId = ZoneId.systemDefault()): List<Due> {
    val open = items.filter { !it.checked }.mapTo(mutableSetOf()) { normalize(it.name) }
    return items.filter { it.checked && it.checkedAt != null }.groupBy { normalize(it.name) }.mapNotNull { (key, bought) ->
        if (key in open || (snoozed[key] ?: Long.MIN_VALUE) > today.toEpochDay()) return@mapNotNull null
        val days = bought.map { it.checkedAt!!.atZone(zone).toLocalDate() }.distinct().sorted()
        if (days.size < MIN_PURCHASES) return@mapNotNull null
        val gaps = days.zipWithNext { a, b -> ChronoUnit.DAYS.between(a, b).toInt() }.takeLast(RECENT_GAPS).sorted()
        val every = (gaps[(gaps.size - 1) / 2] + gaps[gaps.size / 2] + 1) / 2
        val ago = ChronoUnit.DAYS.between(days.last(), today).toInt()
        if (ago < ceil(every * 0.9) || ago > every * 3 + 7) null
        else Due(bought.maxBy { it.checkedAt!! }.name, every, ago)
    }.sortedWith(compareByDescending<Due> { it.daysAgo.toDouble() / it.everyDays }.thenBy { it.name })
}
