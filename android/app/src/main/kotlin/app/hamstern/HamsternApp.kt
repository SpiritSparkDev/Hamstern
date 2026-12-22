package app.hamstern

import android.app.Application
import android.net.Uri
import app.hamstern.data.HamsternDb
import app.hamstern.data.Preferences
import app.hamstern.data.Repository
import app.hamstern.receipt.ReceiptReader
import app.hamstern.sync.LanSync
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

class HamsternApp : Application() {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val repository by lazy { Repository(HamsternDb.open(this), Preferences(this), scope) }

    val lanSync by lazy { LanSync(this, repository, scope) }

    /** Liest Kassenzettel auf dem Gerät, ohne Netz. */
    val receipts by lazy { ReceiptReader(this, scope) }

    /** Datei, die jemand über Quick Share oder eine andere App geschickt hat. */
    val incoming = MutableStateFlow<Uri?>(null)

    override fun onCreate() {
        super.onCreate()
        scope.launch { repository.prepare() }
    }
}
