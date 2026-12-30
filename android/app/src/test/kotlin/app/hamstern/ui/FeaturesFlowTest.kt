package app.hamstern.ui

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.view.View.MeasureSpec
import android.widget.FrameLayout
import android.widget.TextView
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.hamstern.HamsternApp
import app.hamstern.MainActivity
import app.hamstern.R
import app.hamstern.data.Catalog
import app.hamstern.data.Feature
import app.hamstern.data.Place
import app.hamstern.data.PriceEntry
import app.hamstern.data.ReceiptSource
import app.hamstern.data.ShoppingTrip
import app.hamstern.widget.ListWidget
import app.hamstern.widget.WidgetText
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureScreenRoboImage
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.Duration
import java.time.Instant

/** Die Zusatzfunktionen durch die echte Oberfläche, und dass sie sich abschalten lassen. */
@OptIn(ExperimentalTestApi::class, ExperimentalRoborazziApi::class)
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], application = HamsternApp::class, qualifiers = "w411dp-h891dp-xhdpi")
class FeaturesFlowTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()
    private val app get() = rule.activity.application as HamsternApp

    private fun shot(name: String) {
        rule.waitForIdle()
        captureScreenRoboImage("build/screenshots/$name.png")
    }

    private fun waitFor(text: String) = rule.waitUntilAtLeastOneExists(hasText(text, substring = true), 10_000)
    private fun gone(text: String) = rule.waitUntilDoesNotExist(hasText(text, substring = true), 10_000)
    private fun tap(text: String) {
        waitFor(text)
        rule.onAllNodesWithText(text).onFirst().performClick()
    }
    private fun tapIcon(description: String) {
        rule.waitUntilAtLeastOneExists(hasContentDescription(description), 10_000)
        rule.onNodeWithContentDescription(description).performClick()
    }
    private fun scrollTo(text: String) = rule.onAllNodes(hasScrollAction()).onFirst().performScrollToNode(hasText(text, substring = true))
    private fun type(label: String, text: String) = rule.onNode(hasText(label) and hasSetTextAction()).performTextInput(text)

    /** [byHand]: Neues wartet unter „Noch zu verteilen“, statt gleich in alle passenden Läden zu kommen. */
    private fun start(byHand: Boolean = true) {
        if (byHand) app.repository.preferences.setFeatures(listOf(Feature.AUTO_SHOPS), false)
        waitFor("Wie heißt du?")
        type("Wie heißt du?", "André")
        tap("Loslegen")
        waitFor("Tippe unten alles ein")
    }

    @Test fun `Neues steht gleich in allen passenden Läden`() {
        start(byHand = false)
        type("Was brauchst du?", "2 l Milch")
        rule.onNode(hasSetTextAction()).performImeAction()
        waitFor("Milch steht jetzt auf Edeka, Globus, Kaufland, Lidl, Netto, Rewe und Simmel")
        waitFor("Alles verteilt")
        shot("49-gleich-verteilt")
        tap("Läden")
        tap("Lidl")
        waitFor("Milch")
        waitFor("2 l")
    }

    @Test fun `Neues bekommt Kategorie, Icon und Farbe`() {
        start(byHand = false)
        type("Was brauchst du?", "Fugenkratzer")
        shot("48-neu-vorschlag")
        tap("„Fugenkratzer“ neu anlegen")
        tap("Keine Kategorie")
        waitFor("Kategorie wählen")
        rule.onAllNodes(hasScrollAction()).onLast().performScrollToNode(hasText("Haushalt und Hygiene"))
        tap("Haushalt und Hygiene")
        gone("Kategorie wählen")
        tap("Icon und Farbe")
        tapIcon("Rot")
        rule.onNodeWithContentDescription("Hammer").performScrollTo().performClick()
        shot("48-neu-icon")
        tap("Fertig")
        gone("Farbe der Kategorie")
        waitFor("Selbst gewählt")
        shot("48-neu-sheet")
        tap("Eintragen")
        rule.waitUntil(10_000) { app.repository.data.value!!.items.any { it.item.icon == "hammer" && it.item.color == 3 } }
        gone("neu anlegen")
        shot("48-neu-liste")
        tap("Fugenkratzer")
        waitFor("Selbst gewählt")
        shot("48-neu-artikel")
    }

    @Test fun `alle Artikel gruppieren, sortieren und filtern`() {
        start(byHand = false)
        type("Was brauchst du?", "2 l Milch, Äpfel, Bananen, 6 Eier, Tiefkühlpizza, Zahnpasta, Kaffee, Glühbirne")
        rule.onNode(hasSetTextAction()).performImeAction()
        waitFor("Alle Artikel")
        waitFor("Alles verteilt")
        shot("45-startseite")
        tap("Alle Artikel")
        waitFor("Obst und Gemüse (2)")
        waitFor("8 Artikel")
        shot("46-alle-artikel")

        tapIcon("Gruppieren")
        waitFor("Unterkategorie")
        shot("47-gruppieren")
        tap("Laden oder Liste")
        waitFor("Edeka (")
        tapIcon("Sortieren")
        tap("Neueste zuerst")
        waitFor("Neueste zuerst")

        tap("Filter")
        waitFor("Was willst du sehen?")
        rule.onNode(hasText("Rewe (", substring = true) and hasClickAction()).performClick()
        rule.onNode(hasText("Obst und Gemüse (2)") and hasClickAction()).performClick()
        waitFor("2 Artikel anzeigen")
        shot("48-filter")
        tap("2 Artikel anzeigen")
        gone("Was willst du sehen?")
        waitFor("2 von 8 Artikeln")
        waitFor("Rewe (2)")
        gone("Edeka (")
        gone("Milch")
        shot("48-gefiltert")

        rule.onNodeWithContentDescription("Äpfel abhaken").performClick()
        waitFor("1 von 7 Artikeln")
        tapIcon("Filter zurücksetzen")
        tapIcon("Gruppieren")
        tap("Ohne Gruppen")
        tapIcon("Suchen")
        type("In allen Artikeln suchen", "milch")
        waitFor("1 von 7 Artikeln")
        gone("Bananen")

        // Gruppierung und Sortierung bleiben, Suche und Filter nicht.
        tapIcon("Zurück")
        tap("Alle Artikel")
        waitFor("Ohne Gruppen")
        waitFor("Neueste zuerst")
        waitFor("Bananen")
    }

    @Test fun `Gerichte planen, einkaufen und im Laden die Menge anpassen`() {
        start(byHand = false)
        waitFor("Gerichte-Planer")
        scrollTo("Gerichte-Planer")
        tap("Gerichte-Planer")
        waitFor("Heute, ")
        fun plan(name: String, ingredients: String, day: Int) {
            rule.onAllNodes(hasContentDescription("Mahlzeit am", substring = true))[day].performClick()
            waitFor("Was gibt es?")
            type("Was gibt es?", name)
            tap("Abendessen")
            type("500 g Hackfleisch", ingredients)
            rule.onNodeWithContentDescription("Zutat hinzufügen").performScrollTo().performClick()
        }
        plan("Lasagne", "500 g Hackfleisch, 2 Zwiebeln, Salz", 0)
        rule.onNodeWithText("Als Gericht speichern, um es wieder zu planen").performScrollTo().performClick()
        shot("77-mahlzeit")
        rule.onNodeWithContentDescription("Personen erhöhen").performScrollTo().performClick()
        rule.waitUntilAtLeastOneExists(hasText("625 g"), 10_000)
        rule.onNodeWithContentDescription("Personen verringern").performClick()
        tap("Speichern")
        waitFor("3 von 3 Zutaten noch nicht")
        plan("Chili", "1 kg Hackfleisch, 3 Zwiebeln", 1)
        tap("Speichern")
        waitFor("2 von 2 Zutaten noch nicht")
        shot("77-planer")

        // Das gespeicherte Gericht füllt die Zutaten aus.
        rule.onAllNodes(hasContentDescription("Mahlzeit am", substring = true))[2].performClick()
        waitFor("Gespeicherte Gerichte")
        tap("Lasagne")
        waitFor("Hackfleisch")
        tapIcon("Zurück")

        tap("3 Zutaten einkaufen")
        waitFor("Zutaten einkaufen")
        waitFor("1,5 kg")
        tap("Salz")
        shot("77-zutaten-einkaufen")
        tap("2 Zutaten eintragen")
        gone("Nimm den Haken weg")
        waitFor("alles auf der Einkaufsliste")
        shot("77-planer-fertig")
        tapIcon("Zurück")

        tap("Einkaufen")
        tap("Lidl")
        tap("Los, 2 Artikel")
        waitFor("Lasagne (heute, 500 g) und Chili (morgen, 1 kg)")
        shot("77-im-laden")
        rule.onAllNodesWithText("Für Lasagne (heute, 500 g) und Chili (morgen, 1 kg)").onFirst().performClick()
        waitFor("Hackfleisch gebraucht für")
        tapIcon("Mehr")
        rule.waitUntilAtLeastOneExists(hasText("2 kg"), 10_000)
        shot("77-menge-anpassen")
        tap("Fertig")
        gone("gebraucht für")
    }

    @Test fun `eintippen, Vorlage, ausverkauft`() {
        start()
        type("Was brauchst du?", "2 l Milch, 6 Eier und 1 Brot")
        rule.onNode(hasSetTextAction()).performImeAction()
        waitFor("3 Artikel eingetragen")
        waitFor("6×")
        shot("50-mehrere")

        // Vorschlag für den letzten Teil ergänzt nur diesen
        type("Was brauchst du?", "Reis, Butt")
        tap("Butter")
        waitFor("Reis, Butter, ")
        rule.onNode(hasSetTextAction()).performImeAction()
        waitFor("2 Artikel eingetragen")

        // Die Meldung liegt sonst über der Zeile.
        gone("2 Artikel eingetragen")
        scrollTo("Vorlagen und Rezepte")
        tap("Vorlagen und Rezepte")
        waitFor("Pfannkuchen")
        shot("51-vorlagen")
        tap("Pfannkuchen")
        tapIcon("Personen erhöhen")
        tapIcon("Personen erhöhen")
        waitFor("750 g")
        tap("Marmelade")
        shot("52-vorlage")
        tap("5 Artikel auf die Liste")
        waitFor("Die Zutaten für Pfannkuchen sind eingetragen")
        waitFor("15×")

        tap("Verteilen")
        tap("Alle")
        tap("Lidl")
        waitFor("Artikel verteilen")
        rule.onAllNodes(hasText("Artikel verteilen", substring = true)).onFirst().performClick()
        waitFor("Alles verteilt")

        tap("Einkaufen")
        tap("Lidl")
        waitFor("Los, 7 Artikel")
        tap("Los, 7 Artikel")
        tapIcon("Brot verschieben")
        waitFor("Gab's hier nicht")
        shot("53-gabs-nicht")
        tap("Gab's hier nicht")
        waitFor("Brot woanders kaufen?")
        shot("54-woanders")
        tap("Edeka")
        waitFor("Brot jetzt bei Edeka")
        scrollTo("Ausgeblendet")
        waitFor("1 heute nicht bekommen")
    }

    @Test fun `Fälliges, Vergleich, Abrechnung und Schalter`() {
        start(byHand = false)
        val (lidl, rewe) = Catalog.chainId("Lidl") to Catalog.chainId("Rewe")
        val mia = runBlocking {
            val repo = app.repository
            repo.addPerson("Mia")
            val data = repo.data.first { it?.persons?.size == 2 && it.inbox != null }!!
            val inbox = data.inbox!!.id
            for (days in listOf(18L, 12L, 6L)) {
                repo.quickAdd(inbox, "Milch", evenIfElsewhere = true)
                val item = repo.data.first { d -> d!!.openItems.any { it.item.name == "Milch" } }!!.openItems.single().item
                app.db.dao().put(item.copy(checked = true, checkedAt = Instant.now().minus(Duration.ofDays(days))))
                repo.data.first { it!!.openItems.isEmpty() }
            }
            repo.savePrices(listOf(PriceEntry("Butter", 199, 250.0, "g")), lidl, null)
            repo.savePrices(listOf(PriceEntry("Butter", 149, 250.0, "g")), rewe, null)
            val mia = data.persons.single { it.name == "Mia" }.id
            repo.saveReceipt(ReceiptSource.MANUAL, rewe, null, Instant.now(), 2460, listOf(PriceEntry("Käse", 2460)), mia)
            repo.quickAdd(inbox, "Butter")
            val butter = repo.data.first { it!!.openItems.isNotEmpty() }!!.openItems.single().item.id
            repo.assign(listOf(butter), Place(chainIds = setOf(lidl, rewe)))
            mia
        }
        waitFor("Etwa alle 6 Tage, zuletzt vor 6 Tagen")
        shot("55-start-faellig")
        tapIcon("Milch auf die Liste")
        waitFor("Milch steht wieder auf der Liste")
        gone("Wieder fällig?")
        gone("Milch steht wieder auf der Liste")

        scrollTo("Abrechnung")
        waitFor("Du schuldest noch 12,30 €")
        tap("Abrechnung")
        waitFor("Du schuldest Mia")
        shot("56-abrechnung")
        tap("Beglichen")
        waitFor("Alles ausgeglichen")
        tapIcon("Zurück")

        // Mia kauft gerade ein
        runBlocking {
            val now = Instant.now()
            app.db.dao().put(ShoppingTrip("t", mia, rewe, null, now, updatedAt = now))
        }
        waitFor("Mia kauft gerade ein: Rewe")
        shot("57-mia-kauft-ein")
        tap("Mit einkaufen")
        waitFor("Einkauf bei Rewe")
        tapIcon("Butter verschieben")
        waitFor("Zuletzt am günstigsten bei Rewe")
        waitFor("Rewe 5,96 € pro kg")
        shot("58-guenstigster")
        runBlocking { app.repository.finishShopping() }
        waitFor("Für Anlässe")

        // Abschalten blendet aus, einschalten bringt alles zurück
        tapIcon("Einstellungen")
        tap("Funktionen")
        waitFor("Eintippen und Planen")
        shot("59-funktionen")
        scrollTo("Preise und voraussichtliche Kosten")
        tap("Preise und voraussichtliche Kosten")
        waitFor("Braucht „Preise und voraussichtliche Kosten“")
        shot("60-funktionen-preise-aus")
        scrollTo("Automatische Sicherung")
        tapIcon("Alles unter Dieses Handy")
        assertEquals(setOf(Feature.PRICES, Feature.WIDGET, Feature.BACKUP), app.repository.preferences.off.value)
        tapIcon("Zurück")
        scrollTo("automatische Sicherung ist aus")
        tapIcon("Zurück")
        gone("€")
        tap("Einkaufen")
        tap("Rewe")
        waitFor("Los, 2 Artikel")
        gone("Voraussichtlich")
    }

    @Test fun `mehrere Barcodes am Artikel`() {
        start()
        type("Was brauchst du?", "Mineralwasser")
        rule.onNode(hasSetTextAction()).performImeAction()
        rule.waitUntilAtLeastOneExists(hasContentDescription("Mineralwasser abhaken"), 10_000)
        tap("Mineralwasser")
        waitFor("Barcodes")
        rule.onNodeWithText("Barcode scannen").performScrollTo()
        runBlocking {
            val item = app.repository.data.first { it?.openItems?.size == 1 }!!.openItems.single().item
            listOf("4000000000017", "4000000000024").forEach { app.repository.attachBarcode(it, item) }
        }
        waitFor("Alle zählen als Mineralwasser")
        rule.onNodeWithText("Weiteren Barcode scannen").performScrollTo()
        shot("62-barcodes")
        tapIcon("Barcode 4000000000017 entfernen")
        gone("4000000000017")
        waitFor("4000000000024")
        tap("Rückgängig")
        waitFor("4000000000017")
        rule.onNodeWithText("Weiteren Barcode scannen").performScrollTo().performClick()
        waitFor("Barcodes für Mineralwasser")
    }

    private fun share(text: String, subject: String? = null) = rule.runOnUiThread {
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text).putExtra(Intent.EXTRA_SUBJECT, subject)
        InstrumentationRegistry.getInstrumentation().callActivityOnNewIntent(rule.activity, send)
    }

    @Test fun `Produkt aus einem Online-Shop teilen`() {
        start()
        share("https://www.amazon.de/dp/B0TEST", subject = "Wasserfilter")
        waitFor("Artikel mit Link")
        shot("64-artikel-mit-link")
        tap("Auf die Liste")
        waitFor("amazon.de")
        tap("Wasserfilter")
        waitFor("Bei amazon.de öffnen")
        rule.onNodeWithText("Bei amazon.de öffnen").performScrollTo()
        shot("65-link")
        rule.onNode(hasText("Link") and hasSetTextAction()).performTextReplacement("kein Link")
        waitFor("Das ist keine Web-Adresse")
        tapIcon("Zurück")

        share("https://claude.ai/share/123")
        waitFor("Das ist nur ein Link zum Chat")
        tapIcon("Zurück")
        waitFor("Noch zu verteilen")
    }

    @Test fun `Liste vom Assistenten teilen`() {
        start()
        type("Was brauchst du?", "Eier")
        rule.onNode(hasSetTextAction()).performImeAction()
        rule.waitUntilAtLeastOneExists(hasContentDescription("Eier abhaken"), 10_000)
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").setPackage(app.packageName)
        fun receivers() = app.packageManager.queryIntentActivities(send, 0).size
        assertEquals(1, receivers())
        send.putExtra(Intent.EXTRA_TEXT, "Hier ist deine Liste:\n\nKühlregal\n- 2 Liter Milch\n- 6 Eier\n- Butter (250 g)\n- Brot\n\nGuten Einkauf!")
        rule.runOnUiThread { InstrumentationRegistry.getInstrumentation().callActivityOnNewIntent(rule.activity, send) }
        waitFor("Liste übernehmen")
        waitFor("steht schon auf einer Liste")
        shot("63-liste-uebernehmen")
        tap("Brot")
        tap("3 Artikel übernehmen")
        waitFor("2 Artikel eingetragen. Schon notiert: Eier")
        waitFor("250 g")
        assertEquals(3, app.repository.data.value!!.undistributed.size)

        // Eingefügt statt geteilt, dann verworfen
        type("Was brauchst du?", "Reis\nMehl")
        waitFor("2 Artikel übernehmen")
        tapIcon("Zurück")
        waitFor("Noch zu verteilen")
        gone("Reis")

        app.repository.preferences.setFeatures(listOf(Feature.SHARED_LIST), false)
        rule.waitUntil(10_000) { receivers() == 0 }
    }

    @Test fun `Widget zeigt Offenes und öffnet das Eingabefeld`() {
        start()
        type("Was brauchst du?", "2 l Milch, Brot")
        rule.onNode(hasSetTextAction()).performImeAction()
        waitFor("2 Artikel eingetragen")
        val text = runBlocking { WidgetText.of(app.repository.data.first { it?.openItems?.size == 2 }!!) }
        assertEquals("2 Artikel offen" to setOf("2 l Milch", "Brot"), text.title to text.items.lines().toSet())

        lateinit var view: View
        rule.runOnUiThread {
            view = ListWidget.views(app, text).apply(app, FrameLayout(rule.activity))
            view.measure(MeasureSpec.makeMeasureSpec(560, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(360, MeasureSpec.EXACTLY))
            view.layout(0, 0, 560, 360)
        }
        assertEquals("2 Artikel offen", view.findViewById<TextView>(R.id.widget_title).text)
        val picture = Bitmap.createBitmap(560, 360, Bitmap.Config.ARGB_8888).also { view.draw(Canvas(it)) }
        File("build/screenshots/61-widget.png").apply { parentFile!!.mkdirs() }.outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }

        tap("Läden")
        app.openShop.value = false
        waitFor("Noch zu verteilen")
        rule.waitForIdle()
        rule.onNode(hasSetTextAction()).assertIsFocused()
        app.openShop.value = true
        waitFor("Wo kaufst du ein?")
    }
}
