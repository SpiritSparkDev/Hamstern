package app.hamstern.receipt

import android.content.Context
import android.graphics.Bitmap
import com.googlecode.tesseract.android.TessBaseAPI
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

/** Texterkennung mit Tesseract. Läuft auf dem Gerät, die deutschen Sprachdaten liegen in der App. */
class TesseractReader(private val context: Context) : TextReader {
    private val lock = Mutex()

    override suspend fun read(image: Bitmap): String = lock.withLock {
        withContext(Dispatchers.Default) {
            val folder = languageData()
            val tesseract = TessBaseAPI()
            try {
                if (!tesseract.init(folder.path, LANGUAGE)) throw IOException("Tesseract startet nicht")
                // Ein Bon ist eine Spalte mit Zeilen verschiedener Höhe.
                tesseract.pageSegMode = TessBaseAPI.PageSegMode.PSM_SINGLE_COLUMN
                // Sauvola: Schwelle je Bildbereich, damit Schatten und Knicke nicht stören.
                tesseract.setVariable("thresholding_method", "2")
                tesseract.setVariable("preserve_interword_spaces", "1")
                tesseract.setVariable("user_defined_dpi", "300")
                tesseract.setImage(if (image.config == Bitmap.Config.ARGB_8888) image else image.copy(Bitmap.Config.ARGB_8888, false))
                tesseract.utF8Text.orEmpty()
            } finally {
                tesseract.recycle()
            }
        }
    }

    /** Tesseract liest nur echte Dateien, deshalb werden die Sprachdaten einmal aus der App kopiert. */
    private suspend fun languageData(): File = withContext(Dispatchers.IO) {
        val folder = File(context.noBackupFilesDir, "ocr")
        val target = File(folder, "tessdata/$LANGUAGE.traineddata")
        if (!target.exists()) {
            target.parentFile?.mkdirs()
            val part = File(target.path + ".part")
            context.assets.open("tessdata/$LANGUAGE.traineddata").use { input -> part.outputStream().use(input::copyTo) }
            if (!part.renameTo(target)) throw IOException("Sprachdaten nicht gespeichert")
        }
        folder
    }

    private companion object {
        const val LANGUAGE = "deu"
    }
}
