package app.hamstern.ui

import androidx.compose.ui.test.ExperimentalTestApi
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
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeRight
import androidx.core.content.FileProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.hamstern.HamsternApp
import app.hamstern.MainActivity
import app.hamstern.data.Feature
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureScreenRoboImage
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/** Verschieben, Preise und Kassenzettel durch die echte Oberfläche. Der Zettel ist ein echtes PDF. */
@OptIn(ExperimentalTestApi::class, ExperimentalRoborazziApi::class)
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], application = HamsternApp::class, qualifiers = "w411dp-h891dp-xhdpi")
class ReceiptFlowTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()
    private val app get() = rule.activity.application as HamsternApp

    private fun shot(name: String) {
        rule.waitForIdle()
        captureScreenRoboImage("build/screenshots/$name.png")
    }

    private fun waitFor(text: String) = rule.waitUntilAtLeastOneExists(hasText(text, substring = true), 10_000)
    private fun tap(text: String) {
        waitFor(text)
        rule.onAllNodesWithText(text).onFirst().performClick()
    }
    private fun tapLast(text: String) {
        waitFor(text)
        rule.onAllNodesWithText(text).onLast().performClick()
    }
    private fun waitForIcon(description: String) = rule.waitUntilAtLeastOneExists(hasContentDescription(description), 10_000)
    private fun tapIcon(description: String) {
        waitForIcon(description)
        rule.onNodeWithContentDescription(description).performClick()
    }
    private fun type(label: String, text: String) = rule.onNode(hasText(label) and hasSetTextAction()).performTextInput(text)
    private fun scrollTo(text: String) = rule.onAllNodes(hasScrollAction()).onFirst().performScrollToNode(hasText(text, substring = true))

    private fun add(name: String) {
        type("Was brauchst du?", name)
        rule.onNode(hasSetTextAction()).performImeAction()
        waitForIcon("$name abhaken")
    }

    private fun start() {
        app.repository.preferences.setFeatures(listOf(Feature.AUTO_SHOPS), false)
        waitFor("Wie heißt du?")
        type("Wie heißt du?", "André")
        tap("Loslegen")
        waitFor("Für Anlässe")
    }

    private fun shareReceipt(lines: List<String>) {
        PDFBoxResourceLoader.init(app)
        val file = File(app.cacheDir, "share/bon.pdf").apply { parentFile!!.mkdirs() }
        PDDocument().use { pdf ->
            val page = PDPage()
            pdf.addPage(page)
            PDPageContentStream(pdf, page).use { out ->
                out.beginText()
                out.setFont(PDType1Font.COURIER, 10f)
                out.newLineAtOffset(50f, 700f)
                lines.forEach { out.showText(it); out.newLineAtOffset(0f, -14f) }
                out.endText()
            }
            pdf.save(file)
        }
        app.incoming.value = FileProvider.getUriForFile(app, "${app.packageName}.files", file)
    }

    @Test fun `Anlass, Verschieben und Preise von Hand`() {
        start()
        add("Milch")
        add("Brot")
        shot("30-drei-punkte")

        // Wischen öffnet dasselbe Menü wie die drei Punkte
        rule.onNodeWithText("Milch").performTouchInput { swipeRight() }
        waitFor("In welchem Laden kaufen?")
        shot("31-verschieben")
        tap("Rewe")
        tap("Lidl")
        waitFor("Steht auf jeder dieser Listen")
        shot("31-mehrere-laeden")
        tap("Übernehmen")
        waitFor("Milch jetzt bei Lidl und Rewe")

        tapIcon("Brot verschieben")
        tap("Neuer Anlass")
        waitFor("Neue Liste für einen Anlass")
        type("Name", "Silvester")
        tap("Anlegen")
        tap("Übernehmen")
        waitFor("Alles verteilt")

        // Für Silvester gesammelt, bei Rewe gekauft: steht an beiden Stellen
        scrollTo("Silvester")
        tap("Silvester")
        tapIcon("Brot verschieben")
        tapLast("Rewe")
        tap("Übernehmen")
        waitFor("Brot jetzt bei Silvester (Rewe)")
        shot("32-anlass")
        tapIcon("Zurück")
        waitFor("Für Anlässe")
        shot("33-start-mit-anlass")

        tap("Einkaufen")
        tap("Rewe")
        tap("Los, 2 Artikel")
        waitFor("Einkauf bei Rewe")
        waitFor("Silvester")
        tap("Milch")
        waitFor("1 von 2 im Wagen")
        tap("Brot")
        waitFor("Alles im Wagen")
        shot("34-einkauf-fertig")
        tap("Einkauf fertig")
        waitFor("Kassenzettel fotografieren")
        shot("35-kassenzettel-woher")
        tap("Preise selbst eintragen")
        waitForIcon("Preis für Milch")
        rule.onNodeWithContentDescription("Preis für Milch").performTextInput("1,19")
        rule.onNodeWithContentDescription("Preis für Brot").performTextInput("2,5")
        shot("36-preise-eintragen")
        tap("2 Preise speichern")
        waitFor("Für Anlässe")

        // Beim nächsten Mal sind die Kosten bekannt
        add("Milch")
        waitFor("ca. 1,19 €")
        tap("Einkaufen")
        tap("Rewe")
        waitFor("Voraussichtlich ca. 1,19 €")
        shot("37-kosten")
        tap("Listen")

        // Preis im Artikel, nach Gewicht
        tap("Milch")
        waitFor("Preis pro Stück oder Packung")
        waitFor("Zuletzt 1,19 € bei Rewe")
        type("Preis pro Stück oder Packung", "1,29")
        shot("38-artikel-preis")
        tap("Speichern")
        waitFor("ca. 1,29 €")

        // Im Anlass steht das Gekaufte unten
        scrollTo("Silvester")
        tap("Silvester")
        waitFor("Eingekauft")
        shot("39-eingekauft")
    }

    @Test fun `Kassenzettel als PDF teilen`() {
        start()
        add("Milch")
        add("Bananen")
        tap("Einkaufen")
        tap("Rewe")
        tap("Los, 2 Artikel")
        tap("Milch")
        waitFor("1 von 2 im Wagen")
        tap("Bananen")
        waitFor("Alles im Wagen")
        tap("Einkauf fertig")
        tap("Ohne Kassenzettel beenden")
        waitFor("Einkauf beendet")

        val now = DateTimeFormatter.ofPattern("dd.MM.yyyy    HH:mm").format(LocalDateTime.now())
        val receipt = listOf(
            "              REWE Markt GmbH", "             12345 Musterstadt", "                                    EUR",
            "H-VOLLMILCH 3,5%                   2,38 B", "    2 Stk x    1,19",
            "BANANE                             1,06 B", "   0,532 kg x    1,99 EUR/kg",
            "XQ TASCHENT.                       2,45 A",
            "--------------------------------------", "SUMME               EUR            5,89", "$now   Bon-Nr.:1234",
        )
        shareReceipt(receipt)
        waitFor("Kassenzettel prüfen")
        waitFor("Die Summe stimmt: 5,89 €")
        waitFor("1 Zeile ohne Produkt")
        shot("40-kassenzettel-pruefen")
        tap("Was ist das?")
        waitFor("Hamstern merkt sich das")
        type("Anderes Produkt, ohne Marke", "Papiertasch")
        waitFor("Papiertaschentücher")
        shot("41-zuordnen")
        tapLast("Papiertaschentücher")
        tap("3 Preise speichern")
        waitFor("3 Preise gespeichert")

        tap("Läden")
        tap("Läden verwalten")
        // Rewe steht im Alphabet weit unten und ist erst nach dem Scrollen da.
        waitFor("Asia-Markt")
        scrollTo("Sortiment und Preise (3)")
        shot("42-laeden")
        tap("Sortiment und Preise (3)")
        waitFor("Papiertaschentücher")
        waitFor("1,99 €/kg")
        waitFor("1,19 €")
        shot("43-sortiment")
        tap("Papiertaschentücher")
        waitFor("Bisherige Preise")
        shot("44-preisverlauf")
        type("Preis", "2,65")
        tap("Preis speichern")
        waitFor("2,65 €")

        // Derselbe Zettel zählt nur einmal, und die Abkürzung ist jetzt bekannt
        shareReceipt(receipt)
        waitFor("Kassenzettel prüfen")
        waitFor("Papiertaschentücher")
        tap("3 Preise speichern")
        waitFor("schon gespeichert")
    }
}
