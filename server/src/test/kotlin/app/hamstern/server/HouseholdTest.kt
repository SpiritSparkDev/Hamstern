package app.hamstern.server

import app.hamstern.server.TestPhone.Companion.id
import app.hamstern.server.TestPhone.Companion.row
import app.hamstern.server.api.DeleteAccountRequest
import app.hamstern.server.api.ErrorResponse
import app.hamstern.server.api.HouseholdResponse
import app.hamstern.server.api.InviteCodeRequest
import app.hamstern.server.api.InvitePreviewResponse
import app.hamstern.server.api.InviteResponse
import app.hamstern.server.api.RegisterRequest
import app.hamstern.server.api.TokenResponse
import app.hamstern.server.assistants.ListService
import app.hamstern.server.assistants.NewItem
import app.hamstern.server.db.exec
import app.hamstern.server.db.query
import app.hamstern.server.sync.RevisionResponse
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.time.Instant
import java.time.OffsetDateTime
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val WEBSITE = """{"format":"hamstern-export","version":1,"personal":true,"tables":{}}"""

class HouseholdTest {
    private val annas = TestPhone("Anna")
    private val bens = TestPhone("Ben")

    private suspend fun HttpClient.invite(account: TokenResponse): String {
        val answer = post("/api/v1/household/invite") { bearerAuth(account.accessToken) }
        assertEquals(HttpStatusCode.Created, answer.status)
        val invite = answer.body<InviteResponse>()
        assertTrue(invite.url.startsWith("http://localhost/#einladung="))
        return invite.url.substringAfter("#einladung=")
    }

    private suspend fun HttpClient.send(account: TokenResponse, path: String, code: String = ""): HttpResponse = post("/api/v1/household/$path") {
        bearerAuth(account.accessToken)
        contentType(ContentType.Application.Json)
        setBody(InviteCodeRequest(code))
    }

    private suspend fun HttpClient.members(account: TokenResponse) = get("/api/v1/household") { bearerAuth(account.accessToken) }.body<HouseholdResponse>().members
    private suspend fun HttpClient.revision(account: TokenResponse) = get("/api/v1/sync/revision") { bearerAuth(account.accessToken) }.body<RevisionResponse>().revision
    private suspend fun HttpClient.seen(account: TokenResponse, export: String = WEBSITE): JsonObject = sync(account, export).tables()
    private fun JsonObject.names(table: String) = rows(table).filter { it.text("deleted_at") == null }.map { it.text("name") }

    private fun time(row: JsonObject) = OffsetDateTime.parse(row.text("updated_at")!!).toInstant()

    /** Anna und Ben, jeder mit eigenem Konto und eigenem Handy, danach in einem Haushalt. */
    private suspend fun HttpClient.together(): Pair<TokenResponse, TokenResponse> {
        val anna = newAccount(name = "Anna")
        val ben = newAccount(name = "Ben")
        seen(anna, annas.export(personal = true))
        seen(ben, bens.export(personal = true))
        assertEquals(HttpStatusCode.OK, send(ben, "join", invite(anna)).status)
        return anna to ben
    }

    /** Ein kleinster Stand mit nur diesen Zeilen, wie ihn die Webseite schickt. */
    private fun change(vararg tables: Pair<String, List<JsonObject>>) = annas.export(mapOf(*tables), personal = true).replace(Regex("\"me_id\":\"[^\"]*\","), "")

    @Test
    fun `two accounts share a household and everything they had`() = withApp { client ->
        annas.tables["item"] = listOf(annas.item(id(), annas.inbox, "Milch"))
        bens.tables["item"] = listOf(bens.item(id(), bens.inbox, "Brot"))
        val (anna, ben) = client.together()
        for (account in listOf(anna, ben)) {
            val tables = client.seen(account)
            assertEquals(setOf<String?>("Milch", "Brot"), tables.names("item").toSet())
            assertEquals(1, tables.names("household").size)
            // Aus zwei Töpfen wird einer, und beide Artikel liegen darin.
            val inbox = tables.rows("shopping_list").single { it.text("is_inbox") == "true" && it.text("deleted_at") == null }
            assertTrue(tables.rows("item").all { it.text("list_id") == inbox.text("id") })
            assertEquals(setOf<String?>("Anna", "Ben"), tables.names("person").toSet())
        }
        assertEquals(listOf("Anna" to false, "Ben" to true), client.members(ben).map { it.name to it.me })

        // Schickt ein Handy danach noch einmal alles, was es kennt, ändert sich nichts mehr.
        val before = client.revision(anna)
        client.seen(ben, bens.export(personal = true))
        assertEquals(before, client.revision(anna))

        val item = id()
        client.seen(ben, change("item" to listOf(annas.item(item, annas.inbox, "Käse", more = arrayOf("added_by" to bens.person)))))
        assertTrue(client.revision(anna) > before)
        assertTrue("Käse" in client.seen(anna).names("item"))
    }

