package app.hamstern.domain

import app.hamstern.data.ItemRequester
import app.hamstern.data.Payment
import app.hamstern.data.Price
import app.hamstern.data.Receipt
import java.time.Instant
import java.time.temporal.ChronoUnit

data class Debt(val from: String, val to: String, val cents: Int)

/**
 * Teilt [cents] nach Anteilen auf ganze Cent auf. Der Rest geht der Reihe nach an die größten Nachkommastellen, bei
 * Gleichstand nach ID. So kommt jedes Gerät zum selben Ergebnis.
 */
fun split(cents: Int, shares: Map<String, Double>): Map<String, Int> {
    val total = shares.values.sum()
    if (total <= 0) return emptyMap()
    val exact = shares.toSortedMap().mapValues { cents * it.value / total }
    val floor = exact.mapValues { kotlin.math.floor(it.value + 1e-9).toInt() }
    val rest = cents - floor.values.sum()
    val lucky = exact.entries.sortedWith(compareByDescending<Map.Entry<String, Double>> { it.value - floor.getValue(it.key) }.thenBy { it.key }).take(rest).map { it.key }.toSet()
    return floor.mapValues { (id, value) -> if (id in lucky) value + 1 else value }
}

/**
 * Wer hat zu viel bezahlt (positiv) und wer zu wenig (negativ)? Ein Artikel „auf Wunsch von“ geht an diese Personen nach
 * ihren Anteilen, alles andere an alle zu gleichen Teilen. Artikel privater Listen zählen nicht.
 */
fun balances(
    people: Set<String>,
    receipts: List<Receipt>,
    prices: List<Price>,
    requesters: Map<String, List<ItemRequester>>,
    privateItems: Set<String>,
    payments: List<Payment>,
    /** Seit wann jemand dabei ist. Für Einkäufe davor zahlt niemand nachträglich mit. */
    joinedAt: Map<String, Instant> = emptyMap(),
): Map<String, Int> {
    val balance = people.associateWithTo(sortedMapOf()) { 0 }
    fun add(id: String, cents: Int) { balance[id] = balance.getValue(id) + cents }
    val byReceipt = prices.filter { it.receiptId != null }.groupBy { it.receiptId!! }

    receipts.filter { it.personId in people }.forEach { receipt ->
        // Ein Tag Spielraum: Oft wird der Zettel vom Morgen eingelesen, nachdem man sich abends zusammengetan hat.
        val everyone = people.filter { id -> joinedAt[id]?.isAfter(receipt.purchasedAt.plus(1, ChronoUnit.DAYS)) != true }.associateWith { 1.0 }
        fun share(cents: Int, shares: Map<String, Double>) {
            if (shares.isEmpty()) return
            add(receipt.personId!!, cents)
            split(cents, shares).forEach { (id, part) -> add(id, -part) }
        }
        byReceipt[receipt.id].orEmpty().filter { it.itemId == null || it.itemId !in privateItems }.forEach { price ->
            val wanted = requesters[price.itemId].orEmpty().filter { it.personId in people && it.share > 0 }.associate { it.personId to it.share }
            share(price.amountCents, wanted.ifEmpty { everyone })
        }
        if (receipt.otherCents != 0) share(receipt.otherCents, everyone)
    }
    payments.filter { it.fromPersonId in people && it.toPersonId in people }.forEach {
        add(it.fromPersonId, it.amountCents)
        add(it.toPersonId, -it.amountCents)
    }
    return balance
}

/** Möglichst wenige Zahlungen, die alles ausgleichen. */
fun debts(balances: Map<String, Int>): List<Debt> {
    val left = balances.toSortedMap()
    val result = mutableListOf<Debt>()
    while (true) {
        val to = left.entries.maxByOrNull { it.value }?.takeIf { it.value > 0 } ?: return result
        val from = left.entries.minByOrNull { it.value }?.takeIf { it.value < 0 } ?: return result
        val cents = minOf(to.value, -from.value)
        result += Debt(from.key, to.key, cents)
        left[to.key] = to.value - cents
        left[from.key] = from.value + cents
    }
}
