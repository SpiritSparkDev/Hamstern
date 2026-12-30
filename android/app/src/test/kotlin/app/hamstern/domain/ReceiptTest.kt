package app.hamstern.domain

import app.hamstern.data.Catalog
import app.hamstern.data.Item
import app.hamstern.data.Price
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDateTime

/** Die Zettel sind erfunden, folgen aber dem Aufbau, den die Ketten drucken. */
class ReceiptTest {
    private val products = ProductIndex(Catalog.products)

    private fun item(name: String, quantity: Double? = null, unit: String? = null) =
        Item(name, "l", products.exact(name)?.id, name, quantity, unit, categoryId = null, addedBy = null, createdAt = Instant.EPOCH, updatedAt = Instant.EPOCH)

    private fun price(name: String, cents: Int, quantity: Double = 1.0, unit: String? = null, chain: String? = "rewe", day: Long = 0, raw: String? = null, store: String? = null) =
        Price("$name$cents$day$chain", chain, store, products.exact(name)?.id, name, null, null, raw, cents, quantity, unit, Instant.EPOCH.plusSeconds(day * 86400), null, Instant.EPOCH)

    @Test fun `Zettel mit Menge unter dem Artikel`() {
        val receipt = parseReceipt(
            """
            REWE
            Musterstr. 1
            12345 Musterstadt
                                          EUR
            HAFERDRINK BIO               1,90 B
                2 Stk x    0,95
            BANANE                       1,06 B
                0,532 kg x    1,99 EUR/kg
            PFAND 0,25 EURO              0,50 A *
            KAESE GOUDA                  2,49 B
            RABATT                      -0,50 B
            LEERGUT                     -0,25 A
            --------------------------------------
            SUMME               EUR      5,20
            ======================================
            Geg. EC-Cash        EUR      5,20
            22.12.2026    14:35   Bon-Nr.:1234
            """.trimIndent(),
        )
        assertEquals(
            listOf(
                ReceiptLine("HAFERDRINK BIO", 190, 2.0), ReceiptLine("BANANE", 106, 0.532, "kg"), ReceiptLine("KAESE GOUDA", 199),
            ),
            receipt.lines,
        )
        assertEquals(25, receipt.depositCents)
        assertEquals(520, receipt.totalCents)
        assertEquals(true, receipt.complete)
        assertEquals("Rewe", receipt.chainName)
        assertEquals(LocalDateTime.of(2026, 12, 22, 14, 35), receipt.purchasedAt)
    }

    @Test fun `Zettel mit Menge in derselben Zeile oder davor`() {
        val receipt = parseReceipt(
            """
            LIDL
            Vollmilch 3,5%     1,09 x 2   2,18 A
            Tomaten            1,79 A
            3 x 0,45
            Joghurt Natur      1,35 A
            zu zahlen          5,32
            Karte              5,32
            MWST%  MWST + Netto = Brutto
            A 7%   0,35  4,97  5,32
            20.12.26 9:05
            """.trimIndent(),
        )
        assertEquals(listOf(ReceiptLine("Vollmilch 3,5%", 218, 2.0), ReceiptLine("Tomaten", 179), ReceiptLine("Joghurt Natur", 135, 3.0)), receipt.lines)
        assertEquals(true, receipt.complete)
        assertEquals("Lidl", receipt.chainName)
        assertEquals(LocalDateTime.of(2026, 12, 20, 9, 5), receipt.purchasedAt)
    }

    @Test fun `verwechselte Zeichen im Preis und fehlende Summe`() {
        val receipt = parseReceipt("Netto Marken-Discount\nBUTTER 2,l9 A\nMEHL TYPE 405 O,79 A\nTel. 0800 200015")
        assertEquals(listOf(ReceiptLine("BUTTER", 219), ReceiptLine("MEHL TYPE 405", 79)), receipt.lines)
        assertNull(receipt.complete)
        assertEquals("Netto", receipt.chainName)
    }

    @Test fun `Kaufland am Kopf des Zettels erkennen`() {
        assertEquals("Kaufland", parseReceipt("KAUFLAND\nMusterstadt\nMILCH 0,95 B\nSumme 0,95").chainName)
    }

    @Test fun `Simmel am Kopf des Zettels erkennen, auch mit Edeka davor`() {
        assertEquals("Simmel", parseReceipt("EDEKA Simmel\nMusterstadt\nMILCH 0,95 B\nSumme 0,95").chainName)
        assertEquals("Edeka", parseReceipt("EDEKA\nMusterstadt\nMILCH 0,95 B\nSumme 0,95").chainName)
    }

    @Test fun `Asia-Markt am Kopf des Zettels erkennen`() {
        for (head in listOf("Asia-Markt", "ASIA MARKT", "Asiamarkt Lotus")) assertEquals(head, "Asia-Markt", parseReceipt("$head\nMusterstadt\nREIS 2,95 B\nSumme 2,95").chainName)
        assertEquals("Rewe", parseReceipt("REWE\nMusterstadt\nASIA NUDELN 0,95 B\nSumme 0,95").chainName)
    }

    @Test fun `Drogerien am Kopf des Zettels erkennen`() {
        fun chain(text: String) = parseReceipt(text).chainName
        assertEquals("dm", chain("dm-drogerie markt\nMusterstadt\nZAHNPASTA 0,95 1\nSUMME EUR 0,95"))
        assertEquals("Rossmann", chain("ROSSMANN\nMein Drogeriemarkt\nZAHNPASTA 0,95 A\nSUMME EUR 0,95"))
        assertEquals("zwei Buchstaben mitten im Text zählen nicht", null, chain("Kiosk\nMusterstadt\nHauptstr. 1\nBon 7\nKEKSE DM 0,95 A\nSUMME EUR 0,95"))
    }

