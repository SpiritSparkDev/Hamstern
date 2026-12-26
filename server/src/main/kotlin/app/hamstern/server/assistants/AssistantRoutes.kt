package app.hamstern.server.assistants

import app.hamstern.server.api.ApiException
import app.hamstern.server.users.UserRepository
import app.hamstern.server.users.currentUser
import io.ktor.http.HttpStatusCode
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.route
import kotlinx.serialization.Serializable
import java.util.UUID

/** [url]: Adresse, die man im Assistenten einträgt. */
@Serializable
data class AssistantsResponse(val url: String, val assistants: List<AssistantDto>)

@Serializable
data class AssistantDto(val id: String, val name: String, val connectedAt: String, val lastUsedAt: String? = null)

/** Verbundene Assistenten ansehen und trennen, für die App. */
fun Route.assistantRoutes(publicUrl: String, users: UserRepository, grants: GrantService) {
    route("/assistants") {
        get {
            val list = grants.list(call.currentUser(users).id)
            call.respond(AssistantsResponse("$publicUrl/mcp", list.map { AssistantDto(it.id.toString(), it.name, it.createdAt.toInstant().toString(), it.lastUsedAt?.toInstant()?.toString()) }))
        }
        delete("/{id}") {
            val id = runCatching { UUID.fromString(call.parameters["id"]) }.getOrNull()
            if (id == null || !grants.revoke(call.currentUser(users).id, id)) throw ApiException(HttpStatusCode.NotFound, "not_found", "Diese Verbindung gibt es nicht mehr")
            call.respond(HttpStatusCode.NoContent)
        }
    }
}
