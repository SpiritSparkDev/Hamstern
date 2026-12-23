package app.hamstern.ui.receipt

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.lifecycle.awaitInstance
import androidx.camera.view.PreviewView
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.hamstern.R
import app.hamstern.data.AppData
import app.hamstern.data.Feature
import app.hamstern.receipt.upright
import app.hamstern.ui.Routes
import app.hamstern.ui.Ui
import app.hamstern.ui.components.HamsternTopBar
import app.hamstern.ui.components.MainButton
import app.hamstern.ui.components.Panel
import app.hamstern.ui.scan.WithCamera
import app.hamstern.ui.settings.ActionRow
import kotlinx.coroutines.awaitCancellation

/** Beendet den laufenden Einkauf und geht zurück zum Start. */
internal fun Ui.leaveShopping(message: String) {
    run {
        val recording = preferences.session.value?.walkId != null
        finishShopping()
        message(if (recording) "$message. Laufweg gespeichert" else message)
    }
    nav.popBackStack(Routes.HOME, false)
}

/** Nach dem Einkauf: Kassenzettel fotografieren, importieren, Preise tippen oder einfach fertig sein. */
@Composable
fun ReceiptSourceScreen(ui: Ui, data: AppData, ending: Boolean) {
    val import = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            ui.receipts.readFile(uri)
            ui.nav.navigate(Routes.receipt(ending))
        }
    }
    Column(Modifier.fillMaxSize().navigationBarsPadding()) {
        HamsternTopBar(if (ending) "Einkauf fertig" else "Kassenzettel einlesen", ui::back)
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp), Arrangement.spacedBy(12.dp)) {
            Text(
                if (Feature.RECEIPTS !in data) "Mit Preisen lernt Hamstern, was es im Laden gibt und was dein Einkauf kostet." else "Mit dem Kassenzettel lernt Hamstern, was es im Laden gibt und was es kostet. Gelesen wird nur auf deinem Handy, das Bild wird nicht gespeichert.",
                style = MaterialTheme.typography.bodyLarge,
            )
            Panel {
                if (Feature.RECEIPTS in data) ActionRow(R.drawable.ic_camera, "Kassenzettel fotografieren", "Lange Zettel gehen auch in mehreren Stücken") { ui.nav.navigate(Routes.receiptCamera(ending)) }
                if (Feature.RECEIPTS in data) ActionRow(R.drawable.ic_file_import, "Kassenzettel importieren", "PDF aus der App des Ladens oder ein Bild") { import.launch(arrayOf("application/pdf", "image/*")) }
                if (ending) ActionRow(R.drawable.ic_pencil, "Preise selbst eintragen", "Für alles, was im Wagen liegt") { ui.nav.navigate(Routes.PRICES) }
            }
        }
        if (ending) {
            OutlinedButton({ ui.leaveShopping("Einkauf beendet") }, Modifier.fillMaxWidth().padding(16.dp), shape = MaterialTheme.shapes.medium) {
                Text("Ohne Kassenzettel beenden", Modifier.padding(vertical = 8.dp), style = MaterialTheme.typography.titleMedium)
            }
        }
    }
}

@Composable
fun ReceiptCameraScreen(ui: Ui, ending: Boolean) {
    val context = LocalContext.current
    val photos = remember { mutableStateListOf<android.graphics.Bitmap>() }
    var busy by remember { mutableStateOf(false) }
    val capture = remember { ImageCapture.Builder().setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY).build() }

    fun shoot() {
        busy = true
        capture.takePicture(ContextCompat.getMainExecutor(context), object : ImageCapture.OnImageCapturedCallback() {
            override fun onCaptureSuccess(image: ImageProxy) {
                photos += image.use { it.toBitmap().upright(it.imageInfo.rotationDegrees) }
                busy = false
            }

            override fun onError(exception: ImageCaptureException) {
                busy = false
                ui.message("Das Foto hat nicht geklappt. Versuch es noch einmal.")
            }
        })
    }

    Column(Modifier.fillMaxSize().navigationBarsPadding()) {
        HamsternTopBar("Kassenzettel fotografieren", ui::back) {
            if (photos.isNotEmpty()) TextButton({ photos.clear() }) { Text("Von vorn") }
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            WithCamera(if (photos.isEmpty()) "Glatt hinlegen, der Zettel soll das Bild ausfüllen" else "Nächstes Stück, ein paar Zeilen dürfen doppelt sein") { CameraPhoto(capture) }
        }
        Column(Modifier.fillMaxWidth().padding(16.dp), Arrangement.spacedBy(8.dp), Alignment.CenterHorizontally) {
            if (photos.isEmpty()) {
                MainButton(if (busy) "Moment" else "Fotografieren", ::shoot, Modifier.fillMaxWidth(), icon = R.drawable.ic_camera, enabled = !busy)
            } else {
                Text(if (photos.size == 1) "1 Foto aufgenommen" else "${photos.size} Fotos aufgenommen", style = MaterialTheme.typography.titleMedium)
                OutlinedButton(::shoot, Modifier.fillMaxWidth(), enabled = !busy, shape = MaterialTheme.shapes.medium) { Text("Weiteres Stück fotografieren", Modifier.padding(vertical = 8.dp)) }
                MainButton("Preise ablesen", {
                    ui.receipts.readPhotos(photos.toList())
                    ui.nav.navigate(Routes.receipt(ending)) { popUpTo("receipt-camera/{ending}") { inclusive = true } }
                }, Modifier.fillMaxWidth(), enabled = !busy)
            }
        }
    }
}

@Composable
private fun CameraPhoto(capture: ImageCapture) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val view = remember { PreviewView(context) }
    LaunchedEffect(owner) {
        val provider = ProcessCameraProvider.awaitInstance(context)
        val preview = Preview.Builder().build().also { it.surfaceProvider = view.surfaceProvider }
        try {
            provider.unbindAll()
            provider.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, preview, capture)
            awaitCancellation()
        } finally {
            provider.unbind(preview, capture)
        }
    }
    AndroidView({ view }, Modifier.fillMaxSize())
}
