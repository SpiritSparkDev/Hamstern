package app.hamstern.server.users

import app.hamstern.server.api.ApiException
import app.hamstern.server.api.ChangePasswordRequest
import app.hamstern.server.api.DeleteAccountRequest
import app.hamstern.server.api.UpdateProfileRequest
import app.hamstern.server.api.badRequest
import app.hamstern.server.api.unauthorized
import app.hamstern.server.assistants.GrantService
import app.hamstern.server.auth.LoginCodes
import app.hamstern.server.auth.PasswordHasher
import app.hamstern.server.auth.TokenService
import app.hamstern.server.auth.validateName
import app.hamstern.server.auth.validatePassword
import app.hamstern.server.db.Db
import app.hamstern.server.sync.deleteAbandonedSpaces
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.auth.jwt.JWTPrincipal
import io.ktor.server.auth.principal
import io.ktor.server.request.contentLength
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.response.respondFile
import io.ktor.server.routing.Route
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.patch
import io.ktor.server.routing.post
import io.ktor.server.routing.put
import io.ktor.server.routing.route
import java.util.UUID

const val MAX_AVATAR_BYTES = 5L * 1024 * 1024

fun ApplicationCall.userId(): UUID =
    principal<JWTPrincipal>()?.subject?.let(UUID::fromString) ?: throw unauthorized()

suspend fun ApplicationCall.currentUser(users: UserRepository): User = users.findById(userId()) ?: throw unauthorized()

/** Routen für das eigene Konto. Muss innerhalb von authenticate { } liegen. */
fun Route.userRoutes(
    users: UserRepository,
    hasher: PasswordHasher,
    tokens: TokenService,
    codes: LoginCodes,
    avatars: AvatarStorage,
    grants: GrantService,
    db: Db,
) {
    route("/me") {
        get {
            call.respond(call.currentUser(users).toDto())
        }

        patch {
            val req = call.receive<UpdateProfileRequest>()
            val id = call.userId()
            users.updateName(id, validateName(req.name))
            call.respond(call.currentUser(users).toDto())
        }

        post("/password") {
            val req = call.receive<ChangePasswordRequest>()
            val user = call.currentUser(users)
            if (!hasher.verify(req.currentPassword, user.passwordHash)) {
                throw ApiException(HttpStatusCode.Forbidden, "invalid_credentials", "Aktuelles Passwort falsch")
            }
            validatePassword(req.newPassword)
            users.updatePasswordHash(user.id, hasher.hash(req.newPassword))
            // Alle anderen Sitzungen beenden; die App meldet sich danach neu an.
            tokens.revokeAll(user.id)
            codes.revoke(user.id)
            grants.revokeAll(user.id)
            call.respond(HttpStatusCode.NoContent)
        }

        put("/avatar") {
            val length = call.request.contentLength()
                ?: throw ApiException(HttpStatusCode.LengthRequired, "length_required", "Content-Length fehlt")
            if (length > MAX_AVATAR_BYTES) {
                throw ApiException(HttpStatusCode.PayloadTooLarge, "image_too_large", "Bild ist größer als 5 MB")
            }
            val user = call.currentUser(users)
            val bytes = call.receive<ByteArray>()
            if (bytes.isEmpty()) throw badRequest("invalid_image", "Leeres Bild")
            val fileName = avatars.save(user.id, bytes)
            users.updateAvatarPath(user.id, fileName)
            user.avatarPath?.let { avatars.delete(it) }
            call.respond(call.currentUser(users).toDto())
        }

        delete("/avatar") {
            val user = call.currentUser(users)
            users.updateAvatarPath(user.id, null)
            user.avatarPath?.let { avatars.delete(it) }
            call.respond(HttpStatusCode.NoContent)
        }

        // DSGVO: Konto samt Profilfoto vollständig löschen.
        delete {
            val req = call.receive<DeleteAccountRequest>()
            val user = call.currentUser(users)
            if (!hasher.verify(req.password, user.passwordHash)) {
                throw ApiException(HttpStatusCode.Forbidden, "invalid_credentials", "Passwort falsch")
            }
            users.delete(user.id)
            db.deleteAbandonedSpaces()
            user.avatarPath?.let { avatars.delete(it) }
            call.respond(HttpStatusCode.NoContent)
        }
    }

    get("/users/{id}/avatar") {
        val id = runCatching { UUID.fromString(call.parameters["id"]) }.getOrNull()
            ?: throw badRequest("invalid_id", "Ungültige ID")
        // Phase 1: jedes angemeldete Konto darf Profilfotos sehen. Ab Phase 2 nur noch
        // Mitglieder gemeinsamer Haushalte oder Listen.
        val path = users.findById(id)?.avatarPath
            ?: throw ApiException(HttpStatusCode.NotFound, "not_found", "Kein Profilfoto")
        call.response.headers.append("Cache-Control", "private, max-age=3600")
        call.respondFile(avatars.resolve(path).toFile())
    }
}
