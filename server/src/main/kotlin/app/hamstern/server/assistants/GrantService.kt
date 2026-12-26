package app.hamstern.server.assistants

import app.hamstern.server.auth.TokenService.Companion.sha256
import app.hamstern.server.db.Db
import app.hamstern.server.db.exec
import app.hamstern.server.db.query
import app.hamstern.server.db.uuid
import java.security.MessageDigest
import java.security.SecureRandom
import java.sql.Connection
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.Base64
import java.util.UUID
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.toJavaDuration

class OAuthClient(val id: UUID, val name: String, val redirectUris: List<String>)
class AssistantTokens(val access: String, val refresh: String, val expiresInSeconds: Long)
class ConnectedAssistant(val id: UUID, val name: String, val createdAt: OffsetDateTime, val lastUsedAt: OffsetDateTime?)

/** Fehler nach RFC 6749, Abschnitt 5.2. */
class OAuthException(val code: String, override val message: String) : RuntimeException(message)

/**
 * Freigaben für Assistenten. Ihre Tokens sind Zufallswerte aus der Datenbank und keine JWTs: So gelten sie nur für /mcp
 * und nicht für die API der App, und Trennen wirkt sofort.
 */
class GrantService(private val db: Db, private val refreshTtl: Duration) {
    private val random = SecureRandom()

    suspend fun register(name: String, redirectUris: List<String>): OAuthClient = db.sql {
        // Manche Assistenten melden sich bei jedem Versuch neu an. Was nie benutzt wurde, kommt nach einem Tag weg.
        exec("DELETE FROM oauth_client c WHERE created_at < now() - interval '1 day' AND NOT EXISTS (SELECT 1 FROM oauth_grant g WHERE g.client_id = c.id)")
        val client = OAuthClient(UUID.randomUUID(), name, redirectUris)
        exec("INSERT INTO oauth_client (id, name, redirect_uris) VALUES (?, ?, ?)", client.id, name, redirectUris.toTypedArray())
        client
    }

    suspend fun client(id: String?): OAuthClient? {
        val uuid = id?.let { runCatching { UUID.fromString(it) }.getOrNull() } ?: return null
        return db.sql {
            query("SELECT id, name, redirect_uris FROM oauth_client WHERE id = ?", uuid) {
                OAuthClient(it.uuid("id"), it.getString("name"), (it.getArray("redirect_uris").array as Array<*>).map(Any?::toString))
            }.singleOrNull()
        }
    }

    /** Hält die Zustimmung fest und gibt den Code zurück, den der Assistent gleich gegen Tokens tauscht. */
    suspend fun approve(userId: UUID, client: OAuthClient, redirectUri: String, challenge: String): String = db.sql {
        val grant = UUID.randomUUID()
        val code = newSecret()
        exec("INSERT INTO oauth_grant (id, user_id, client_id) VALUES (?, ?, ?)", grant, userId, client.id)
        exec(
            "INSERT INTO oauth_code (code_hash, grant_id, redirect_uri, challenge, expires_at) VALUES (?, ?, ?, ?, ?)",
            sha256(code), grant, redirectUri, challenge, now().plus(5.minutes.toJavaDuration()),
        )
        code
    }

