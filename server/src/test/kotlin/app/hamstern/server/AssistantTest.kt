package app.hamstern.server

import app.hamstern.server.TestPhone.Companion.row
import app.hamstern.server.TestPhone.Companion.id
import app.hamstern.server.api.TokenResponse
import app.hamstern.server.assistants.AssistantsResponse
import app.hamstern.server.assistants.START_ASSORTMENTS
import app.hamstern.server.assistants.START_PRODUCTS
import app.hamstern.server.assistants.isAllowedRedirect
import app.hamstern.server.db.exec
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.delete
import io.ktor.client.request.forms.submitForm
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.Url
import io.ktor.http.content.TextContent
import io.ktor.http.parameters
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.security.MessageDigest
import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val CALLBACK = "https://claude.ai/api/mcp/auth_callback"
private const val VERIFIER = "ein-langer-zufaelliger-text-mit-mehr-als-43-zeichen-1234"
private const val MODERN = "2026-07-28"

class AssistantTest {
    private val phone = TestPhone()
    private val challenge = Base64.getUrlEncoder().withoutPadding().encodeToString(MessageDigest.getInstance("SHA-256").digest(VERIFIER.toByteArray()))

    private suspend fun HttpResponse.json(): JsonObject = Json.parseToJsonElement(bodyAsText()).jsonObject
    private fun raw(text: String) = TextContent(text, ContentType.Application.Json)

    private suspend fun HttpClient.registerClient(redirect: String = CALLBACK, name: String = "Claude") =
        post("/oauth/register") { setBody(raw("""{"client_name":"$name","redirect_uris":["$redirect"]}""")) }

    private suspend fun HttpClient.approve(client: String, email: String, password: String = TEST_PASSWORD, redirect: String = CALLBACK) = submitForm(
        "/oauth/authorize",
        parameters {
            append("response_type", "code"); append("client_id", client); append("redirect_uri", redirect); append("state", "s&1")
            append("code_challenge", challenge); append("code_challenge_method", "S256"); append("email", email); append("password", password)
        },
    )

    private suspend fun HttpClient.token(vararg values: Pair<String, String>) =
        submitForm("/oauth/token", parameters { values.forEach { (k, v) -> append(k, v) } })

    private suspend fun HttpClient.redeem(client: String, code: String, verifier: String = VERIFIER) =
        token("grant_type" to "authorization_code", "code" to code, "client_id" to client, "redirect_uri" to CALLBACK, "code_verifier" to verifier, "resource" to "http://localhost/mcp")

    private suspend fun HttpClient.refresh(client: String, token: String) = token("grant_type" to "refresh_token", "refresh_token" to token, "client_id" to client)

    private fun HttpResponse.code(): String = assertNotNull(Url(assertNotNull(headers[HttpHeaders.Location])).parameters["code"])

    /** Verbindet einen Assistenten und gibt sein Access-Token zurück. */
    private suspend fun HttpClient.connect(account: TokenResponse): String {
        val id = registerClient().json().text("client_id")!!
        return redeem(id, approve(id, account.user.email).code()).json().text("access_token")!!
    }

    private suspend fun HttpClient.mcp(token: String?, body: String, vararg headers: Pair<String, String>) = post("/mcp") {
        token?.let { bearerAuth(it) }
        headers.forEach { (k, v) -> header(k, v) }
        setBody(raw(body))
    }

    private suspend fun HttpClient.tool(token: String, name: String, arguments: String): Pair<String, Boolean> {
        val result = mcp(token, """{"jsonrpc":"2.0","id":1,"method":"tools/call","params":{"name":"$name","arguments":$arguments}}""", "MCP-Protocol-Version" to "2025-11-25")
            .json().getValue("result").jsonObject
        return result.getValue("content").jsonArray.single().jsonObject.text("text")!! to (result.text("isError") == "true")
    }

    private suspend fun HttpClient.openItems(account: TokenResponse) = sync(account, phone.export()).tables().rows("item").filter { it.text("deleted_at") == null }

