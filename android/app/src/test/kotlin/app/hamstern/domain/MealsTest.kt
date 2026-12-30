package app.hamstern.domain

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate

/** Dieselben Fälle wie in logic.test.mjs der Webseite. */
class MealsTest {
    @Test fun `Mengen derselben Art zählen zusammen, andere nicht`() {
        assertEquals(Measure(1.5, "kg"), Measure(500.0, "g") + Measure(1.0, "kg"))
        assertEquals(Measure(3.0, "Stück"), Measure(2.0) + Measure(1.0, "Stück"))
        assertEquals(Measure(500.0, "g"), Measure(500.0, "g") + Measure(2.0))
        assertEquals(Measure(800.0, "ml"), Measure(1.5, "l") - Measure(700.0, "ml"))
        assertEquals(Measure(), Measure(200.0, "g") - Measure(500.0, "g"))
        assertEquals("800 g + 2×", totalText(listOf(Measure(500.0, "g"), Measure(2.0), Measure(300.0, "g"), Measure())))
    }

    @Test fun `Tage heißen kurz`() {
        val today = LocalDate.of(2026, 12, 30)
        assertEquals(
            listOf("gestern", "heute", "morgen", "Fr", "Fr 8.1.", "kein Tag"),
            listOf("2026-12-29", "2026-12-30", "2026-12-31", "2027-01-01", "2027-01-08", "kein Tag").map { shortDay(it, today) },
        )
    }

    @Test fun `Schritte beim Anpassen im Laden`() {
        assertEquals(550.0, stepAmount(500.0, "g", 1))
        assertEquals(1.0, stepAmount(1.5, "kg", -1))
        assertEquals(1.0, stepAmount(1.0, null, -1))
        assertEquals(2.0, stepAmount(null, null, 1))
    }
}
