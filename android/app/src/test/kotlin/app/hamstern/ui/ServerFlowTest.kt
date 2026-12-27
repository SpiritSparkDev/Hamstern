package app.hamstern.ui

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.hamstern.HamsternApp
import app.hamstern.MainActivity
import app.hamstern.sync.InviteLink
import app.hamstern.sync.RegisterBody
import app.hamstern.sync.ServerApi
import app.hamstern.sync.TestAssistant
import app.hamstern.sync.loginCode
import app.hamstern.sync.testServer
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureScreenRoboImage
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.UUID

/** Am Server anmelden, einem Assistenten etwas ansagen, und es steht auf der Liste. */
@OptIn(ExperimentalTestApi::class, ExperimentalRoborazziApi::class)
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], application = HamsternApp::class, qualifiers = "w411dp-h891dp-xhdpi")
class ServerFlowTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()

    private fun shot(name: String) {
        rule.waitForIdle()
        captureScreenRoboImage("build/screenshots/$name.png")
    }

    private fun waitFor(text: String) = rule.waitUntilAtLeastOneExists(hasText(text, substring = true), 15_000)
    private fun tap(text: String) {
        waitFor(text)
        rule.onAllNodesWithText(text).onFirst().performScrollTo().performClick()
    }
    private fun tapIcon(description: String) {
        rule.waitUntilAtLeastOneExists(hasContentDescription(description), 10_000)
        rule.onNodeWithContentDescription(description).performClick()
    }
    private fun type(label: String, text: String) = rule.onNode(hasText(label) and hasSetTextAction()).performScrollTo().performTextReplacement(text)

    private fun openServer() {
        waitFor("Wie heißt du?")
        rule.onNode(hasText("Wie heißt du?") and hasSetTextAction()).performTextInput("André")
        tap("Loslegen")
        tapIcon("Einstellungen")
        rule.onAllNodes(hasScrollAction()).onFirst().performScrollToNode(hasText("Server und Assistenten"))
        rule.onAllNodesWithText("Server und Assistenten").onFirst().performClick()
        waitFor("Adresse des Servers")
    }

    @Test fun `unbrauchbare Adresse`() {
        openServer()
        shot("70-server-anmelden")
        type("Adresse des Servers", "http://example.org")
        type("E-Mail", "andre@example.org")
        type("Passwort", "geheim-genug-123")
        rule.onAllNodesWithText("Anmelden")[1].performScrollTo().performClick()
        waitFor("Das ist keine Adresse, die Hamstern verwenden kann")
    }

    /** Den Scan selbst gibt es nur auf einem echten Handy, hier kommt sein Ergebnis direkt vom Server. */
    @Test fun `mit dem QR-Code von der Webseite anmelden`() {
        assumeTrue(testServer != null)
        val email = "qr-${UUID.randomUUID()}@example.org"
        val code = loginCode(testServer!!, email, "geheim-genug-123")
        openServer()
        val server = ApplicationProvider.getApplicationContext<HamsternApp>().serverSync
        server.scanned.value = code
        waitFor("Mit diesem Server verbinden?")
        shot("73-qr-verbinden")
        rule.onAllNodesWithText("Verbinden").onFirst().performClick()
        waitFor("Angemeldet als $email")
        waitFor("Zuletzt abgeglichen")

        // Derselbe Code gilt kein zweites Mal.
        tap("Abmelden")
        rule.onAllNodesWithText("Abmelden").onLast().performClick()
        waitFor("Adresse des Servers")
        server.scanned.value = code
        waitFor("Mit diesem Server verbinden?")
        rule.onAllNodesWithText("Verbinden").onFirst().performClick()
        waitFor("abgelaufen oder schon benutzt")
    }

    @Test fun `diktierte Artikel stehen auf der Liste`() {
        assumeTrue(testServer != null)
        val email = "ui-${UUID.randomUUID()}@example.org"
        openServer()
        tap("Neues Konto")
        type("Adresse des Servers", testServer!!)
        type("E-Mail", email)
        type("Passwort", "geheim-genug-123")
        tap("Konto anlegen")
        waitFor("Zuletzt abgeglichen")

        val assistant = TestAssistant(testServer!!, email, "geheim-genug-123")
        assistant.call("add_items", """{"items":[{"name":"Toast"},{"name":"Schnittlauch"},{"name":"Sahne"},{"name":"Salami"}]}""")
        tap("Jetzt abgleichen")
        waitFor("Zuletzt benutzt")
        shot("71-server-verbunden")

        tapIcon("Zurück")
        tapIcon("Zurück")
        // Ohne genannten Laden verteilt schon der Server.
        waitFor("Alles verteilt")
        rule.onAllNodesWithText("Läden").onFirst().performClick()
        rule.onAllNodesWithText("Rewe").onFirst().performClick()
        for (name in listOf("Toast", "Schnittlauch", "Sahne", "Salami")) waitFor(name)
        shot("72-diktiert")
    }

    @Test fun `mit einer Einladung in den Haushalt`() {
        assumeTrue(testServer != null)
        val id = UUID.randomUUID()
        val link = runBlocking {
            val api = ServerApi(testServer!!)
            val token = api.register(RegisterBody("Mia", "mia-$id@example.org", "geheim-genug-123", null)).accessToken
            InviteLink.parse(api.invite(token).url)!!
        }
        openServer()
        val server = ApplicationProvider.getApplicationContext<HamsternApp>().serverSync
        server.invited.value = link
        waitFor("Du bist in einen gemeinsamen Haushalt eingeladen")
        type("E-Mail", "andre-$id@example.org")
        type("Passwort", "geheim-genug-123")
        shot("74-eingeladen")
        tap("Konto anlegen")
        waitFor("Haushalt teilen?")
        shot("75-haushalt-teilen")
        rule.onAllNodesWithText("Beitreten").onFirst().performClick()
        waitFor("André (du)")
        rule.waitUntilAtLeastOneExists(hasText("Jemanden einladen") and isEnabled(), 15_000)
        tap("Jemanden einladen")
        waitFor("Link schicken")
        rule.onAllNodesWithText("Link schicken").onFirst().performScrollTo()
        shot("76-haushalt")
    }
}
