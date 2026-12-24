package app.hamstern.ui.settings

import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.hamstern.BuildConfig
import app.hamstern.R
import app.hamstern.data.AppData
import app.hamstern.data.BackupState
import app.hamstern.data.Feature
import app.hamstern.data.ImportException
import app.hamstern.data.ServerAccount
import app.hamstern.ui.Routes
import app.hamstern.ui.Ui
import app.hamstern.ui.components.Avatar
import app.hamstern.ui.components.ConfirmDialog
import app.hamstern.ui.components.HamsternTopBar
import app.hamstern.ui.components.Ic
import app.hamstern.ui.components.MainButton
import app.hamstern.ui.components.NameDialog
import app.hamstern.ui.components.Panel
import app.hamstern.ui.components.SectionTitle
import java.io.IOException
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun WelcomeScreen(ui: Ui) {
    var name by rememberSaveable { mutableStateOf("") }
    var error by rememberSaveable { mutableStateOf<String?>(null) }
    val import = rememberImport(ui) { error = it }
    fun start() {
        if (name.isNotBlank()) ui.run { createMe(name) }
    }
    Column(
        Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding().verticalScroll(rememberScrollState()).padding(24.dp),
        Arrangement.spacedBy(14.dp, Alignment.CenterVertically), Alignment.CenterHorizontally,
    ) {
        Image(painterResource(R.drawable.hamster), null, Modifier.size(200.dp))
        Text("Hallo bei Hamstern", style = MaterialTheme.typography.headlineLarge)
        Text(
            "Einkaufslisten, die wissen, in welchem Laden du stehst.",
            style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        )
        OutlinedTextField(
            name, { name = it.take(80) }, Modifier.fillMaxWidth().padding(top = 12.dp), label = { Text("Wie heißt du?") }, singleLine = true,
            keyboardOptions = KeyboardOptions(KeyboardCapitalization.Words, imeAction = ImeAction.Done), keyboardActions = KeyboardActions(onDone = { start() }),
        )
        MainButton("Loslegen", ::start, Modifier.fillMaxWidth(), enabled = name.isNotBlank())
        TextButton(import) { Text("Sicherung wiederherstellen") }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    }
}