    @Test
    fun `discovery leads from the first refusal to the login`() = withApp { client ->
        val refused = client.mcp(null, "{}")
        assertEquals(HttpStatusCode.Unauthorized, refused.status)
        assertContains(refused.headers[HttpHeaders.WWWAuthenticate].orEmpty(), "resource_metadata=\"http://localhost/.well-known/oauth-protected-resource/mcp\"")
        assertContains(client.mcp("falsch", "{}").headers[HttpHeaders.WWWAuthenticate].orEmpty(), "invalid_token")
        val resource = client.get("/.well-known/oauth-protected-resource/mcp").json()
        assertEquals("http://localhost/mcp", resource.text("resource"))
        val server = client.get("/.well-known/oauth-authorization-server").json()
        assertEquals("http://localhost", server.text("issuer"))
        assertEquals("http://localhost/oauth/register", server.text("registration_endpoint"))
    }

    @Test
    fun `connect, use, rotate and disconnect`() = withApp { client ->
        val account = client.newAccount()
        val id = client.registerClient(name = "Claude <b>").json().text("client_id")!!
        val page = client.get("/oauth/authorize") {
            parameter("response_type", "code"); parameter("client_id", id); parameter("redirect_uri", CALLBACK)
            parameter("code_challenge", challenge); parameter("code_challenge_method", "S256"); parameter("state", "\"><script>")
        }
        assertEquals(HttpStatusCode.OK, page.status)
        val html = page.bodyAsText()
        assertContains(html, "Claude &lt;b&gt; mit Hamstern verbinden?")
        assertFalse("<script" in html)
        assertContains(page.headers["Content-Security-Policy"].orEmpty(), "frame-ancestors 'none'")

        assertContains(client.approve(id, account.user.email, "falsch-falsch").bodyAsText(), "E-Mail oder Passwort falsch")
        val approved = client.approve(id, account.user.email)
        assertEquals(HttpStatusCode.Found, approved.status)
        val target = Url(approved.headers[HttpHeaders.Location]!!)
        assertEquals("claude.ai", target.host)
        assertEquals("s&1", target.parameters["state"])
        assertEquals("http://localhost", target.parameters["iss"])

        assertEquals("invalid_grant", client.redeem(id, approved.code(), "x".repeat(50)).json().text("error"))
        val first = client.redeem(id, approved.code()).json()
        val access = first.text("access_token")!!
        assertEquals(HttpStatusCode.OK, client.mcp(access, """{"jsonrpc":"2.0","id":1,"method":"ping"}""").status)
        // Das Token eines Assistenten öffnet nicht die übrige API und umgekehrt.
        assertEquals(HttpStatusCode.Unauthorized, client.get("/api/v1/me") { bearerAuth(access) }.status)
        assertEquals(HttpStatusCode.Unauthorized, client.mcp(account.accessToken, "{}").status)

        val second = client.refresh(id, first.text("refresh_token")!!).json()
        assertNotNull(second.text("access_token"))
        // Gleich noch einmal: verlorene Antwort. Eine Stunde später: gestohlenes Token, alles ist zu.
        assertEquals(HttpStatusCode.OK, client.refresh(id, first.text("refresh_token")!!).status)
        TestDatabase.db.sql { exec("UPDATE oauth_token SET replaced_at = replaced_at - interval '1 hour'") }
        assertEquals("invalid_grant", client.refresh(id, first.text("refresh_token")!!).json().text("error"))
        assertEquals("invalid_grant", client.refresh(id, second.text("refresh_token")!!).json().text("error"))
        assertEquals(HttpStatusCode.Unauthorized, client.mcp(access, "{}").status)
    }

