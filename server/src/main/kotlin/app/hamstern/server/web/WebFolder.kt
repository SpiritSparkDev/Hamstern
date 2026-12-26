package app.hamstern.server.web

import kotlinx.serialization.json.Json
import org.slf4j.LoggerFactory
import java.io.IOException
import java.nio.file.FileSystems
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.PosixFileAttributeView
import java.security.MessageDigest
import kotlin.io.path.isRegularFile
import kotlin.io.path.name
import kotlin.io.path.readBytes
import kotlin.io.path.readText

fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

/**
 * Die Dateien der Webseite. Sie stecken im Server und liegen zusätzlich offen in [dir]. Was dort liegt, gilt, und zwar
 * sofort. So lässt sich die Webseite ändern, ohne den Server neu zu bauen oder neu zu starten.
 */
class WebFolder(private val dir: Path?) {
    /** Inhalt einer Datei, oder null, wenn es sie nicht gibt. */
    fun read(path: String): ByteArray? {
        if (!SAFE_PATH.matches(path)) return null
        if (dir != null) {
            val file = dir.resolve(path)
            if (file.isRegularFile()) {
                // Ein Verweis aus dem Ordner heraus soll nichts anderes vom Server preisgeben.
                return if (file.toRealPath().startsWith(dir.toRealPath())) file.readBytes() else null
            }
        }
        return javaClass.getResourceAsStream("/$ROOT/$path")?.use { it.readBytes() }
    }

    /**
     * Legt die mitgelieferten Dateien in den Ordner. Unveränderte werden dabei auf den neuen Stand gebracht. Selbst
     * geänderte bleiben, wie sie sind, die neue Fassung liegt dann als "….neu" daneben.
     */
    fun unpack(bundled: Map<String, ByteArray> = bundledFiles()) {
        val target = dir ?: return
        Files.createDirectories(target)
        val stateFile = target.resolve(STATE)
        // Welche Fassung zuletzt hier abgelegt wurde.
        val state = try {
            Json.decodeFromString<Map<String, String>>(stateFile.readText()).toMutableMap()
        } catch (_: IOException) {
            mutableMapOf()
        } catch (_: IllegalArgumentException) {
            mutableMapOf()
        }
        for ((path, bytes) in bundled) {
            val file = target.resolve(path)
            val next = target.resolve("$path.neu")
            val hash = sha256(bytes)
            val current = if (file.isRegularFile()) sha256(file.readBytes()) else null
            when {
                current == hash -> Files.deleteIfExists(next)
                current == null || current == state[path] -> {
                    put(file, bytes)
                    Files.deleteIfExists(next)
                }
                state[path] == hash -> continue
                else -> {
                    put(next, bytes)
                    log.warn("{} ist selbst geändert und bleibt. Die neue Fassung liegt daneben: {}", path, next.name)
                    continue
                }
            }
            state[path] = hash
        }
        put(stateFile, Json.encodeToString(state.toSortedMap() as Map<String, String>).toByteArray())
        log.info("Webseite liegt in {}", target)
    }

    /** Erst daneben, dann umbenennen: So liest nie jemand eine halbe Datei. Gehört danach, wem der Ordner gehört. */
    private fun put(file: Path, bytes: ByteArray) {
        Files.createDirectories(file.parent)
        val temp = file.resolveSibling(".${file.name}.tmp")
        Files.write(temp, bytes)
        val owner = Files.getFileAttributeView(dir!!, PosixFileAttributeView::class.java, LinkOption.NOFOLLOW_LINKS)?.readAttributes()
        if (owner != null) {
            for (path in listOf(temp, file.parent)) {
                try {
                    val view = Files.getFileAttributeView(path, PosixFileAttributeView::class.java)
                    view.owner = owner.owner()
                    view.setGroup(owner.group())
                } catch (_: IOException) {
                    // Ohne root geht das nicht, dann gehört die Datei eben dem Server.
                }
            }
        }
        Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    }

    companion object {
        private const val ROOT = "web"
        private const val STATE = ".stand.json"
        private val log = LoggerFactory.getLogger(WebFolder::class.java)

        /** Nichts mit Punkt am Anfang, also weder ".." noch versteckte Dateien. */
        private val SAFE_PATH = Regex("""(?:[A-Za-z0-9_-][A-Za-z0-9_.-]*/)*[A-Za-z0-9_-][A-Za-z0-9_.-]*""")

        fun bundledFiles(): Map<String, ByteArray> {
            val uri = WebFolder::class.java.getResource("/$ROOT/index.html")!!.toURI()
            fun collect(root: Path) = Files.walk(root).use { all -> all.toList() }.filter { it.isRegularFile() }
                .associate { root.relativize(it).joinToString("/") to it.readBytes() }
            return if (uri.scheme == "jar") FileSystems.newFileSystem(uri, emptyMap<String, Any>()).use { collect(it.getPath("/$ROOT")) } else collect(Path.of(uri).parent)
        }
    }
}
