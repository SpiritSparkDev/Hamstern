package app.hamstern.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.add
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import app.hamstern.R
import app.hamstern.data.AppData
import app.hamstern.data.Repository
import app.hamstern.ui.components.Ic
import app.hamstern.ui.lists.DistributeScreen
import app.hamstern.ui.lists.HomeScreen
import app.hamstern.ui.lists.ItemScreen
import app.hamstern.ui.lists.ListScreen
import app.hamstern.ui.scan.ScanScreen
import app.hamstern.ui.settings.LicensesScreen
import app.hamstern.ui.settings.SettingsScreen
import app.hamstern.ui.settings.WelcomeScreen
import app.hamstern.ui.shop.ShopScreen
import app.hamstern.ui.shop.ShopStartScreen
import app.hamstern.ui.stores.ChainScreen
import app.hamstern.ui.stores.LayoutScreen
import app.hamstern.ui.stores.StoresScreen
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** Was jeder Bildschirm braucht. Schreibvorgänge laufen im App-Scope und überleben das Verlassen des Bildschirms. */
class Ui(val repo: Repository, val scope: CoroutineScope, val nav: NavHostController, val snackbar: SnackbarHostState) {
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

object Routes {
    const val HOME = "home"
    const val STORES = "stores"
    const val SETTINGS = "settings"
    const val LICENSES = "licenses"
    const val DISTRIBUTE = "distribute"
    const val SHOP_START = "shop-start"
    const val SHOP = "shop"
    fun list(id: String) = "list/$id"
    fun item(id: String) = "item/$id"
    fun scan(listId: String) = "scan/$listId"
    fun chain(id: String?) = "chain/${id ?: "new"}"
    fun layout(storeId: String) = "layout/$storeId"
}

private data class Tab(val route: String, val label: String, val icon: Int)

private val TABS = listOf(
    Tab(Routes.HOME, "Listen", R.drawable.ic_list_check),
    Tab(Routes.STORES, "Läden", R.drawable.ic_building_store),
    Tab(Routes.SETTINGS, "Mehr", R.drawable.ic_settings),
)

@Composable
fun HamsternRoot(repo: Repository, scope: CoroutineScope) {
    val data by repo.data.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    val nav = rememberNavController()
    val ui = remember(repo, nav) { Ui(repo, scope, nav, snackbar) }
    val current = data

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        when {
            current == null -> Box(Modifier)
            current.meId == null -> WelcomeScreen(ui)
            else -> Main(ui, current)
        }
    }
}

@Composable
private fun Main(ui: Ui, data: AppData) {
    val nav = ui.nav
    val route = nav.currentBackStackEntryAsState().value?.destination?.route
    Box(Modifier.fillMaxSize()) {
        Scaffold(
            bottomBar = {
                if (TABS.any { it.route == route }) {
                    NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainerLow) {
                        TABS.forEach { tab ->
                            NavigationBarItem(
                                selected = route == tab.route,
                                onClick = {
                                    nav.navigate(tab.route) {
                                        popUpTo(Routes.HOME) { saveState = true }
                                        launchSingleTop = true
                                        restoreState = true
                                    }
                                },
                                icon = { Ic(tab.icon, null) },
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
                composable(Routes.STORES) { StoresScreen(ui, data) }
                composable(Routes.SETTINGS) { SettingsScreen(ui, data) }
                composable(Routes.LICENSES) { LicensesScreen(ui) }
                composable(Routes.DISTRIBUTE) { DistributeScreen(ui, data) }
                composable(Routes.SHOP_START) { ShopStartScreen(ui, data) }
                composable(Routes.SHOP) { ShopScreen(ui, data) }
                composable("list/{id}") { ListScreen(ui, data, it.arguments?.getString("id").orEmpty()) }
                composable("item/{id}") { ItemScreen(ui, data, it.arguments?.getString("id").orEmpty()) }
                composable("scan/{id}") { ScanScreen(ui, data, it.arguments?.getString("id").orEmpty()) }
                composable("chain/{id}") { ChainScreen(ui, data, it.arguments?.getString("id")?.takeIf { id -> id != "new" }) }
                composable("layout/{id}") { LayoutScreen(ui, data, it.arguments?.getString("id").orEmpty()) }
            }
        }
        // Über Eingabefeld und Knöpfen am unteren Rand, damit Meldungen nichts verdecken, was man gleich braucht.
        val tabs = if (TABS.any { it.route == route }) 80.dp else 0.dp
        val below = WindowInsets.ime.union(WindowInsets.navigationBars.add(WindowInsets(bottom = tabs)))
        if (route != "scan/{id}") SnackbarHost(ui.snackbar, Modifier.align(Alignment.BottomCenter).windowInsetsPadding(below).padding(bottom = 80.dp))
    }
}
