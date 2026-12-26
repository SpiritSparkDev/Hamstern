package app.hamstern.server

import java.nio.file.Path
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.minutes

data class AppConfig(
    val port: Int,
    val publicUrl: String,
    val db: DbConfig,
    val jwt: JwtConfig,
    val refreshTokenTtl: Duration,
    /** Anmeldeversuche pro Minute und IP. */
    val authAttemptsPerMinute: Int = 10,
    /** Wenn gesetzt, braucht jede Registrierung diesen Code. */
    val registrationCode: String?,
    val dataDir: Path,
    /** Offener Ordner mit den Dateien der Webseite. Leer = nur die mitgelieferten. */
    val webDir: Path? = null,
    /** Der Server ist nur über einen eigenen Reverse Proxy erreichbar. Dann gilt dessen Angabe zur IP des Anrufers. */
    val behindProxy: Boolean = false,
) {
    companion object {
        fun webDir(env: Map<String, String> = System.getenv()): Path? = env["WEB_DIR"]?.takeIf { it.isNotBlank() }?.let(Path::of)

        fun fromEnv(env: Map<String, String> = System.getenv()): AppConfig {
            fun required(key: String) = env[key]?.takeIf { it.isNotBlank() }
                ?: error("Umgebungsvariable $key fehlt")

            val jwtSecret = required("JWT_SECRET")
            require(jwtSecret.length >= 32) { "JWT_SECRET muss mindestens 32 Zeichen lang sein" }

            val publicUrl = (env["PUBLIC_URL"] ?: "http://localhost:8080").trimEnd('/')
            return AppConfig(
                port = env["PORT"]?.toInt() ?: 8080,
                publicUrl = publicUrl,
                authAttemptsPerMinute = env["AUTH_ATTEMPTS_PER_MINUTE"]?.toInt() ?: 10,
                db = DbConfig(
                    url = required("DATABASE_URL"),
                    user = required("DATABASE_USER"),
                    password = required("DATABASE_PASSWORD"),
                ),
                jwt = JwtConfig(
                    secret = jwtSecret,
                    issuer = env["PUBLIC_URL"] ?: "hamstern",
                    accessTokenTtl = (env["ACCESS_TOKEN_MINUTES"]?.toLong() ?: 15).minutes,
                ),
                refreshTokenTtl = (env["REFRESH_TOKEN_DAYS"]?.toLong() ?: 60).days,
                registrationCode = env["REGISTRATION_CODE"]?.takeIf { it.isNotBlank() },
                dataDir = Path.of(env["DATA_DIR"] ?: "./data"),
                webDir = webDir(env),
                behindProxy = env["BEHIND_PROXY"].toBoolean(),
            )
        }
    }
}

data class DbConfig(val url: String, val user: String, val password: String)

data class JwtConfig(
    val secret: String,
    val issuer: String,
    val accessTokenTtl: Duration,
    val audience: String = "hamstern-app",
)
