package app.hamstern.ui.sync

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.hamstern.R
import app.hamstern.data.ServerAccount
import app.hamstern.sync.Assistant
import app.hamstern.sync.AssistantsAnswer
import app.hamstern.sync.LoginCode
import app.hamstern.sync.ServerApi
import app.hamstern.sync.ServerException
import app.hamstern.sync.ServerState
import app.hamstern.ui.Routes
import app.hamstern.ui.Ui
import app.hamstern.ui.components.ConfirmDialog
import app.hamstern.ui.components.HamsternTopBar
import app.hamstern.ui.components.Ic
import app.hamstern.ui.components.MainButton
import app.hamstern.ui.components.Panel
import app.hamstern.ui.components.SectionTitle
import app.hamstern.ui.components.ToggleChip
import app.hamstern.ui.scan.Scanner
import java.io.IOException
import java.time.Instant
import java.time.ZoneId
import zxingcpp.BarcodeReader

private const val OFFLINE = "Der Server ist nicht erreichbar. Stimmt die Adresse, und hast du Internet?"

/** Anmeldung am eigenen Server und die Assistenten, die dort eintragen dürfen. */
@Composable
fun ServerScreen(ui: Ui) {
    val account by ui.repo.preferences.server.collectAsStateWithLifecycle()
    Column(Modifier.fillMaxSize().navigationBarsPadding().imePadding()) {
        HamsternTopBar("Server und Assistenten", ui::back)
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp), Arrangement.spacedBy(12.dp)) {
            val current = account
            if (current?.refreshToken == null) ConnectForm(ui, current) else Connected(ui, current)
        }
    }
}

@Composable
private fun ConnectForm(ui: Ui, old: ServerAccount?) {
    var isNew by rememberSaveable { mutableStateOf(false) }
    var address by rememberSaveable { mutableStateOf(old?.url?.removePrefix("https://").orEmpty()) }
    var email by rememberSaveable { mutableStateOf(old?.email.orEmpty()) }
    var password by remember { mutableStateOf("") }
    var code by rememberSaveable { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by rememberSaveable { mutableStateOf<String?>(null) }

    val scanned by ui.server.scanned.collectAsStateWithLifecycle()

    fun attempt(login: suspend () -> Unit) {
        busy = true
        error = null
        ui.run {
            error = try {
                login()
                null
            } catch (e: ServerException) {
                e.message
            } catch (_: IOException) {
                OFFLINE
            }
            busy = false
        }
    }
    fun connect() {
        val url = ServerApi.normalizeUrl(address)
        if (url == null) {
            error = "Das ist keine Adresse, die Hamstern verwenden kann. Sie sieht zum Beispiel so aus: hamstern.example.org"
            return
        }
        attempt { if (isNew) ui.server.register(url, email, password, code) else ui.server.login(url, email, password) }
    }

    if (old != null) Text("Deine Anmeldung ist abgelaufen. Bitte melde dich neu an.", style = MaterialTheme.typography.bodyLarge)
    else Hint("Mit deinem eigenen Hamstern-Server sind die Listen auf allen Handys gleich, auch unterwegs. Und du kannst Claude sagen, was du brauchst: Es steht dann hier.")
    OutlinedButton({ error = null; ui.nav.navigate(Routes.SERVER_SCAN) }, Modifier.fillMaxWidth(), enabled = !busy) { Text("QR-Code scannen") }
    Hint("Am schnellsten geht es, wenn du am PC auf der Webseite deines Servers angemeldet bist: Dort zeigt „App verbinden“ den QR-Code.")
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ToggleChip("Anmelden", !isNew, { isNew = false })
        ToggleChip("Neues Konto", isNew, { isNew = true })
    }
    OutlinedTextField(
        address, { address = it }, Modifier.fillMaxWidth(), label = { Text("Adresse des Servers") }, placeholder = { Text("hamstern.example.org") }, singleLine = true,
        keyboardOptions = KeyboardOptions(KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next),
    )
    OutlinedTextField(
        email, { email = it }, Modifier.fillMaxWidth().semantics { contentType = ContentType.EmailAddress }, label = { Text("E-Mail") }, singleLine = true,
        keyboardOptions = KeyboardOptions(KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = KeyboardType.Email, imeAction = ImeAction.Next),
    )
    val ready = !busy && address.isNotBlank() && email.isNotBlank() && password.isNotEmpty()
    OutlinedTextField(
        password, { password = it }, Modifier.fillMaxWidth().semantics { contentType = if (isNew) ContentType.NewPassword else ContentType.Password },
        label = { Text("Passwort") }, singleLine = true, visualTransformation = PasswordVisualTransformation(),
        supportingText = if (isNew) { { Text("Mindestens 10 Zeichen") } } else null,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = if (isNew) ImeAction.Next else ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { if (ready) connect() }),
    )
    if (isNew) {
        OutlinedTextField(
            code, { code = it }, Modifier.fillMaxWidth(), label = { Text("Registrierungscode") }, supportingText = { Text("Nur nötig, wenn der Server einen verlangt") }, singleLine = true,
            keyboardOptions = KeyboardOptions(KeyboardCapitalization.None, autoCorrectEnabled = false, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { if (ready) connect() }),
        )
    }
    error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyLarge) }
    MainButton(if (busy) "Verbinde …" else if (isNew) "Konto anlegen" else "Anmelden", ::connect, Modifier.fillMaxWidth(), enabled = ready)
    Hint("Gemeinsame Listen, Läden und Preise werden dabei auf den Server übertragen. Private Listen bleiben auf diesem Handy.")
    if (old != null) TextButton({ ui.run { ui.server.logout() } }) { Text("Server entfernen") }

    // Ein fremder QR-Code könnte die Listen zu einem fremden Server schicken, deshalb die Rückfrage mit der Adresse.
    scanned?.let { login ->
        ConfirmDialog(
            "Mit diesem Server verbinden?", "${login.url.removePrefix("https://")}\n\nGemeinsame Listen, Läden und Preise werden dorthin übertragen. Private Listen bleiben auf diesem Handy.",
            "Verbinden", { ui.server.scanned.value = null },
        ) {
            ui.server.scanned.value = null
            attempt { ui.server.login(login) }
        }
    }
}

