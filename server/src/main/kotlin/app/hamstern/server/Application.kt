package app.hamstern.server

import app.hamstern.server.api.HealthResponse
import app.hamstern.server.api.installErrorHandling
import app.hamstern.server.assistants.ASSISTANT_RATE_LIMIT
import app.hamstern.server.assistants.GrantService
import app.hamstern.server.assistants.ListService
import app.hamstern.server.assistants.McpServer
import app.hamstern.server.assistants.MealService
import app.hamstern.server.assistants.assistantRoutes
import app.hamstern.server.assistants.mcpRoutes
import app.hamstern.server.assistants.oauthRoutes
import app.hamstern.server.auth.AUTH_RATE_LIMIT
import app.hamstern.server.auth.LoginCodes
import app.hamstern.server.auth.PasswordCheck
import app.hamstern.server.auth.PasswordHasher
import app.hamstern.server.auth.TokenService
import app.hamstern.server.auth.authRoutes
import app.hamstern.server.auth.loginCodeRoutes
import app.hamstern.server.db.Db
import app.hamstern.server.households.HouseholdService
import app.hamstern.server.households.householdRoutes
import app.hamstern.server.sync.SyncService
import app.hamstern.server.sync.syncRoutes
import app.hamstern.server.users.AvatarStorage
import app.hamstern.server.users.UserRepository
import app.hamstern.server.users.userRoutes
import app.hamstern.server.web.WebFolder
import app.hamstern.server.web.webRoutes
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
import io.ktor.server.plugins.forwardedheaders.XForwardedHeaders
import io.ktor.server.plugins.origin
import io.ktor.server.plugins.ratelimit.RateLimit
import io.ktor.server.request.path
import io.ktor.server.response.respond
import io.ktor.server.routing.get
import io.ktor.server.routing.route
import io.ktor.server.routing.routing
import kotlinx.serialization.json.Json
import kotlin.time.Duration.Companion.minutes

/** Steht in /health und muss zu version in build.gradle.kts passen. */
const val API_VERSION = "0.16.0"

/** Mit "webseite" als Argument legt das Programm nur die Dateien der Webseite in den Ordner WEB_DIR, siehe start.sh. */
fun main(args: Array<String>) {
    if (args.singleOrNull() == "webseite") return WebFolder(AppConfig.webDir()).unpack()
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
    val codes = LoginCodes()
    val users = UserRepository(db)
    val avatars = AvatarStorage(config.dataDir)
    val passwords = PasswordCheck(users, hasher)
    val sync = SyncService(db)
    val households = HouseholdService(db, sync)
    val grants = GrantService(db, config.refreshTokenTtl)
    val mcp = ListService(db).let { McpServer(it, MealService(db, it)) }

    if (config.behindProxy) install(XForwardedHeaders) { useLastProxy() }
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
            rateLimiter(limit = config.authAttemptsPerMinute, refillPeriod = 1.minutes)
            // Hinter Caddy liefert origin.remoteHost die echte Client-IP (X-Forwarded-For).
            requestKey { it.request.origin.remoteHost }
        }
        register(ASSISTANT_RATE_LIMIT) {
            rateLimiter(limit = 120, refillPeriod = 1.minutes)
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
        oauthRoutes(config.publicUrl, passwords, grants)
        mcpRoutes(config.publicUrl, grants, mcp)
        route("/api/v1") {
            authRoutes(users, hasher, passwords, tokens, codes, config.registrationCode, households)
            authenticate("jwt") {
                userRoutes(users, hasher, tokens, codes, avatars, grants, db)
                loginCodeRoutes(config.publicUrl, users, codes)
                syncRoutes(users, sync)
                householdRoutes(config.publicUrl, users, households)
                assistantRoutes(config.publicUrl, users, grants)
            }
        }
        webRoutes(WebFolder(config.webDir))
    }
}
