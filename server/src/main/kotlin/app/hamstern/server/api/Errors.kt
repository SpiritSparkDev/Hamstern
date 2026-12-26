package app.hamstern.server.api

import io.ktor.http.HttpStatusCode
import io.ktor.server.application.Application
import io.ktor.server.application.install
import io.ktor.server.plugins.BadRequestException
import io.ktor.server.plugins.statuspages.StatusPages
import io.ktor.server.response.respond
import kotlinx.serialization.Serializable
import org.slf4j.LoggerFactory

/** Fachlicher Fehler mit stabilem Code, den die App auswerten kann. */
class ApiException(
    val status: HttpStatusCode,
    val code: String,
    override val message: String,
) : RuntimeException(message)

@Serializable
data class ErrorResponse(val error: String, val message: String)

fun badRequest(code: String, message: String) = ApiException(HttpStatusCode.BadRequest, code, message)
fun unauthorized(code: String = "unauthorized", message: String = "Nicht angemeldet") =
    ApiException(HttpStatusCode.Unauthorized, code, message)

fun Application.installErrorHandling() {
    val log = LoggerFactory.getLogger("Errors")
    install(StatusPages) {
        exception<ApiException> { call, e ->
            call.respond(e.status, ErrorResponse(e.code, e.message))
        }
        exception<BadRequestException> { call, _ ->
            call.respond(HttpStatusCode.BadRequest, ErrorResponse("bad_request", "Ungültige Anfrage"))
        }
        exception<Throwable> { call, e ->
            log.error("Unerwarteter Fehler", e)
            call.respond(HttpStatusCode.InternalServerError, ErrorResponse("internal", "Interner Fehler"))
        }
        status(HttpStatusCode.Unauthorized) { call, _ ->
            call.respond(HttpStatusCode.Unauthorized, ErrorResponse("unauthorized", "Nicht angemeldet"))
        }
        status(HttpStatusCode.TooManyRequests) { call, _ ->
            call.respond(HttpStatusCode.TooManyRequests, ErrorResponse("rate_limited", "Zu viele Versuche, bitte kurz warten"))
        }
    }
}
