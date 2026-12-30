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
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.hamstern.R
import app.hamstern.data.AppData
import app.hamstern.data.Feature
import app.hamstern.data.ItemWithRefs
import app.hamstern.data.Place
import app.hamstern.data.Placement
import app.hamstern.domain.Fit
import app.hamstern.domain.cheaperThan
import app.hamstern.domain.fit
import app.hamstern.domain.fromOtherShop
import app.hamstern.domain.isShown
import app.hamstern.domain.sectionsByCategory
import app.hamstern.domain.sectionsByLayout
import app.hamstern.ui.Routes
import app.hamstern.ui.Ui
import app.hamstern.ui.components.EmptyState
import app.hamstern.ui.components.HamsternTopBar
import app.hamstern.ui.components.Ic
import app.hamstern.ui.components.IconTile
import app.hamstern.ui.components.ItemRow
import app.hamstern.ui.components.MainButton
import app.hamstern.ui.components.categoryIcon
import app.hamstern.ui.components.tintFor
import app.hamstern.ui.lists.MoveSheet
import app.hamstern.ui.lists.NotFoundSheet
import app.hamstern.ui.meals.NeedsSheet
import app.hamstern.ui.receipt.leaveShopping

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ShopScreen(ui: Ui, data: AppData) {
    val current by ui.repo.preferences.session.collectAsStateWithLifecycle()
    val session = current
    if (session == null) {
        LaunchedEffect(Unit) { ui.nav.popBackStack(Routes.HOME, false) }
        return
    }
    var moving by rememberSaveable { mutableStateOf<String?>(null) }
    var missing by remember { mutableStateOf<Placement?>(null) }
    var needing by rememberSaveable { mutableStateOf<String?>(null) }
    var filtering by rememberSaveable { mutableStateOf(false) }

    val chain = data.chain(session.chainId)
    val store = data.store(session.storeId)
    val filter = data.shoppingFilter(session.chainId, session.categoryIds)
    val byFit = data.openItems.filter { it.item.id !in session.notFound }.groupBy { fit(it, filter, data.tree) }
    val shown = byFit.filterKeys { it.isShown || (session.showUnknown && it == Fit.UNKNOWN_HERE) }
    val open = shown.values.flatten()
    val fitOf = shown.flatMap { (fit, rows) -> rows.map { it.item.id to fit } }.toMap()
    val inCart = data.cart(session)

    val layout = store?.takeIf { Feature.ROUTE in data }?.let { data.layout(it.id) }
    // Erst sortieren, wenn der Laufweg bekannt ist. Sonst würde die Liste schon beim Aufnehmen umspringen.
    val routeKnown = layout != null && (layout.walkCount > 0 || data.isCustomized(store.id))
    val sections = if (layout != null && routeKnown) sectionsByLayout(open, layout, data.tree) else sectionsByCategory(open, data.tree)
    // Bei eigenen Listen den Namen dazuschreiben. Den Laden zeigt schon das farbige Etikett.
    val listNames = data.lists.filter { it.defaultChainId == null }.associate { it.id to it.name } + listOfNotNull(data.inbox?.let { it.id to "noch nicht verteilt" })

    Column(Modifier.fillMaxSize().navigationBarsPadding()) {
        HamsternTopBar(
            chain?.let { "Einkauf bei ${it.name}" } ?: "Einkauf", ui::back,
            listOfNotNull(store?.name, session.categoryIds.mapNotNull { data.tree[it]?.name }.joinToString().ifEmpty { null }).joinToString(" · ").ifEmpty { null },
        ) {
            IconButton({ filtering = true }) { Ic(R.drawable.ic_filter, "Nach Kategorie filtern") }
        }
        val total = open.size + inCart.size
        if (total > 0) {
            LinearProgressIndicator({ inCart.size / total.toFloat() }, Modifier.fillMaxWidth().padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.tertiary, trackColor = MaterialTheme.colorScheme.surfaceContainerHighest, gapSize = 0.dp, drawStopIndicator = {})
            Text("${inCart.size} von $total im Wagen", Modifier.padding(horizontal = 16.dp, vertical = 6.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }

        val others = fitOf.values.count { it.fromOtherShop }
        if (others > 0) {
            Text(
                if (others == 1) "1 Artikel ist farbig markiert: Er steht auf der Liste eines anderen Ladens." else "$others Artikel sind farbig markiert: Sie stehen auf Listen anderer Läden.",
                Modifier.padding(horizontal = 16.dp, vertical = 4.dp), style = MaterialTheme.typography.bodyMedium,
            )
        }

        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(bottom = 16.dp)) {
            if (open.isEmpty()) {
                item("empty") {
                    if (inCart.isEmpty()) EmptyState(R.drawable.ic_basket, "Hier gibt es nichts zu holen", "Für diese Auswahl steht nichts auf deinen Listen.")
                    else EmptyState(R.drawable.ic_circle_check, "Alles im Wagen", "Tippe unten auf „Einkauf fertig“, wenn du bezahlt hast.")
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
                        val fit = fitOf[row.item.id]
                        ItemRow(
                            row, data, { ui.run { setChecked(row.item.id, it) } }, {}, Modifier.animateItem(),
                            shopping = true, currentChainId = chain?.id, currentStoreId = store?.id, onMove = { moving = row.item.id }, onNeeds = { needing = row.item.id }, listName = listNames[row.item.listId],
                            mark = if (fit?.fromOtherShop == true) data.chains.firstOrNull { it.id in row.chainIds }?.let { Color(it.chain.color) } else null,
                            hint = when (fit) {
                                Fit.ALSO_HERE -> "gab es hier auch schon"
                                Fit.SIMILAR_HERE -> "Ähnliches gab es hier schon"
                                Fit.UNKNOWN_HERE -> "hier noch nie gekauft"
                                else -> cheaperHint(data, row, chain?.id)
                            },
                        )
                    }
                }
            }
            val unknown = byFit[Fit.UNKNOWN_HERE].orEmpty().size
            if (unknown > 0) {
                item("unknown") {
                    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 16.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                        Text(
                            if (unknown == 1) "1 Artikel von einer anderen Ladenliste wurde hier noch nie gekauft." else "$unknown Artikel von anderen Ladenlisten wurden hier noch nie gekauft.",
                            Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        TextButton({ ui.repo.updateSession { it.copy(showUnknown = !it.showUnknown) } }) { Text(if (session.showUnknown) "Ausblenden" else "Trotzdem zeigen") }
                    }
                }
            }
            hiddenNote(byFit, data.openItems.count { it.item.id in session.notFound })?.let { note ->
                item("hidden") {
                    Text(note, Modifier.padding(16.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (inCart.isNotEmpty()) {
                item("cart") {
                    Text("Im Wagen", Modifier.padding(start = 16.dp, top = 18.dp, bottom = 4.dp), style = MaterialTheme.typography.titleLarge)
                }
                items(inCart, key = { it.item.id }) { row ->
                    ItemRow(row, data, { ui.run { setChecked(row.item.id, it) } }, {}, Modifier.animateItem(), shopping = true, currentChainId = chain?.id, currentStoreId = store?.id, listName = data.occasionOf(row.item),
                        hint = row.item.checkedBy?.takeIf { it != data.meId }?.let(data::person)?.let { "von ${it.name} eingepackt" })
                }
            }
        }
        if (store != null && layout != null && chain != null) RecordingBar(ui, data, session, store, chain, layout)
        Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), Arrangement.spacedBy(8.dp)) {
                data.costs(open + inCart, chain?.id, store?.id).text?.let { Text("Voraussichtlich $it", style = MaterialTheme.typography.titleMedium) }
                MainButton("Einkauf fertig", { if (Feature.PRICES in data) ui.nav.navigate(Routes.receiptSource(ending = true)) else ui.leaveShopping("Einkauf beendet") }, Modifier.fillMaxWidth(), icon = R.drawable.ic_check)
            }
        }
    }

    moving?.let { id ->
        val row = data.items.firstOrNull { it.item.id == id }
        val notFound = {
            val rest = row?.let { data.placeOf(it).chainIds - setOfNotNull(chain?.id) }.orEmpty()
            ui.run {
                val before = notFound(id) ?: return@run
                if (rest.isEmpty()) missing = before
                else ui.message("${row?.item?.name} steht weiter bei ${data.describe(Place(chainIds = rest))}", "Rückgängig") { undoNotFound(before) }
            }
            Unit
        }
        MoveSheet(ui, data, id, notFound.takeIf { Feature.NOT_FOUND in data }) { moving = null }
    }
    needing?.let { id -> data.items.firstOrNull { it.item.id == id } }?.let { NeedsSheet(ui, data, it) { needing = null } }
    missing?.let { NotFoundSheet(ui, data, it, chain?.id) { missing = null } }
    if (filtering) {
        ModalBottomSheet({ filtering = false }) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, bottom = 32.dp), Arrangement.spacedBy(8.dp)) {
                Text("Was suchst du?", style = MaterialTheme.typography.titleLarge)
                CategoryFilter(data, session.categoryIds, chain?.categoryIds) { ids -> ui.repo.updateSession { it.copy(categoryIds = ids) } }
            }
        }
    }
}

/** Steht auch bei einem anderen Laden und war dort zuletzt billiger. */
private fun cheaperHint(data: AppData, row: ItemWithRefs, chainId: String?): String? {
    if (chainId == null || Feature.CHEAPEST !in data || row.chainIds.size < 2) return null
    val offer = data.prices.cheaperThan(chainId, row.item.productId, row.item.name)?.takeIf { it.chainId in row.chainIds } ?: return null
    return "bei ${data.chain(offer.chainId)?.name} zuletzt günstiger: ${offer.text}"
}

/** Nichts stillschweigend verstecken: sagen, was hier fehlt und warum. */
private fun hiddenNote(byFit: Map<Fit, List<*>>, notFound: Int): String? {
    val parts = listOfNotNull(
        notFound.takeIf { it > 0 }?.let { "$it heute nicht bekommen" },
        byFit[Fit.ONLY_ELSEWHERE]?.size?.let { "$it für andere Läden" },
        byFit[Fit.NOT_IN_RANGE]?.size?.let { "$it hier nicht im Sortiment" },
        byFit[Fit.FILTERED]?.size?.let { "$it durch den Filter" },
    )
    return if (parts.isEmpty()) null else "Ausgeblendet: ${parts.joinToString(", ")}"
}
