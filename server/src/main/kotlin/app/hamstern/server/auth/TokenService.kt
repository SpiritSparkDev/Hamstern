package app.hamstern.server.auth

import app.hamstern.server.JwtConfig
import app.hamstern.server.api.unauthorized
import app.hamstern.server.db.Db
import app.hamstern.server.db.RefreshTokens
import com.auth0.jwt.JWT
import com.auth0.jwt.JWTVerifier
import com.auth0.jwt.algorithms.Algorithm
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.isNull
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.update
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.Base64
import java.util.Date
import java.util.UUID
import kotlin.time.Duration
import kotlin.time.toJavaDuration

data class IssuedTokens(val accessToken: String, val refreshToken: String, val expiresInSeconds: Long)

/**
 * Kurzlebiges Access-Token (JWT) plus langlebiges Refresh-Token.
 * Refresh-Tokens werden nur als SHA-256-Hash gespeichert und bei jeder Nutzung rotiert.
 * Wird ein bereits rotiertes Token erneut benutzt, gilt es als gestohlen und alle
 * Sitzungen des Kontos werden beendet. Ausnahme: Hat noch niemand den Nachfolger benutzt,
 * ist nur die Antwort unterwegs verloren gegangen, etwa im Funkloch vor dem Laden.
 */
class TokenService(
    private val config: JwtConfig,
    private val refreshTtl: Duration,
    private val db: Db,
) {
    private val algorithm = Algorithm.HMAC256(config.secret)
    private val random = SecureRandom()

    val verifier: JWTVerifier = JWT.require(algorithm)
        .withIssuer(config.issuer)
        .withAudience(config.audience)
        .build()

    val issuer get() = config.issuer
    val audience get() = config.audience

    suspend fun issue(userId: UUID): IssuedTokens {
        val refresh = newRefreshToken()
        db.tx { insertRefresh(userId, refresh) }
        return IssuedTokens(accessToken(userId), refresh, config.accessTokenTtl.inWholeSeconds)
    }

    /** Tauscht ein Refresh-Token gegen ein neues Paar. Gibt die User-ID mit zurück. */
    suspend fun rotate(presented: String): Pair<UUID, IssuedTokens> {
        val newRefresh = newRefreshToken()
        val userId = db.tx {
            val row = RefreshTokens.selectAll()
                .where { RefreshTokens.tokenHash eq sha256(presented) }
                .forUpdate()
                .singleOrNull() ?: throw unauthorized("invalid_refresh_token", "Sitzung ungültig")
            val userId = row[RefreshTokens.userId]
            val now = now()
            if (row[RefreshTokens.revokedAt] != null && !revokeUnusedSuccessor(row[RefreshTokens.replacedBy])) {
                // Wiederverwendung eines alten Tokens: alle Sitzungen beenden.
                revokeAllInternal(userId)
                commit()
                throw unauthorized("refresh_token_reused", "Sitzung ungültig, bitte neu anmelden")
            }
            if (row[RefreshTokens.expiresAt].isBefore(now)) {
                throw unauthorized("refresh_token_expired", "Sitzung abgelaufen, bitte neu anmelden")
            }
            val newId = insertRefresh(userId, newRefresh)
            RefreshTokens.update({ RefreshTokens.id eq row[RefreshTokens.id] }) {
                it[revokedAt] = now
                it[replacedBy] = newId
            }
            userId
        }
        return userId to IssuedTokens(accessToken(userId), newRefresh, config.accessTokenTtl.inWholeSeconds)
    }

    suspend fun revoke(presented: String) = db.tx {
        RefreshTokens.update({
            (RefreshTokens.tokenHash eq sha256(presented)) and RefreshTokens.revokedAt.isNull()
        }) { it[revokedAt] = now() }
    }

    suspend fun revokeAll(userId: UUID) = db.tx { revokeAllInternal(userId) }

    private fun revokeAllInternal(userId: UUID) {
        RefreshTokens.update({ (RefreshTokens.userId eq userId) and RefreshTokens.revokedAt.isNull() }) {
            it[revokedAt] = now()
        }
    }

    /** Damit bleibt immer nur ein Token gültig: Kommt der Nachfolger doch noch, fällt der Missbrauch auf. */
    private fun revokeUnusedSuccessor(id: UUID?): Boolean = id != null &&
        RefreshTokens.update({ (RefreshTokens.id eq id) and RefreshTokens.revokedAt.isNull() }) { it[revokedAt] = now() } == 1

    private fun insertRefresh(userId: UUID, token: String): UUID {
        val id = UUID.randomUUID()
        val now = now()
        RefreshTokens.insert {
            it[RefreshTokens.id] = id
            it[RefreshTokens.userId] = userId
            it[tokenHash] = sha256(token)
            it[createdAt] = now
            it[expiresAt] = now.plus(refreshTtl.toJavaDuration())
        }
        return id
    }

    private fun accessToken(userId: UUID): String {
        val now = System.currentTimeMillis()
        return JWT.create()
            .withIssuer(config.issuer)
            .withAudience(config.audience)
            .withSubject(userId.toString())
            .withIssuedAt(Date(now))
            .withExpiresAt(Date(now + config.accessTokenTtl.inWholeMilliseconds))
            .sign(algorithm)
    }

    private fun newRefreshToken(): String {
        val bytes = ByteArray(32).also(random::nextBytes)
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }

    private fun now() = OffsetDateTime.now(ZoneOffset.UTC)

    companion object {
        fun sha256(value: String): String =
            MessageDigest.getInstance("SHA-256").digest(value.toByteArray()).joinToString("") { "%02x".format(it) }
    }
}