    @Test
    fun `personal lists stay with their account`() = withApp { client ->
        val secret = id()
        annas.tables["shopping_list"] = annas.tables.getValue("shopping_list") + annas.list(secret, "Geschenke", visibility = "private")
        val ring = id()
        annas.tables["item"] = listOf(annas.item(ring, secret, "Ring"))
        annas.tables["item_chain"] = listOf(row("item_id" to ring, "chain_id" to annas.rewe))
        val (anna, ben) = client.together()
        assertTrue("Geschenke" in client.seen(anna).names("shopping_list"))
        assertEquals(annas.rewe, client.seen(anna).rows("item_chain").single().text("chain_id"))
        val answer = client.seen(ben)
        assertFalse("Geschenke" in answer.toString() || "Ring" in answer.toString() || ring in answer.toString() || "owner_user_id" in answer.toString())

        // Wer die Kennung kennt oder sich als Anna ausgibt, kommt trotzdem nicht heran.
        val pretend = client.seen(ben, annas.export(emptyMap(), personal = true))
        assertFalse("Ring" in pretend.toString())
        client.seen(ben, change(
            "shopping_list" to listOf(JsonObject(annas.list(secret, "Meins") + ("updated_at" to JsonPrimitive("2030-01-01T00:00:00Z")))),
            "item" to listOf(annas.item(id(), secret, "Untergeschoben", "2030-01-01T00:00:00Z")),
        ))
        assertEquals(listOf<String?>("Ring"), client.seen(anna).names("item"))
        assertFalse("Ring" in client.seen(ben).toString())

        // Eine App, die private Listen nicht abgleicht, bekommt auch die eigenen nicht.
        assertFalse("Ring" in client.seen(anna, annas.export(emptyMap())).toString())
    }

    @Test
    fun `assistants only see shared lists`() = withApp { client ->
        annas.tables["shopping_list"] = annas.tables.getValue("shopping_list") + annas.list(id(), "Geschenke", visibility = "private")
        val anna = client.newAccount()
        client.seen(anna, annas.export(personal = true))
        val user = UUID.fromString(anna.user.id)
        val service = ListService(TestDatabase.db)
        assertFalse("Geschenke" in service.show(user))
        assertTrue("nicht eingetragen" in service.add(user, listOf(NewItem("Ring", null, null, null, "Geschenke"))))
        assertFalse("Ring" in service.show(user))
    }

    @Test
    fun `personal lists do not influence where assistants put things`() = withApp { client ->
        val secret = id()
        val milk = id()
        val ring = id()
        bens.tables["shopping_list"] = bens.tables.getValue("shopping_list") + bens.list(secret, "Bens Lidl", chain = bens.lidl, visibility = "private")
        bens.tables["item"] = listOf(bens.item(milk, secret, "Bens Milch"), bens.item(ring, secret, "Ring"))
        bens.tables["item_chain"] = listOf(milk, ring).map { row("item_id" to it, "chain_id" to bens.lidl) }
        val (anna, ben) = client.together()
        assertTrue("Ring" in client.seen(ben).names("item"))
        val service = ListService(TestDatabase.db)
        val answer = service.add(UUID.fromString(anna.user.id), listOf(NewItem("Ring", null, null, null, null), NewItem("Bens Milch", null, null, null, null)))
        // Weder "steht schon auf" noch der Laden, den nur Ben privat notiert hat.
        assertEquals(List(2) { true }, answer.lines().map { it.endsWith("eingetragen auf „Noch zu verteilen“.") }, answer)
    }

