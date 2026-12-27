package app.hamstern.sync

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.hamstern.data.AppData
import app.hamstern.data.Feature
import app.hamstern.data.HamsternDb
import app.hamstern.data.Place
import app.hamstern.data.Preferences
import app.hamstern.data.Repository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.Instant
import java.util.UUID

private const val PASSWORD = "geheim-genug-123"

@RunWith(AndroidJUnit4::class)
@Config(sdk = [36], application = android.app.Application::class)
class ServerSyncTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val databases = mutableListOf<HamsternDb>()
    private val email = "app-${UUID.randomUUID()}@example.org"

    @After fun tearDown() {
        scope.cancel()
        databases.forEach { it.close() }
    }

    private suspend fun device(name: String): Repository {
        context.getSharedPreferences("hamstern", Context.MODE_PRIVATE).edit().clear().commit()
        val db = Room.inMemoryDatabaseBuilder(context, HamsternDb::class.java).build().also(databases::add)
        return Repository(db, Preferences(context), scope).also { it.prepare(); it.createMe(name) }
    }

    private suspend fun Repository.await(what: (AppData) -> Boolean): AppData = withTimeout(20_000) { data.first { it?.inbox != null && what(it) }!! }
    private fun AppData.has(name: String) = items.any { it.item.name == name }

    @Test fun `Adressen`() {
        assertEquals("https://hamstern.example.org", ServerApi.normalizeUrl(" Hamstern.Example.org/ "))
        assertEquals("https://example.org:8443/liste", ServerApi.normalizeUrl("https://example.org:8443/liste"))
        assertEquals("https://example.org", ServerApi.normalizeUrl("https://example.org/mcp"))
        assertEquals("http://localhost:8080", ServerApi.normalizeUrl("http://localhost:8080"))
        // Passwort und Listen gehen nie unverschlüsselt durchs Netz.
        assertNull(ServerApi.normalizeUrl("http://example.org"))
        assertNull(ServerApi.normalizeUrl("https://jemand@example.org"))
        assertNull(ServerApi.normalizeUrl("ftp://example.org"))
        assertNull(ServerApi.normalizeUrl("mein server"))
        assertNull(ServerApi.normalizeUrl(""))
    }

    @Test fun `zwei Handys und ein Assistent am selben Server`() = runBlocking {
        assumeTrue(testServer != null)
        val url = testServer!!
        val andre = device("André")
        andre.quickAdd(andre.await { true }.inbox!!.id, "Milch")
        val secret = andre.saveList(null, "Geschenke", null, private = true)
        andre.quickAdd(secret, "Ring")
        val first = ServerSync(andre, scope)
        first.register(url, email, PASSWORD, "")
        assertTrue(first.problem, first.syncNow())

        val mia = device("Mia")
        mia.quickAdd(mia.await { true }.inbox!!.id, "Brot")
        val second = ServerSync(mia, scope)
        second.login(url, email, PASSWORD)
        try {
            first.start()
            second.start()
            // Aus zwei Haushalten und zwei Töpfen wird je einer, von selbst und auf beiden Handys derselbe.
            val a = andre.await { it.has("Brot") && it.persons.size == 2 }
            val b = mia.await { it.has("Milch") && it.inbox!!.id == a.inbox!!.id }
            // Dasselbe Konto, also auch dieselben privaten Listen.
            assertTrue(b.has("Ring"))

            TestAssistant(url, email, PASSWORD).call("add_items", """{"items":[{"name":"Toast"},{"name":"Sahne","quantity":2,"unit":"Becher"}]}""")
            val dictated = andre.await { it.has("Toast") && it.has("Sahne") }.items.first { it.item.name == "Sahne" }.item
            assertEquals("Becher", dictated.unit)
            mia.await { it.has("Toast") }

            // Abgelaufenes Token wird unbemerkt erneuert.
            andre.preferences.updateServer { it?.copy(expiresAt = Instant.EPOCH) }
            assertEquals(listOf("Claude"), first.assistants().assistants.map { it.name })
            first.removeAssistant(first.assistants().assistants.single().id)
            assertTrue(first.assistants().assistants.isEmpty())

            // Was kurz vor dem Schließen eingetippt wurde, kommt noch an.
            andre.quickAdd(a.inbox!!.id, "Kaffee")
            first.stop()
            mia.await { it.has("Kaffee") }
        } finally {
            first.stop()
            second.stop()
        }

        first.logout()
        assertNull(andre.preferences.server.value)
        assertTrue(andre.await { true }.has("Toast"))
        val wrong = assertThrows(ServerException::class.java) { runBlocking { first.login(url, email, "falsch-falsch") } }
        assertEquals("invalid_credentials", wrong.code)

        // Abgeschaltet spricht die App nicht mehr mit dem Server.
        mia.preferences.setFeatures(listOf(Feature.SERVER), false)
        assertFalse(Feature.SERVER in mia.preferences.features.value)
    }

    @Test fun `QR-Code von der Webseite`() {
        assertEquals(LoginCode("https://hamstern.example.org", "abc-_1"), LoginCode.parse("hamstern:login:1:abc-_1:https://hamstern.example.org"))
        assertEquals("http://localhost:8080", LoginCode.parse("hamstern:login:1:abc:http://localhost:8080")!!.url)
        for (text in listOf("https://example.org", "hamstern:login:1:abc", "hamstern:login:1::https://example.org", "hamstern:login:1:abc:http://example.org", "hamstern:login:2:abc:https://example.org")) {
            assertNull(text, LoginCode.parse(text))
        }
    }

    /** So legt die Webseite los (Book.prepare in logic.js): Haushalt und Topf ohne Person, denn die gibt es erst mit der App. */
    @Test fun `erst die Webseite, dann das Handy`() = runBlocking {
        assumeTrue(testServer != null)
        val url = testServer!!
        val (household, inbox, item) = List(3) { UUID.randomUUID().toString() }
        val at = "2026-12-20T10:00:00.000Z"
        val api = ServerApi(url)
        val token = api.register(RegisterBody("André", email, PASSWORD, null)).accessToken
        api.sync(
            token,
            """{"format":"hamstern-export","version":1,"exported_at":"$at","me_id":null,"tables":{
                "household":[{"id":"$household","name":"Mein Haushalt","created_by":null,"updated_at":"$at","deleted_at":null}],
                "shopping_list":[{"id":"$inbox","name":"Noch zu verteilen","owner_id":null,"visibility":"household","is_inbox":true,"household_id":"$household","default_chain_id":null,"created_at":"$at","updated_at":"$at","deleted_at":null}],
                "item":[{"id":"$item","list_id":"$inbox","name":"Vom PC","quantity":null,"unit":null,"only_at_chain":false,"checked":false,"created_at":"$at","updated_at":"$at","deleted_at":null}]}}""",
        )

        val phone = device("André")
        phone.quickAdd(phone.await { true }.inbox!!.id, "Vom Handy")
        val sync = ServerSync(phone, scope)
        sync.login(url, email, PASSWORD)
        assertTrue(sync.problem, sync.syncNow())
        val data = phone.await { it.has("Vom PC") && it.has("Vom Handy") }
        assertEquals(inbox, data.inbox!!.id)
        assertEquals(2, data.undistributed.size)
        assertEquals(listOf("André"), data.persons.map { it.name })
    }

    @Test fun `Einladungslinks`() {
        assertEquals(InviteLink("https://hamstern.example.org", "ab-_1"), InviteLink.parse("https://hamstern.example.org/#einladung=ab-_1"))
        assertEquals("http://localhost:8080", InviteLink.parse("http://localhost:8080/#einladung=abc")!!.url)
        for (text in listOf("https://example.org", "https://example.org/#einladung=", "http://example.org/#einladung=abc", "https://example.org/#einladung=a b", "hamstern:login:1:abc:https://example.org")) {
            assertNull(text, InviteLink.parse(text))
        }
    }

    @Test fun `zwei Konten in einem Haushalt`() = runBlocking {
        assumeTrue(testServer != null)
        val url = testServer!!
        val andre = device("André")
        andre.quickAdd(andre.await { true }.inbox!!.id, "Milch")
        val secret = andre.saveList(null, "Geschenke", null, private = true)
        andre.quickAdd(secret, "Ring")
        val first = ServerSync(andre, scope)
        first.register(url, email, PASSWORD, "")
        assertTrue(first.problem, first.syncNow())
        val link = InviteLink.parse(first.invite().url)!!

        val mia = device("Mia")
        mia.quickAdd(mia.await { true }.inbox!!.id, "Brot")
        val second = ServerSync(mia, scope)
        second.register(url, "mia-$email", PASSWORD, "", link.code)
        assertEquals("André", second.checkInvite(link.code).from)
        second.join(link.code)
        assertEquals(listOf("André", "Mia"), second.household().members.map { it.name })

        assertTrue(first.problem, first.syncNow())
        val a = andre.await { it.has("Brot") && it.persons.size == 2 }
        val b = mia.await { it.has("Milch") && it.inbox!!.id == a.inbox!!.id }
        // Beide Artikel wurden gleich auf die Läden verteilt. Jeder Laden hat danach nur noch eine gemeinsame Liste.
        assertEquals(listOf("Brot", "Milch"), b.openItems.map { it.item.name }.sorted())
        assertTrue(b.undistributed.isEmpty() && b.openItems.all { it.chainIds.size > 1 })
        assertEquals(b.shopLists.size, b.shopLists.distinctBy { it.defaultChainId }.size)
        assertFalse(b.has("Ring") || b.lists.any { it.name == "Geschenke" })

        // Das zweite Gerät desselben Kontos bekommt die private Liste.
        val tablet = device("André")
        val third = ServerSync(tablet, scope)
        third.login(url, email, PASSWORD)
        assertTrue(third.problem, third.syncNow())
        assertTrue(tablet.await { it.has("Ring") }.lists.any { it.name == "Geschenke" })

        // Wird etwas Gemeinsames privat, verschwindet es bei Mia, und danach herrscht Ruhe.
        val milk = a.items.first { it.item.name == "Milch" }.item.id
        andre.assign(listOf(milk), Place(secret, emptySet()))
        assertTrue(first.problem, first.syncNow())
        assertTrue(second.problem, second.syncNow())
        mia.await { !it.has("Milch") && it.items.none { row -> row.item.name.isEmpty() } }
        val calm = mia.serverFingerprint()
        assertTrue(second.problem, second.syncNow())
        assertEquals(calm, mia.serverFingerprint())
        assertTrue(andre.await { true }.has("Milch"))

        second.leave()
        assertEquals(1, second.household().members.size)
        andre.quickAdd(a.inbox!!.id, "Kaffee")
        assertTrue(first.syncNow() && second.syncNow())
        assertFalse(mia.await { true }.has("Kaffee"))
        assertTrue(mia.await { true }.has("Brot"))
    }
}