    /** Echte Ausgabe von Tesseract 5.5 mit den Einstellungen der App, auf einem schiefen, unscharfen, halb verschatteten Testbild. */
    @Test fun `Text aus der Texterkennung`() {
        val receipt = parseReceipt(javaClass.getResource("/bon-ocr.txt")!!.readText())
        assertEquals(2016, receipt.totalCents)
        assertEquals("Rewe", receipt.chainName)
        assertEquals(LocalDateTime.of(2026, 12, 22, 14, 35), receipt.purchasedAt)
        assertEquals(50, receipt.depositCents)
        val read = receipt.lines.associate { it.text to it.amountCents }
        listOf("BANANE" to 106, "KAESE GOUDA JUNG" to 249, "BUTTER MILDGESAEUERT" to 219, "MEHL TYPE 405" to 79, "EIER FREILAND 10ER" to 329, "TASCHENTUECHER 30X10" to 245, "TK PIZZA SALAMI" to 299, "SPUELMITTEL" to 115)
            .forEach { (name, cents) -> assertEquals(name, cents, read[name]) }
        assertEquals("Lesefehler fallen über die Summe auf", false, receipt.complete)
    }

    @Test fun `Flecken am Rand stören nicht`() {
        val receipt = parseReceipt("| KAESE GOUDA    2,49 B   .\n. TASCHENTUECHER 30X10   2,45 A  | ;\n— MEHL   0,79 B       _\nSUMME EUR 5,73")
        assertEquals(listOf("KAESE GOUDA" to 249, "TASCHENTUECHER 30X10" to 245, "MEHL" to 79), receipt.lines.map { it.text to it.amountCents })
        assertEquals(true, receipt.complete)
    }

    @Test fun `Nettobetrag macht aus einem Zettel keinen Netto-Einkauf`() =
        assertNull(parseReceipt("Bäckerei Schmidt\nMusterweg 2\nTel 123\nDanke\nBROT 3,20\nSumme 3,20\nNetto 2,99").chainName)

    @Test fun `Zeilen finden die gekauften Artikel`() {
        val lines = listOf(ReceiptLine("HAFERMI. BIO", 95), ReceiptLine("H-VOLLMILCH 3,5%", 109), ReceiptLine("TEMPO TASCHENT.", 449), ReceiptLine("XYZ 123 QQ", 100))
        val bought = listOf(item("Milch"), item("Hafermilch", 2.0), item("Brot"))
        val review = matchReceipt(lines, bought, emptyMap(), products)
        assertEquals("Hafermilch", review[0].name)
        assertEquals("Milch", review[1].name)
        assertEquals("Milch", review[1].itemId)
        assertNull("Unbekanntes bleibt offen", review[3].name)
        assertEquals("Gekauftes ohne Zeile wartet auf einen Preis", "Brot" to null, review.last().let { it.name to it.amountCents })

        // Einmal bestätigt, kennt die App die Abkürzung.
        val aliases = PriceBook(listOf(price("Papiertaschentücher", 449, raw = "TEMPO TASCHENT."))).aliases("rewe")
        assertEquals("Papiertaschentücher", matchReceipt(lines, emptyList(), aliases, products)[2].name)
    }

    @Test fun `Kosten rechnen auf die Menge um und bevorzugen den Laden`() {
        val book = PriceBook(
            listOf(
                price("Milch", 109, day = 1), price("Milch", 119, day = 2), price("Milch", 99, chain = "lidl", day = 3),
                price("Mehl", 80, 1000.0, "g"), price("Bananen", 200, 1.0, "kg"), price("Joghurt", 135, 3.0),
            ),
        )
        assertEquals(238, book.estimate(item("Milch", 2.0), "rewe")?.cents)
        assertEquals(99, book.estimate(item("Milch"), "lidl")?.cents)
        assertEquals("ohne eigenen Preis zählt der neueste von anderswo", 99, book.estimate(item("Milch"), "netto")?.cents)
        assertEquals(40, book.estimate(item("Mehl", 0.5, "kg"), "rewe")?.cents)
        assertEquals(200, book.estimate(item("Bananen", 4.0), "rewe")?.cents)
        assertEquals(90, book.estimate(item("Joghurt", 2.0, "Becher"), "rewe")?.cents)
        assertNull(book.estimate(item("Kaviar"), "rewe"))
        val costs = book.costs(listOf(item("Milch"), item("Kaviar")), { "rewe" })
        assertEquals("ca. 1,19 €, 1 ohne Preis", costs.text)
    }

    @Test fun `Beträge lesen und schreiben`() {
        assertEquals(119, parseCents("1,19"))
        assertEquals(150, parseCents("1,5 €"))
        assertEquals(200, parseCents("2"))
        listOf("", "0", "abc", "1,234", "-1").forEach { assertNull(it, parseCents(it)) }
        assertTrue(formatCents(123456) == "1.234,56 €")
    }

    @Test fun `Stücke eines langen Zettels überlappen`() {
        val long = listOf("A1", "MILCH 1,19 B", "BROTLAIB 2,49 B", "BUTTER 2,19 B", "EIER 3,29 B")
        val joined = joinParts(listOf(long.joinToString("\n"), "MILCH 1,19 B\nBR0TLAIB 2,49 B\nBUTTER 2,19 B\nEIER 3,29 B\nSUMME EUR 9,16"))
        assertEquals(long + "SUMME EUR 9,16", joined.lines())
        assertEquals("ohne Überlappung bleibt alles", 4, joinParts(listOf("REWE\nMILCH 1,19 B", "EIER 3,29 B\nSUMME EUR 4,48")).lines().size)
    }
}
