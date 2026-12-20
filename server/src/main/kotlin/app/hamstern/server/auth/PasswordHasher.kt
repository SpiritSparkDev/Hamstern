package app.hamstern.server.auth

import org.bouncycastle.crypto.generators.Argon2BytesGenerator
import org.bouncycastle.crypto.params.Argon2Parameters
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

/**
 * Argon2id-Hashing (reines Java über Bouncy Castle, keine native Bibliothek nötig).
 * Format: PHC-String `$argon2id$v=19$m=…,t=…,p=…$salt$hash`, damit die Parameter
 * später erhöht werden können, ohne alte Hashes ungültig zu machen.
 */
class PasswordHasher(
    // OWASP-Empfehlung 2024+: m=19 MiB, t=2, p=1
    private val memoryKiB: Int = 19_456,
    private val iterations: Int = 2,
    private val parallelism: Int = 1,
) {
    private val random = SecureRandom()
    private val b64 = Base64.getEncoder().withoutPadding()
    private val b64d = Base64.getDecoder()

    fun hash(password: String): String {
        val salt = ByteArray(16).also(random::nextBytes)
        val out = derive(password, salt, memoryKiB, iterations, parallelism, 32)
        return "\$argon2id\$v=19\$m=$memoryKiB,t=$iterations,p=$parallelism\$${b64.encodeToString(salt)}\$${b64.encodeToString(out)}"
    }

    fun verify(password: String, encoded: String): Boolean {
        val parts = encoded.split('$')
        if (parts.size != 6 || parts[1] != "argon2id") return false
        val params = parts[3].split(',').associate { it.substringBefore('=') to it.substringAfter('=').toInt() }
        val salt = b64d.decode(parts[4])
        val expected = b64d.decode(parts[5])
        val actual = derive(password, salt, params.getValue("m"), params.getValue("t"), params.getValue("p"), expected.size)
        return MessageDigest.isEqual(expected, actual)
    }

    private fun derive(password: String, salt: ByteArray, m: Int, t: Int, p: Int, len: Int): ByteArray {
        val params = Argon2Parameters.Builder(Argon2Parameters.ARGON2_id)
            .withVersion(Argon2Parameters.ARGON2_VERSION_13)
            .withMemoryAsKB(m)
            .withIterations(t)
            .withParallelism(p)
            .withSalt(salt)
            .build()
        val gen = Argon2BytesGenerator().apply { init(params) }
        return ByteArray(len).also { gen.generateBytes(password.toByteArray(Charsets.UTF_8), it) }
    }
}
