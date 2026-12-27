package app.hamstern.ui.scan

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.lifecycle.awaitInstance
import androidx.camera.view.PreviewView
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.hamstern.R
import app.hamstern.data.AddResult
import app.hamstern.data.AppData
import app.hamstern.data.Product
import app.hamstern.domain.normalize
import app.hamstern.ui.Ui
import app.hamstern.ui.components.CategoryTile
import app.hamstern.ui.components.ConfirmDialog
import app.hamstern.ui.components.EmptyState
import app.hamstern.ui.components.HamsternTopBar
import app.hamstern.ui.components.Ic
import app.hamstern.ui.components.MainButton
import kotlinx.coroutines.awaitCancellation
import zxingcpp.BarcodeReader
import java.util.concurrent.Executors

/** EAN/UPC auf 13 Stellen bringen, damit derselbe Artikel immer denselben Schlüssel hat. */
fun normalizeEan(text: String): String? = when {
    text.any { !it.isDigit() } -> null
    text.length == 12 -> "0$text"
    text.length == 13 || text.length == 8 -> text
    else -> null
}

@Composable
fun ScanScreen(ui: Ui, data: AppData, listId: String) {
    var unknown by rememberSaveable { mutableStateOf<String?>(null) }
    var last by remember { mutableStateOf<String?>(null) }

    fun found(ean: String) {
        // Dasselbe Etikett bleibt oft länger im Bild, es soll nur einmal zählen.
        if (unknown != null || ean == last) return
        last = ean
        ui.run {
            val product = productForBarcode(ean)
            if (product == null) unknown = ean else ui.report(elsewhere(listId, product.name) ?: addProduct(listId, product))
        }
    }

    Column(Modifier.fillMaxSize().navigationBarsPadding()) {
        HamsternTopBar("Barcode scannen", ui::back)
        Box(Modifier.weight(1f).fillMaxWidth()) {
            Scanner("Halte den Strichcode in die Mitte", EAN_FORMATS, paused = unknown != null) { text -> normalizeEan(text)?.let(::found) }
            SnackbarHost(ui.snackbar, Modifier.align(Alignment.BottomCenter))
        }
    }

    unknown?.let { ean ->
        AssignSheet(data, ean, onDismiss = { unknown = null; last = null }) { product, newName ->
            unknown = null
            ui.run {
                val target = product ?: createProduct(newName, data.products.guess(newName)?.categoryId)
                assignBarcode(ean, target)
                ui.report(elsewhere(listId, target.name) ?: addProduct(listId, target))
            }
        }
    }
}

/** Hängt weitere Barcodes an das Produkt eines Artikels, etwa für die Eigenmarken verschiedener Läden. */
@Composable
fun AttachBarcodeScreen(ui: Ui, data: AppData, itemId: String) {
    val item = data.items.firstOrNull { it.item.id == itemId }?.item
    if (item == null) {
        LaunchedEffect(Unit) { ui.back() }
        return
    }
    var last by remember { mutableStateOf<String?>(null) }
    // Barcode und Name des Produkts, zu dem er bisher gehört
    var taken by remember { mutableStateOf<Pair<String, String>?>(null) }

    fun attach(ean: String) = ui.run {
        attachBarcode(ean, item)
        ui.message("$ean gehört jetzt zu ${item.name}")
    }
    fun found(ean: String) {
        if (taken != null || ean == last) return
        last = ean
        ui.run {
            val owner = productForBarcode(ean)
            when {
                owner == null -> attach(ean)
                normalize(owner.name) == normalize(item.name) -> ui.message("Diesen Barcode kennt Hamstern schon als ${item.name}")
                else -> taken = ean to owner.name
            }
        }
    }

    Column(Modifier.fillMaxSize().navigationBarsPadding()) {
        HamsternTopBar("Barcodes für ${item.name}", ui::back)
        Box(Modifier.weight(1f).fillMaxWidth()) {
            Scanner("Scanne nacheinander alle Marken, die dafür zählen", EAN_FORMATS, paused = taken != null) { text -> normalizeEan(text)?.let(::found) }
            SnackbarHost(ui.snackbar, Modifier.align(Alignment.BottomCenter))
        }
        MainButton("Fertig", ui::back, Modifier.fillMaxWidth().padding(16.dp))
    }

    taken?.let { (ean, owner) ->
        ConfirmDialog("Barcode umhängen?", "$ean gehört bisher zu $owner. Soll er künftig für ${item.name} stehen?", "Umhängen", { taken = null }) { attach(ean) }
    }
}

private fun Ui.report(result: AddResult) = message(
    when (result) {
        is AddResult.Added -> if (result.shops.isEmpty()) "${result.name} ist auf der Liste" else "${result.name} steht jetzt auf ${result.shops}"
        is AddResult.AlreadyOnList -> "${result.name} steht schon auf der Liste"
        is AddResult.Joined -> "${result.name} gilt jetzt auch für diesen Laden"
        is AddResult.OnOtherList -> "${result.name} steht schon auf „${result.listName}“"
    },
)

