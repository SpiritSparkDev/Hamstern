package app.hamstern.sync

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

private const val CONNECT_TIMEOUT = 10_000
private const val READ_TIMEOUT = 30_000

/** Der Server hat geantwortet, aber abgelehnt. [code] ist sein stabiler Fehlercode, [message] ein deutscher Satz. */
class ServerException(val status: Int, val code: String, override val message: String) : Exception(message)

@Serializable
data class RegisterBody(val name: String, val email: String, val password: String, val registrationCode: String?, val inviteCode: String? = null)

@Serializable
data class LoginBody(val email: String, val password: String)

@Serializable
data class CodeBody(val code: String)

@Serializable
data class RefreshBody(val refreshToken: String)

@Serializable
data class TokenAnswer(val accessToken: String, val refreshToken: String, val expiresIn: Long, val user: UserAnswer)

@Serializable
data class UserAnswer(val email: String)

@Serializable
data class RevisionAnswer(val revision: Long)

@Serializable
data class AssistantsAnswer(val url: String, val assistants: List<Assistant>)

@Serializable
data class Assistant(val id: String, val name: String, val connectedAt: String, val lastUsedAt: String? = null)

@Serializable
data class HouseholdAnswer(val members: List<Member>)

@Serializable
data class Member(val name: String, val me: Boolean)

@Serializable
data class InviteAnswer(val url: String, val expiresAt: String)

@Serializable
data class InvitePreview(val from: String, val members: List<String>)

@Serializable
private data class ErrorAnswer(val error: String, val message: String)

/** Der QR-Code, den die Webseite des Servers unter „App verbinden“ zeigt. */
data class LoginCode(val url: String, val code: String) {
    companion object {
        private const val PREFIX = "hamstern:login:1:"

        fun parse(text: String): LoginCode? {
            if (!text.startsWith(PREFIX)) return null
            val code = text.removePrefix(PREFIX).substringBefore(":")
            val url = ServerApi.normalizeUrl(text.removePrefix("$PREFIX$code:")) ?: return null
            return if (code.isEmpty()) null else LoginCode(url, code)
        }
    }
}

/** Einladung in einen Haushalt: der Link, den Webseite und App als QR-Code zeigen. */
data class InviteLink(val url: String, val code: String) {
    companion object {
        private const val MARK = "/#einladung="

        fun parse(text: String): InviteLink? {
            val code = text.trim().substringAfter(MARK, "")
            val url = ServerApi.normalizeUrl(text.trim().substringBefore(MARK)) ?: return null
            return if (code.isEmpty() || !code.all { it.isLetterOrDigit() || it in "-_" }) null else InviteLink(url, code)
        }
    }
}

/** Die HTTP-Schnittstelle des Hamstern-Servers (server/API.md). */
class ServerApi(private val baseUrl: String) {
    suspend fun register(body: RegisterBody): TokenAnswer = send("POST", "/auth/register", body, RegisterBody.serializer(), TokenAnswer.serializer())
    suspend fun login(body: LoginBody): TokenAnswer = send("POST", "/auth/login", body, LoginBody.serializer(), TokenAnswer.serializer())
    suspend fun login(body: CodeBody): TokenAnswer = send("POST", "/auth/code", body, CodeBody.serializer(), TokenAnswer.serializer())
    suspend fun refresh(token: String): TokenAnswer = send("POST", "/auth/refresh", RefreshBody(token), RefreshBody.serializer(), TokenAnswer.serializer())
    suspend fun logout(token: String) { request("POST", "/auth/logout", null, json.encodeToString(RefreshBody(token))) }
    suspend fun revision(access: String): Long = read(request("GET", "/sync/revision", access), RevisionAnswer.serializer()).revision

    /** Schickt den Export hin und bekommt den gemeinsamen Stand im selben Format zurück. */
    suspend fun sync(access: String, export: String): Pair<String, Long> {
        val text = request("POST", "/sync", access, export)
        return text to read(text, RevisionAnswer.serializer()).revision
    }