    suspend fun redeem(code: String, clientId: String, redirectUri: String, verifier: String): AssistantTokens = checked {
        class Row(val grant: UUID, val redirectUri: String, val challenge: String, val valid: Boolean, val used: Boolean)

        val row = query(
            "SELECT c.*, c.expires_at > now() AS valid FROM oauth_code c JOIN oauth_grant g ON g.id = c.grant_id WHERE code_hash = ? AND g.client_id::text = ? FOR UPDATE OF c",
            sha256(code), clientId.lowercase(),
        ) { Row(it.uuid("grant_id"), it.getString("redirect_uri"), it.getString("challenge"), it.getBoolean("valid"), it.getObject("used_at") != null) }.singleOrNull()
            ?: return@checked null
        if (row.used) {
            // Zweimal eingelöst heißt: Jemand hat den Code abgefangen.
            exec("DELETE FROM oauth_grant WHERE id = ?", row.grant)
            return@checked null
        }
        val expected = Base64.getUrlEncoder().withoutPadding().encodeToString(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray()))
        if (!row.valid || row.redirectUri != redirectUri || !MessageDigest.isEqual(expected.toByteArray(), row.challenge.toByteArray())) return@checked null
        exec("UPDATE oauth_code SET used_at = now() WHERE code_hash = ?", sha256(code))
        issue(row.grant)
    }

    suspend fun refresh(token: String, clientId: String): AssistantTokens = checked {
        class Row(val grant: UUID, val replacedAt: OffsetDateTime?)

        val row = query(
            "SELECT t.grant_id, t.replaced_at FROM oauth_token t JOIN oauth_grant g ON g.id = t.grant_id " +
                "WHERE token_hash = ? AND kind = 'refresh' AND t.expires_at > now() AND g.client_id::text = ? FOR UPDATE OF t",
            sha256(token), clientId.lowercase(),
        ) { Row(it.uuid("grant_id"), it.getObject("replaced_at", OffsetDateTime::class.java)) }.singleOrNull() ?: return@checked null
        // Kommt die Antwort beim Assistenten nicht an, versucht er es gleich noch einmal. Später ist es ein gestohlenes Token.
        if (row.replacedAt != null && row.replacedAt.isBefore(now().minus(RETRY_WINDOW.toJavaDuration()))) {
            exec("DELETE FROM oauth_grant WHERE id = ?", row.grant)
            return@checked null
        }
        exec("UPDATE oauth_token SET replaced_at = coalesce(replaced_at, now()) WHERE token_hash = ?", sha256(token))
        issue(row.grant)
    }

    /** Welches Konto hinter einem Access-Token steht. */
    suspend fun authenticate(token: String): UUID? = db.sql {
        query(
            "UPDATE oauth_grant g SET last_used_at = now() FROM oauth_token t WHERE t.grant_id = g.id AND t.token_hash = ? AND t.kind = 'access' " +
                "AND t.expires_at > now() RETURNING g.user_id",
            sha256(token),
        ) { it.uuid("user_id") }.singleOrNull()
    }

    /** Nur Assistenten, die die Anmeldung auch zu Ende gebracht haben. */
    suspend fun list(userId: UUID): List<ConnectedAssistant> = db.sql {
        query(
            "SELECT g.id, c.name, g.created_at, g.last_used_at FROM oauth_grant g JOIN oauth_client c ON c.id = g.client_id " +
                "WHERE g.user_id = ? AND EXISTS (SELECT 1 FROM oauth_token t WHERE t.grant_id = g.id AND t.kind = 'refresh' AND t.expires_at > now()) ORDER BY g.created_at DESC",
            userId,
        ) { ConnectedAssistant(it.uuid("id"), it.getString("name"), it.getObject("created_at", OffsetDateTime::class.java), it.getObject("last_used_at", OffsetDateTime::class.java)) }
    }

    suspend fun revoke(userId: UUID, grantId: UUID): Boolean = db.sql { exec("DELETE FROM oauth_grant WHERE id = ? AND user_id = ?", grantId, userId) > 0 }

    suspend fun revokeAll(userId: UUID) = db.sql { exec("DELETE FROM oauth_grant WHERE user_id = ?", userId) }

    /** Der Fehler kommt erst nach dem Speichern, sonst würde das Entziehen einer Freigabe gleich wieder zurückgenommen. */
    private suspend fun checked(block: Connection.() -> AssistantTokens?): AssistantTokens =
        db.sql(block) ?: throw OAuthException("invalid_grant", "Code oder Token ungültig oder abgelaufen")

    private fun Connection.issue(grant: UUID): AssistantTokens {
        exec("DELETE FROM oauth_token WHERE grant_id = ? AND expires_at < now()", grant)
        val access = newSecret()
        val refresh = newSecret()
        exec("INSERT INTO oauth_token (token_hash, grant_id, kind, expires_at) VALUES (?, ?, 'access', ?)", sha256(access), grant, now().plus(ACCESS_TTL.toJavaDuration()))
        exec("INSERT INTO oauth_token (token_hash, grant_id, kind, expires_at) VALUES (?, ?, 'refresh', ?)", sha256(refresh), grant, now().plus(refreshTtl.toJavaDuration()))
        return AssistantTokens(access, refresh, ACCESS_TTL.inWholeSeconds)
    }

    private fun newSecret(): String = Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(32).also(random::nextBytes))
    private fun now() = OffsetDateTime.now(ZoneOffset.UTC)

    private companion object {
        val ACCESS_TTL = 1.hours
        val RETRY_WINDOW = 60.seconds
    }
}
