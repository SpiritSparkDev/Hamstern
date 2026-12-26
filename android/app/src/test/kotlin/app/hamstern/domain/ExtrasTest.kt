package app.hamstern.domain

import app.hamstern.data.Feature
import app.hamstern.data.Item
import app.hamstern.data.ItemRequester
import app.hamstern.data.Payment
import app.hamstern.data.Price
import app.hamstern.data.Receipt
import app.hamstern.data.ReceiptSource
import app.hamstern.data.activeFeatures
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

/** Rhythmus, Preisvergleich, Vorlagen, Aufzählungen, Abrechnung und Schalter. */
class ExtrasTest {
    private val today = LocalDate.of(2026, 12, 23)
    private fun at(day: LocalDate) = day.atTime(12, 0).toInstant(ZoneOffset.UTC)
    private var n = 0

    private fun item(name: String, boughtDaysAgo: Int?) = Item(
        id = "i${n++}", listId = "l", productId = null, name = name, categoryId = null, addedBy = null, checked = boughtDaysAgo != null,
        checkedAt = boughtDaysAgo?.let { at(today.minusDays(it.toLong())) }, createdAt = Instant.EPOCH, updatedAt = Instant.EPOCH,
    )

    private fun due(vararg items: Item, snoozed: Map<String, Long> = emptyMap()) = dueItems(items.toList(), today, snoozed, ZoneOffset.UTC)
    private fun bought(name: String, vararg daysAgo: Int) = daysAgo.map { item(name, it) }.toTypedArray()

    @Test fun `Regelmäßiges wird fällig`() {
        assertEquals(listOf(Due("Milch", 6, 6)), due(*bought("Milch", 18, 12, 6)))
        assertEquals("zweimal ist noch kein Rhythmus", emptyList<Due>(), due(*bought("Milch", 12, 6)))
        assertEquals("zweimal am selben Tag zählt einmal", emptyList<Due>(), due(*bought("Milch", 12, 6, 6)))
        assertEquals("noch nicht so weit", emptyList<Due>(), due(*bought("Milch", 14, 8, 2)))
        assertEquals("Urlaub verschiebt den Rhythmus nicht", 6, due(*bought("Milch", 52, 46, 18, 12, 6)).single().everyDays)
        assertEquals("steht schon auf der Liste", emptyList<Due>(), due(*bought("Milch", 18, 12, 6), item("milch", null)))
        assertEquals("kauft niemand mehr", emptyList<Due>(), due(*bought("Milch", 100, 94, 88)))
        val later = mapOf("milch" to today.toEpochDay() + 1)
        assertEquals("weggewischt", emptyList<Due>(), due(*bought("Milch", 18, 12, 6), snoozed = later))
        assertEquals("und wieder da", 1, due(*bought("Milch", 18, 12, 6), snoozed = mapOf("milch" to today.toEpochDay())).size)
    }

    private fun price(chain: String?, cents: Int, quantity: Double = 1.0, unit: String? = null, name: String = "Mehl", day: Int = 1, item: String? = null, receipt: String? = null) =
        Price("p${n++}", chain, null, null, name, item, receipt, null, cents, quantity, unit, at(today.minusDays(day.toLong())), null, Instant.EPOCH)

    @Test fun `Preise werden pro Kilo verglichen`() {
        val book = PriceBook(listOf(price("lidl", 90, 500.0, "g"), price("rewe", 150, 1.0, "kg"), price("lidl", 10, 500.0, "g", day = 9), price("netto", 99)))
        assertEquals(listOf("rewe" to 150, "lidl" to 180), book.compare(null, "mehl").map { it.chainId to it.cents })
        assertEquals("rewe", book.cheaperThan("lidl", null, "Mehl")?.chainId)
        assertNull(book.cheaperThan("rewe", null, "Mehl"))
        assertNull("Stück und Kilo lassen sich nicht vergleichen", book.cheaperThan("netto", null, "Mehl"))
    }