@Composable
fun SettingsScreen(ui: Ui, data: AppData) {
    val context = LocalContext.current
    var addingPerson by rememberSaveable { mutableStateOf(false) }
    var renaming by rememberSaveable { mutableStateOf<String?>(null) }
    var deleting by rememberSaveable { mutableStateOf<String?>(null) }

    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri: Uri? ->
        if (uri != null) ui.run {
            val json = export()
            val ok = withContext(Dispatchers.IO) {
                try {
                    context.contentResolver.openOutputStream(uri, "wt")?.use { it.write(json.toByteArray()) } != null
                } catch (_: IOException) {
                    false
                }
            }
            ui.message(if (ok) "Sicherung gespeichert" else "Die Datei konnte nicht geschrieben werden")
        }
    }
    val backup by ui.repo.preferences.backup.collectAsStateWithLifecycle()
    val server by ui.repo.preferences.server.collectAsStateWithLifecycle()
    val import = rememberImport(ui) { ui.message(it ?: "Sicherung eingespielt") }

    Column(Modifier.fillMaxSize().navigationBarsPadding()) {
        HamsternTopBar("Einstellungen", ui::back)
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item {
                Panel { ActionRow(R.drawable.ic_adjustments, "Funktionen", "Schalte ein und aus, was du brauchst") { ui.nav.navigate(Routes.FEATURES) } }
            }
            item {
                SectionTitle("Haushalt") {
                    TextButton({ addingPerson = true }) {
                        Ic(R.drawable.ic_plus, null, Modifier.size(18.dp))
                        Text("Person", Modifier.padding(start = 6.dp))
                    }
                }
                Panel {
                    data.persons.sortedByDescending { it.id == data.meId }.forEach { p ->
                        Row(Modifier.fillMaxWidth().clickable { renaming = p.id }.heightIn(min = 60.dp).padding(start = 16.dp, end = 4.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                            Avatar(p, size = 36.dp)
                            Text(if (p.id == data.meId) "${p.name} (du)" else p.name, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                            if (p.id != data.meId) IconButton({ deleting = p.id }) { Ic(R.drawable.ic_trash, "${p.name} entfernen", Modifier.size(20.dp)) }
                        }
                    }
                }
                Text(
                    "Personen kannst du bei „Auf Wunsch von“ auswählen. Damit andere die Listen auf ihrem eigenen Handy haben, kopple es unten oder melde es am selben Server an.",
                    Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            item {
                SectionTitle("Gemeinsam nutzen", Modifier.padding(top = 10.dp))
                Panel {
                    if (Feature.SERVER in data) ActionRow(R.drawable.ic_robot, "Server und Assistenten", serverNote(server)) { ui.nav.navigate(Routes.SERVER) }
                    ActionRow(R.drawable.ic_device_mobile, "Andere Handys", "Listen im WLAN abgleichen oder per Quick Share schicken") { ui.nav.navigate(Routes.SYNC) }
                    if (Feature.SETTLEMENT in data) ActionRow(R.drawable.ic_coins, "Abrechnung", "Wer wem wie viel schuldet") { ui.nav.navigate(Routes.SETTLEMENT) }
                }
            }
            item {
                SectionTitle("Deine Daten", Modifier.padding(top = 10.dp))
                Panel {
                    ActionRow(R.drawable.ic_download, "Sicherung speichern", "Alle Listen, Läden und Laufwege als JSON-Datei") { export.launch("hamstern-${LocalDate.now()}.json") }
                    ActionRow(R.drawable.ic_upload, "Sicherung einspielen", "Ergänzt deine Daten, die jeweils neuere Änderung gilt", import)
                }
                Text(
                    backupNote(Feature.BACKUP in data, backup, server != null),
                    Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            item {
                SectionTitle("Über Hamstern", Modifier.padding(top = 10.dp))
                Panel { ActionRow(R.drawable.ic_package, "Lizenzen", "Version ${BuildConfig.VERSION_NAME}") { ui.nav.navigate(Routes.LICENSES) } }
            }
        }
    }

    if (addingPerson) NameDialog("Neue Person", "Name", confirm = "Hinzufügen", onDismiss = { addingPerson = false }, onConfirm = { addingPerson = false; ui.run { addPerson(it) } })
    data.person(renaming)?.let { p ->
        NameDialog("Name ändern", "Name", p.name, onDismiss = { renaming = null }, onConfirm = { renaming = null; ui.run { renamePerson(p.id, it) } })
    }
    data.person(deleting)?.let { p ->
        ConfirmDialog("${p.name} entfernen?", "Artikel bleiben erhalten, nur der Name verschwindet daran.", "Entfernen", { deleting = null }) { ui.run { deletePerson(p.id) } }
    }
}

@Composable
fun ActionRow(icon: Int, title: String, text: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(16.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
        Ic(icon, null)
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

private val BACKUP_TIME = DateTimeFormatter.ofPattern("d.M.yyyy, HH:mm")
private val BACKUP_PLACE = if (Build.VERSION.SDK_INT >= 29) "im Ordner Download/Hamstern" else "im Ordner der App. Wird Hamstern gelöscht, ist sie weg. Speichere deshalb ab und zu selbst eine"

private fun serverNote(account: ServerAccount?): String = when {
    account == null -> "Von überall abgleichen und Artikel von Claude eintragen lassen"
    account.refreshToken == null -> "Bitte neu anmelden"
    else -> "Verbunden als ${account.email}"
}

private fun backupNote(on: Boolean, state: BackupState, server: Boolean): String {
    val base = if (server) "Deine gemeinsamen Listen liegen auch auf deinem Server, private nur auf diesem Handy. " else "Deine Daten liegen nur auf deinen eigenen Geräten. "
    val last = state.lastAt?.let { "Letzte automatische Sicherung: ${BACKUP_TIME.format(it.atZone(ZoneId.systemDefault()))}, $BACKUP_PLACE." }
    return base + when {
        !on -> "Die automatische Sicherung ist aus. Speichere ab und zu selbst eine."
        state.failed -> "Die letzte automatische Sicherung hat nicht geklappt. Ist der Speicher voll? ${last.orEmpty()}".trim()
        last != null -> last
        else -> "Gesichert wird von selbst, sobald du die App verlässt, $BACKUP_PLACE."
    }
}

/** Dateiauswahl für eine Sicherung. [onResult] bekommt eine Fehlermeldung oder null. */
@Composable
private fun rememberImport(ui: Ui, onResult: (String?) -> Unit): () -> Unit {
    val context = LocalContext.current
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) ui.run {
            val message = try {
                val text = withContext(Dispatchers.IO) {
                    context.contentResolver.openInputStream(uri)?.use { it.readBytes().decodeToString() }
                } ?: throw IOException()
                import(text)
                null
            } catch (e: ImportException) {
                e.message
            } catch (_: IOException) {
                "Die Datei konnte nicht gelesen werden."
            }
            onResult(message)
        }
    }
    // Manche Dateimanager melden JSON als Text oder Binärdatei.
    return { launcher.launch(arrayOf("application/json", "text/*", "application/octet-stream")) }
}

@Composable
fun LicensesScreen(ui: Ui) {
    Column(Modifier.fillMaxSize().navigationBarsPadding()) {
        HamsternTopBar("Lizenzen", ui::back)
        Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp), Arrangement.spacedBy(16.dp)) {
            LICENSES.forEach { (name, text) ->
                Column {
                    Text(name, style = MaterialTheme.typography.titleMedium)
                    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

private val LICENSES = listOf(
    "Tabler Icons" to """
        MIT License. Copyright (c) 2020-2026 Paweł Kuna

        Permission is hereby granted, free of charge, to any person obtaining a copy of this software and associated documentation files (the "Software"), to deal in the Software without restriction, including without limitation the rights to use, copy, modify, merge, publish, distribute, sublicense, and/or sell copies of the Software, and to permit persons to whom the Software is furnished to do so, subject to the following conditions:

        The above copyright notice and this permission notice shall be included in all copies or substantial portions of the Software.

        THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY, FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM, OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE SOFTWARE.
    """.trimIndent(),
    "QR Code generator library" to "MIT License. Copyright (c) Project Nayuki. www.nayuki.io/page/qr-code-generator-library",
    "Tesseract, Leptonica, Tesseract4Android" to "Texterkennung auf dem Gerät samt deutscher Sprachdaten (tessdata_fast). Apache License 2.0, Leptonica: BSD-2-Clause, Copyright (c) 2001-2025 Leptonica. www.apache.org/licenses/LICENSE-2.0",
    "PdfBox-Android" to "Apache License 2.0. Liest Kassenzettel aus PDF-Dateien. www.apache.org/licenses/LICENSE-2.0",
    "ZXing-C++" to "Apache License 2.0. Strichcode-Erkennung auf dem Gerät. www.apache.org/licenses/LICENSE-2.0",
    "AndroidX, Jetpack Compose, Room, CameraX" to "Apache License 2.0. Copyright The Android Open Source Project. www.apache.org/licenses/LICENSE-2.0",
    "Kotlin, kotlinx.serialization, kotlinx.coroutines" to "Apache License 2.0. Copyright JetBrains s.r.o. www.apache.org/licenses/LICENSE-2.0",
)
