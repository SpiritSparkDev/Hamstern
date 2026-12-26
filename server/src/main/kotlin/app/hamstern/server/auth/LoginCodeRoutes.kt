package app.hamstern.server.auth

import app.hamstern.server.api.LoginCodeResponse
import app.hamstern.server.api.LoginCodeStateResponse
import app.hamstern.server.users.UserRepository
import app.hamstern.server.users.currentUser
import io.ktor.http.HttpStatusCode
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.route
import io.nayuki.qrcodegen.QrCode

/** Einen Code zum Anmelden der App zeigen und verfolgen. Muss innerhalb von authenticate { } liegen. */
fun Route.loginCodeRoutes(publicUrl: String, users: UserRepository, codes: LoginCodes) {
    route("/login-code") {
        post {
            val code = codes.create(call.currentUser(users).id)
            // Die App liest das in LoginCode.parse.
            val text = "hamstern:login:1:$code:$publicUrl"
            call.respond(HttpStatusCode.Created, LoginCodeResponse(text, qrSvg(text), codes.ttl.inWholeSeconds))
        }
        get {
            call.respond(LoginCodeStateResponse(codes.state(call.currentUser(users).id).name.lowercase()))
        }
        delete {
            codes.revoke(call.currentUser(users).id)
            call.respond(HttpStatusCode.NoContent)
        }
    }
}

/** Immer schwarz auf weiß und mit vier Kästchen Rand, sonst erkennen ihn manche Kameras nicht. */
internal fun qrSvg(text: String): String {
    val code = QrCode.encodeText(text, QrCode.Ecc.MEDIUM)
    val size = code.size + 8
    val path = buildString {
        for (y in 0 until code.size) for (x in 0 until code.size) if (code.getModule(x, y)) append("M${x + 4} ${y + 4}h1v1h-1z")
    }
    return """<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 $size $size" shape-rendering="crispEdges"><path fill="#fff" d="M0 0h${size}v${size}H0z"/><path d="$path"/></svg>"""
}