    @Test
    fun `making a shared list private takes it away from the others and back`() = withApp { client ->
        val party = annas.party
        val cake = id()
        annas.tables["item"] = listOf(annas.item(cake, party, "Torte"))
        val (anna, ben) = client.together()
        assertTrue("Torte" in client.seen(ben).names("item"))

        val later = "2026-12-20T10:00:00Z"
        fun party(visibility: String, at: String) = JsonObject(annas.list(party, "Überraschung", visibility = visibility) + ("updated_at" to JsonPrimitive(at)))
        client.seen(anna, change("shopping_list" to listOf(party("private", later))))
        val gone = client.seen(ben)
        assertNotNull(gone.rows("shopping_list").single { it.text("id") == party }.text("deleted_at"))
        assertNotNull(gone.rows("item").single { it.text("id") == cake }.text("deleted_at"))
        assertFalse("Torte" in gone.toString() || "Überraschung" in gone.toString())
        assertTrue("Torte" in client.seen(anna).names("item"))

        // Ben hatte sie ohne Netz noch später umbenannt. Sein Handy muss die Löschung trotzdem übernehmen.
        val mine = "2026-12-21T10:00:00Z"
        val answer = client.seen(ben, change("shopping_list" to listOf(JsonObject(annas.list(party, "Silvester") + ("updated_at" to JsonPrimitive(mine))))))
        assertTrue(time(answer.rows("shopping_list").single { it.text("id") == party }) > Instant.parse(mine))
        val steady = client.revision(ben)
        client.seen(ben, change("shopping_list" to listOf(answer.rows("shopping_list").single { it.text("id") == party })))
        assertEquals(steady, client.revision(ben))

        // Wieder gemeinsam: Auch der gelöschte Artikel kommt zurück, mit jüngerem Stand als die Löschung.
        val removed = time(answer.rows("item").single { it.text("id") == cake })
        client.seen(anna, change("shopping_list" to listOf(party("household", "2026-12-22T10:00:00Z"))))
        val back = client.seen(ben).rows("item").single { it.text("id") == cake }
        assertEquals("Torte", back.text("name"))
        assertTrue(time(back) > removed)
    }

    @Test
    fun `an item moved to a private list disappears for the others`() = withApp { client ->
        val secret = id()
        annas.tables["shopping_list"] = annas.tables.getValue("shopping_list") + annas.list(secret, "Geschenke", visibility = "private")
        val item = id()
        annas.tables["item"] = listOf(annas.item(item, annas.inbox, "Buch"))
        val (anna, ben) = client.together()
        client.seen(anna, change("item" to listOf(annas.item(item, secret, "Buch für Ben", "2030-01-01T00:00:00Z"))))
        val gone = client.seen(ben).rows("item").single()
        assertNotNull(gone.text("deleted_at"))
        assertEquals("", gone.text("name"))
    }

    @Test
    fun `invitations work once and only while they are open`() = withApp(registrationCode = "familie") { client ->
        suspend fun register(name: String, invite: String?, code: String?) = client.post("/api/v1/auth/register") {
            contentType(ContentType.Application.Json)
            setBody(RegisterRequest(name, "$name-${UUID.randomUUID()}@example.org", TEST_PASSWORD, code, invite))
        }
        val anna = register("Anna", null, "familie").body<TokenResponse>()
        assertEquals("invalid_registration_code", register("Ben", "falsch", null).body<ErrorResponse>().error)
        val old = client.invite(anna)
        val code = client.invite(anna)
        // Nur die neueste gilt.
        assertEquals(HttpStatusCode.Forbidden, register("Ben", old, null).status)
        val ben = register("Ben", code, null).body<TokenResponse>()
        assertEquals("invalid_invite", client.send(ben, "invite/check", old).body<ErrorResponse>().error)
        val preview = client.send(ben, "invite/check", code).body<InvitePreviewResponse>()
        assertEquals("Anna", preview.from)
        assertEquals(listOf("Anna"), preview.members)
        assertEquals("already_member", client.send(anna, "join", code).body<ErrorResponse>().error)

        assertEquals(listOf("Anna", "Ben"), client.send(ben, "join", code).body<HouseholdResponse>().members.map { it.name })
        val cem = register("Cem", null, "familie").body<TokenResponse>()
        assertEquals("invalid_invite", client.send(cem, "join", code).body<ErrorResponse>().error)

        val expired = client.invite(anna)
        TestDatabase.db.sql { exec("UPDATE space_invite SET expires_at = now() - interval '1 second'") }
        assertEquals("invalid_invite", client.send(cem, "join", expired).body<ErrorResponse>().error)
        val revoked = client.invite(ben)
        client.delete("/api/v1/household/invite") { bearerAuth(anna.accessToken) }
        assertEquals("invalid_invite", client.send(cem, "join", revoked).body<ErrorResponse>().error)
        assertEquals(HttpStatusCode.Unauthorized, client.get("/api/v1/household").status)
    }