@Composable
fun ServerScanScreen(ui: Ui) {
    var done by remember { mutableStateOf(false) }
    var other by remember { mutableStateOf<String?>(null) }
    Column(Modifier.fillMaxSize().navigationBarsPadding()) {
        HamsternTopBar("QR-Code scannen", ui::back)
        Box(Modifier.weight(1f).fillMaxWidth()) {
            Scanner("Halte den QR-Code von der Webseite ins Bild", setOf(BarcodeReader.Format.QR_CODE), paused = done) { text ->
                val login = LoginCode.parse(text)
                if (done || text == other) return@Scanner
                if (login == null) {
                    other = text
                    ui.message("Das ist kein QR-Code zum Anmelden. Du findest ihn auf der Webseite unter „App verbinden“.")
                } else {
                    done = true
                    ui.server.scanned.value = login
                    ui.back()
                }
            }
        }
    }
}

@Composable
private fun Connected(ui: Ui, account: ServerAccount) {
    val context = LocalContext.current
    val state by ui.server.state.collectAsStateWithLifecycle()
    var leaving by rememberSaveable { mutableStateOf(false) }
    var removing by remember { mutableStateOf<Assistant?>(null) }
    var assistants by remember { mutableStateOf<AssistantsAnswer?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    // Nach jedem Abgleich neu laden: Vielleicht wurde gerade ein Assistent verbunden.
    LaunchedEffect(account.lastSync, reload) {
        try {
            assistants = ui.server.assistants()
        } catch (_: IOException) {
            // Steht schon oben beim Abgleich.
        } catch (_: ServerException) {
        }
    }

    Panel {
        Column(Modifier.fillMaxWidth().padding(16.dp), Arrangement.spacedBy(4.dp)) {
            Text(account.url.removePrefix("https://"), style = MaterialTheme.typography.titleMedium)
            Hint("Angemeldet als ${account.email}")
            when (state) {
                ServerState.OFFLINE -> Text("Server gerade nicht erreichbar. Hamstern versucht es weiter.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
                ServerState.FAILED -> Text(ui.server.problem ?: "Der Abgleich hat nicht geklappt.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
                else -> Hint(account.lastSync?.let { "Zuletzt abgeglichen: ${time(it)}" } ?: "Der erste Abgleich läuft …")
            }
        }
    }
    MainButton(if (state == ServerState.SYNCING) "Gleiche ab …" else "Jetzt abgleichen", {
        ui.run { ui.message(if (ui.server.syncNow()) "Abgeglichen" else if (ui.server.state.value == ServerState.OFFLINE) OFFLINE else ui.server.problem.orEmpty()) }
    }, Modifier.fillMaxWidth(), enabled = state != ServerState.SYNCING)

    SectionTitle("KI-Assistenten", Modifier.padding(top = 10.dp))
    Hint("Verbinde Claude einmal mit Hamstern. Danach reicht „Setz Toast und Sahne auf die Einkaufsliste“.")
    val url = assistants?.url ?: "${account.url}/mcp"
    Panel {
        Column(Modifier.fillMaxWidth().padding(16.dp), Arrangement.spacedBy(8.dp)) {
            Text("1. Kopiere diese Adresse:", style = MaterialTheme.typography.bodyLarge)
            SelectionContainer { Text(url, style = MaterialTheme.typography.titleMedium) }
            OutlinedButton({
                context.getSystemService(Context.CLIPBOARD_SERVICE).let { it as ClipboardManager }.setPrimaryClip(ClipData.newPlainText("Hamstern", url))
                ui.message("Adresse kopiert")
            }, Modifier.fillMaxWidth()) { Text("Adresse kopieren") }
            Text("2. Öffne Claude im Browser, dort die Einstellungen und „Connectors“. Füge einen eigenen Connector mit dieser Adresse hinzu.", style = MaterialTheme.typography.bodyLarge)
            Text("3. Melde dich mit E-Mail und Passwort deines Hamstern-Servers an.", style = MaterialTheme.typography.bodyLarge)
        }
    }
    Hint("ChatGPT und Gemini nehmen dieselbe Adresse, erlauben eigene Verbindungen aber noch nicht in jedem Tarif und Land. Bis dahin geht es dort über „Teilen“ und Hamstern.")
    assistants?.assistants?.takeIf { it.isNotEmpty() }?.let { list ->
        SectionTitle("Verbunden")
        Panel {
            list.forEach { assistant ->
                Row(Modifier.fillMaxWidth().padding(start = 16.dp, top = 8.dp, bottom = 8.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(assistant.name, style = MaterialTheme.typography.titleMedium)
                        Hint(assistant.lastUsedAt?.let { "Zuletzt benutzt: ${time(Instant.parse(it))}" } ?: "Noch nicht benutzt")
                    }
                    IconButton({ removing = assistant }) { Ic(R.drawable.ic_trash, "${assistant.name} trennen", Modifier.size(20.dp)) }
                }
            }
        }
    }
    TextButton({ leaving = true }) { Text("Abmelden") }

    if (leaving) {
        ConfirmDialog("Vom Server abmelden?", "Die Listen bleiben auf diesem Handy und auf dem Server, werden aber nicht mehr abgeglichen.", "Abmelden", { leaving = false }) { ui.run { ui.server.logout() } }
    }
    removing?.let { assistant ->
        ConfirmDialog("${assistant.name} trennen?", "Der Assistent kann deine Listen dann nicht mehr lesen oder ändern.", "Trennen", { removing = null }) {
            ui.run {
                try {
                    ui.server.removeAssistant(assistant.id)
                    ui.message("${assistant.name} getrennt")
                } catch (e: ServerException) {
                    ui.message(e.message)
                } catch (_: IOException) {
                    ui.message(OFFLINE)
                }
                reload++
            }
        }
    }
}

private fun time(at: Instant): String = TIME.format(at.atZone(ZoneId.systemDefault()))