/** Unbekannter Barcode: einmal einem generischen Produkt zuordnen, danach reicht der Scan. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AssignSheet(data: AppData, ean: String, onDismiss: () -> Unit, onAssign: (Product?, String) -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    val results = remember(query, data) { data.products.search(query, limit = 6) }
    ModalBottomSheet(onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.imePadding().padding(start = 16.dp, end = 16.dp, bottom = 24.dp), Arrangement.spacedBy(8.dp)) {
            Text("Was ist das?", style = MaterialTheme.typography.titleLarge)
            Text("Der Barcode $ean ist neu. Ordne ihn einmal zu, danach erkennt Hamstern ihn sofort. Ein Produkt darf viele Barcodes haben, zum Beispiel einen pro Marke.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            OutlinedTextField(
                query, { query = it.take(120) }, Modifier.fillMaxWidth(), label = { Text("Produkt, ohne Marke") }, placeholder = { Text("Papiertaschentücher") }, singleLine = true,
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(KeyboardCapitalization.Sentences),
            )
            results.forEach { product ->
                Row(Modifier.fillMaxWidth().clickable { onAssign(product, product.name) }.heightIn(min = 52.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                    CategoryTile(product.categoryId, data.tree, size = 34.dp, icon = product.icon)
                    Text(product.name, style = MaterialTheme.typography.bodyLarge)
                }
            }
            val name = query.trim()
            if (name.isNotEmpty() && results.none { normalize(it.name) == normalize(name) }) {
                Row(Modifier.fillMaxWidth().clickable { onAssign(null, name.replaceFirstChar { it.uppercase() }) }.heightIn(min = 52.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                    Ic(R.drawable.ic_plus, null, Modifier.padding(5.dp))
                    Text("„$name“ neu anlegen", style = MaterialTheme.typography.bodyLarge)
                }
            }
        }
    }
}

private val EAN_FORMATS = setOf(BarcodeReader.Format.EAN_13, BarcodeReader.Format.EAN_8, BarcodeReader.Format.UPC_A, BarcodeReader.Format.UPC_E)

/** Kamerabild mit Code-Erkennung. */
@Composable
fun BoxScope.Scanner(hint: String, formats: Set<BarcodeReader.Format>, paused: Boolean, onFound: (String) -> Unit) =
    WithCamera(hint) { CameraScanner(formats, paused, onFound) }

/** Fragt nach der Kamera und zeigt [content] erst, wenn sie freigegeben ist. */
@Composable
fun BoxScope.WithCamera(hint: String, content: @Composable () -> Unit) {
    val context = LocalContext.current
    var granted by remember { mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) }
    var asked by rememberSaveable { mutableStateOf(false) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted = it; asked = true }
    LaunchedEffect(Unit) { if (!granted) permission.launch(Manifest.permission.CAMERA) }

    if (granted) {
        content()
        Text(
            hint, Modifier.align(Alignment.TopCenter).padding(16.dp),
            color = androidx.compose.ui.graphics.Color.White, style = MaterialTheme.typography.titleMedium,
        )
    } else if (asked) {
        Column(Modifier.align(Alignment.Center).padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            EmptyState(R.drawable.ic_camera, "Kamera nicht freigegeben", "Dafür braucht Hamstern die Kamera. Das Bild bleibt auf dem Handy.")
            MainButton("Einstellungen öffnen", {
                context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)))
            })
        }
    }
}

@Composable
private fun CameraScanner(formats: Set<BarcodeReader.Format>, paused: Boolean, onFound: (String) -> Unit) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val view = remember { PreviewView(context) }
    val currentPaused by rememberUpdatedState(paused)
    val currentOnFound by rememberUpdatedState(onFound)

    LaunchedEffect(owner) {
        val executor = Executors.newSingleThreadExecutor()
        val provider = ProcessCameraProvider.awaitInstance(context)
        val preview = Preview.Builder().build().also { it.surfaceProvider = view.surfaceProvider }
        val reader = BarcodeReader().apply { options.formats = formats }
        val analysis = ImageAnalysis.Builder().setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST).build()
        analysis.setAnalyzer(executor) { image ->
            val text = image.use { if (currentPaused) null else reader.read(it).firstNotNullOfOrNull { r -> r.text } }
            if (text != null) view.post { currentOnFound(text) }
        }
        try {
            provider.unbindAll()
            provider.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis)
            awaitCancellation()
        } finally {
            provider.unbind(preview, analysis)
            executor.shutdown()
        }
    }
    AndroidView({ view }, Modifier.fillMaxSize())
}
