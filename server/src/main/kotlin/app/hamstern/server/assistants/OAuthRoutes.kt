package app.hamstern.server.assistants

import app.hamstern.server.auth.AUTH_RATE_LIMIT
import app.hamstern.server.auth.PasswordCheck
import app.hamstern.server.sync.receiveLimited
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.Parameters
import io.ktor.http.URLBuilder
import io.ktor.http.withCharset
import io.ktor.server.application.ApplicationCall
import io.ktor.server.plugins.ratelimit.RateLimitName
import io.ktor.server.plugins.ratelimit.rateLimit
import io.ktor.server.request.receiveParameters
import io.ktor.server.response.header
import io.ktor.server.response.respondRedirect
import io.ktor.server.response.respondText
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.route
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import java.net.URI

val ASSISTANT_RATE_LIMIT = RateLimitName("assistant")
const val SCOPE = "lists"

/**
 * Rücksprungadressen, an die ein Code gehen darf. Anmelden darf sich jeder Assistent selbst, deshalb steht hier fest,
 * wohin: Sonst könnte jemand mit einem Link auf diesen Server fremde Zustimmungen einsammeln.
 */
fun isAllowedRedirect(text: String): Boolean {
    val uri = runCatching { URI(text) }.getOrNull() ?: return false
    if (uri.rawUserInfo != null || uri.rawFragment != null) return false
    val path = uri.rawPath.orEmpty()
    if (".." in path || "%" in path) return false
    if (isLoopback(uri)) return true
    if (uri.scheme != "https" || uri.port != -1) return false
    return when (uri.host) {
        "claude.ai", "claude.com" -> path == "/api/mcp/auth_callback"
        "chatgpt.com" -> path == "/connector_platform_oauth_redirect" || path.startsWith("/connector/oauth/")
        // Gemini leitet über diese Adresse weiter.
        "oauth-redirect.googleusercontent.com" -> path.startsWith("/r/")
        else -> false
    }
}

/** Programme auf dem eigenen Rechner, etwa Claude Code. Sie öffnen jedes Mal einen anderen Port. */
private fun isLoopback(uri: URI) = uri.scheme == "http" && uri.host in setOf("localhost", "127.0.0.1")

private fun matches(registered: String, given: String): Boolean {
    if (registered == given) return true
    val (a, b) = runCatching { URI(registered) to URI(given) }.getOrNull() ?: return false
    return isLoopback(a) && isLoopback(b) && a.host == b.host && a.rawPath == b.rawPath && a.rawQuery == b.rawQuery
}

