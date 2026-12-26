package app.hamstern.server.auth

import app.hamstern.server.users.User
import app.hamstern.server.users.UserRepository

class PasswordCheck(private val users: UserRepository, private val hasher: PasswordHasher) {
    // Wird bei unbekannter E-Mail geprüft, damit die Antwortzeit nichts verrät.
    private val dummyHash = hasher.hash("timing-dummy-password")

    /** Das Konto, wenn E-Mail und Passwort zusammenpassen. */
    suspend fun check(email: String, password: String): User? {
        val user = users.findByEmail(normalizeEmail(email))
        val ok = hasher.verify(password, user?.passwordHash ?: dummyHash)
        return user?.takeIf { ok }
    }
}
