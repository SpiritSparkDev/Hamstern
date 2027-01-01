package app.hamstern.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.add
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import app.hamstern.HamsternApp
import app.hamstern.R
import app.hamstern.data.AppData
import app.hamstern.data.Repository
import app.hamstern.receipt.ReceiptReader
import app.hamstern.sync.LanSync
import app.hamstern.sync.ServerSync
import app.hamstern.ui.components.Ic
import app.hamstern.ui.lists.AllItemsScreen
import app.hamstern.ui.lists.DistributeScreen
import app.hamstern.ui.lists.HomeScreen
import app.hamstern.ui.lists.ItemScreen
import app.hamstern.ui.lists.ListScreen
import app.hamstern.ui.lists.SharedListScreen
import app.hamstern.ui.lists.ShopListsScreen
import app.hamstern.ui.meals.MealScreen
import app.hamstern.ui.meals.MealsScreen
import app.hamstern.ui.receipt.ManualPricesScreen
import app.hamstern.ui.receipt.ReceiptCameraScreen
import app.hamstern.ui.receipt.ReceiptScreen
import app.hamstern.ui.receipt.ReceiptSourceScreen
import app.hamstern.ui.scan.AttachBarcodeScreen
import app.hamstern.ui.scan.ScanScreen
import app.hamstern.ui.settings.FeaturesScreen
import app.hamstern.ui.settings.LicensesScreen
import app.hamstern.ui.settings.SettingsScreen
import app.hamstern.ui.settings.SettlementScreen
import app.hamstern.ui.settings.WelcomeScreen
import app.hamstern.ui.shop.ShopScreen
import app.hamstern.ui.shop.ShopStartScreen
import app.hamstern.ui.stores.AssortmentScreen
import app.hamstern.ui.stores.ChainScreen
import app.hamstern.ui.stores.LayoutScreen
import app.hamstern.ui.stores.StoresScreen
import app.hamstern.ui.sync.IncomingFile
import app.hamstern.ui.sync.ServerScanScreen
import app.hamstern.ui.sync.ServerScreen
import app.hamstern.ui.sync.SyncScanScreen
import app.hamstern.ui.sync.SyncScreen
import app.hamstern.ui.templates.TemplateEditScreen
import app.hamstern.ui.templates.TemplateScreen
import app.hamstern.ui.templates.TemplatesScreen
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

/** Was jeder Bildschirm braucht. Schreibvorgänge laufen im App-Scope und überleben das Verlassen des Bildschirms. */
class Ui(val repo: Repository, val sync: LanSync, val server: ServerSync, val scope: CoroutineScope, val nav: NavHostController, val snackbar: SnackbarHostState, val receipts: ReceiptReader, val focusEntry: MutableStateFlow<Boolean>, val sharedText: MutableStateFlow<String?>) {
    fun run(block: suspend Repository.() -> Unit): Job = scope.launch { repo.block() }

    fun message(text: String, action: String? = null, onAction: suspend Repository.() -> Unit = {}) {
        scope.launch {
            snackbar.currentSnackbarData?.dismiss()
            if (snackbar.showSnackbar(text, action, withDismissAction = false, duration = androidx.compose.material3.SnackbarDuration.Short) == SnackbarResult.ActionPerformed) repo.onAction()
        }
    }

    fun back() {
        nav.popBackStack()
    }
}

/** Mehr liest Hamstern aus geteiltem Text nicht. */
const val MAX_SHARED = 20_000

object Routes {
    const val SHARED_LIST = "shared-list"
    const val HOME = "home"
    const val ALL_ITEMS = "all-items"
    const val STORES = "stores"
    const val STORE_ADMIN = "store-admin"
    const val SETTINGS = "settings"
    const val LICENSES = "licenses"
    const val SYNC = "sync"
    const val SYNC_SCAN = "sync-scan"
    const val SERVER = "server"
    const val SERVER_SCAN = "server-scan"
    const val DISTRIBUTE = "distribute"
    const val SHOP_START = "shop-start"
    const val SHOP = "shop"
    fun list(id: String) = "list/$id"
    fun item(id: String) = "item/$id"
    fun scan(listId: String) = "scan/$listId"
    /** Weitere Barcodes für das Produkt dieses Artikels scannen. */
    fun scanFor(itemId: String) = "scan-for/$itemId"
    fun chain(id: String?) = "chain/${id ?: "new"}"
    /** [ending]: Damit ist auch der laufende Einkauf beendet. Sonst wird nur ein Kassenzettel nachgetragen. */
    fun receiptSource(ending: Boolean) = "receipt-source/$ending"
    fun receiptCamera(ending: Boolean) = "receipt-camera/$ending"
    fun receipt(ending: Boolean) = "receipt/$ending"
    const val PRICES = "prices"
    const val FEATURES = "features"
    const val SETTLEMENT = "settlement"
    const val MEALS = "meals"
    fun meal(id: String?, day: String) = "meal/${id ?: "new"}/$day"
    const val TEMPLATES = "templates"
    fun template(id: String) = "template/$id"
    /** [fromList]: Neue Vorlage aus den Artikeln dieser Liste. */
    fun templateEdit(id: String?, fromList: String? = null) = "template-edit/${id ?: "new"}/${fromList ?: "none"}"
    fun assortment(chainId: String) = "assortment/$chainId"
    fun layout(storeId: String) = "layout/$storeId"
}

