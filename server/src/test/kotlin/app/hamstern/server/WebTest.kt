package app.hamstern.server

import app.hamstern.server.web.WebFolder
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.createSymbolicLinkPointingTo
import kotlin.io.path.deleteExisting
import kotlin.io.path.exists
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class WebTest {
    private val dir: Path = Files.createTempDirectory("hamstern-web").resolve("web")

    @Test
    fun `a changed file counts at once`() = withApp(webDir = dir) { client ->
        WebFolder(dir).unpack()
        val page = client.get("/")
        assertContains(page.bodyAsText(), "<title>Hamstern</title>")
        assertContains(page.headers["Content-Security-Policy"]!!, "script-src 'self'")
        val tag = page.headers[HttpHeaders.ETag]!!
        assertEquals(HttpStatusCode.NotModified, client.get("/") { header(HttpHeaders.IfNoneMatch, "W/$tag") }.status)

        dir.resolve("index.html").writeText("<p>Meins</p>")
        val changed = client.get("/index.html") { header(HttpHeaders.IfNoneMatch, tag) }
        assertEquals(HttpStatusCode.OK to "<p>Meins</p>", changed.status to changed.bodyAsText())
        assertEquals("text/javascript; charset=utf-8", client.get("/js/app.js").headers[HttpHeaders.ContentType])
        dir.resolve("js/app.js").deleteExisting()
        assertEquals(HttpStatusCode.OK, client.get("/js/app.js").status)
    }

    @Test
    fun `nothing outside the folder gets out`() = withApp(webDir = dir) { client ->
        WebFolder(dir).unpack()
        val secret = dir.resolveSibling("geheim.txt").apply { writeText("geheim") }
        dir.resolve("link.txt").createSymbolicLinkPointingTo(secret)
        for (path in listOf("/../geheim.txt", "/%2e%2e/geheim.txt", "/..%2fgeheim.txt", "/js/%2e%2e/%2e%2e/geheim.txt", "/link.txt", "/.stand.json", "/js", "/api/v1/gibtsnicht", "/LIESMICH.md")) {
            assertEquals(HttpStatusCode.NotFound, client.get(path).status, path)
        }
        assertEquals(HttpStatusCode.OK, client.get("/health").status)
        assertEquals(HttpStatusCode.Unauthorized, client.get("/api/v1/me").status)
    }

    @Test
    fun `an update keeps what was changed by hand`() {
        val folder = WebFolder(dir)
        fun unpack(vararg files: Pair<String, String>) = folder.unpack(files.associate { (path, text) -> path to text.toByteArray() })
        unpack("a.js" to "a1", "css/b.css" to "b1")
        dir.resolve("css/b.css").writeText("meins")
        unpack("a.js" to "a1", "css/b.css" to "b1")
        assertFalse(dir.resolve("css/b.css.neu").exists())

        unpack("a.js" to "a2", "css/b.css" to "b2", "c.js" to "c2")
        assertEquals(listOf("a2", "meins", "b2", "c2"), listOf("a.js", "css/b.css", "css/b.css.neu", "c.js").map { dir.resolve(it).readText() })

        // Übernommen: Ab jetzt wird die Datei wieder mit erneuert.
        dir.resolve("css/b.css").writeText("b2")
        unpack("css/b.css" to "b2")
        assertFalse(dir.resolve("css/b.css.neu").exists())
        unpack("css/b.css" to "b3")
        assertEquals("b3", dir.resolve("css/b.css").readText())
    }

    @Test
    fun `everything the page needs is included`() {
        val files = WebFolder.bundledFiles()
        assertTrue(files.keys.containsAll(listOf("index.html", "css/hamstern.css", "js/app.js", "js/logic.js", "catalog.json", "sortiment.json", "img/icons.svg", "LIESMICH.md")), files.keys.toString())
    }
}