fun Route.oauthRoutes(publicUrl: String, passwords: PasswordCheck, grants: GrantService) {
    val resource = "$publicUrl/mcp"

    val protectedResource = buildJsonObject {
        put("resource", resource)
        putJsonArray("authorization_servers") { add(publicUrl) }
        putJsonArray("scopes_supported") { add(SCOPE) }
        putJsonArray("bearer_methods_supported") { add("header") }
        put("resource_name", "Hamstern")
    }.toString()
    for (path in listOf("/.well-known/oauth-protected-resource", "/.well-known/oauth-protected-resource/mcp")) {
        get(path) { call.respondText(protectedResource, ContentType.Application.Json) }
    }

    val metadata = buildJsonObject {
        put("issuer", publicUrl)
        put("authorization_endpoint", "$publicUrl/oauth/authorize")
        put("token_endpoint", "$publicUrl/oauth/token")
        put("registration_endpoint", "$publicUrl/oauth/register")
        putJsonArray("response_types_supported") { add("code") }
        putJsonArray("grant_types_supported") { add("authorization_code"); add("refresh_token") }
        putJsonArray("code_challenge_methods_supported") { add("S256") }
        putJsonArray("token_endpoint_auth_methods_supported") { add("none") }
        putJsonArray("scopes_supported") { add(SCOPE) }
        put("authorization_response_iss_parameter_supported", true)
    }.toString()
    get("/.well-known/oauth-authorization-server") { call.respondText(metadata, ContentType.Application.Json) }

    route("/oauth") {
        rateLimit(ASSISTANT_RATE_LIMIT) {
            post("/register") {
                val body = runCatching { Json.parseToJsonElement(call.receiveLimited(20_000)) as JsonObject }.getOrNull()
                    ?: return@post call.oauthError("invalid_client_metadata", "Kein gültiges JSON")
                val uris = (body["redirect_uris"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
                if (uris.isEmpty() || uris.size > 10 || !uris.all { it.length <= 500 && isAllowedRedirect(it) }) {
                    return@post call.oauthError("invalid_redirect_uri", "Hamstern kennt diesen Assistenten nicht")
                }
                val name = (body["client_name"] as? JsonPrimitive)?.contentOrNull?.filterNot(Char::isISOControl)?.trim()?.take(80)?.ifEmpty { null } ?: "Unbekannter Assistent"
                val client = grants.register(name, uris)
                call.noStore()
                call.respondText(
                    buildJsonObject {
                        put("client_id", client.id.toString())
                        put("client_name", client.name)
                        putJsonArray("redirect_uris") { uris.forEach { add(it) } }
                        putJsonArray("grant_types") { add("authorization_code"); add("refresh_token") }
                        putJsonArray("response_types") { add("code") }
                        put("token_endpoint_auth_method", "none")
                    }.toString(),
                    ContentType.Application.Json, HttpStatusCode.Created,
                )
            }

            get("/authorize") {
                val request = call.authorization(call.request.queryParameters, grants, resource, publicUrl) ?: return@get
                call.respondPage(consentPage(request, null))
            }

            post("/token") {
                val form = call.receiveParameters()
                fun need(name: String) = form[name] ?: throw OAuthException("invalid_request", "$name fehlt")
                val tokens = try {
                    form["resource"]?.let { if (it.trimEnd('/') != resource) throw OAuthException("invalid_target", "Unbekannte Adresse") }
                    when (form["grant_type"]) {
                        "authorization_code" -> grants.redeem(need("code"), need("client_id"), need("redirect_uri"), need("code_verifier"))
                        "refresh_token" -> grants.refresh(need("refresh_token"), need("client_id"))
                        else -> throw OAuthException("unsupported_grant_type", "Nur authorization_code und refresh_token")
                    }
                } catch (e: OAuthException) {
                    return@post call.oauthError(e.code, e.message)
                }
                call.noStore()
                call.respondText(
                    buildJsonObject {
                        put("access_token", tokens.access)
                        put("token_type", "Bearer")
                        put("expires_in", tokens.expiresInSeconds)
                        put("refresh_token", tokens.refresh)
                        put("scope", SCOPE)
                    }.toString(),
                    ContentType.Application.Json,
                )
            }
        }

        rateLimit(AUTH_RATE_LIMIT) {
            // Jede Freigabe verlangt das Passwort. Es gibt keine Browser-Sitzung, die eine fremde Seite ausnutzen könnte.
            post("/authorize") {
                val form = call.receiveParameters()
                val request = call.authorization(form, grants, resource, publicUrl) ?: return@post
                val user = passwords.check(form["email"].orEmpty(), form["password"].orEmpty().take(200))
                    ?: return@post call.respondPage(consentPage(request, "E-Mail oder Passwort falsch", form["email"].orEmpty()))
                val code = grants.approve(user.id, request.client, request.redirectUri, request.challenge)
                call.noStore()
                call.respondRedirect(request.redirect("code" to code))
            }
        }
    }
}

class AuthorizationRequest(val client: OAuthClient, val redirectUri: String, val challenge: String, val state: String?, val issuer: String) {
    val isLocal get() = isLoopback(URI(redirectUri))
    val host: String get() = URI(redirectUri).host

    fun redirect(vararg values: Pair<String, String>): String = URLBuilder(redirectUri).apply {
        values.forEach { (name, value) -> parameters.append(name, value) }
        state?.let { parameters.append("state", it) }
        parameters.append("iss", issuer)
    }.buildString()
}

/** Prüft die Anfrage. Ist sie ungültig, ist die Antwort schon geschickt und das Ergebnis null. */
private suspend fun ApplicationCall.authorization(p: Parameters, grants: GrantService, resource: String, issuer: String): AuthorizationRequest? {
    // Stimmt schon die Adresse nicht, darf dorthin auch kein Fehler gehen.
    val client = grants.client(p["client_id"])
    val redirectUri = p["redirect_uri"]
    if (client == null || redirectUri == null || !isAllowedRedirect(redirectUri) || client.redirectUris.none { matches(it, redirectUri) }) {
        respondPage(errorPage("Diese Anfrage ist ungültig oder abgelaufen. Entferne Hamstern im Assistenten und füge es neu hinzu."), HttpStatusCode.BadRequest)
        return null
    }
    val request = AuthorizationRequest(client, redirectUri, p["code_challenge"].orEmpty(), p["state"], issuer)
    val error = when {
        p["response_type"] != "code" -> "unsupported_response_type"
        p["code_challenge_method"] != "S256" || !Regex("[A-Za-z0-9_-]{43}").matches(request.challenge) -> "invalid_request"
        p["resource"]?.let { it.trimEnd('/') != resource } == true -> "invalid_target"
        else -> return request
    }
    respondRedirect(request.redirect("error" to error))
    return null
}

private fun ApplicationCall.noStore() = response.header(HttpHeaders.CacheControl, "no-store")

private suspend fun ApplicationCall.oauthError(code: String, message: String) {
    noStore()
    respondText(buildJsonObject { put("error", code); put("error_description", message) }.toString(), ContentType.Application.Json, HttpStatusCode.BadRequest)
}

private suspend fun ApplicationCall.respondPage(html: String, status: HttpStatusCode = HttpStatusCode.OK) {
    noStore()
    // Kein form-action: Nach dem Absenden geht es über mehrere fremde Adressen zurück, das würde der Browser sonst abbrechen.
    response.header("Content-Security-Policy", "default-src 'none'; style-src 'unsafe-inline'; base-uri 'none'; frame-ancestors 'none'")
    response.header("X-Frame-Options", "DENY")
    response.header("Referrer-Policy", "no-referrer")
    respondText(html, ContentType.Text.Html.withCharset(Charsets.UTF_8), status)
}
