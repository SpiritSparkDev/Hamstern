package app.hamstern.server.assistants

import app.hamstern.server.api.ErrorResponse
import app.hamstern.server.sync.receiveLimited
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.plugins.ratelimit.rateLimit
import io.ktor.server.request.header
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.response.respondText
import io.ktor.server.routing.Route
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.route

private const val MAX_MCP_BYTES = 200_000L

/** Webseiten, die im Browser selbst anfragen dürften. Die Assistenten rufen sonst von ihren Servern aus an, ohne Origin. */
private val ORIGINS = setOf("https://claude.ai", "https://claude.com", "https://chatgpt.com", "https://gemini.google.com")

fun Route.mcpRoutes(publicUrl: String, grants: GrantService, server: McpServer) {
    val challenge = "Bearer resource_metadata=\"$publicUrl/.well-known/oauth-protected-resource/mcp\", scope=\"$SCOPE\""

    rateLimit(ASSISTANT_RATE_LIMIT) {
        route("/mcp") {
            post {
                val origin = call.request.header(HttpHeaders.Origin)
                if (origin != null && origin != publicUrl && origin !in ORIGINS) {
                    return@post call.respond(HttpStatusCode.Forbidden, ErrorResponse("forbidden_origin", "Diese Seite darf Hamstern nicht aufrufen"))
                }
                val token = call.request.header(HttpHeaders.Authorization)?.takeIf { it.startsWith("Bearer ", ignoreCase = true) }?.substring(7)?.trim()
                val userId = token?.let { grants.authenticate(it) }
                if (userId == null) {
                    call.response.header(HttpHeaders.WWWAuthenticate, if (token == null) challenge else "$challenge, error=\"invalid_token\"")
                    return@post call.respond(HttpStatusCode.Unauthorized)
                }
                val reply = server.handle(userId, call.receiveLimited(MAX_MCP_BYTES)) { call.request.header(it) }
                if (reply.body == null) call.respond(reply.status) else call.respondText(reply.body.toString(), ContentType.Application.Json, reply.status)
            }
            // Es gibt weder einen Ereignisstrom (GET) noch Sitzungen zum Beenden (DELETE).
            get { call.respond(HttpStatusCode.MethodNotAllowed) }
            delete { call.respond(HttpStatusCode.MethodNotAllowed) }
        }
    }
}