    @Test
    fun `app lists assistants and disconnects them`() = withApp { client ->
        val account = client.newAccount()
        val token = client.connect(account)
        suspend fun list() = client.get("/api/v1/assistants") { bearerAuth(account.accessToken) }.body<AssistantsResponse>()
        assertEquals("http://localhost/mcp", list().url)
        val assistant = list().assistants.single()
        assertEquals("Claude", assistant.name)
        val stranger = client.newAccount()
        assertEquals(HttpStatusCode.NotFound, client.delete("/api/v1/assistants/${assistant.id}") { bearerAuth(stranger.accessToken) }.status)
        assertEquals(HttpStatusCode.NoContent, client.delete("/api/v1/assistants/${assistant.id}") { bearerAuth(account.accessToken) }.status)
        assertTrue(list().assistants.isEmpty())
        assertEquals(HttpStatusCode.Unauthorized, client.mcp(token, "{}").status)
    }

    @Test
    fun `a code works once and reuse closes the connection`() = withApp { client ->
        val account = client.newAccount()
        val id = client.registerClient().json().text("client_id")!!
        val code = client.approve(id, account.user.email).code()
        val token = client.redeem(id, code).json().text("access_token")!!
        assertEquals("invalid_grant", client.redeem(id, code).json().text("error"))
        assertEquals(HttpStatusCode.Unauthorized, client.mcp(token, "{}").status)
    }

    @Test
    fun `only known assistants may be sent a code`() = withApp { client ->
        for (good in listOf(
            CALLBACK, "https://claude.com/api/mcp/auth_callback", "https://chatgpt.com/connector/oauth/abc_1", "https://chatgpt.com/connector_platform_oauth_redirect",
            "https://oauth-redirect.googleusercontent.com/r/projekt", "http://localhost:3118/callback", "http://127.0.0.1/cb",
        )) assertTrue(isAllowedRedirect(good), good)
        for (bad in listOf(
            "https://evil.example/api/mcp/auth_callback", "http://claude.ai/api/mcp/auth_callback", "https://claude.ai.evil.example/api/mcp/auth_callback",
            "https://claude.ai@evil.example/api/mcp/auth_callback", "https://claude.ai/api/mcp/auth_callback/../../x", "https://claude.ai:444/api/mcp/auth_callback",
            "https://claude.ai/anderswo", "https://localhost.evil.example/", "javascript:alert(1)", "https://chatgpt.com/connector/oauth/%2e%2e/x", "",
        )) assertFalse(isAllowedRedirect(bad), bad)
        assertEquals("invalid_redirect_uri", client.registerClient("https://evil.example/cb").json().text("error"))

        val id = client.registerClient("http://localhost:3118/callback").json().text("client_id")!!
        suspend fun authorize(redirect: String) = client.get("/oauth/authorize") {
            parameter("response_type", "code"); parameter("client_id", id); parameter("redirect_uri", redirect); parameter("code_challenge", challenge); parameter("code_challenge_method", "S256")
        }
        assertContains(authorize("http://localhost:9999/callback").bodyAsText(), "Programm auf diesem Rechner")
        val other = authorize(CALLBACK)
        assertEquals(HttpStatusCode.BadRequest, other.status)
        assertNull(other.headers[HttpHeaders.Location])
        val noPkce = client.get("/oauth/authorize") { parameter("response_type", "code"); parameter("client_id", id); parameter("redirect_uri", "http://localhost:3118/callback") }
        assertContains(noPkce.headers[HttpHeaders.Location].orEmpty(), "error=invalid_request")
    }