private data class Tab(val route: String, val label: String, val icon: Int)

private val TABS = listOf(
    Tab(Routes.HOME, "Listen", R.drawable.ic_list_check),
    Tab(Routes.SHOP_START, "Einkaufen", R.drawable.ic_basket),
    Tab(Routes.STORES, "Läden", R.drawable.ic_building_store),
)

@Composable
fun HamsternRoot(app: HamsternApp) {
    val repo = app.repository
    val data by repo.data.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    val nav = rememberNavController()
    val ui = remember(repo, nav) { Ui(repo, app.lanSync, app.serverSync, app.scope, nav, snackbar, app.receipts, app.focusEntry, app.sharedText) }
    val current = data

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        when {
            current == null -> Box(Modifier)
            current.meId == null -> WelcomeScreen(ui)
            else -> {
                Main(ui, current)
                IncomingFile(ui, app.incoming)
                OpenRequest(ui, app.openShop)
                OpenShared(ui)
            }
        }
    }
}

@Composable
private fun OpenShared(ui: Ui) {
    val text by ui.sharedText.collectAsStateWithLifecycle()
    LaunchedEffect(text) { if (text != null) ui.nav.navigate(Routes.SHARED_LIST) { launchSingleTop = true } }
}

/** Knöpfe des Widgets. */
@Composable
private fun OpenRequest(ui: Ui, openShop: MutableStateFlow<Boolean?>) {
    val shop = openShop.collectAsStateWithLifecycle().value ?: return
    LaunchedEffect(shop) {
        openShop.value = null
        ui.nav.popBackStack(Routes.HOME, false)
        if (!shop) ui.focusEntry.value = true
        else ui.nav.navigate(if (ui.repo.preferences.session.value != null) Routes.SHOP else Routes.SHOP_START) { launchSingleTop = true }
    }
}

