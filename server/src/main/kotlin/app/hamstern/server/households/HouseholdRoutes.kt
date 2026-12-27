package app.hamstern.server.households

import app.hamstern.server.api.HouseholdResponse
import app.hamstern.server.api.InviteCodeRequest
import app.hamstern.server.api.InviteResponse
import app.hamstern.server.auth.qrSvg
import app.hamstern.server.users.UserRepository
import app.hamstern.server.users.currentUser
import io.ktor.http.HttpStatusCode
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.route

/** Wer zum Haushalt gehört, einladen, beitreten, verlassen. Muss innerhalb von authenticate { } liegen. */
fun Route.householdRoutes(publicUrl: String, users: UserRepository, households: HouseholdService) {
    route("/household") {
        get { call.respond(HouseholdResponse(households.members(call.currentUser(users).id))) }

        post("/invite") {
            val invite = households.invite(call.currentUser(users).id)
            // Hinter dem #, damit der Code in keinem Protokoll eines Webservers landet. Die App liest das in InviteLink.parse.
            val url = "$publicUrl/#einladung=${invite.code}"
            call.respond(HttpStatusCode.Created, InviteResponse(url, qrSvg(url), invite.expiresAt.toString()))
        }
        delete("/invite") {
            households.revokeInvites(call.currentUser(users).id)
            call.respond(HttpStatusCode.NoContent)
        }

        /** Wer lädt da ein? Zum Nachfragen, bevor man beitritt. */
        post("/invite/check") {
            val user = call.currentUser(users)
            call.respond(households.preview(user.id, call.receive<InviteCodeRequest>().code))
        }
        post("/join") {
            val user = call.currentUser(users)
            households.join(user.id, call.receive<InviteCodeRequest>().code)
            call.respond(HouseholdResponse(households.members(user.id)))
        }
        post("/leave") {
            val user = call.currentUser(users)
            households.leave(user.id)
            call.respond(HouseholdResponse(households.members(user.id)))
        }
    }
}
