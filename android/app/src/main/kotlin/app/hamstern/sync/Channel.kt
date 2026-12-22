package app.hamstern.sync

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/*
 * Ein Abgleich zwischen zwei Geräten, die denselben geheimen Schlüssel aus dem QR-Code kennen.
 *
 *   Anrufer  -> "HMS1", Zufall A, HMAC(Schlüssel, "hello" + A)
 *   Empfänger -> Zufall B, HMAC(Schlüssel, "server" + A + B)
 *   Anrufer  -> Daten, AES-256-GCM
 *   Empfänger -> Daten, AES-256-GCM
 *
 * Für jede Richtung und jede Verbindung entsteht aus A und B ein eigener Schlüssel, der genau eine Nachricht
 * verschlüsselt. Der Empfänger schickt seine Daten erst, wenn die des Anrufers echt sind.
 */

private val MAGIC = "HMS1".toByteArray()
private const val NONCE = 32
private const val MAC = 32
private const val MAX_FRAME = 32 * 1024 * 1024
private const val MAX_TEXT = 128 * 1024 * 1024

class NotPairedException : IOException("Der andere kennt diesen Schlüssel nicht")

fun newKey(): ByteArray = ByteArray(32).also { SecureRandom().nextBytes(it) }

/** Seite des Anrufers. Gibt die Daten des anderen zurück. */
fun call(input: DataInputStream, output: DataOutputStream, key: ByteArray, text: String): String {
    val a = newKey()
    output.write(MAGIC + a + hmac(key, "hello", a))
    output.flush()
    val b = input.bytes(NONCE)
    if (!MessageDigest.isEqual(input.bytes(MAC), hmac(key, "server", a, b))) throw NotPairedException()
    output.writeFrame(hmac(key, "c2s", a, b), text)
    return input.readFrame(hmac(key, "s2c", a, b))
}

/** Seite des Empfängers. [text] wird erst erzeugt, wenn der Anrufer sich ausgewiesen hat. Liefert Schlüssel und Daten. */
fun answer(input: DataInputStream, output: DataOutputStream, keys: Collection<ByteArray>, text: () -> String): Pair<ByteArray, String> {
    if (!input.bytes(MAGIC.size).contentEquals(MAGIC)) throw IOException("Unbekanntes Protokoll")
    val a = input.bytes(NONCE)
    val proof = input.bytes(MAC)
    val key = keys.firstOrNull { MessageDigest.isEqual(proof, hmac(it, "hello", a)) } ?: throw NotPairedException()
    val b = newKey()
    output.write(b + hmac(key, "server", a, b))
    output.flush()
    val received = input.readFrame(hmac(key, "c2s", a, b))
    output.writeFrame(hmac(key, "s2c", a, b), text())
    return key to received
}

private fun hmac(key: ByteArray, label: String, vararg parts: ByteArray): ByteArray = Mac.getInstance("HmacSHA256").run {
    init(SecretKeySpec(key, "HmacSHA256"))
    update(label.toByteArray())
    parts.forEach(::update)
    doFinal()
}

/** Der Zähler darf fest sein, weil jeder Schlüssel nur für eine Nachricht gilt. */
private fun cipher(mode: Int, key: ByteArray) = Cipher.getInstance("AES/GCM/NoPadding").apply {
    init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(128, ByteArray(12)))
}

private fun DataOutputStream.writeFrame(key: ByteArray, text: String) {
    val zipped = ByteArrayOutputStream().also { out -> GZIPOutputStream(out).use { it.write(text.toByteArray()) } }.toByteArray()
    val sealed = cipher(Cipher.ENCRYPT_MODE, key).doFinal(zipped)
    if (sealed.size > MAX_FRAME) throw IOException("Zu viele Daten")
    writeInt(sealed.size)
    write(sealed)
    flush()
}

private fun DataInputStream.readFrame(key: ByteArray): String {
    val size = readInt()
    if (size !in 16..MAX_FRAME) throw IOException("Ungültige Länge")
    val zipped = try {
        cipher(Cipher.DECRYPT_MODE, key).doFinal(bytes(size))
    } catch (e: GeneralSecurityException) {
        throw IOException("Daten wurden verändert", e)
    }
    val text = ByteArrayOutputStream()
    GZIPInputStream(ByteArrayInputStream(zipped)).use { zip ->
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val n = zip.read(buffer)
            if (n < 0) break
            text.write(buffer, 0, n)
            if (text.size() > MAX_TEXT) throw IOException("Zu viele Daten")
        }
    }
    return text.toByteArray().decodeToString()
}

/** Liest stückweise, damit eine erfundene Länge nicht sofort Speicher belegt. */
private fun DataInputStream.bytes(size: Int): ByteArray {
    val out = ByteArrayOutputStream(minOf(size, 64 * 1024))
    val buffer = ByteArray(64 * 1024)
    while (out.size() < size) {
        val n = read(buffer, 0, minOf(buffer.size, size - out.size()))
        if (n < 0) throw java.io.EOFException()
        out.write(buffer, 0, n)
    }
    return out.toByteArray()
}