    @Test
    fun `speaks the older protocol with a handshake`() = withApp { client ->
        val token = client.connect(client.newAccount())
        fun init(version: String) = """{"jsonrpc":"2.0","id":0,"method":"initialize","params":{"protocolVersion":"$version","capabilities":{},"clientInfo":{"name":"t","version":"1"}}}"""
        assertEquals("2025-06-18", client.mcp(token, init("2025-06-18")).json().getValue("result").jsonObject.text("protocolVersion"))
        assertEquals("2025-11-25", client.mcp(token, init("2024-01-01")).json().getValue("result").jsonObject.text("protocolVersion"))
        assertEquals(HttpStatusCode.Accepted, client.mcp(token, """{"jsonrpc":"2.0","method":"notifications/initialized"}""").status)
        val tools = client.mcp(token, """{"jsonrpc":"2.0","id":"a","method":"tools/list"}""", "MCP-Protocol-Version" to "2025-06-18").json()
        assertEquals("a", tools.text("id"))
        assertEquals(listOf("add_items", "show_lists", "remove_items", "show_meals", "plan_meals", "change_meal", "remove_meals", "shop_meals"), tools.getValue("result").jsonObject.getValue("tools").jsonArray.map { it.jsonObject.text("name") })
        assertEquals(HttpStatusCode.MethodNotAllowed, client.get("/mcp").status)
        assertEquals(HttpStatusCode.Forbidden, client.mcp(token, "{}", HttpHeaders.Origin to "https://evil.example").status)
    }

    @Test
    fun `speaks the current protocol without a handshake`() = withApp { client ->
        val token = client.connect(client.newAccount())
        val meta = """"_meta":{"io.modelcontextprotocol/protocolVersion":"$MODERN","io.modelcontextprotocol/clientCapabilities":{}}"""
        suspend fun ask(method: String, params: String = "", vararg headers: Pair<String, String>) =
            client.mcp(token, """{"jsonrpc":"2.0","id":1,"method":"$method","params":{$params$meta}}""", "MCP-Protocol-Version" to MODERN, *headers)
        fun code(answer: JsonObject) = answer.getValue("error").jsonObject.getValue("code").jsonPrimitive.int

        val discover = ask("server/discover", "", "Mcp-Method" to "server/discover").json().getValue("result").jsonObject
        assertEquals("complete", discover.text("resultType"))
        assertEquals(MODERN, discover.getValue("supportedVersions").jsonArray.first().jsonPrimitive.content)

        val wrong = ask("tools/list", "", "Mcp-Method" to "tools/call")
        assertEquals(HttpStatusCode.BadRequest, wrong.status)
        assertEquals(-32020, code(wrong.json()))
        assertEquals(-32020, code(ask("tools/call", """"name":"show_lists",""", "Mcp-Method" to "tools/call", "Mcp-Name" to "add_items").json()))
        assertEquals(HttpStatusCode.OK, ask("tools/call", """"name":"show_lists",""", "Mcp-Method" to "tools/call", "Mcp-Name" to "show_lists").status)
        assertEquals(HttpStatusCode.NotFound, ask("ping", "", "Mcp-Method" to "ping").status)
        val future = client.mcp(token, """{"jsonrpc":"2.0","id":1,"method":"tools/list"}""", "MCP-Protocol-Version" to "2099-01-01")
        assertEquals(HttpStatusCode.BadRequest, future.status)
        assertEquals(-32022, code(future.json()))
    }

    @Test
    fun `dictated items reach the phone`() = withApp { client ->
        val account = client.newAccount()
        val token = client.connect(account)
        val dictated = """{"items":[{"name":"Toast"},{"name":"Schnittlauch"},{"name":"Sahne"},{"name":"Salami"}]}"""
        val (early, failed) = client.tool(token, "add_items", dictated)
        assertTrue(failed)
        assertContains(early, "noch keine Listen")

        client.sync(account, phone.export()).tables()
        val (text, error) = client.tool(token, "add_items", dictated)
        assertFalse(error, text)
        val items = client.openItems(account)
        assertEquals(setOf("Toast", "Schnittlauch", "Sahne", "Salami"), items.map { it.text("name") }.toSet())
        assertTrue(items.all { it.text("list_id") == phone.inbox && it.text("added_by") == phone.person })

        // Wiederholt der Assistent sich, steht trotzdem nichts doppelt da.
        client.tool(token, "add_items", dictated)
        assertEquals(4, client.openItems(account).size)
        assertContains(client.tool(token, "show_lists", "{}").first, "- Schnittlauch")

        assertContains(client.tool(token, "remove_items", """{"names":["salami","Zimt"]}""").first, "„Zimt“ steht auf keiner Liste")
        assertEquals(setOf("Toast", "Schnittlauch", "Sahne"), client.openItems(account).map { it.text("name") }.toSet())
    }

