package app.hamstern.server.auth

import java.security.SecureRandom
import java.time.Clock
import java.time.Instant
import java.util.Base64
import java.util.UUID
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.toJavaDuration

enum class LoginCodeState { NONE, OPEN, USED }

/**
 * Codes, mit denen sich ein Handy ohne Passwort anmeldet. Die Webseite zeigt sie als QR-Code. Pro Konto gilt immer nur
 * der neueste, nur kurz und nur einmal. Sie liegen nur im Speicher: Nach einem Neustart zeigt man eben einen neuen an.
 */
class LoginCodes(private val clock: Clock = Clock.systemUTC(), val ttl: Duration = 5.minutes) {
    private class Entry(val hash: String, val expiresAt: Instant, var used: Boolean = false)

    private val entries = HashMap<UUID, Entry>()
    private val random = SecureRandom()

    @Synchronized
    fun create(userId: UUID): String {
        dropExpired()
        val code = Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(32).also(random::nextBytes))
        entries[userId] = Entry(TokenService.sha256(code), clock.instant().plus(ttl.toJavaDuration()))
        return code
    }

    /** Löst den Code ein. null, wenn er falsch, abgelaufen oder schon benutzt ist. */
    @Synchronized
    fun redeem(code: String): UUID? {
        dropExpired()
        val hash = TokenService.sha256(code)
        val (userId, entry) = entries.entries.firstOrNull { it.value.hash == hash && !it.value.used } ?: return null
        entry.used = true
        return userId
    }

    @Synchronized
    fun state(userId: UUID): LoginCodeState {
        dropExpired()
        val entry = entries[userId] ?: return LoginCodeState.NONE
        return if (entry.used) LoginCodeState.USED else LoginCodeState.OPEN
    }

    @Synchronized
    fun revoke(userId: UUID) {
        entries.remove(userId)
    }

    private fun dropExpired() {
        val now = clock.instant()
        entries.values.removeIf { !it.expiresAt.isAfter(now) }
    }
}
