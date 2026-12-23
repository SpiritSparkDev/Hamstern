package app.hamstern.receipt

import android.content.ContentResolver
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Build
import app.hamstern.data.ReceiptSource
import app.hamstern.domain.ParsedReceipt
import app.hamstern.domain.joinParts
import app.hamstern.domain.parseReceipt
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import kotlin.math.max
import kotlin.math.roundToInt

/** Texterkennung auf einem Bild. */
fun interface TextReader {
    suspend fun read(image: Bitmap): String
}

sealed interface ReadState {
    data object Reading : ReadState
    data class Ready(val source: ReceiptSource, val receipt: ParsedReceipt) : ReadState
    data class Failed(val message: String) : ReadState
}

/**
 * Liest Kassenzettel aus PDF, Bild oder Kamera. Der Stand überlebt Drehen und Bildschirmwechsel.
 * Bild und Text bleiben nur so lange im Speicher, wie das Lesen dauert.
 */
class ReceiptReader(private val context: Context, private val scope: CoroutineScope) {
    private val _state = MutableStateFlow<ReadState?>(null)
    val state: StateFlow<ReadState?> = _state
    private var job: Job? = null

    /** In den Tests austauschbar, weil die echte Erkennung nur auf dem Handy läuft. */
    var ocr: TextReader = TesseractReader(context)

    fun isReceipt(uri: Uri) = typeOf(uri).let { it == PDF || it.startsWith("image/") }

    fun readFile(uri: Uri) {
        if (typeOf(uri) == PDF) read(ReceiptSource.PDF) { readPdf(uri) }
        else read(ReceiptSource.PHOTO) { ocr.read(loadImage(uri)) }
    }

    /** Mehrere Fotos sind Stücke desselben Zettels, von oben nach unten. */
    fun readPhotos(photos: List<Bitmap>) = read(ReceiptSource.PHOTO) { joinParts(photos.map { ocr.read(it) }) }

    fun clear() {
        job?.cancel()
        _state.value = null
    }

    private fun read(source: ReceiptSource, load: suspend () -> String) {
        job?.cancel()
        _state.value = ReadState.Reading
        job = scope.launch {
            _state.value = try {
                val receipt = withContext(Dispatchers.Default) { parseReceipt(load()) }
                if (receipt.lines.isEmpty()) ReadState.Failed("Darauf waren keine Preise zu erkennen. Ein helles, scharfes Bild von oben klappt am besten.")
                else ReadState.Ready(source, receipt)
            } catch (e: CancellationException) {
                throw e
            } catch (_: IOException) {
                UNREADABLE
            } catch (_: SecurityException) {
                UNREADABLE
            } catch (_: OutOfMemoryError) {
                ReadState.Failed("Das Bild ist zu groß für dieses Handy.")
            }
        }
    }

    private fun typeOf(uri: Uri): String =
        (if (uri.scheme == ContentResolver.SCHEME_CONTENT) context.contentResolver.getType(uri) else null).orEmpty()

    private suspend fun readPdf(uri: Uri): String {
        val text = withContext(Dispatchers.IO) {
            PDFBoxResourceLoader.init(context)
            val stream = context.contentResolver.openInputStream(uri) ?: throw IOException()
            stream.use { input -> PDDocument.load(input).use { PDFTextStripper().apply { sortByPosition = true }.getText(it) } }
        }
        if (parseReceipt(text).lines.isNotEmpty()) return text
        // Manche Bons sind nur ein Bild im PDF.
        return joinParts(renderPdf(uri).map { ocr.read(it) })
    }

    private suspend fun renderPdf(uri: Uri): List<Bitmap> = withContext(Dispatchers.IO) {
        val file = context.contentResolver.openFileDescriptor(uri, "r") ?: throw IOException()
        file.use {
            PdfRenderer(it).use { pdf ->
                (0 until pdf.pageCount.coerceAtMost(MAX_PAGES)).map { index ->
                    pdf.openPage(index).use { page ->
                        val scale = MAX_SIDE / max(page.width, page.height).toFloat()
                        Bitmap.createBitmap((page.width * scale).roundToInt(), (page.height * scale).roundToInt(), Bitmap.Config.ARGB_8888).also { image ->
                            image.eraseColor(Color.WHITE)
                            page.render(image, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
                        }
                    }
                }
            }
        }
    }

    private suspend fun loadImage(uri: Uri): Bitmap = withContext(Dispatchers.IO) {
        if (Build.VERSION.SDK_INT >= 28) {
            // Dreht das Bild gleich richtig herum.
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val side = max(info.size.width, info.size.height)
                if (side > MAX_SIDE) decoder.setTargetSize((info.size.width * MAX_SIDE / side).toInt(), (info.size.height * MAX_SIDE / side).toInt())
            }
        } else {
            val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: throw IOException()
            val degrees = when (android.media.ExifInterface(bytes.inputStream()).getAttributeInt(android.media.ExifInterface.TAG_ORIENTATION, 0)) {
                android.media.ExifInterface.ORIENTATION_ROTATE_90 -> 90
                android.media.ExifInterface.ORIENTATION_ROTATE_180 -> 180
                android.media.ExifInterface.ORIENTATION_ROTATE_270 -> 270
                else -> 0
            }
            (BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: throw IOException()).upright(degrees)
        }
    }

    companion object {
        /** Reicht für gut 40 Zeilen Bon-Text und hält Speicher und Rechenzeit im Rahmen. */
        const val MAX_SIDE = 3500f
        private const val MAX_PAGES = 5
        private const val PDF = "application/pdf"
        private val UNREADABLE = ReadState.Failed("Die Datei konnte nicht gelesen werden.")
    }
}

/** Dreht ein Kamerabild richtig herum und verkleinert es, wenn nötig. */
fun Bitmap.upright(degrees: Int): Bitmap {
    val scale = (ReceiptReader.MAX_SIDE / max(width, height)).coerceAtMost(1f)
    if (degrees == 0 && scale == 1f) return this
    return Bitmap.createBitmap(this, 0, 0, width, height, Matrix().apply { postScale(scale, scale); postRotate(degrees.toFloat()) }, true)
}
