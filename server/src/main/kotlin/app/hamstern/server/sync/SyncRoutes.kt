package app.hamstern.server.sync

import app.hamstern.server.api.ApiException
import app.hamstern.server.users.UserRepository
import app.hamstern.server.users.currentUser
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.request.receiveChannel
import io.ktor.server.response.respond
import io.ktor.server.response.respondText
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.route
import io.ktor.utils.io.readRemaining
import kotlinx.io.readByteArray
import kotlinx.serialization.Serializable

/** So viel nimmt auch Caddy höchstens an (deploy/Caddyfile). */
private const val MAX_SYNC_BYTES = 10L * 1024 * 1024

@Serializable
data class RevisionResponse(val revision: Long)

fun Route.syncRoutes(users: UserRepository, service: SyncService) {
    route("/sync") {
        /** Kostet fast nichts. Die App fragt hier nach, ob sich ein Abgleich lohnt. */
        get("/revision") { call.respond(RevisionResponse(service.revision(call.currentUser(users).id))) }
        post {
            val user = call.currentUser(users)
            call.respondText(service.sync(user.id, call.receiveLimited(MAX_SYNC_BYTES)).toString(), ContentType.Application.Json)
        }
    }
}

/** Liest den Text der Anfrage, aber nie mehr als [limit] Bytes. */
suspend fun ApplicationCall.receiveLimited(limit: Long): String {
    val bytes = receiveChannel().readRemaining(limit + 1).readByteArray()
    if (bytes.size > limit) throw ApiException(HttpStatusCode.PayloadTooLarge, "too_large", "Zu viele Daten auf einmal")
    return bytes.decodeToString()
}
