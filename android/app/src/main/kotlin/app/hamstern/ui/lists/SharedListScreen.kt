package app.hamstern.ui.lists

import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.hamstern.R
import app.hamstern.data.look
import app.hamstern.data.AppData
import app.hamstern.data.Feature
import app.hamstern.data.joinNames
import app.hamstern.domain.SharedLink
import app.hamstern.domain.formatQuantity
import app.hamstern.domain.hostOf
import app.hamstern.domain.isChatLink
import app.hamstern.domain.normalize
import app.hamstern.domain.parseSharedLink
import app.hamstern.domain.parseSharedList
import app.hamstern.domain.toText
import app.hamstern.ui.Routes
import app.hamstern.ui.Ui
import app.hamstern.ui.components.LookTile
import app.hamstern.ui.components.EmptyState
import app.hamstern.ui.components.HamsternTopBar
import app.hamstern.ui.components.MainButton

private val PickedSaver = listSaver<Set<Int>, Int>({ it.toList() }, { it.toSet() })

/** Vorschau für Text aus einer anderen App. Erst der Knopf unten schreibt etwas auf die Liste. */
@Composable
fun SharedListScreen(ui: Ui, data: AppData) {
    val shared by ui.sharedText.collectAsStateWithLifecycle()
    val text = shared
    if (text == null) {
        LaunchedEffect(Unit) { ui.nav.popBackStack(Routes.SHARED_LIST, true) }
        return
    }
    fun close() {
        ui.sharedText.value = null
    }
    BackHandler(onBack = ::close)
    val link = remember(text) { parseSharedLink(text) }
    if (link != null && Feature.LINKS in data && !isChatLink(link.url)) {
        SharedLinkForm(ui, data, link, ::close)
        return
    }
    val entries = remember(text) { parseSharedList(text) }
    var picked by rememberSaveable(text, stateSaver = PickedSaver) { mutableStateOf(entries.indices.filterTo(mutableSetOf()) { entries[it].likely }) }
    val open = remember(data) { data.openItems.mapTo(mutableSetOf()) { normalize(it.item.name) } }

    Column(Modifier.fillMaxSize().navigationBarsPadding()) {
        HamsternTopBar("Liste übernehmen", ::close)
        if (entries.isEmpty()) {
            val chat = link != null && isChatLink(link.url)
            EmptyState(
                R.drawable.ic_list_check, if (chat) "Das ist nur ein Link zum Chat" else "Keine Artikel gefunden",
                if (chat) "Kopiere dort die Antwort mit der Liste und füge sie bei „Was brauchst du?“ ein." else "In dem geteilten Text steht nichts, was nach einer Einkaufsliste aussieht.",
                Modifier.weight(1f),
            )
            return@Column
        }
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(bottom = 16.dp)) {
            item {
                Text("Das hat Hamstern erkannt. Nimm den Haken weg, wo etwas nicht passt.", Modifier.padding(horizontal = 16.dp, vertical = 8.dp), style = MaterialTheme.typography.bodyLarge)
            }
            itemsIndexed(entries) { i, (entry, _) ->
                val on = i in picked
                Row(
                    Modifier.fillMaxWidth().toggleable(on, role = Role.Checkbox) { picked = if (it) picked + i else picked - i }.heightIn(min = 60.dp).padding(horizontal = 16.dp),
                    Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
                ) {
                    LookTile(remember(entry.name) { data.products.guess(entry.name)?.look }, data.tree)
                    Column(Modifier.weight(1f)) {
                        Text(entry.name.replaceFirstChar { it.uppercase() }, style = MaterialTheme.typography.bodyLarge)
                        val details = listOfNotNull(formatQuantity(entry.quantity, entry.unit), "steht schon auf einer Liste".takeIf { normalize(entry.name) in open })
                        if (details.isNotEmpty()) Text(details.joinToString(" · "), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Checkbox(on, null)
                }
            }
        }
        MainButton(if (picked.size == 1) "1 Artikel übernehmen" else "${picked.size} Artikel übernehmen", {
            val chosen = picked.sorted().map { entries[it].entry.toText() }
            data.inbox?.let { inbox ->
                ui.run {
                    val (added, existing) = addMany(inbox.id, chosen)
                    ui.message(addedMessage(added, existing))
                }
            }
            close()
            ui.nav.popBackStack(Routes.HOME, false)
        }, Modifier.fillMaxWidth().padding(16.dp), enabled = picked.isNotEmpty())
    }
}

/** Ein Produkt aus einem Online-Shop. Die Seite selbst ruft Hamstern nicht ab, deshalb lässt sich der Name hier kürzen. */
@Composable
private fun SharedLinkForm(ui: Ui, data: AppData, link: SharedLink, close: () -> Unit) {
    var name by rememberSaveable(link.url) { mutableStateOf(link.name) }
    Column(Modifier.fillMaxSize().navigationBarsPadding().imePadding()) {
        HamsternTopBar("Artikel mit Link", close)
        Column(Modifier.weight(1f).padding(16.dp), Arrangement.spacedBy(12.dp)) {
            OutlinedTextField(name, { name = it.take(120) }, Modifier.fillMaxWidth(), label = { Text("Wie soll der Artikel heißen?") }, keyboardOptions = KeyboardOptions(KeyboardCapitalization.Sentences))
            Text("Der Link zu ${hostOf(link.url)} bleibt am Artikel gespeichert.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        MainButton("Auf die Liste", {
            val title = name.replace('\n', ' ').trim()
            data.inbox?.let { inbox -> ui.run { if (addLink(inbox.id, title, link.url) != null) ui.message("$title ist auf der Liste") } }
            close()
            ui.nav.popBackStack(Routes.HOME, false)
        }, Modifier.fillMaxWidth().padding(16.dp), enabled = name.isNotBlank())
    }
}

internal fun addedMessage(added: Int, existing: List<String>): String {
    val new = if (added == 1) "1 Artikel eingetragen" else "$added Artikel eingetragen"
    return if (existing.isEmpty()) new else "$new. Schon notiert: ${joinNames(existing)}"
}