    @Test
    fun `someone who only uses the website gets a person and keeps it when the app arrives`() = withApp { client ->
        val anna = client.newAccount(name = "Anna")
        client.seen(anna, annas.export(personal = true))
        val ben = client.newAccount(name = "Ben")
        client.send(ben, "join", client.invite(anna))
        val before = client.seen(ben)
        val created = before.rows("person").single { it.text("name") == "Ben" }.text("id")!!
        val item = id()
        client.seen(ben, change(
            "item" to listOf(annas.item(item, annas.inbox, "Tee", more = arrayOf("added_by" to created))),
            "item_requester" to listOf(row("item_id" to item, "person_id" to created, "share" to 1)),
        ))
        // Ben installiert die App. Sie hat ihre eigene Person.
        client.seen(ben, bens.export(personal = true))
        val after = client.seen(anna)
        assertEquals(listOf(bens.person), after.rows("person").filter { it.text("name") == "Ben" && it.text("deleted_at") == null }.map { it.text("id") })
        assertEquals(bens.person, after.rows("item").single().text("added_by"))
        assertEquals(bens.person, after.rows("item_requester").single().text("person_id"))
        // Für Einkäufe vor dem Beitritt zahlt Ben nicht mit.
        assertTrue(after.rows("household_member").filter { it.text("person_id") == bens.person }.all { it.text("joined_at")!! > "2026-12-02" })
    }

    @Test
    fun `leaving takes a copy and separates the lists`() = withApp { client ->
        annas.tables["item"] = listOf(annas.item(id(), annas.inbox, "Milch"))
        val secret = id()
        bens.tables["shopping_list"] = bens.tables.getValue("shopping_list") + bens.list(secret, "Bens Liste", visibility = "private")
        bens.tables["item"] = listOf(bens.item(id(), secret, "Bier"))
        val (anna, ben) = client.together()
        val before = client.revision(ben)
        assertEquals(listOf("Ben"), client.send(ben, "leave").body<HouseholdResponse>().members.map { it.name })
        assertTrue(client.revision(ben) > before)
        assertEquals(setOf<String?>("Milch", "Bier"), client.seen(ben).names("item").toSet())
        assertEquals(listOf("Anna"), client.members(anna).map { it.name })
        client.seen(anna, change("item" to listOf(annas.item(id(), annas.inbox, "Geheim"))))
        assertFalse("Geheim" in client.seen(ben).names("item"))
        val left = TestDatabase.db.sql { query("SELECT count(*) FROM shopping_list WHERE id = ?", UUID.fromString(secret)) { it.getInt(1) }.single() }
        assertEquals(1, left)
        assertEquals("not_shared", client.send(ben, "leave").body<ErrorResponse>().error)
        // Und wieder zurück.
        assertEquals(HttpStatusCode.OK, client.send(ben, "join", client.invite(anna)).status)
        assertTrue("Geheim" in client.seen(ben).names("item"))
    }

    @Test
    fun `deleting an account removes its personal lists but not the household`() = withApp { client ->
        val secret = id()
        val item = id()
        bens.tables["shopping_list"] = bens.tables.getValue("shopping_list") + bens.list(secret, "Bens Liste", visibility = "private")
        bens.tables["item"] = listOf(bens.item(item, bens.inbox, "Bier"))
        bens.tables["price"] = listOf(row(
            "id" to id(), "chain_id" to bens.rewe, "name" to "Bier", "item_id" to item, "amount_cents" to 99, "quantity" to 1, "observed_at" to TestPhone.OLD, "updated_at" to TestPhone.OLD,
        ))
        val (anna, ben) = client.together()
        client.seen(ben, change("item" to listOf(bens.item(item, secret, "Bier", "2030-01-01T00:00:00Z"))))
        val deleted = client.delete("/api/v1/me") {
            bearerAuth(ben.accessToken)
            contentType(ContentType.Application.Json)
            setBody(DeleteAccountRequest(TEST_PASSWORD))
        }
        assertEquals(HttpStatusCode.NoContent, deleted.status)
        val tables = client.seen(anna)
        assertNull(tables.rows("price").single().text("item_id"))
        assertEquals(listOf("Anna"), client.members(anna).map { it.name })
        assertEquals(0, TestDatabase.db.sql { query("SELECT count(*) FROM shopping_list WHERE id = ?", UUID.fromString(secret)) { it.getInt(1) }.single() })
    }
}
