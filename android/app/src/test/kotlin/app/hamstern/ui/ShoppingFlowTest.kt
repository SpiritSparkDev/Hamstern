package app.hamstern.ui

import app.hamstern.data.Feature
import android.content.Context
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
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
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.hamstern.HamsternApp
import app.hamstern.MainActivity
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureScreenRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Ein ganzer Einkauf durch die echte Oberfläche: Liste füllen, im Lidl einkaufen, Laufweg aufnehmen,
 * beim nächsten Mal danach sortiert bekommen. Screenshots landen in app/build/screenshots.
 */
@OptIn(ExperimentalTestApi::class, ExperimentalRoborazziApi::class)
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], application = HamsternApp::class, qualifiers = "w411dp-h891dp-xhdpi")
class ShoppingFlowTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()

    private fun shot(name: String) {
        rule.waitForIdle()
        captureScreenRoboImage("build/screenshots/$name.png")
    }

    private fun waitFor(text: String) = rule.waitUntilAtLeastOneExists(hasText(text, substring = true), 10_000)
    private fun tap(text: String) {
        waitFor(text)
        rule.onAllNodesWithText(text).onFirst().performClick()
    }
    private fun tapIcon(description: String) = rule.onNodeWithContentDescription(description).performClick()
    private fun type(label: String, text: String) = rule.onNode(hasText(label) and hasSetTextAction()).performTextInput(text)

    private fun add(text: String, expected: String, field: String = "Was fehlt?") {
        type(field, text)
        rule.onNode(hasSetTextAction()).performImeAction()
        rule.waitUntilAtLeastOneExists(hasContentDescription("$expected abhaken"), 10_000)
    }

    @Test fun `ein Einkauf mit Laufweg`() {
        (rule.activity.application as HamsternApp).repository.preferences.setFeatures(listOf(Feature.AUTO_SHOPS), false)
        waitFor("Wie heißt du?")
        shot("01-willkommen")
        type("Wie heißt du?", "André")
        tap("Loslegen")
        waitFor("Tippe unten alles ein")
        shot("02-leer")

        tapIcon("Einstellungen")
        tap("Person")
        waitFor("Neue Person")
        type("Name", "Mia")
        tap("Hinzufügen")
        waitFor("Mia")
        shot("03-einstellungen")
        rule.onNode(hasScrollAction()).performScrollToNode(hasText("Andere Handys"))
        tap("Andere Handys")
        waitFor("Im selben WLAN")
        shot("03-andere-handys")
        (rule.activity.application as HamsternApp).lanSync.addresses = { listOf("192.168.178.20") }
        tap("QR-Code zeigen")
        rule.waitUntilAtLeastOneExists(hasContentDescription("QR-Code zum Koppeln"), 10_000)
        shot("03-qr-code")
        tapIcon("Zurück")
        waitFor("Im selben WLAN")
        tapIcon("Zurück")
        tapIcon("Zurück")

        // Erst alles eintippen
        listOf("2x Hafermilch" to "Hafermilch", "Äpfel" to "Äpfel", "500g Mehl" to "Mehl", "Brot" to "Brot").forEach { (t, e) -> add(t, e, HOME) }
        listOf("Tiefkühlpizza", "Ladekabel", "Rewe Bio Joghurt").forEach { add(it, it, HOME) }
        type(HOME, "toma")
        waitFor("Tomatensauce")
        shot("05-vorschlaege")
        rule.onNode(hasSetTextAction()).performTextClearance()
        shot("06-topf")

        // Dann verteilen
        tap("Verteilen")
        waitFor("Tippe an, was zusammengehört")
        tap("Rewe Bio Joghurt")
        waitFor("1 Artikel: wohin damit?")
        shot("04-verteilen")
        tap("Rewe")
        tap("1 Artikel verteilen")
        rule.waitUntilDoesNotExist(hasText("Rewe Bio Joghurt"), 10_000)
        waitFor("1 Artikel auf Rewe")
        shot("05-verteilt-hinweis")
        tap("Alle")
        waitFor("6 Artikel: wohin damit?")
        tap("Neuer Anlass")
        waitFor("Private Liste")
        type("Name", "Wocheneinkauf")
        tap("Anlegen")
        tap("6 Artikel verteilen")
        waitFor("Alles verteilt")
        shot("06-verteilt")

        // Steht schon auf einer Liste: nachfragen
        type(HOME, "Brot")
        rule.onNode(hasSetTextAction()).performImeAction()
        waitFor("Brot steht schon auf „Wocheneinkauf“")

        tap("Läden")
        waitFor("Läden verwalten")
        tap("Rewe")
        waitFor("Rewe Bio Joghurt")
        // Nur bei Rewe, auf Wunsch von Mia
        tap("Rewe Bio Joghurt")
        waitFor("In welchem Laden kaufen?")
        rule.onNodeWithText("Nur dort kaufen").performScrollTo().performClick()
        rule.onNodeWithText("Mia").performScrollTo().performClick()
        shot("07-artikel")
        tap("Joghurt und Quark")
        waitFor("Kategorie wählen")
        shot("08-kategorie")
        rule.onAllNodesWithText("Joghurt und Quark").onLast().performClick()
        tap("Speichern")
        waitFor("nur Rewe")
        shot("09-liste-mit-kette")
        tapIcon("Zurück")

        waitFor("Läden verwalten")
        shot("10-laeden")
        tap("Listen")
        waitFor("Für Anlässe")
        shot("10-start")

        // Erster Einkauf mit Aufnahme
        tap("Einkaufen")
        tap("Lidl")
        tap("Neue Filiale")
        waitFor("Neue Filiale von Lidl")
        rule.onAllNodes(hasSetTextAction()).onFirst().performTextInput("Bahnhof")
        tap("Speichern")
        waitFor("Lidl Bahnhof")
        shot("11-laden-waehlen")
        tap("Los, 5 Artikel")
        waitFor("Einkauf bei Lidl")
        rule.onNodeWithText("Einkauf bei Lidl").assertIsDisplayed()
        shot("12-einkauf")
        tap("Aufnehmen")
        waitFor("Wo bist du gerade?")
        shot("13-aufnahme")
        zone("Tiefkühlprodukte")
        tapItem("Tiefkühlpizza")
        shot("14-aufnahme-laeuft")
        zone("Backwaren und Frühstück")
        tapItem("Brot")
        zone("Obst und Gemüse")
        tapItem("Äpfel")
        shot("15-im-wagen")
        tap("Einkauf fertig")
        waitFor("Kassenzettel fotografieren")
        tap("Ohne Kassenzettel beenden")
        waitFor("Für Anlässe")
        waitFor("Laufweg gespeichert")

        // Brot und Äpfel kennt die App schon, also mit einem Tipp verteilt
        add("Brot", "Brot", HOME)
        add("Äpfel", "Äpfel", HOME)
        tap("Verteilen")
        waitFor("zuletzt Wocheneinkauf")
        shot("15-wie-beim-letzten-mal")
        tap("Wie beim letzten Mal (2)")
        waitFor("Alles verteilt")

        // Zweiter Einkauf: sortiert nach dem gelernten Laufweg
        tap("Wocheneinkauf")
        add("Eis", "Eis")
        tapIcon("Zurück")
        tap("Einkaufen")
        tap("Lidl")
        waitFor("Los, 5 Artikel")
        tap("Los, 5 Artikel")
        waitFor("Sortiert nach deinem Laufweg")
        shot("16-sortiert")
        val order = listOf("Tiefkühlprodukte", "Backwaren und Frühstück", "Obst und Gemüse").map {
            rule.onNodeWithText(it).fetchSemanticsNode().positionInRoot.y
        }
        check(order == order.sorted()) { "Bereiche stehen nicht im gelernten Laufweg: $order" }

        // Der Joghurt ist nur bei Rewe zu haben. Ohne diese Einschränkung wäre er hier farbig markiert.
        tapIcon("Zurück")
        tap("Läden")
        waitFor("Läden verwalten")
        tap("Rewe")
        tap("Rewe Bio Joghurt")
        rule.onNodeWithText("Nur dort kaufen").performScrollTo().performClick()
        tap("Speichern")
        waitFor("Rewe Bio Joghurt")
        add("Bananen", "Bananen")
        tapIcon("Zurück")
        tap("Weiter einkaufen")
        waitFor("1 Artikel ist farbig markiert")
        waitFor("Ähnliches gab es hier schon")
        waitFor("hier noch nie gekauft")
        rule.onNode(hasScrollAction()).performScrollToNode(hasText("Trotzdem zeigen"))
        tap("Trotzdem zeigen")
        waitFor("2 Artikel sind farbig markiert")
        shot("16-farbig")

        tapIcon("Nach Kategorie filtern")
        waitFor("Was suchst du?")
        shot("17-filter")
    }

    @Config(qualifiers = "w411dp-h891dp-night-xhdpi")
    @Test fun `Läden und Laufweg im Dunkelmodus`() {
        RuntimeEnvironment.setFontScale(1.3f)
        type("Wie heißt du?", "André")
        tap("Loslegen")
        tap("Läden")
        waitFor("Noch keine Laden-Liste")
        tap("Läden verwalten")
        waitFor("Edeka")
        rule.onAllNodesWithText("Filiale").onFirst().performClick()
        waitFor("Neue Filiale von")
        rule.onAllNodes(hasSetTextAction()).onFirst().performTextInput("Mitte")
        tap("Speichern")
        waitFor("Mitte")
        shot("20-laeden-dunkel")
        rule.onNode(hasText("Mitte", substring = true)).performClick()
        waitFor("Laufweg noch unbekannt")
        tap("Zwischenstopp einfügen")
        waitFor("Zum Beispiel Flaschenautomat")
        type("Zum Beispiel Flaschenautomat", "Flaschenautomat")
        tap("Speichern")
        waitFor("So läufst du")
        shot("21-laufweg-dunkel")
        tapIcon("Zurück")
        tap("Neue Kette")
        waitFor("Was gibt es dort?")
        shot("22-kette-dunkel")
    }

    private companion object {
        const val HOME = "Was brauchst du?"
    }

    private fun zone(name: String) {
        waitFor("Anderer Bereich")
        tap("Anderer Bereich")
        waitFor("Eigener Bereich")
        rule.onAllNodesWithText(name).onLast().performClick()
        waitFor("Du bist bei: $name")
    }

    private fun tapItem(name: String) {
        rule.onNode(hasScrollAction() and androidx.compose.ui.test.hasAnyDescendant(hasText("im Wagen", substring = true)).not()).performScrollToNode(hasText(name))
        rule.onNodeWithText(name).performClick()
        rule.waitForIdle()
    }
}
