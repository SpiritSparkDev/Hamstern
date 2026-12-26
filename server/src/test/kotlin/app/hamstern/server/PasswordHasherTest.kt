package app.hamstern.server

import app.hamstern.server.auth.PasswordHasher
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class PasswordHasherTest {
    private val hasher = PasswordHasher()

    @Test
    fun `hash verifies and uses random salt`() {
        val a = hasher.hash("korrekt-pferd-batterie")
        val b = hasher.hash("korrekt-pferd-batterie")
        assertTrue(a.startsWith("\$argon2id\$v=19\$m=19456,t=2,p=1\$"))
        assertNotEquals(a, b)
        assertTrue(hasher.verify("korrekt-pferd-batterie", a))
        assertFalse(hasher.verify("falsch-falsch-falsch", a))
        assertFalse(hasher.verify("x", "kein-hash"))
    }
}