    @Test
    fun `an own product brings its icon and color`() = withApp { client ->
        val account = client.newAccount()
        val token = client.connect(account)
        val own = row(
            "id" to id(), "name" to "Fugenkratzer", "category_id" to phone.dairy, "icon" to "tool", "color" to 3, "created_by" to phone.person,
            "updated_at" to TestPhone.OLD, "deleted_at" to null,
        )
        client.sync(account, phone.export(phone.tables + ("product" to phone.tables.getValue("product") + own))).tables()
        client.tool(token, "add_items", """{"items":[{"name":"fugenkratzer"}]}""")
        val item = client.openItems(account).single()
        assertEquals(listOf(phone.dairy, "tool", "3"), listOf(item.text("category_id"), item.text("icon"), item.text("color")))
    }

    @Test
    fun `knows the start catalog without the household storing it`() = withApp { client ->
        val account = client.newAccount()
        val token = client.connect(account)
        val oils = START_PRODUCTS.single { it.name == "Kürbiskernöl" }.categoryId.toString()
        client.sync(account, phone.export(phone.tables + ("category" to phone.tables.getValue("category") + phone.category(oils, phone.food, 2, "Öl")))).tables()

        client.tool(token, "add_items", """{"items":[{"name":"Kürbiskernöl"},{"name":"Zahnpasta"}]}""")
        val items = client.openItems(account).associateBy { it.text("name") }
        assertEquals(oils, items.getValue("Kürbiskernöl").text("category_id"))
        assertNull(items.getValue("Kürbiskernöl").text("product_id"), "ein Artikel darf nicht auf etwas verweisen, das der Haushalt nicht hat")
        assertNull(items.getValue("Zahnpasta").text("category_id"), "Kategorien, die der Haushalt nicht hat, bleiben außen vor")
    }

    @Test
    fun `shops, amounts and unknown lists`() = withApp { client ->
        val account = client.newAccount()
        val token = client.connect(account)
        client.sync(account, phone.export()).tables()

        client.tool(token, "add_items", """{"items":[{"name":"h-milch","quantity":2,"unit":"Liter"}]}""")
        val milk = client.openItems(account).single()
        assertEquals("H-milch", milk.text("name"))
        assertEquals("l", milk.text("unit"))
        assertEquals(phone.dairy, milk.text("category_id"))
        assertNull(milk.text("product_id"))

        // Vom Topf zum Laden, dann zusätzlich zu einem zweiten Laden, der noch keine Liste hat.
        client.tool(token, "add_items", """{"list":"rewe","items":[{"name":"H-Milch"}]}""")
        assertEquals(phone.reweList, client.openItems(account).single().text("list_id"))
        client.tool(token, "add_items", """{"list":"Lidl","items":[{"name":"H-Milch"}]}""")
        val after = client.sync(account, phone.export()).tables()
        assertEquals(1, after.rows("item").size)
        assertEquals(setOf<String?>(phone.rewe, phone.lidl), after.rows("item_chain").map { it.text("chain_id") }.toSet())
        assertEquals(1, after.rows("shopping_list").count { it.text("default_chain_id") == phone.lidl })

        val (changed, _) = client.tool(token, "add_items", """{"items":[{"name":"H-Milch","quantity":3,"unit":"l"}]}""")
        assertContains(changed, "jetzt mit 3 l")

        // Die Party bleibt getrennt vom übrigen Einkauf.
        client.tool(token, "add_items", """{"list":"Party","items":[{"name":"H-Milch"}]}""")
        assertEquals(2, client.openItems(account).size)
        assertContains(client.tool(token, "remove_items", """{"names":["H-Milch"]}""").first, "mehrmals")
        client.tool(token, "remove_items", """{"names":["H-Milch"],"list":"Party"}""")
        assertEquals(1, client.openItems(account).size)

        assertContains(client.tool(token, "add_items", """{"list":"Aldi","items":[{"name":"Käse"}]}""").first, "„Aldi“ gibt es nicht")
        assertTrue(client.openItems(account).any { it.text("name") == "Käse" && it.text("list_id") == phone.inbox })
        assertTrue(client.tool(token, "add_items", """{"items":[{"name":"Eier","quantity":-1}]}""").second)
        assertTrue(client.tool(token, "add_items", """{"items":[]}""").second)
    }

