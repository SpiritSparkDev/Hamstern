package app.hamstern.ui.shop

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.hamstern.R
import app.hamstern.data.AppData
import app.hamstern.domain.Fit
import app.hamstern.domain.ShoppingFilter
import app.hamstern.domain.fit
import app.hamstern.domain.sectionsByCategory
import app.hamstern.domain.sectionsByLayout
import app.hamstern.ui.Routes
import app.hamstern.ui.Ui
import app.hamstern.ui.components.EmptyState
import app.hamstern.ui.components.HamsternTopBar
import app.hamstern.ui.components.Ic
import app.hamstern.ui.components.IconTile
import app.hamstern.ui.components.ItemRow
import app.hamstern.ui.components.categoryIcon
import app.hamstern.ui.components.tintFor

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ShopScreen(ui: Ui, data: AppData) {
    val current by ui.repo.preferences.session.collectAsStateWithLifecycle()
    val session = current
    if (session == null) {
        LaunchedEffect(Unit) { ui.nav.popBackStack(Routes.HOME, false) }
        return
    }
    var filtering by rememberSaveable { mutableStateOf(false) }

    val chain = data.chain(session.chainId)
    val store = data.store(session.storeId)
    val filter = ShoppingFilter(chain, session.categoryIds)
    val byFit = data.openItems.groupBy { fit(it, filter, data.tree) }
    val open = byFit[Fit.NOTED_HERE].orEmpty() + byFit[Fit.AVAILABLE].orEmpty()
    val inCart = data.items.filter { it.item.checked && (it.item.checkedAt ?: session.startedAt) >= session.startedAt && it.item.checkedAt != null }
        .sortedByDescending { it.item.checkedAt }

    val layout = store?.let { data.layout(it.id) }
    // Erst sortieren, wenn der Laufweg bekannt ist. Sonst würde die Liste schon beim Aufnehmen umspringen.
    val routeKnown = layout != null && (layout.walkCount > 0 || data.isCustomized(store.id))
    val sections = if (layout != null && routeKnown) sectionsByLayout(open, layout, data.tree) else sectionsByCategory(open, data.tree)
    // Listennamen nur zeigen, wenn Artikel aus mehreren Listen zusammenkommen.
    val listNames = data.lists.associate { it.id to it.name }.takeIf { open.map { i -> i.item.listId }.distinct().size > 1 }

    Column(Modifier.fillMaxSize().navigationBarsPadding()) {
        HamsternTopBar(
            chain?.let { "Einkauf bei ${it.name}" } ?: "Einkauf", ui::back,
            listOfNotNull(store?.name, session.categoryIds.mapNotNull { data.tree[it]?.name }.joinToString().ifEmpty { null }).joinToString(" · ").ifEmpty { null },
        ) {
            IconButton({ filtering = true }) { Ic(R.drawable.ic_filter, "Nach Kategorie filtern") }
            TextButton({
                val recording = session.walkId != null
                ui.run { finishShopping() }
                if (recording) ui.message("Laufweg gespeichert")
            }) { Text("Fertig") }
        }
        val total = open.size + inCart.size
        if (total > 0) {
            LinearProgressIndicator({ inCart.size / total.toFloat() }, Modifier.fillMaxWidth().padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.tertiary, trackColor = MaterialTheme.colorScheme.surfaceContainerHighest, gapSize = 0.dp, drawStopIndicator = {})
            Text("${inCart.size} von $total im Wagen", Modifier.padding(horizontal = 16.dp, vertical = 6.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }

        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(bottom = 16.dp)) {
            if (open.isEmpty()) {
                item("empty") {
                    if (inCart.isEmpty()) EmptyState(R.drawable.ic_basket, "Hier gibt es nichts zu holen", "Für diese Auswahl steht nichts auf deinen Listen.")
                    else EmptyState(R.drawable.ic_circle_check, "Alles im Wagen", "Tippe oben auf „Fertig“, wenn du bezahlt hast.")
                }
            }
            sections.forEach { section ->
                if (section.isStopover) {
                    val visited = section.key in session.visitedStopovers
                    item(section.key) {
                        Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 8.dp, top = 12.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                            IconTile(categoryIcon(section.icon), tintFor(section.categoryId, data.tree), size = 32.dp)
                            Text(section.title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, textDecoration = if (visited) TextDecoration.LineThrough else null)
                            TextButton({
                                ui.repo.updateSession { s ->
                                    s.copy(visitedStopovers = if (visited) s.visitedStopovers - section.key else s.visitedStopovers + section.key)
                                }
                            }) { Text(if (visited) "Doch nicht" else "Erledigt") }
                        }
                    }
                } else {
                    item(section.key) {
                        Row(Modifier.padding(start = 16.dp, end = 16.dp, top = 18.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(section.title, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                            Text("${section.items.size}", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    items(section.items, key = { it.item.id }) { row ->
                        ItemRow(
                            row, data, { ui.run { setChecked(row.item.id, it) } }, {}, Modifier.animateItem(),
                            shopping = true, currentChainId = chain?.id, listName = listNames?.get(row.item.listId),
                        )
                    }
                }
            }
            hiddenNote(byFit)?.let { note ->
                item("hidden") {
                    Text(note, Modifier.padding(16.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (inCart.isNotEmpty()) {
                item("cart") {
                    Text("Im Wagen", Modifier.padding(start = 16.dp, top = 18.dp, bottom = 4.dp), style = MaterialTheme.typography.titleLarge)
                }
                items(inCart, key = { it.item.id }) { row ->
                    ItemRow(row, data, { ui.run { setChecked(row.item.id, it) } }, {}, Modifier.animateItem(), shopping = true, currentChainId = chain?.id)
                }
            }
        }
        if (store != null && layout != null && chain != null) RecordingBar(ui, data, session, store, chain, layout)
    }

    if (filtering) {
        ModalBottomSheet({ filtering = false }) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, bottom = 32.dp), Arrangement.spacedBy(8.dp)) {
                Text("Was suchst du?", style = MaterialTheme.typography.titleLarge)
                CategoryFilter(data, session.categoryIds, chain?.categoryIds) { ids -> ui.repo.updateSession { it.copy(categoryIds = ids) } }
            }
        }
    }
}

/** Nichts stillschweigend verstecken: sagen, was hier fehlt und warum. */
private fun hiddenNote(byFit: Map<Fit, List<*>>): String? {
    val parts = listOfNotNull(
        byFit[Fit.ONLY_ELSEWHERE]?.size?.let { "$it nur in anderen Läden" },
        byFit[Fit.NOT_IN_RANGE]?.size?.let { "$it hier nicht im Sortiment" },
        byFit[Fit.FILTERED]?.size?.let { "$it durch den Filter" },
    )
    return if (parts.isEmpty()) null else "Ausgeblendet: ${parts.joinToString(", ")}"
}
