package app.hamstern.domain

import kotlin.math.ceil
import kotlin.math.round

/** Rechnet eine Zutat auf eine andere Personenzahl um. Stückzahlen werden aufgerundet, halbe Eier gibt es nicht. */
fun scaleQuantity(quantity: Double?, unit: String?, from: Int, to: Int): Double? {
    if (quantity == null || from == to || from <= 0) return quantity
    val exact = quantity * to / from
    return when (unit) {
        "g", "ml" -> if (exact >= 50) round(exact / 5) * 5 else maxOf(round(exact), 1.0)
        "kg", "l" -> maxOf(round(exact * 20) / 20, 0.05)
        else -> ceil(exact - 1e-6)
    }
}
