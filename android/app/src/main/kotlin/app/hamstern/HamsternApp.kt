package app.hamstern

import android.app.Application
import android.net.Uri
import android.content.ComponentName
import android.content.pm.PackageManager
import app.hamstern.data.AutoBackup
import app.hamstern.data.Feature
import app.hamstern.data.HamsternDb
import app.hamstern.data.Preferences
import app.hamstern.data.Repository
import app.hamstern.receipt.ReceiptReader
import app.hamstern.sync.LanSync
import app.hamstern.sync.ServerSync
import app.hamstern.widget.keepWidgetFresh
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

class HamsternApp : Application() {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    internal val db by lazy { HamsternDb.open(this) }
    val repository by lazy { Repository(db, Preferences(this), scope) }

    val lanSync by lazy { LanSync(this, repository, scope) }
    val serverSync by lazy { ServerSync(repository, scope) }

    /** Liest Kassenzettel auf dem Gerät, ohne Netz. */
    val receipts by lazy { ReceiptReader(this, scope) }

    /** Datei, die jemand über Quick Share oder eine andere App geschickt hat. */
    val incoming = MutableStateFlow<Uri?>(null)

    /** Das Widget will die Einkaufsauswahl (true) oder das Eingabefeld (false) öffnen. */
    val openShop = MutableStateFlow<Boolean?>(null)
    /** Text aus einer anderen App, der auf die Vorschau wartet. */
    val sharedText = MutableStateFlow<String?>(null)
    val focusEntry = MutableStateFlow(false)

    val backup by lazy { AutoBackup(repository, AutoBackup.store(this)) }

    override fun onCreate() {
        super.onCreate()
        scope.launch { repository.prepare() }
        scope.launch { repository.preferences.features.collect { acceptText(Feature.SHARED_LIST in it) } }
        scope.launch { keepWidgetFresh(this@HamsternApp) }
    }

    /** Abgeschaltet steht Hamstern bei Text auch nicht mehr im Teilen-Menü. */
    private fun acceptText(on: Boolean) = packageManager.setComponentEnabledSetting(
        ComponentName(this, "app.hamstern.ShareText"),
        if (on) PackageManager.COMPONENT_ENABLED_STATE_DEFAULT else PackageManager.COMPONENT_ENABLED_STATE_DISABLED, PackageManager.DONT_KILL_APP,
    )
}
