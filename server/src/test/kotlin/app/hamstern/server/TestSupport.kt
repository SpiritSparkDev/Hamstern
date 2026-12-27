package app.hamstern.server

import app.hamstern.server.api.RegisterRequest
import app.hamstern.server.api.TokenResponse
import app.hamstern.server.db.Db
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import io.ktor.http.contentType
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.testcontainers.postgresql.PostgreSQLContainer
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.minutes

/**
 * Tests laufen gegen ein echtes PostgreSQL: entweder TEST_DATABASE_URL (+ _USER/_PASSWORD)
 * oder automatisch per Testcontainers (Docker nötig).
 */
object TestDatabase {
    val dbConfig: DbConfig by lazy {
        val url = System.getenv("TEST_DATABASE_URL")
        if (url != null) {
            DbConfig(url, System.getenv("TEST_DATABASE_USER") ?: "postgres", System.getenv("TEST_DATABASE_PASSWORD") ?: "")
        } else {
            val pg = PostgreSQLContainer("postgres:17-alpine").also { it.start() }
            DbConfig(pg.jdbcUrl, pg.username, pg.password)
        }
    }

    val db: Db by lazy {
        Db(dbConfig).also {
            it.dataSource.connection.use { c ->
                c.createStatement().execute("DROP SCHEMA public CASCADE; CREATE SCHEMA public;")
                c.commit()
            }
            it.migrate()
        }
    }
}

fun testConfig(registrationCode: String? = null, webDir: Path? = null) = AppConfig(
    port = 0,
    publicUrl = "http://localhost",
    db = TestDatabase.dbConfig,
    jwt = JwtConfig(secret = "test-secret-test-secret-test-secret!", issuer = "test", accessTokenTtl = 15.minutes),
    refreshTokenTtl = 60.days,
    registrationCode = registrationCode,
    dataDir = Files.createTempDirectory("hamstern-test"),
    webDir = webDir,
)

fun withApp(registrationCode: String? = null, webDir: Path? = null, block: suspend ApplicationTestBuilder.(HttpClient) -> Unit) =
    testApplication {
        application { module(testConfig(registrationCode, webDir), TestDatabase.db) }
        val client = createClient {
            followRedirects = false
            install(ContentNegotiation) { json() }
        }
        block(client)
    }

suspend fun HttpClient.newAccount(email: String = "test-${UUID.randomUUID()}@example.org", name: String = "Anna"): TokenResponse =
    post("/api/v1/auth/register") {
        contentType(ContentType.Application.Json)
        setBody(RegisterRequest(name, email, TEST_PASSWORD))
    }.body()

const val TEST_PASSWORD = "geheim-genug-123"

/** Ein kleiner Bestand in dem Format, das die App schickt (Repository.exportShared). */
class TestPhone(private val name: String = "Anna") {
    val person = id()
    val household = id()
    val food = id()
    val dairy = id()
    val rewe = id()
    val lidl = id()
    val milk = id()
    val inbox = id()
    val reweList = id()
    val party = id()

    val tables: MutableMap<String, List<JsonObject>> = mutableMapOf(
        "person" to listOf(row("id" to person, "user_id" to null, "name" to name, "color" to 1, "updated_at" to OLD, "deleted_at" to null)),
        "household" to listOf(row("id" to household, "name" to "Zuhause", "created_by" to person, "updated_at" to OLD, "deleted_at" to null)),
        "household_member" to listOf(row("household_id" to household, "person_id" to person, "role" to "admin", "joined_at" to OLD)),
        "category" to listOf(category(food, null, 1, "Lebensmittel"), category(dairy, food, 2, "Molkerei")),
        "chain" to listOf(chain(rewe, "Rewe"), chain(lidl, "Lidl")),
        "chain_category" to listOf(row("chain_id" to rewe, "category_id" to dairy)),
        "product" to listOf(row("id" to milk, "name" to "Milch", "category_id" to dairy, "icon" to null, "created_by" to null, "updated_at" to OLD, "deleted_at" to null)),
        "shopping_list" to listOf(list(inbox, "Noch zu verteilen", inbox = true), list(reweList, "Rewe", chain = rewe), list(party, "Party")),
    )

    fun category(id: String, parent: String?, level: Int, name: String) =
        row("id" to id, "parent_id" to parent, "level" to level, "name" to name, "icon" to "x", "position" to 0, "updated_at" to OLD, "deleted_at" to null)

    fun chain(id: String, name: String) = row("id" to id, "name" to name, "color" to 0, "created_by" to null, "updated_at" to OLD, "deleted_at" to null)

    fun list(id: String, name: String, inbox: Boolean = false, chain: String? = null, visibility: String = "household") = row(
        "id" to id, "name" to name, "owner_id" to person, "visibility" to visibility, "is_inbox" to inbox,
        "household_id" to household.takeIf { visibility == "household" }, "default_chain_id" to chain, "created_at" to OLD, "updated_at" to OLD, "deleted_at" to null,
    )

    fun item(id: String, list: String, name: String, updatedAt: String = OLD, vararg more: Pair<String, Any?>) = row(
        *(mapOf<String, Any?>(
            "id" to id, "list_id" to list, "product_id" to null, "name" to name, "quantity" to null, "unit" to null, "category_id" to null, "note" to null, "url" to null,
            "only_at_chain" to false, "added_by" to person, "checked" to false, "checked_by" to null, "checked_at" to null, "checked_store_id" to null,
            "checked_chain_id" to null, "created_at" to OLD, "updated_at" to updatedAt, "deleted_at" to null,
        ) + more).toList().toTypedArray(),
    )

    fun export(tables: Map<String, List<JsonObject>> = this.tables, personal: Boolean = false): String = buildJsonObject {
        put("format", "hamstern-export")
        put("version", 1)
        put("me_id", person)
        if (personal) put("personal", true)
        put("tables", JsonObject(tables.mapValues { JsonArray(it.value) }))
    }.toString()

    companion object {
        const val OLD = "2026-12-01T10:00:00Z"
        fun id() = UUID.randomUUID().toString()
        fun row(vararg values: Pair<String, Any?>) = JsonObject(
            values.associate { (key, value) ->
                key to when (value) {
                    null -> JsonNull
                    is Boolean -> JsonPrimitive(value)
                    is Number -> JsonPrimitive(value)
                    else -> JsonPrimitive(value.toString())
                }
            },
        )
    }
}

suspend fun HttpClient.sync(account: TokenResponse, export: String) = post("/api/v1/sync") {
    bearerAuth(account.accessToken)
    setBody(TextContent(export, ContentType.Application.Json))
}

suspend fun HttpResponse.tables(): JsonObject {
    assertEquals(HttpStatusCode.OK, status, bodyAsText())
    return Json.parseToJsonElement(bodyAsText()).jsonObject.getValue("tables").jsonObject
}

fun JsonObject.rows(table: String): List<JsonObject> = getValue(table).jsonArray.map { it.jsonObject }
fun JsonObject.text(key: String): String? = getValue(key).jsonPrimitive.contentOrNull
