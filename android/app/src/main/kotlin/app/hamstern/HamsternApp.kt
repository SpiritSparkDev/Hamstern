package app.hamstern

import android.app.Application
import android.net.Uri
import app.hamstern.data.AutoBackup
import app.hamstern.data.HamsternDb
import app.hamstern.data.Preferences
import app.hamstern.data.Repository
import app.hamstern.receipt.ReceiptReader
import app.hamstern.sync.LanSync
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

    /** Liest Kassenzettel auf dem Gerät, ohne Netz. */
    val receipts by lazy { ReceiptReader(this, scope) }

    /** Datei, die jemand über Quick Share oder eine andere App geschickt hat. */
    val incoming = MutableStateFlow<Uri?>(null)

    /** Das Widget will die Einkaufsauswahl (true) oder das Eingabefeld (false) öffnen. */
    val openShop = MutableStateFlow<Boolean?>(null)
    val focusEntry = MutableStateFlow(false)

    val backup by lazy { AutoBackup(repository, AutoBackup.store(this)) }

    override fun onCreate() {
        super.onCreate()
        scope.launch { repository.prepare() }
        scope.launch { keepWidgetFresh(this@HamsternApp) }
    }
}
