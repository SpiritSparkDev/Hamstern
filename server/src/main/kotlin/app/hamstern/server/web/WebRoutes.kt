package app.hamstern.server.web

import app.hamstern.server.api.ApiException
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.request.header
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.response.respondBytes
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val TYPES = mapOf(
    "html" to "text/html; charset=utf-8", "css" to "text/css; charset=utf-8", "js" to "text/javascript; charset=utf-8",
    "json" to "application/json; charset=utf-8", "webmanifest" to "application/manifest+json", "txt" to "text/plain; charset=utf-8",
    "svg" to "image/svg+xml", "png" to "image/png", "jpg" to "image/jpeg", "webp" to "image/webp", "ico" to "image/x-icon", "woff2" to "font/woff2",
)

/** Nur eigene Dateien, nichts Fremdes und nichts Eingebettetes. */
private const val POLICY = "default-src 'none'; script-src 'self'; style-src 'self'; img-src 'self' data:; font-src 'self'; connect-src 'self'; " +
    "manifest-src 'self'; base-uri 'none'; form-action 'self'; frame-ancestors 'none'"

/** Liefert die Webseite aus. Gerechnet wird im Browser, der Server gibt hier nur Dateien heraus. */
fun Route.webRoutes(files: WebFolder) {
    get("/{path...}") {
        val path = call.parameters.getAll("path").orEmpty().joinToString("/").ifEmpty { "index.html" }
        val type = TYPES[path.substringAfterLast('.', "").lowercase()]
        val bytes = type?.let { withContext(Dispatchers.IO) { files.read(path) } } ?: throw ApiException(HttpStatusCode.NotFound, "not_found", "Diese Seite gibt es nicht")
        val tag = "\"${sha256(bytes).take(32)}\""
        // Der Browser fragt jedes Mal nach, damit Änderungen im Ordner sofort gelten.
        call.response.header(HttpHeaders.CacheControl, "no-cache")
        call.response.header(HttpHeaders.ETag, tag)
        call.response.header("Content-Security-Policy", POLICY)
        call.response.header("Referrer-Policy", "no-referrer")
        // nginx macht daraus beim Packen W/"…".
        val known = call.request.header(HttpHeaders.IfNoneMatch).orEmpty().split(',').any { it.trim().removePrefix("W/") == tag }
        if (known) call.respond(HttpStatusCode.NotModified) else call.respondBytes(bytes, ContentType.parse(type))
    }
}