@Composable
private fun Main(ui: Ui, data: AppData) {
    val nav = ui.nav
    val entry = nav.currentBackStackEntryAsState().value
    val route = entry?.destination?.route
    // Eine Meldung gehört zu dem Bildschirm, auf dem sie entstand. Beim Zurückgehen bleibt sie, auf einem neuen Bildschirm stört sie nur.
    val visited = remember { mutableSetOf<String>() }
    LaunchedEffect(entry?.id) { if (entry != null && visited.add(entry.id)) ui.snackbar.currentSnackbarData?.dismiss() }
    val session by ui.repo.preferences.session.collectAsStateWithLifecycle()
    Box(Modifier.fillMaxSize()) {
        Scaffold(
            bottomBar = {
                if (TABS.any { it.route == route }) {
                    NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainerLow) {
                        TABS.forEach { tab ->
                            fun open() = nav.navigate(tab.route) {
                                popUpTo(Routes.HOME) { saveState = true }
                                launchSingleTop = true
                                restoreState = true
                            }
                            if (tab.route == Routes.SHOP_START) {
                                ShopTab(route == tab.route, session != null) {
                                    if (session == null) open() else nav.navigate(Routes.SHOP) { popUpTo(Routes.HOME) }
                                }
                                return@forEach
                            }
                            NavigationBarItem(
                                selected = route == tab.route,
                                onClick = ::open,
                                icon = {
                                    // Zeigt auf einen Blick, ob bei den Läden noch etwas ansteht.
                                    val open = if (tab.route == Routes.STORES) data.shopLists.flatMap { data.itemsFor(it) }.filter { !it.item.checked }.distinctBy { it.item.id }.size else 0
                                    BadgedBox({ if (open > 0) Badge { Text("$open") } }) { Ic(tab.icon, null) }
                                },
                                label = { Text(tab.label) },
                            )
                        }
                    }
                }
            },
            containerColor = MaterialTheme.colorScheme.background,
            // Die Bildschirme kümmern sich selbst um Statusleiste und Tastatur.
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
        ) { padding ->
            NavHost(nav, Routes.HOME, Modifier.padding(padding).consumeWindowInsets(padding)) {
                composable(Routes.HOME) { HomeScreen(ui, data) }
                composable(Routes.ALL_ITEMS) { AllItemsScreen(ui, data) }
                composable(Routes.STORES) { ShopListsScreen(ui, data) }
                composable(Routes.STORE_ADMIN) { StoresScreen(ui, data) }
                composable(Routes.SETTINGS) { SettingsScreen(ui, data) }
                composable(Routes.LICENSES) { LicensesScreen(ui) }
                composable(Routes.SYNC) { SyncScreen(ui) }
                composable(Routes.SYNC_SCAN) { SyncScanScreen(ui) }
                composable(Routes.SERVER) { ServerScreen(ui) }
                composable(Routes.SERVER_SCAN) { ServerScanScreen(ui) }
                composable(Routes.DISTRIBUTE) { DistributeScreen(ui, data) }
                composable(Routes.SHOP_START) { ShopStartScreen(ui, data) }
                composable(Routes.SHOP) { ShopScreen(ui, data) }
                composable("list/{id}") { ListScreen(ui, data, it.arguments?.getString("id").orEmpty()) }
                composable("item/{id}") { ItemScreen(ui, data, it.arguments?.getString("id").orEmpty()) }
                composable("scan/{id}") { ScanScreen(ui, data, it.arguments?.getString("id").orEmpty()) }
                composable("scan-for/{id}") { AttachBarcodeScreen(ui, data, it.arguments?.getString("id").orEmpty()) }
                composable("chain/{id}") { ChainScreen(ui, data, it.arguments?.getString("id")?.takeIf { id -> id != "new" }) }
                composable("assortment/{id}") { AssortmentScreen(ui, data, it.arguments?.getString("id").orEmpty()) }
                composable("receipt-source/{ending}") { ReceiptSourceScreen(ui, data, it.arguments?.getString("ending") == "true") }
                composable("receipt-camera/{ending}") { ReceiptCameraScreen(ui, it.arguments?.getString("ending") == "true") }
                composable("receipt/{ending}") { ReceiptScreen(ui, data, it.arguments?.getString("ending") == "true") }
                composable(Routes.SHARED_LIST) { SharedListScreen(ui, data) }
                composable(Routes.FEATURES) { FeaturesScreen(ui, data) }
                composable(Routes.SETTLEMENT) { SettlementScreen(ui, data) }
                composable(Routes.MEALS) { MealsScreen(ui, data) }
                composable("meal/{id}/{day}") { MealScreen(ui, data, it.arguments?.getString("id").orEmpty(), it.arguments?.getString("day").orEmpty()) }
                composable(Routes.TEMPLATES) { TemplatesScreen(ui, data) }
                composable("template/{id}") { TemplateScreen(ui, data, it.arguments?.getString("id").orEmpty()) }
                composable("template-edit/{id}/{list}") { TemplateEditScreen(ui, data, it.arguments?.getString("id").orEmpty(), it.arguments?.getString("list").orEmpty()) }
                composable(Routes.PRICES) { ManualPricesScreen(ui, data) }
                composable("layout/{id}") { LayoutScreen(ui, data, it.arguments?.getString("id").orEmpty()) }
            }
        }
        // Über Eingabefeld und Knöpfen am unteren Rand, damit Meldungen nichts verdecken, was man gleich braucht.
        val tabs = if (TABS.any { it.route == route }) 80.dp else 0.dp
        val below = WindowInsets.ime.union(WindowInsets.navigationBars.add(WindowInsets(bottom = tabs)))
        if (route != "scan/{id}" && route != "scan-for/{id}") SnackbarHost(ui.snackbar, Modifier.align(Alignment.BottomCenter).windowInsetsPadding(below).padding(bottom = 80.dp))
    }
}

/** Der wichtigste Knopf der App, deshalb größer als die anderen Tabs. */
@Composable
private fun RowScope.ShopTab(selected: Boolean, running: Boolean, onClick: () -> Unit) {
    Box(Modifier.weight(1.5f).height(80.dp), Alignment.Center) {
        Surface(
            onClick, Modifier.fillMaxWidth().height(64.dp).semantics { role = Role.Tab; this.selected = selected },
            shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.primaryContainer,
            border = if (selected) BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else null,
        ) {
            Column(Modifier.fillMaxSize(), Arrangement.Center, Alignment.CenterHorizontally) {
                Ic(R.drawable.ic_basket, null, Modifier.size(28.dp))
                Text(if (running) "Weiter einkaufen" else "Einkaufen", style = MaterialTheme.typography.labelLarge, maxLines = 1)
            }
        }
    }
}