    suspend fun household(access: String): HouseholdAnswer = read(request("GET", "/household", access), HouseholdAnswer.serializer())
    suspend fun invite(access: String): InviteAnswer = read(request("POST", "/household/invite", access, ""), InviteAnswer.serializer())
    suspend fun checkInvite(access: String, code: String): InvitePreview =
        read(request("POST", "/household/invite/check", access, json.encodeToString(CodeBody(code))), InvitePreview.serializer())
    suspend fun join(access: String, code: String) { request("POST", "/household/join", access, json.encodeToString(CodeBody(code))) }
    suspend fun leave(access: String) { request("POST", "/household/leave", access, "") }

    suspend fun assistants(access: String): AssistantsAnswer = read(request("GET", "/assistants", access), AssistantsAnswer.serializer())
    suspend fun removeAssistant(access: String, id: String) { request("DELETE", "/assistants/$id", access) }

    private suspend fun <A, B> send(method: String, path: String, body: A, write: KSerializer<A>, read: KSerializer<B>): B =
        read(request(method, path, null, json.encodeToString(write, body)), read)

    private fun <T> read(text: String, serializer: KSerializer<T>): T = try {
        json.decodeFromString(serializer, text)
    } catch (e: IllegalArgumentException) {
        throw notHamstern(200, e)
    }

    private suspend fun request(method: String, path: String, access: String?, body: String? = null): String = withContext(Dispatchers.IO) {
        val connection = URL("$baseUrl/api/v1$path").openConnection() as HttpURLConnection
        try {
            connection.requestMethod = method
            connection.connectTimeout = CONNECT_TIMEOUT
            connection.readTimeout = READ_TIMEOUT
            // Eine Weiterleitung könnte die Anmeldung zu einem anderen Server tragen.
            connection.instanceFollowRedirects = false
            connection.useCaches = false
            connection.setRequestProperty("Accept", "application/json")
            if (access != null) connection.setRequestProperty("Authorization", "Bearer $access")
            if (body != null) {
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/json")
                connection.outputStream.use { it.write(body.toByteArray()) }
            }
            val status = connection.responseCode
            if (status in 200..299) return@withContext connection.inputStream.use { it.readBytes() }.decodeToString()
            val text = connection.errorStream?.use { it.readBytes() }?.decodeToString().orEmpty()
            val error = runCatching { json.decodeFromString(ErrorAnswer.serializer(), text) }.getOrNull() ?: throw notHamstern(status, null)
            throw ServerException(status, error.error, error.message)
        } finally {
            connection.disconnect()
        }
    }

    /** Ein Proxy ohne laufenden Server dahinter antwortet mit 502 bis 504. Das geht vorbei. */
    private fun notHamstern(status: Int, cause: Throwable?): Exception =
        if (status in 500..599) IOException("Server antwortet mit $status", cause) else ServerException(status, "not_hamstern", "Unter dieser Adresse antwortet kein Hamstern-Server")

    companion object {
        private val json = Json { ignoreUnknownKeys = true; explicitNulls = false }

        /**
         * Macht aus "hamstern.example.org" eine Adresse, oder null. Unverschlüsselt geht nur auf demselben Gerät:
         * Passwort und Listen sollen nie offen durchs Netz gehen.
         */
        fun normalizeUrl(input: String): String? {
            val text = input.trim().trimEnd('/')
            val uri = runCatching { URI(if ("://" in text) text else "https://$text") }.getOrNull() ?: return null
            val host = uri.host ?: return null
            val scheme = uri.scheme.lowercase()
            if (uri.rawUserInfo != null || uri.rawQuery != null || uri.rawFragment != null) return null
            if (scheme != "https" && !(scheme == "http" && host in setOf("localhost", "127.0.0.1"))) return null
            // Wer die Adresse für Claude einträgt, meint denselben Server.
            val path = uri.rawPath.orEmpty().removeSuffix("/mcp")
            return "$scheme://${host.lowercase()}${if (uri.port == -1) "" else ":${uri.port}"}$path"
        }
    }
}
