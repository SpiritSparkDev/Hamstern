package app.hamstern.ui.sync

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.hamstern.R
import app.hamstern.data.Feature
import app.hamstern.data.ImportException
import app.hamstern.sync.Invitation
import app.hamstern.sync.NotPairedException
import app.hamstern.ui.Routes
import app.hamstern.ui.Ui
import app.hamstern.ui.components.ConfirmDialog
import app.hamstern.ui.components.HamsternTopBar
import app.hamstern.ui.components.MainButton
import app.hamstern.ui.components.Panel
import app.hamstern.ui.components.SectionTitle
import app.hamstern.ui.scan.Scanner
import app.hamstern.ui.settings.ActionRow
import io.nayuki.qrcodegen.QrCode
import java.io.File
import java.io.IOException
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import zxingcpp.BarcodeReader

/** Listen mit anderen Handys teilen, ganz ohne Server. */
@Composable
fun SyncScreen(ui: Ui) {
    val context = LocalContext.current
    val links by ui.repo.preferences.links.collectAsStateWithLifecycle()
    val features by ui.repo.preferences.features.collectAsStateWithLifecycle()
    var inviting by rememberSaveable { mutableStateOf(false) }
    var unlinking by rememberSaveable { mutableStateOf(false) }

    Column(Modifier.fillMaxSize().navigationBarsPadding()) {
        HamsternTopBar(if (inviting) "QR-Code zeigen" else "Andere Handys", { if (inviting) inviting = false else ui.back() })
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp), Arrangement.spacedBy(12.dp)) {
            if (inviting) {
                InviteCode(ui) { inviting = false }
                return@Column
            }
            if (Feature.SYNC in features) {
                SectionTitle("Im selben WLAN")
                Hint("Gekoppelte Handys gleichen sich von selbst ab, solange Hamstern auf beiden offen ist. Unterwegs reicht der Hotspot von einem der beiden. Private Listen bleiben auf deinem Handy.")
                if (links.peers.isNotEmpty()) {
                    Panel {
                        links.peers.sortedByDescending { it.lastSync }.forEach { peer ->
                            Column(Modifier.fillMaxWidth().padding(16.dp)) {
                                Text(peer.name, style = MaterialTheme.typography.titleMedium)
                                Hint("Zuletzt abgeglichen: ${TIME.format(peer.lastSync.atZone(ZoneId.systemDefault()))}")
                            }
                        }
                    }
                    MainButton("Jetzt abgleichen", {
                        ui.run {
                            val count = ui.sync.syncNearby()
                            ui.message(if (count > 0) "Abgeglichen" else "Kein gekoppeltes Handy gefunden. Ist Hamstern dort offen und im selben WLAN?")
                        }
                    }, Modifier.fillMaxWidth())
                }
                OutlinedButton({ inviting = true }, Modifier.fillMaxWidth()) { Text("QR-Code zeigen") }
                OutlinedButton({ ui.nav.navigate(Routes.SYNC_SCAN) }, Modifier.fillMaxWidth()) { Text("QR-Code vom anderen Handy scannen") }
                if (links.keys.isNotEmpty()) TextButton({ unlinking = true }) { Text("Kopplung aufheben") }
            }

            SectionTitle("Ohne WLAN", Modifier.padding(top = 10.dp))
            Panel {
                ActionRow(R.drawable.ic_upload, "Listen schicken", "Einmalig als Datei, zum Beispiel über Quick Share. Das andere Handy öffnet sie mit Hamstern.") {
                    ui.run { shareFile(context, exportShared()) }
                }
            }
        }
    }
    if (unlinking) {
        ConfirmDialog("Kopplung aufheben?", "Dieses Handy gleicht sich dann mit keinem anderen mehr ab. Die Listen bleiben auf beiden erhalten.", "Aufheben", { unlinking = false }) { ui.sync.unlink() }
    }
}

internal val TIME = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT)

@Composable
internal fun Hint(text: String) = Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
private fun InviteCode(ui: Ui, onDone: () -> Unit) {
    var invitation by remember { mutableStateOf<Invitation?>(null) }
    var failed by remember { mutableStateOf(false) }
    val paired by ui.sync.paired.collectAsStateWithLifecycle()

    LaunchedEffect(Unit) {
        invitation = ui.sync.invite()
        failed = invitation == null
    }
    DisposableEffect(Unit) { onDispose { ui.sync.endInvite() } }
    LaunchedEffect(paired) {
        val person = paired
        if (person != null && invitation != null) {
            ui.message("Mit ${person.name} verbunden")
            onDone()
        }
    }

    Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(16.dp), Alignment.CenterHorizontally) {
        val code = invitation
        when {
            failed -> Text("Kein WLAN gefunden. Verbinde beide Handys mit demselben WLAN, oder schalte auf einem den Hotspot ein.", style = MaterialTheme.typography.bodyLarge)
            code == null -> CircularProgressIndicator()
            else -> {
                QrImage(code.toString(), Modifier.widthIn(max = 320.dp).fillMaxWidth())
                Text("Öffne auf dem anderen Handy Hamstern, dann Einstellungen, „Andere Handys“ und „QR-Code vom anderen Handy scannen“.", style = MaterialTheme.typography.bodyLarge)
                Hint("Zeige den Code nur Leuten, mit denen du deine Haushaltslisten teilen willst. Er ist der Schlüssel dazu.")
            }
        }
    }
}

