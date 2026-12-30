package app.hamstern.server

import app.hamstern.server.TestPhone.Companion.id
import app.hamstern.server.TestPhone.Companion.row
import app.hamstern.server.api.DeleteAccountRequest
import app.hamstern.server.api.ErrorResponse
import app.hamstern.server.api.TokenResponse
import app.hamstern.server.db.query
import app.hamstern.server.sync.RevisionResponse
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.client.statement.bodyAsText
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.time.Instant
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SyncTest {
    private val phone = TestPhone()

    private suspend fun HttpClient.revision(account: TokenResponse) =
        get("/api/v1/sync/revision") { bearerAuth(account.accessToken) }.body<RevisionResponse>().revision

    @Test
    fun `everything comes back unchanged and a repeat changes nothing`() = withApp { client ->
        val account = client.newAccount()
        assertEquals(0, client.revision(account))
        val item = id()
        phone.tables["item"] = listOf(phone.item(item, phone.inbox, "Äpfel", more = arrayOf("quantity" to 1.5, "unit" to "kg")))
        phone.tables["item_requester"] = listOf(row("item_id" to item, "person_id" to phone.person, "share" to 2))

        val tables = client.sync(account, phone.export()).tables()
        for ((name, rows) in phone.tables) assertEquals(rows.size, tables.rows(name).size, name)
        val back = tables.rows("item").single()
        assertEquals("Äpfel", back.text("name"))
        assertEquals(0, back.text("quantity")!!.toBigDecimal().compareTo("1.5".toBigDecimal()))
        assertEquals(Instant.parse(TestPhone.OLD), java.time.OffsetDateTime.parse(back.text("updated_at")!!).toInstant())
        assertTrue("space_id" !in back)

        assertEquals(1, client.revision(account))
        client.sync(account, phone.export()).tables()
        assertEquals(1, client.revision(account))
    }

    @Test
    fun `younger row wins and brings its children`() = withApp { client ->
        val account = client.newAccount()
        val item = id()
        phone.tables["item"] = listOf(phone.item(item, phone.inbox, "Brot"))
        phone.tables["item_chain"] = listOf(row("item_id" to item, "chain_id" to phone.rewe))
        client.sync(account, phone.export()).tables()

        phone.tables["item"] = listOf(phone.item(item, phone.inbox, "Toast", "2026-12-02T10:00:00Z"))
        phone.tables["item_chain"] = listOf(row("item_id" to item, "chain_id" to phone.lidl))
        val newer = client.sync(account, phone.export()).tables()
        assertEquals("Toast", newer.rows("item").single().text("name"))
        assertEquals(phone.lidl, newer.rows("item_chain").single().text("chain_id"))

        phone.tables["item"] = listOf(phone.item(item, phone.inbox, "Uralt", "2026-11-02T10:00:00Z"))
        phone.tables["item_chain"] = emptyList()
        val older = client.sync(account, phone.export()).tables()
        assertEquals("Toast", older.rows("item").single().text("name"))
        assertEquals(phone.lidl, older.rows("item_chain").single().text("chain_id"))
    }

    @Test
    fun `icon and color survive a change from an older app`() = withApp { client ->
        val account = client.newAccount()
        val item = id()
        phone.tables["product"] = phone.tables.getValue("product").map { JsonObject(it + row("color" to 4)) }
        phone.tables["item"] = listOf(phone.item(item, phone.inbox, "Fugenkratzer", more = arrayOf("icon" to "tool", "color" to 3)))
        client.sync(account, phone.export()).tables()

        // Die ältere App kennt die Felder nicht und schickt sie gar nicht erst.
        phone.tables["product"] = phone.tables.getValue("product").map { JsonObject(it - "color" + row("updated_at" to "2026-12-02T10:00:00Z")) }
        phone.tables["item"] = listOf(phone.item(item, phone.inbox, "Fugenkratzer", "2026-12-02T10:00:00Z", "quantity" to 2))
        val kept = client.sync(account, phone.export()).tables()
        assertEquals("4", kept.rows("product").single().text("color"))
        val row = kept.rows("item").single()
        assertEquals(listOf("tool", "3"), listOf(row.text("icon"), row.text("color")))
        assertEquals(0, row.text("quantity")!!.toBigDecimal().compareTo("2".toBigDecimal()))

        // Eine neue App, die sie leert, meint das auch so.
        phone.tables["item"] = listOf(phone.item(item, phone.inbox, "Fugenkratzer", "2026-12-03T10:00:00Z", "icon" to null, "color" to null))
        val cleared = client.sync(account, phone.export()).tables().rows("item").single()
        assertNull(cleared.text("icon"))
        assertNull(cleared.text("color"))
    }

    @Test
    fun `private lists and dangling references stay out`() = withApp { client ->
        val account = client.newAccount()
        val secret = id()
        phone.tables["shopping_list"] = phone.tables.getValue("shopping_list") + phone.list(secret, "Geschenke", visibility = "private")
        val kept = id()
        phone.tables["item"] = listOf(
            phone.item(id(), secret, "Ring"),
            phone.item(id(), id(), "Ohne Liste"),
            phone.item(kept, phone.inbox, "Milch", more = arrayOf("product_id" to id(), "category_id" to phone.dairy)),
        )
        phone.tables["item_chain"] = listOf(row("item_id" to kept, "chain_id" to id()))
        val tables = client.sync(account, phone.export()).tables()
        assertTrue(tables.rows("shopping_list").none { it.text("name") == "Geschenke" })
        val item = tables.rows("item").single()
        assertEquals("Milch", item.text("name"))
        assertNull(item.text("product_id"))
        assertEquals(phone.dairy, item.text("category_id"))
        assertTrue(tables.rows("item_chain").isEmpty())
    }

    @Test
    fun `planned meals keep their order and survive older apps`() = withApp { client ->
        val account = client.newAccount()
        val meal = id()
        val item = id()
        fun entry(position: Int, name: String, itemId: String?) =
            row("meal_id" to meal, "position" to position, "name" to name, "quantity" to 500, "unit" to "g", "item_id" to itemId, "item_created" to true, "at_home" to false)
        phone.tables["item"] = listOf(phone.item(item, phone.inbox, "Hackfleisch"))
        val planned = row("id" to meal, "day" to "2026-12-31", "slot" to "dinner", "name" to "Lasagne", "servings" to 4, "created_by" to phone.person, "created_at" to TestPhone.OLD, "updated_at" to TestPhone.OLD, "deleted_at" to null)
        // Der zweite Artikel ist dem Server unbekannt: Die Zutat bleibt, der Verweis fällt weg.
        client.sync(account, phone.export(phone.tables + mapOf("meal" to listOf(planned), "meal_item" to listOf(entry(1, "Käse", id()), entry(0, "Hackfleisch", item))))).tables()

        // Eine ältere App kennt die Tabellen nicht und schickt sie gar nicht erst.
        val tables = client.sync(account, phone.export()).tables()
        assertEquals("2026-12-31", tables.rows("meal").single().text("day"))
        val entries = tables.rows("meal_item").sortedBy { it.text("position") }
        assertEquals(listOf("Hackfleisch", "Käse"), entries.map { it.text("name") })
        assertEquals(listOf(item, null), entries.map { it.text("item_id") })
    }

    @Test
    fun `accounts do not see each other even with the same ids`() = withApp { client ->
        val anna = client.newAccount()
        val ben = client.newAccount()
        val item = id()
        client.sync(anna, phone.export(phone.tables + ("item" to listOf(phone.item(item, phone.inbox, "Annas Brot"))))).tables()
        val bens = client.sync(ben, phone.export()).tables()
        assertTrue(bens.rows("item").isEmpty())
        client.sync(ben, phone.export(phone.tables + ("item" to listOf(phone.item(item, phone.inbox, "Bens Brot", "2026-12-03T10:00:00Z"))))).tables()
        assertEquals("Annas Brot", client.sync(anna, phone.export()).tables().rows("item").single().text("name"))
    }

    @Test
    fun `bad data is refused without leaving traces`() = withApp { client ->
        val account = client.newAccount()
        val tooLong = phone.export(phone.tables + ("item" to listOf(phone.item(id(), phone.inbox, "x".repeat(200)))))
        val refused = client.sync(account, tooLong)
        assertEquals(HttpStatusCode.UnprocessableEntity, refused.status)
        assertEquals("invalid_data", refused.body<ErrorResponse>().error)
        assertEquals(0, client.revision(account))
        assertEquals("invalid_export", client.sync(account, "[]").body<ErrorResponse>().error)
        assertEquals("invalid_export", client.sync(account, "kein json").body<ErrorResponse>().error)
        assertEquals("unsupported_version", client.sync(account, """{"format":"hamstern-export","version":2,"tables":{}}""").body<ErrorResponse>().error)
        assertEquals(HttpStatusCode.PayloadTooLarge, client.sync(account, " ".repeat(10 * 1024 * 1024 + 1)).status)
        assertEquals(HttpStatusCode.Unauthorized, client.get("/api/v1/sync/revision").status)
    }

    @Test
    fun `deleting the account deletes its lists`() = withApp { client ->
        val account = client.newAccount()
        client.sync(account, phone.export()).tables()
        suspend fun left() = TestDatabase.db.sql { query("SELECT count(*) FROM person WHERE id = ?", UUID.fromString(phone.person)) { it.getInt(1) }.single() }
        assertEquals(1, left())
        val deleted = client.delete("/api/v1/me") {
            bearerAuth(account.accessToken)
            contentType(ContentType.Application.Json)
            setBody(DeleteAccountRequest(TEST_PASSWORD))
        }
        assertEquals(HttpStatusCode.NoContent, deleted.status)
        assertEquals(0, left())
    }

    @Test
    fun `a device without its own person learns who it is`() = withApp { client ->
        val account = client.newAccount()
        suspend fun me(export: String) = Json.parseToJsonElement(client.sync(account, export).bodyAsText()).jsonObject["me_id"]?.jsonPrimitive?.contentOrNull
        val website = """{"format":"hamstern-export","version":1,"tables":{}}"""
        assertNull(me(website))
        assertEquals(phone.person, me(phone.export()))
        assertEquals(phone.person, me(website))
    }
}