    @Test fun `Mengen passen sich der Personenzahl an`() {
        assertEquals(750.0, scaleQuantity(500.0, "g", 4, 6)!!, 0.0)
        assertEquals("halbe Eier gibt es nicht", 5.0, scaleQuantity(6.0, null, 4, 3)!!, 0.0)
        assertEquals(12.0, scaleQuantity(8.0, "Flasche", 4, 6)!!, 0.0)
        assertEquals(0.75, scaleQuantity(1.0, "l", 4, 3)!!, 0.0)
        assertEquals("krumme Ausgangsmenge bleibt", 333.0, scaleQuantity(333.0, "g", 4, 4)!!, 0.0)
        assertNull(scaleQuantity(null, null, 4, 8))
    }

    @Test fun `Aufzählungen werden getrennt`() {
        assertEquals(listOf("2 l Milch", "6 Eier", "3 Zwiebeln"), splitEntries("2 l Milch, 6 Eier und 3 Zwiebeln"))
        assertEquals(listOf("1,5 l Cola", "Salz und Pfeffer"), splitEntries("1,5 l Cola,Salz und Pfeffer,"))
        assertEquals(listOf("Eier 6", "Brot"), splitEntries("Eier 6, Brot"))
        assertEquals("6 Ei", lastEntry("2 l Milch, 6 Ei"))
        assertEquals("1,5 l Co", lastEntry("1,5 l Co"))
        assertEquals("", lastEntry("Milch, "))
    }

    private fun receipt(id: String, payer: String, other: Int = 0) = Receipt(id, payer, null, null, at(today), null, other, ReceiptSource.PDF, Instant.EPOCH)

    @Test fun `Abrechnung geht immer auf den Cent auf`() {
        val people = setOf("a", "b", "c")
        val prices = listOf(price(null, 100, receipt = "r"), price(null, 500, item = "steak", receipt = "r"), price(null, 9900, item = "ring", receipt = "r"))
        val wishes = mapOf("steak" to listOf(ItemRequester("steak", "b", 3.0), ItemRequester("steak", "c", 1.0)))
        val all = balances(people, listOf(receipt("r", "a", 25)), prices, wishes, setOf("ring"), emptyList())
        assertEquals(0, all.values.sum())
        assertEquals("a zahlte 625 und trägt 34 + 9", 625 - 43, all.getValue("a"))
        assertEquals("privat zählt nicht", -(375 + 33 + 8), all.getValue("b"))

        val debts = debts(all)
        assertEquals(setOf("b", "c"), debts.map { it.from }.toSet())
        val paid = debts.mapIndexed { i, d -> Payment("z$i", d.from, d.to, d.cents, Instant.EPOCH, Instant.EPOCH) }
        assertTrue(debts(balances(people, listOf(receipt("r", "a", 25)), prices, wishes, setOf("ring"), paid)).isEmpty())
        assertEquals("Abzüge auf dem Zettel", mapOf("a" to -5, "b" to -5), split(-10, mapOf("a" to 1.0, "b" to 1.0)))
    }

    @Test fun `wer später dazukommt, zahlt nicht für früher`() {
        val prices = listOf(price(null, 300, receipt = "r"))
        val joined = mapOf("a" to Instant.EPOCH, "b" to Instant.EPOCH, "c" to at(today.plusDays(3)))
        assertEquals(mapOf("a" to 150, "b" to -150, "c" to 0), balances(setOf("a", "b", "c"), listOf(receipt("r", "a")), prices, emptyMap(), emptySet(), emptyList(), joined))
    }

    @Test fun `ohne Preise ruht alles, was darauf aufbaut`() {
        assertEquals(Feature.entries.toSet(), activeFeatures(emptySet()))
        val active = activeFeatures(setOf(Feature.PRICES))
        listOf(Feature.PRICES, Feature.RECEIPTS, Feature.CHEAPEST, Feature.SETTLEMENT).forEach { assertFalse(it.name, it in active) }
        assertTrue(Feature.SYNC in active)
    }
}
