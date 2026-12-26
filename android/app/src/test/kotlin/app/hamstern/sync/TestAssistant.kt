package app.hamstern.sync

import java.net.HttpURLConnection
import java.net.URL
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.Base64
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** Ein Server aus diesem Repo, gegen den die App wirklich spricht. Ohne ihn werden diese Tests übersprungen. */
val testServer: String? = System.getenv("HAMSTERN_TEST_SERVER")

/** Legt ein Konto an und lässt sich einen QR-Code zeigen, wie auf der Webseite. */
fun loginCode(server: String, email: String, password: String): LoginCode {
    val token = runBlocking { ServerApi(server).register(RegisterBody("André", email, password, null)) }.accessToken
    val answer = (URL("$server/api/v1/login-code").openConnection() as HttpURLConnection).apply {
        requestMethod = "POST"
        setRequestProperty("Authorization", "Bearer $token")
    }.inputStream.reader().readText()
    return LoginCode.parse(Json.parseToJsonElement(answer).jsonObject.getValue("text").jsonPrimitive.content)!!
}

/** Verbindet sich mit dem Server wie Claude: anmelden, Zustimmung holen, Werkzeug aufrufen. */
class TestAssistant(private val server: String, email: String, password: String) {
    private val token: String

    init {
        val callback = "https://claude.ai/api/mcp/auth_callback"
        val verifier = "ein-langer-zufaelliger-text-mit-mehr-als-43-zeichen-1234"
        val challenge = Base64.getUrlEncoder().withoutPadding().encodeToString(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray()))
        val client = json(post("/oauth/register", """{"client_name":"Claude","redirect_uris":["$callback"]}""")).text("client_id")
        val approved = form(
            "/oauth/authorize", "response_type" to "code", "client_id" to client, "redirect_uri" to callback, "code_challenge" to challenge,
            "code_challenge_method" to "S256", "email" to email, "password" to password,
        )
        check(approved.responseCode == 302) { "Keine Zustimmung: ${approved.responseCode}" }
        val code = URLDecoder.decode(approved.getHeaderField("Location").substringAfter("code=").substringBefore("&"), "UTF-8")
        token = json(form("/oauth/token", "grant_type" to "authorization_code", "code" to code, "client_id" to client, "redirect_uri" to callback, "code_verifier" to verifier))
            .text("access_token")
    }

    fun call(tool: String, arguments: String): String =
        post("/mcp", """{"jsonrpc":"2.0","id":1,"method":"tools/call","params":{"name":"$tool","arguments":$arguments}}""", token).inputStream.reader().readText()

    private fun form(path: String, vararg fields: Pair<String, String>) =
        post(path, fields.joinToString("&") { (k, v) -> "$k=${URLEncoder.encode(v, "UTF-8")}" }, type = "application/x-www-form-urlencoded")

    private fun post(path: String, body: String, token: String? = null, type: String = "application/json") = (URL(server + path).openConnection() as HttpURLConnection).apply {
        requestMethod = "POST"
        instanceFollowRedirects = false
        doOutput = true
        setRequestProperty("Content-Type", type)
        token?.let { setRequestProperty("Authorization", "Bearer $it") }
        outputStream.use { it.write(body.toByteArray()) }
    }

    private fun json(answer: HttpURLConnection) = Json.parseToJsonElement(answer.inputStream.reader().readText()).jsonObject
    private fun JsonObject.text(key: String) = getValue(key).jsonPrimitive.content
}