/** Immer schwarz auf weiß mit Rand, auch im Dunkelmodus. Sonst erkennen ihn manche Kameras nicht. */
@Composable
internal fun QrImage(text: String, modifier: Modifier, description: String = "QR-Code zum Koppeln") {
    val code = remember(text) { QrCode.encodeText(text, QrCode.Ecc.MEDIUM) }
    Canvas(modifier.aspectRatio(1f).background(Color.White).padding(20.dp).semantics { contentDescription = description }) {
        val cell = size.width / code.size
        for (y in 0 until code.size) for (x in 0 until code.size) {
            // Etwas überlappen, damit zwischen den Kästchen keine Linien entstehen.
            if (code.getModule(x, y)) drawRect(Color.Black, Offset(x * cell, y * cell), Size(cell + 0.5f, cell + 0.5f))
        }
    }
}

@Composable
fun SyncScanScreen(ui: Ui) {
    var busy by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().navigationBarsPadding()) {
        HamsternTopBar("QR-Code scannen", ui::back)
        Box(Modifier.weight(1f).fillMaxWidth()) {
            Scanner("Halte den QR-Code vom anderen Handy ins Bild", setOf(BarcodeReader.Format.QR_CODE), paused = busy) { text ->
                val invitation = if (busy) null else Invitation.parse(text)
                if (invitation != null) {
                    busy = true
                    ui.run {
                        val message = try {
                            val person = ui.sync.join(invitation)
                            ui.back()
                            "Mit ${person?.name ?: "dem anderen Handy"} verbunden"
                        } catch (_: NotPairedException) {
                            "Der Code ist abgelaufen. Lass ihn auf dem anderen Handy neu anzeigen."
                        } catch (_: IOException) {
                            "Das andere Handy ist nicht erreichbar. Sind beide im selben WLAN?"
                        } catch (e: ImportException) {
                            e.message.orEmpty()
                        }
                        ui.message(message)
                        delay(2_000)
                        busy = false
                    }
                }
            }
            if (busy) CircularProgressIndicator(Modifier.align(Alignment.Center))
        }
    }
}

private suspend fun shareFile(context: Context, json: String) {
    val file = withContext(Dispatchers.IO) {
        File(context.cacheDir, "share").apply { deleteRecursively(); mkdirs() }.resolve("hamstern-listen-${LocalDate.now()}.json").apply { writeText(json) }
    }
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
    val send = Intent(Intent.ACTION_SEND).setType("application/json").putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    send.clipData = ClipData.newRawUri(null, uri)
    context.startActivity(Intent.createChooser(send, "Listen schicken"))
}

/** Fragt nach, bevor eine empfangene Datei in die eigenen Listen übernommen wird. */
@Composable
fun IncomingFile(ui: Ui, incoming: MutableStateFlow<Uri?>) {
    val context = LocalContext.current
    val uri by incoming.collectAsStateWithLifecycle()
    val file = uri ?: return
    if (remember(file) { ui.receipts.isReceipt(file) }) {
        LaunchedEffect(file) {
            incoming.value = null
            if (Feature.RECEIPTS !in ui.repo.preferences.features.value) {
                ui.message("Kassenzettel einlesen ist in den Funktionen ausgeschaltet")
                return@LaunchedEffect
            }
            ui.receipts.readFile(file)
            ui.nav.navigate(Routes.receipt(ending = false)) { launchSingleTop = true }
        }
        return
    }
    ConfirmDialog(
        "Listen übernehmen?", "Die empfangenen Listen werden mit deinen zusammengeführt. Bei Unterschieden gilt die jeweils neuere Änderung.", "Übernehmen",
        onDismiss = { incoming.value = null },
    ) {
        ui.run {
            val message = try {
                val text = withContext(Dispatchers.IO) { context.contentResolver.openInputStream(file)?.use { it.readBytes().decodeToString() } } ?: throw IOException()
                val person = mergeShared(text)
                if (person == null) "Listen übernommen" else "Listen von ${person.name} übernommen"
            } catch (e: ImportException) {
                e.message.orEmpty()
            } catch (_: IOException) {
                "Die Datei konnte nicht gelesen werden."
            } catch (_: SecurityException) {
                "Die Datei konnte nicht gelesen werden."
            }
            ui.message(message)
        }
    }
}
