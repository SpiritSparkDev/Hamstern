package app.hamstern.server.auth

import app.hamstern.server.api.ApiException
import app.hamstern.server.api.CodeLoginRequest
import app.hamstern.server.api.LoginRequest
import app.hamstern.server.api.RefreshRequest
import app.hamstern.server.api.RegisterRequest
import app.hamstern.server.api.TokenResponse
import app.hamstern.server.api.badRequest
import app.hamstern.server.api.unauthorized
import app.hamstern.server.households.HouseholdService
import app.hamstern.server.users.UserRepository
import io.ktor.http.HttpStatusCode
import io.ktor.server.plugins.ratelimit.RateLimitName
import io.ktor.server.plugins.ratelimit.rateLimit
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.post
import io.ktor.server.routing.route
import java.security.MessageDigest

val AUTH_RATE_LIMIT = RateLimitName("auth")

private val EMAIL_REGEX = Regex("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$")
const val MIN_PASSWORD_LENGTH = 10

fun normalizeEmail(raw: String) = raw.trim().lowercase()

fun validateName(raw: String): String {
    val name = raw.trim()
    if (name.isEmpty() || name.length > 80) throw badRequest("invalid_name", "Name muss 1 bis 80 Zeichen lang sein")
    return name
}

fun validatePassword(password: String) {
    if (password.length < MIN_PASSWORD_LENGTH) {
        throw badRequest("weak_password", "Passwort muss mindestens $MIN_PASSWORD_LENGTH Zeichen lang sein")
    }
    if (password.length > 200) throw badRequest("invalid_password", "Passwort ist zu lang")
}

fun Route.authRoutes(
    users: UserRepository,
    hasher: PasswordHasher,
    passwords: PasswordCheck,
    tokens: TokenService,
    codes: LoginCodes,
    registrationCode: String?,
    households: HouseholdService,
) {
    route("/auth") {
        rateLimit(AUTH_RATE_LIMIT) {
            post("/register") {
                val req = call.receive<RegisterRequest>()
                if (registrationCode != null && (req.inviteCode == null || !households.isOpen(req.inviteCode))) {
                    val given = req.registrationCode.orEmpty().toByteArray()
                    if (!MessageDigest.isEqual(given, registrationCode.toByteArray())) {
                        throw ApiException(HttpStatusCode.Forbidden, "invalid_registration_code", "Registrierungscode ungültig")
                    }
                }
                val name = validateName(req.name)
                val email = normalizeEmail(req.email)
                if (email.length > 254 || !EMAIL_REGEX.matches(email)) {
                    throw badRequest("invalid_email", "E-Mail-Adresse ungültig")
                }
                validatePassword(req.password)

                val user = users.create(name, email, hasher.hash(req.password))
                    ?: throw ApiException(HttpStatusCode.Conflict, "email_taken", "Diese E-Mail ist bereits registriert")
                val issued = tokens.issue(user.id)
                call.respond(
                    HttpStatusCode.Created,
                    TokenResponse(issued.accessToken, issued.refreshToken, issued.expiresInSeconds, user.toDto()),
                )
            }

            post("/login") {
                val req = call.receive<LoginRequest>()
                val user = passwords.check(req.email, req.password) ?: throw unauthorized("invalid_credentials", "E-Mail oder Passwort falsch")
                val issued = tokens.issue(user.id)
                call.respond(TokenResponse(issued.accessToken, issued.refreshToken, issued.expiresInSeconds, user.toDto()))
            }

            // Mit dem QR-Code von der Webseite, siehe LoginCodeRoutes.
            post("/code") {
                val req = call.receive<CodeLoginRequest>()
                val user = codes.redeem(req.code)?.let { users.findById(it) }
                    ?: throw unauthorized("invalid_login_code", "Der QR-Code ist abgelaufen oder schon benutzt. Lass dir auf der Webseite einen neuen anzeigen.")
                val issued = tokens.issue(user.id)
                call.respond(TokenResponse(issued.accessToken, issued.refreshToken, issued.expiresInSeconds, user.toDto()))
            }

            post("/refresh") {
                val req = call.receive<RefreshRequest>()
                val (userId, issued) = tokens.rotate(req.refreshToken)
                val user = users.findById(userId) ?: throw unauthorized()
                call.respond(TokenResponse(issued.accessToken, issued.refreshToken, issued.expiresInSeconds, user.toDto()))
            }
        }

        post("/logout") {
            val req = call.receive<RefreshRequest>()
            tokens.revoke(req.refreshToken)
            call.respond(HttpStatusCode.NoContent)
        }
    }
}