    @Test
    fun `without a shop an item goes to every shop that carries it`() = withApp { client ->
        val account = client.newAccount()
        val token = client.connect(account)
        // Dieselben Kennungen wie im Startkatalog, dazu ein Laden, von dem nichts bekannt ist.
        val chains = START_ASSORTMENTS.byChain.keys.map { it.toString() }
        val own = TestPhone.id()
        val names = chains.associateWith { "Kette ${it.take(4)}" }
        client.sync(account, phone.export(phone.tables + ("chain" to phone.tables.getValue("chain") + names.map { (id, name) -> phone.chain(id, name) } + phone.chain(own, "Hofladen")))).tables()
        suspend fun shopsOf(name: String): Set<String?> {
            val tables = client.sync(account, phone.export()).tables()
            val item = tables.rows("item").single { it.text("name") == name && it.text("deleted_at") == null }
            return tables.rows("item_chain").filter { it.text("item_id") == item.text("id") }.map { it.text("chain_id") }.toSet()
        }

        client.tool(token, "add_items", """{"items":[{"name":"Milch"},{"name":"Klopapier"},{"name":"Tomate"},{"name":"Omas Kompott"}]}""")
        val drugstores = START_ASSORTMENTS.carriers("Wimpernserum").map { it.toString() }.toSet()
        assertEquals(2, drugstores.size)
        val asia = START_ASSORTMENTS.carriers("Gochujang").single().toString()
        assertEquals((chains - asia).toSet<String?>(), shopsOf("Klopapier"))
        val grocers = chains - drugstores - asia
        for (name in listOf("Milch", "Tomate")) assertEquals(grocers.toSet<String?>(), shopsOf(name), name)
        assertEquals(1, client.openItems(account).count { it.text("name") == "Milch" })
        assertTrue(client.openItems(account).none { it.text("name") == "Milch" && it.text("list_id") == phone.inbox })
        assertEquals(phone.inbox, client.openItems(account).single { it.text("name") == "Omas Kompott" }.text("list_id"))

        // Mit Laden nur dorthin, und danach ist bekannt, dass es ihn dort gibt.
        client.tool(token, "add_items", """{"list":"Hofladen","items":[{"name":"Butter"}]}""")
        assertEquals(setOf<String?>(own), shopsOf("Butter"))
        client.tool(token, "add_items", """{"list":"Party","items":[{"name":"Butter"}]}""")
        assertTrue(client.openItems(account).any { it.text("name") == "Butter" && it.text("list_id") == phone.party })

        // Aus einem Laden nehmen lässt ihn in den anderen stehen, auch wenn seine eigene Liste gemeint war.
        for (id in grocers.dropLast(1)) assertContains(client.tool(token, "remove_items", """{"names":["Milch"],"list":"${names[id]}"}""").first, "steht weiter auf")
        assertEquals(setOf<String?>(grocers.last()), shopsOf("Milch"))
        client.tool(token, "remove_items", """{"names":["Milch"],"list":"${names[grocers.last()]}"}""")
        assertTrue(client.openItems(account).none { it.text("name") == "Milch" })
    }

