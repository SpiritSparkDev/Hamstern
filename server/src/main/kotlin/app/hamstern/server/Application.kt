package app.hamstern.server

import app.hamstern.server.api.HealthResponse
import app.hamstern.server.api.installErrorHandling
import app.hamstern.server.auth.AUTH_RATE_LIMIT
import app.hamstern.server.auth.PasswordHasher
import app.hamstern.server.auth.TokenService
import app.hamstern.server.auth.authRoutes
import app.hamstern.server.db.Db
import app.hamstern.server.users.AvatarStorage
import app.hamstern.server.users.UserRepository
import app.hamstern.server.users.userRoutes
import io.ktor.http.HttpStatusCode
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationStopped
import io.ktor.server.application.install
import io.ktor.server.auth.Authentication
import io.ktor.server.auth.authenticate
import io.ktor.server.auth.jwt.JWTPrincipal
import io.ktor.server.auth.jwt.jwt
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import io.ktor.server.plugins.calllogging.CallLogging
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.server.plugins.defaultheaders.DefaultHeaders
import io.ktor.server.plugins.origin
import io.ktor.server.plugins.ratelimit.RateLimit
import io.ktor.server.request.path
import io.ktor.server.response.respond
import io.ktor.server.routing.get
import io.ktor.server.routing.route
import io.ktor.server.routing.routing
import kotlinx.serialization.json.Json
import kotlin.time.Duration.Companion.minutes

const val API_VERSION = "0.1.0"

fun main() {
    val config = AppConfig.fromEnv()
    embeddedServer(Netty, port = config.port, host = "0.0.0.0") {
        module(config)
    }.start(wait = true)
}

/**
 * @param externalDb nur für Tests: eine bereits migrierte Datenbank, die das Modul nicht schließt.
 */
fun Application.module(config: AppConfig, externalDb: Db? = null) {
    val db = externalDb ?: Db(config.db).also { it.migrate() }
    if (externalDb == null) monitor.subscribe(ApplicationStopped) { db.close() }

    val hasher = PasswordHasher()
    val tokens = TokenService(config.jwt, config.refreshTokenTtl, db)
    val users = UserRepository(db)
    val avatars = AvatarStorage(config.dataDir)

    install(DefaultHeaders) { header("X-Content-Type-Options", "nosniff") }
    install(CallLogging) {
        // Keine Tokens, Passwörter oder Bodies loggen, nur Methode, Pfad und Status.
        format { call -> "${call.request.local.method.value} ${call.request.path()} -> ${call.response.status()}" }
        filter { it.request.path() != "/health" }
    }
    install(ContentNegotiation) {
        json(Json { ignoreUnknownKeys = true; explicitNulls = false })
    }
    installErrorHandling()
    install(RateLimit) {
        register(AUTH_RATE_LIMIT) {
            rateLimiter(limit = 10, refillPeriod = 1.minutes)
            // Hinter Caddy liefert origin.remoteHost die echte Client-IP (X-Forwarded-For).
            requestKey { it.request.origin.remoteHost }
        }
    }
    install(Authentication) {
        jwt("jwt") {
            realm = "hamstern"
            verifier(tokens.verifier)
            validate { cred -> cred.payload.subject?.let { JWTPrincipal(cred.payload) } }
        }
    }

    routing {
        get("/health") {
            val dbOk = db.isHealthy()
            call.respond(
                if (dbOk) HttpStatusCode.OK else HttpStatusCode.ServiceUnavailable,
                HealthResponse(if (dbOk) "ok" else "degraded", if (dbOk) "ok" else "down", API_VERSION),
            )
        }
        route("/api/v1") {
            authRoutes(users, hasher, tokens, config.registrationCode)
            authenticate("jwt") {
                userRoutes(users, hasher, tokens, avatars)
            }
        }
    }
}
