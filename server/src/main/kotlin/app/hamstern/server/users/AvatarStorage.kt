package app.hamstern.server.users

import app.hamstern.server.api.badRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID
import javax.imageio.ImageIO
import kotlin.io.path.deleteIfExists

/**
 * Profilfotos im Dateisystem. Jedes Bild wird neu kodiert (entfernt EXIF-Daten wie
 * GPS-Position) und auf höchstens [maxSize] Pixel Kantenlänge verkleinert.
 */
class AvatarStorage(baseDir: Path, private val maxSize: Int = 512) {
    private val dir: Path = baseDir.resolve("avatars").also { Files.createDirectories(it) }

    suspend fun save(userId: UUID, bytes: ByteArray): String = withContext(Dispatchers.IO) {
        val source = runCatching { ImageIO.read(ByteArrayInputStream(bytes)) }.getOrNull()
            ?: throw badRequest("invalid_image", "Bild konnte nicht gelesen werden (JPEG oder PNG)")
        val scaled = scale(source)
        val fileName = "$userId-${UUID.randomUUID()}.jpg"
        Files.newOutputStream(dir.resolve(fileName)).use { ImageIO.write(scaled, "jpg", it) }
        fileName
    }

    fun resolve(fileName: String): Path = dir.resolve(fileName)

    suspend fun delete(fileName: String) = withContext(Dispatchers.IO) { dir.resolve(fileName).deleteIfExists() }

    private fun scale(src: BufferedImage): BufferedImage {
        val factor = minOf(1.0, maxSize.toDouble() / maxOf(src.width, src.height))
        val w = (src.width * factor).toInt().coerceAtLeast(1)
        val h = (src.height * factor).toInt().coerceAtLeast(1)
        val out = BufferedImage(w, h, BufferedImage.TYPE_INT_RGB)
        out.createGraphics().apply {
            setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR)
            color = java.awt.Color.WHITE
            fillRect(0, 0, w, h)
            drawImage(src, 0, 0, w, h, null)
            dispose()
        }
        return out
    }
}