    @Test
    fun `a new start shop is there as soon as somebody names it`() = withApp { client ->
        val account = client.newAccount()
        val token = client.connect(account)
        client.sync(account, phone.export()).tables()
        client.tool(token, "add_items", """{"list":"Rewe","items":[{"name":"Koriander"}]}""")
        assertContains(client.tool(token, "add_items", """{"list":"asia-markt","items":[{"name":"Koriander"}]}""").first, "„Rewe“ und „Asia-Markt“")
        val tables = client.sync(account, phone.export()).tables()
        assertEquals(1, tables.rows("item").size)
        val asia = tables.rows("chain").single { it.text("name") == "Asia-Markt" }.text("id")
        assertEquals(setOf(phone.rewe, asia), tables.rows("item_chain").map { it.text("chain_id") }.toSet())
        assertEquals(1, tables.rows("shopping_list").count { it.text("default_chain_id") == asia })

        // Wer den Laden gelöscht hat, bekommt ihn nicht zurück.
        TestDatabase.db.sql { for (table in listOf("chain", "shopping_list")) exec("UPDATE $table SET deleted_at = now() WHERE name = 'Asia-Markt'") }
        assertContains(client.tool(token, "add_items", """{"list":"Asia-Markt","items":[{"name":"Reis"}]}""").first, "„Asia-Markt“ gibt es nicht")
    }

    // --- Gerichte-Planer: dieselben Fälle wie in logic.test.mjs und RepositoryTest der App ---

    private fun JsonObject.live(table: String) = rows(table).filter { it.text("deleted_at") == null }
    private fun JsonObject.amount(name: String) = live("item").singleOrNull { it.text("name") == name }?.let { it.text("quantity")?.toBigDecimal()?.stripTrailingZeros()?.toPlainString() to it.text("unit") }
    private val today = java.time.LocalDate.now(java.time.ZoneId.of("Europe/Berlin"))

    @Test
    fun `meals are planned, shopped, changed and removed`() = withApp { client ->
        val account = client.newAccount()
        val token = client.connect(account)
        suspend fun tables() = client.sync(account, phone.export()).tables()
        suspend fun ask(tool: String, arguments: String) = client.tool(token, tool, arguments).also { assertFalse(it.second, it.first) }.first
        tables()
        client.tool(token, "add_items", """{"items":[{"name":"Milch","quantity":1,"unit":"l"}]}""")

        val plan = """{"meals":[
            {"name":"Lasagne","day":"$today","slot":"dinner","save_as_dish":true,"ingredients":[{"name":"Hackfleisch","quantity":500,"unit":"g"},{"name":"Milch","quantity":500,"unit":"ml"},{"name":"Salz","at_home":true}]},
            {"name":"Chili","day":"${today.plusDays(2)}","ingredients":[{"name":"hackfleisch","quantity":1,"unit":"Kilo"},{"name":"Mais","quantity":2,"unit":"Dosen"}]}]}"""
        assertContains(ask("plan_meals", plan), "Noch nicht auf der Einkaufsliste: Hackfleisch, Milch, Mais")
        ask("plan_meals", plan)
        assertEquals(2, tables().live("meal").size, "wiederholt steht nichts doppelt im Plan")
        assertContains(ask("shop_meals", "{}"), "1,5 kg Hackfleisch")
        ask("shop_meals", "{}")
        var now = tables()
        assertEquals("1.5" to "kg", now.amount("Hackfleisch"))
        assertEquals("1.5" to "l", now.amount("Milch"))
        assertNull(now.amount("Salz"))
        val meat = now.live("item").single { it.text("name") == "Hackfleisch" }.text("id")
        assertEquals(2, now.rows("meal_item").count { it.text("item_id") == meat })
        val lists = ask("show_lists", "{}")
        assertTrue(Regex("1,5 kg Hackfleisch \\(für Lasagne \\(.*500 g\\) und Chili \\(.*1 kg\\)\\)").containsMatchIn(lists), lists)

        assertContains(ask("change_meal", """{"name":"chili","servings":2,"new_day":"${today.plusDays(3)}","slot":"lunch","set_ingredients":[{"name":"Bohnen","quantity":1,"unit":"Dose"}],"remove_ingredients":["Mais"]}"""), "Bohnen (fehlt noch)")
        now = tables()
        assertEquals("1" to "kg", now.amount("Hackfleisch"))
        assertNull(now.amount("Mais"))
        assertEquals(listOf(today.plusDays(3).toString(), "lunch", "2"), now.live("meal").single { it.text("name") == "Chili" }.let { listOf(it.text("day"), it.text("slot"), it.text("servings")) })

        assertContains(ask("remove_meals", """{"meals":[{"name":"Lasagne"},{"name":"Suppe"}]}"""), "„Suppe“ ist nicht geplant")
        now = tables()
        assertEquals("500" to "g", now.amount("Hackfleisch"))
        assertEquals("1" to "l", now.amount("Milch"), "was vorher auf der Liste stand, bleibt")

        // Ein gespeichertes Gericht bringt seine Zutaten mit, umgerechnet auf die Personen.
        val again = ask("plan_meals", """{"add_to_shopping_list":true,"meals":[{"name":"lasagne","day":"${today.plusDays(1)}","servings":8}]}""")
        assertContains(again, "aus dem gespeicherten Gericht")
        assertEquals("1.5" to "kg", tables().amount("Hackfleisch"))
        assertContains(ask("show_meals", "{}"), "Gespeicherte Gerichte:\n- Lasagne (für 4): 500 g Hackfleisch")
    }

