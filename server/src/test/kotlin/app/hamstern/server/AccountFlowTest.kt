package app.hamstern.server

import app.hamstern.server.api.ChangePasswordRequest
import app.hamstern.server.api.CodeLoginRequest
import app.hamstern.server.api.DeleteAccountRequest
import app.hamstern.server.api.ErrorResponse
import app.hamstern.server.api.HealthResponse
import app.hamstern.server.api.LoginCodeResponse
import app.hamstern.server.api.LoginCodeStateResponse
import app.hamstern.server.api.LoginRequest
import app.hamstern.server.api.RefreshRequest
import app.hamstern.server.api.RegisterRequest
import app.hamstern.server.api.TokenResponse
import app.hamstern.server.api.UpdateProfileRequest
import app.hamstern.server.api.UserDto
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.patch
import io.ktor.client.request.post
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.util.UUID
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class AccountFlowTest {

    private fun uniqueEmail() = "test-${UUID.randomUUID()}@example.org"

    private suspend fun HttpClient.register(email: String, password: String = "geheim-genug-123", code: String? = null) =
        post("/api/v1/auth/register") {
            contentType(ContentType.Application.Json)
            setBody(RegisterRequest("Anna", email, password, code))
        }

    @Test
    fun `health reports database ok`() = withApp { client ->
        val res = client.get("/health")
        assertEquals(HttpStatusCode.OK, res.status)
        assertEquals("ok", res.body<HealthResponse>().database)
    }

    @Test
    fun `register, login, profile and logout`() = withApp { client ->
        val email = uniqueEmail()
        val reg = client.register(email.uppercase())
        assertEquals(HttpStatusCode.Created, reg.status)
        val tokens = reg.body<TokenResponse>()
        assertEquals(email, tokens.user.email, "E-Mail wird kleingeschrieben gespeichert")

        assertEquals(HttpStatusCode.Conflict, client.register(email).status)

        val wrong = client.post("/api/v1/auth/login") {
            contentType(ContentType.Application.Json)
            setBody(LoginRequest(email, "falsches-passwort"))
        }
        assertEquals(HttpStatusCode.Unauthorized, wrong.status)
        assertEquals("invalid_credentials", wrong.body<ErrorResponse>().error)

        val login = client.post("/api/v1/auth/login") {
            contentType(ContentType.Application.Json)
            setBody(LoginRequest(email, "geheim-genug-123"))
        }.body<TokenResponse>()

        assertEquals(HttpStatusCode.Unauthorized, client.get("/api/v1/me").status)
        val me = client.get("/api/v1/me") { bearerAuth(login.accessToken) }.body<UserDto>()
        assertEquals("Anna", me.name)

        val renamed = client.patch("/api/v1/me") {
            bearerAuth(login.accessToken)
            contentType(ContentType.Application.Json)
            setBody(UpdateProfileRequest("  Anna B.  "))
        }.body<UserDto>()
        assertEquals("Anna B.", renamed.name)

        val logout = client.post("/api/v1/auth/logout") {
            contentType(ContentType.Application.Json)
            setBody(RefreshRequest(login.refreshToken))
        }
        assertEquals(HttpStatusCode.NoContent, logout.status)
    }

    @Test
    fun `validation errors`() = withApp { client ->
        assertEquals("weak_password", client.register(uniqueEmail(), "kurz").body<ErrorResponse>().error)
        assertEquals("invalid_email", client.register("keine-mail", "geheim-genug-123").body<ErrorResponse>().error)
    }

    @Test
    fun `refresh rotates and detects reuse`() = withApp { client ->
        val first = client.register(uniqueEmail()).body<TokenResponse>()

        suspend fun refresh(token: String) = client.post("/api/v1/auth/refresh") {
            contentType(ContentType.Application.Json)
            setBody(RefreshRequest(token))
        }

        val second = refresh(first.refreshToken).body<TokenResponse>()
        assertNotEquals(first.refreshToken, second.refreshToken)

        // Antwort verloren: Das alte Token geht noch, solange niemand das neue benutzt hat.
        val again = refresh(first.refreshToken).body<TokenResponse>()
        val third = refresh(again.refreshToken).body<TokenResponse>()

        // Danach nochmal benutzen -> alle Sitzungen beendet
        val reuse = refresh(first.refreshToken)
        assertEquals(HttpStatusCode.Unauthorized, reuse.status)
        assertEquals("refresh_token_reused", reuse.body<ErrorResponse>().error)
        assertEquals(HttpStatusCode.Unauthorized, refresh(third.refreshToken).status)
    }

    @Test
    fun `a replaced successor ends all sessions`() = withApp { client ->
        val first = client.register(uniqueEmail()).body<TokenResponse>()

        suspend fun refresh(token: String) = client.post("/api/v1/auth/refresh") {
            contentType(ContentType.Application.Json)
            setBody(RefreshRequest(token))
        }

        val second = refresh(first.refreshToken).body<TokenResponse>()
        val thief = refresh(first.refreshToken).body<TokenResponse>()
        assertEquals("refresh_token_reused", refresh(second.refreshToken).body<ErrorResponse>().error)
        assertEquals(HttpStatusCode.Unauthorized, refresh(thief.refreshToken).status)
    }

    @Test
    fun `sign in with a QR code from the website`() = withApp { client ->
        val web = client.register(uniqueEmail()).body<TokenResponse>()
        suspend fun show(): String {
            val shown = client.post("/api/v1/login-code") { bearerAuth(web.accessToken) }
            assertEquals(HttpStatusCode.Created, shown.status)
            val text = shown.body<LoginCodeResponse>().text
            assertTrue(text.startsWith("hamstern:login:1:") && text.endsWith(":http://localhost"), text)
            return text.removePrefix("hamstern:login:1:").substringBefore(":")
        }
        suspend fun state() = client.get("/api/v1/login-code") { bearerAuth(web.accessToken) }.body<LoginCodeStateResponse>().state
        suspend fun redeem(code: String) = client.post("/api/v1/auth/code") {
            contentType(ContentType.Application.Json)
            setBody(CodeLoginRequest(code))
        }

        assertEquals(HttpStatusCode.Unauthorized, client.post("/api/v1/login-code").status)
        assertEquals("none", state())
        val replaced = show()
        val code = show()
        assertEquals("open", state())
        assertEquals("invalid_login_code", redeem(replaced).body<ErrorResponse>().error)

        val phone = redeem(code).body<TokenResponse>()
        assertEquals(web.user.id, phone.user.id)
        assertEquals(HttpStatusCode.OK, client.get("/api/v1/me") { bearerAuth(phone.accessToken) }.status)
        assertEquals("used", state())
        assertEquals(HttpStatusCode.Unauthorized, redeem(code).status)

        val closed = show()
        client.delete("/api/v1/login-code") { bearerAuth(web.accessToken) }
        assertEquals(HttpStatusCode.Unauthorized, redeem(closed).status)

        val beforeChange = show()
        client.post("/api/v1/me/password") {
            bearerAuth(web.accessToken)
            contentType(ContentType.Application.Json)
            setBody(ChangePasswordRequest("geheim-genug-123", "noch-geheimer-456"))
        }
        assertEquals(HttpStatusCode.Unauthorized, redeem(beforeChange).status)
    }

    @Test
    fun `registration code is enforced when configured`() = withApp(registrationCode = "familie2026") { client ->
        assertEquals(HttpStatusCode.Forbidden, client.register(uniqueEmail()).status)
        assertEquals(HttpStatusCode.Forbidden, client.register(uniqueEmail(), code = "falsch").status)
        assertEquals(HttpStatusCode.Created, client.register(uniqueEmail(), code = "familie2026").status)
    }

    @Test
    fun `avatar upload is resized and served`() = withApp { client ->
        val t = client.register(uniqueEmail()).body<TokenResponse>()
        val png = ByteArrayOutputStream().also {
            ImageIO.write(BufferedImage(2000, 1000, BufferedImage.TYPE_INT_RGB), "png", it)
        }.toByteArray()

        val up = client.put("/api/v1/me/avatar") {
            bearerAuth(t.accessToken)
            contentType(ContentType.Image.PNG)
            setBody(png)
        }
        assertEquals(HttpStatusCode.OK, up.status)
        assertTrue(up.body<UserDto>().hasAvatar)

        val img = client.get("/api/v1/users/${t.user.id}/avatar") { bearerAuth(t.accessToken) }
        assertEquals(HttpStatusCode.OK, img.status)
        val decoded = ImageIO.read(img.body<ByteArray>().inputStream())
        assertEquals(512, decoded.width)
        assertEquals(256, decoded.height)

        val bad = client.put("/api/v1/me/avatar") {
            bearerAuth(t.accessToken)
            contentType(ContentType.Image.JPEG)
            setBody("kein bild".toByteArray())
        }
        assertEquals("invalid_image", bad.body<ErrorResponse>().error)
    }

    @Test
    fun `password change ends sessions and account deletion removes everything`() = withApp { client ->
        val email = uniqueEmail()
        val t = client.register(email).body<TokenResponse>()

        val change = client.post("/api/v1/me/password") {
            bearerAuth(t.accessToken)
            contentType(ContentType.Application.Json)
            setBody(ChangePasswordRequest("geheim-genug-123", "noch-geheimer-456"))
        }
        assertEquals(HttpStatusCode.NoContent, change.status)
        val refreshAfter = client.post("/api/v1/auth/refresh") {
            contentType(ContentType.Application.Json)
            setBody(RefreshRequest(t.refreshToken))
        }
        assertEquals(HttpStatusCode.Unauthorized, refreshAfter.status)

        val wrongDelete = client.delete("/api/v1/me") {
            bearerAuth(t.accessToken)
            contentType(ContentType.Application.Json)
            setBody(DeleteAccountRequest("geheim-genug-123"))
        }
        assertEquals(HttpStatusCode.Forbidden, wrongDelete.status)

        val del = client.delete("/api/v1/me") {
            bearerAuth(t.accessToken)
            contentType(ContentType.Application.Json)
            setBody(DeleteAccountRequest("noch-geheimer-456"))
        }
        assertEquals(HttpStatusCode.NoContent, del.status)

        val login = client.post("/api/v1/auth/login") {
            contentType(ContentType.Application.Json)
            setBody(LoginRequest(email, "noch-geheimer-456"))
        }
        assertEquals(HttpStatusCode.Unauthorized, login.status)
        assertFalse(client.get("/api/v1/me") { bearerAuth(t.accessToken) }.status == HttpStatusCode.OK)
    }
}