    @Test
    fun `meals keep bought and private things alone and ask back when unclear`() = withApp { client ->
        val account = client.newAccount()
        val token = client.connect(account)
        assertTrue(client.tool(token, "show_meals", "{}").second)
        val secret = id()
        val bought = id()
        val hidden = id()
        val meal = id()
        fun entry(position: Int, name: String, item: String) =
            row("meal_id" to meal, "position" to position, "name" to name, "quantity" to 1, "unit" to null, "item_id" to item, "item_created" to true, "at_home" to false)
        phone.tables["shopping_list"] = phone.tables.getValue("shopping_list") + phone.list(secret, "Geschenke", visibility = "private")
        phone.tables["item"] = listOf(
            phone.item(bought, phone.inbox, "Brot", more = arrayOf("quantity" to 1, "checked" to true, "checked_at" to TestPhone.OLD)),
            phone.item(hidden, secret, "Ring", more = arrayOf("quantity" to 1)),
        )
        phone.tables["meal"] = listOf(row("id" to meal, "day" to today.toString(), "slot" to null, "name" to "Brotzeit", "servings" to 2, "created_by" to phone.person, "created_at" to TestPhone.OLD, "updated_at" to TestPhone.OLD, "deleted_at" to null))
        phone.tables["meal_item"] = listOf(entry(0, "Brot", bought), entry(1, "Ring", hidden))
        client.sync(account, phone.export(personal = true)).tables()
        val shown = client.tool(token, "show_meals", "{}").first
        assertContains(shown, "1× Brot (gekauft)")
        assertContains(shown, "1× Ring (fehlt noch)")
        client.tool(token, "remove_meals", """{"meals":[{"name":"Brotzeit"}]}""")
        val left = client.sync(account, phone.export(personal = true)).tables().rows("item").filter { it.text("deleted_at") == null }.map { it.text("name") }
        assertEquals(setOf<String?>("Brot", "Ring"), left.toSet())

        val twice = """{"meals":[{"name":"Suppe","day":"$today","ingredients":[]},{"name":"Suppe","day":"${today.plusDays(1)}"}]}"""
        client.tool(token, "plan_meals", twice)
        val (unclear, failed) = client.tool(token, "change_meal", """{"name":"Suppe","servings":3}""")
        assertTrue(failed)
        assertContains(unclear, "mehrmals geplant")
        for (bad in listOf("""{"meals":[{"name":"Suppe"}]}""", """{"meals":[{"name":"Suppe","day":"morgen"}]}""", """{"meals":[{"name":"Suppe","day":"$today","servings":0}]}""", """{"meals":[{"name":"Suppe","day":"$today","slot":"brunch"}]}""")) {
            assertTrue(client.tool(token, "plan_meals", bad).second, bad)
        }
    }
}
